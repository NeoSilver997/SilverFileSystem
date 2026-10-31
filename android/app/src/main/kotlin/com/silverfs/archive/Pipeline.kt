package com.silverfs.archive

import android.app.Activity
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream

/**
 * Two-phase per-item flow (spec §3.2/§5/§7 + move-then-compress redesign):
 *
 *   Phase 1 (move): read -> marked-skip -> motion parse + hashes -> lookup gate
 *     (server must confirm the original is in the library) -> quality class ->
 *     MOVE the original bytes into {class}/{YYYY-MM}/, MD5-verify the readback,
 *     then delete the phone original -> status pending_compress.
 *   Phase 2 (background compress job): read the moved archive copy -> compress ->
 *     write {stem}_{type}.jpg (type = English class dir: person/food/receipt/other)
 *     -> EXIF marker -> verify marker round-trip -> person split MP4 -> delete
 *     the moved original -> mark-local-shrunk with originalDeleted=true -> done.
 *   Tombstone branch (delete-all-copy): when the web marked a content hash for
 *     deletion (/delete-bin), the lookup returns delete_requested -> the phone
 *     copy moves into {recycleRoot}/{YYYY-MM}/ and is marked recycled. Nothing
 *     is hard-deleted here; permanent delete needs the user's confirm purge.
 *
 * Hard rules: nothing is deleted until a verified copy exists; the server never
 * recompresses; the device never uploads originals; library originals are never
 * touched from the app. archive_local keeps the phone original (bak_then_delete
 * still routes it through the .bak dir); move_then_compress removes it once the
 * archive copy is MD5-verified.
 */
class Pipeline(
    private val activity: Activity,
    private val api: ApiClient,
    private val store: QueueStore,
    private val writer: ArchiveWriter,
    private val settings: Settings
) {
    var progressCb: ((String, String, Int, Int) -> Unit)? = null

    /** Move phase only: queued/retrying/error items (queued -> pending_compress). */
    fun runMovePass(items: List<QueueItem>) {
        runPass(items) { it -> it.status == "queued" || it.status == "retrying" || it.status == "error" }
    }

    /** Background compress job: pending_compress items only. */
    fun runCompressPass(items: List<QueueItem>) {
        runPass(items) { it -> it.status == "pending_compress" }
    }

    /** Combined pass (both phases in one go) — used by the queue retry flow. */
    fun runAll(items: List<QueueItem>) {
        runPass(items) { it ->
            it.status != "done" && it.status != "skipped" && it.status != "paused" &&
                it.status != "not_in_library" && it.status != "hash_mismatch" &&
                it.status != "disambiguation" && it.status != "needs_hash_verify" &&
                it.status != "recycled" && it.status != "purged"
        }
    }

    /** FIFO pass; persists after each item so a crash resumes cleanly. */
    private fun runPass(items: List<QueueItem>, accept: (QueueItem) -> Boolean) {
        val total = items.size
        var done = 0
        for (it in items) {
            if (!accept(it)) {
                done += 1
                continue
            }
            process(it)
            store.save(items)
            val cb = progressCb
            if (cb != null) cb(it.name, it.status, done + 1, total)
            done += 1
        }
        store.save(items)
    }

    fun process(item: QueueItem): Boolean {
        // Once the copy lives in the archive dir, always resume in phase 2.
        if (item.status == "pending_compress" || item.archiveUri.isNotEmpty()) return processPhase2(item)
        return processPhase1(item)
    }

    // ---- phase 1: server gate -> move original into archive dir --------------

    private fun processPhase1(item: QueueItem): Boolean {
        item.attempts += 1
        // tombstone resume: the copy already sits in the recycle bin, only the
        // server mark is still pending (markLocalRecycled is idempotent per hash+device)
        if (item.recycleUri.isNotEmpty()) return markRecycled(item)
        report(item, Copy.t("pipe.hash"))

        // 0) read original bytes (MediaStore read access = permission gate passed)
        val bytes = writer.readBytes(item.uri)
        if (bytes.isEmpty()) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }

        // 1) already shrunk by this app before? skip without touching anything.
        if (ExifTagger.isMarked(readComment(bytes))) {
            item.status = "skipped"
            item.message = Copy.t("status.already_shrunk")
            return false
        }

        // 2) motion parse + identity hashes (content hash = MD5 of motion-stripped still)
        val parsed = MotionPhoto.parse(bytes)
        val still = MotionPhoto.stillBytes(bytes, parsed)
        val origMd5 = HashUtil.md5Hex(still)
        item.originalContentHash = origMd5
        item.originalQuickHash = HashUtil.quickHash(bytes)
        item.originalSize = bytes.size.toLong()

        // 3) name-first lookup; server verifies the hashes we can provide.
        //    deviceId makes already_local_shrunk per-device: another phone shrinking
        //    its own copy does NOT block this phone.
        report(item, Copy.t("pipe.lookup"))
        val lr = api.lookup(
            item.name, origMd5, item.originalQuickHash, item.originalSize, item.capturedAt,
            settings.deviceId, item.path
        )
        when (lr.status) {
            LookupStatus.NOT_FOUND -> {
                item.status = "not_in_library"
                item.message = Copy.t("conflict.not_found")
                return false
            }
            LookupStatus.NAME_MATCH_HASH_MISMATCH -> {
                item.status = "hash_mismatch"
                item.message = Copy.t("error.hash_mismatch")
                return false
            }
            LookupStatus.NEEDS_DISAMBIGUATION -> {
                item.status = "disambiguation"
                item.message = Copy.t("conflict.disambiguation")
                item.hints = BatchPreFilter.candidatePaths(lr)
                return false
            }
            LookupStatus.ALREADY_LOCAL_SHRUNK -> {
                item.status = "skipped"
                item.message = Copy.t("status.already_shrunk") +
                    if (lr.shrunkDevice.isNotEmpty()) " · " + lr.shrunkDevice else ""
                if (lr.originalDeleted) {
                    item.message = item.message + " · " + Copy.t("status.original_deleted")
                }
                return false
            }
            LookupStatus.NEEDS_HASH_VERIFY -> {
                item.status = "needs_hash_verify"
                item.message = Copy.t("chip.unsafe")
                return false
            }
            LookupStatus.DELETE_REQUESTED -> {
                // hash tombstone (web /delete-bin): recycle the local copy instead
                // of shrinking it. Handled before the safeToShrinkLocal gate because
                // the tombstone answer intentionally reports safeToShrinkLocal=false.
                item.sourceFileId = lr.fileId
                return recycleCopy(item, bytes, origMd5)
            }
            LookupStatus.ERROR -> {
                item.status = "retrying"
                item.message = Copy.t("queue.retrying")
                return false
            }
            LookupStatus.MATCHED -> {}
        }
        if (!lr.safeToShrinkLocal) {
            item.status = "retrying"
            return false
        }
        item.sourceFileId = lr.fileId

        // 4) quality class: UI override wins; else server labels via classify-preview.
        //    A manual dual tag ("person+food") takes the conservative class (spec §2.1
        //    min(q1,q2)); the motion split follows the FINAL class.
        var clsKey = item.qualityClass
        if (clsKey.isEmpty() || clsKey == "auto") {
            val previewed = api.classifyPreview(lr.fileId)
            clsKey = if (previewed.isEmpty()) "other" else previewed
        }
        clsKey = QualityClass.mergeKeys(clsKey)
        item.qualityClass = clsKey
        val isVideo = item.mediaKind == "video"
        val motionSplit = parsed.isMotion && clsKey == "person" && settings.personMotionSplit
        item.motionPolicy = if (!parsed.isMotion) "none" else if (motionSplit) "split" else "strip"

        // 5) MOVE: original bytes (untouched) into the class month dir.
        report(item, Copy.t("pipe.move"))
        val nowMs = if (item.capturedAt > 0) item.capturedAt else System.currentTimeMillis()
        val dir = ArchivePaths.join(settings.archiveRoot, ArchivePlanner.monthDir(clsKey, ArchivePlanner.currentMonth(nowMs)))
        val movedName = ArchivePlanner.resolveName(writer.existingNames(dir), item.name)
        val mime = if (isVideo) "video/mp4" else if (ArchivePlanner.isHeicName(item.name)) "image/heic" else "image/jpeg"
        var movedUri: Uri? = null
        try {
            movedUri = writer.insert(dir, movedName, mime, bytes)
        } catch (e: Exception) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        if (movedUri == null) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        // readback MD5 must match the bytes we inserted before anything is deleted.
        val movedMd5 = HashUtil.md5Hex(bytes)
        if (HashUtil.md5Hex(writer.readBytes(movedUri.toString())) != movedMd5) {
            writer.deleteOriginal(movedUri.toString())
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        item.archiveUri = movedUri.toString()
        item.archivePath = dir + "/" + movedName
        item.movedContentHash = movedMd5

        // 6) the move completes: drop the phone original (archive_local keeps it;
        //    bak_then_delete routes it through the .bak dir first).
        var note = Copy.t("status.pending_compress")
        val keepOriginal = keepOriginalFor(item)
        if (!keepOriginal) {
            val gone = if (item.localMode == "archive_local")
                writer.backupThenDelete(item, bytes, settings.archiveRoot)
            else writer.deleteOriginal(item.uri)
            if (!gone) note = Copy.t("pipe.move_kept")
        }

        // videos never compress: the move IS the job -> finish + server mark now.
        if (isVideo) {
            item.compressedUri = item.archiveUri
            item.compressedContentHash = movedMd5
            item.compressedSize = bytes.size.toLong()
            item.motionPairId = origMd5
            item.status = "queued"
            return finishVideo(item)
        }

        item.status = "pending_compress"
        item.message = note
        return false
    }

    // ---- delete-requested: hash tombstone -> recycle bin (move only) --------

    /**
     * The library marked this content hash for deletion (web /delete-bin). The
     * phone copy moves into {recycleRoot}/{YYYY-MM}/ — never hard-deleted here.
     * Permanent delete happens only after the user confirms purge/empty-bin
     * (Main recycle screen -> POST /api/archive/delete-bin/purge).
     */
    private fun recycleCopy(item: QueueItem, bytes: ByteArray, origMd5: String): Boolean {
        report(item, Copy.t("pipe.recycle"))
        val nowMs = if (item.capturedAt > 0) item.capturedAt else System.currentTimeMillis()
        val dir = ArchivePaths.join(settings.recycleRoot, ArchivePlanner.currentMonth(nowMs))
        val recycleName = ArchivePlanner.resolveName(writer.existingNames(dir), item.name)
        val mime = if (item.mediaKind == "video") "video/mp4"
        else if (ArchivePlanner.isHeicName(item.name)) "image/heic" else "image/jpeg"
        var binUri: Uri? = null
        try {
            binUri = writer.insert(dir, recycleName, mime, bytes)
        } catch (e: Exception) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        if (binUri == null) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        // readback MD5 must match the bytes we inserted before the original goes.
        if (HashUtil.md5Hex(writer.readBytes(binUri.toString())) != HashUtil.md5Hex(bytes)) {
            writer.deleteOriginal(binUri.toString())
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        item.recycleUri = binUri.toString()
        item.recyclePath = dir + "/" + recycleName
        if (!writer.deleteOriginal(item.uri)) item.message = Copy.t("pipe.recycle_kept")
        return markRecycled(item)
    }

    /** Server log: this device moved its copy into the recycle bin (idempotent). */
    private fun markRecycled(item: QueueItem): Boolean {
        val key = "recycle:" + item.originalContentHash + ":" + settings.deviceId
        val ok = api.markLocalRecycled(
            settings.deviceId, item.originalContentHash, item.originalQuickHash,
            item.sourceFileId, item.name, item.mediaKind, item.originalSize,
            item.recyclePath, key
        )
        if (!ok) {
            item.status = "retrying"
            item.message = Copy.t("queue.retrying")
            return false
        }
        item.status = "recycled"
        if (item.message != Copy.t("pipe.recycle_kept")) item.message = Copy.t("status.recycled")
        return true
    }

    // ---- phase 2: background compress job over pending_compress items -------

    private fun processPhase2(item: QueueItem): Boolean {
        item.attempts += 1
        if (item.mediaKind == "video") return finishVideo(item)

        val clsKey = QualityClass.mergeKeys(item.qualityClass)
        item.qualityClass = clsKey
        val jpegQ = QualityResolver.resolve(clsKey, settings.qualityOverrides, QualityClass.fromKey(clsKey).jpegQuality)
        val origMd5 = item.originalContentHash
        val dir = item.archivePath.substringBeforeLast("/", "")

        // read the moved archive copy; it must match the hash recorded at move time
        val movedBytes = writer.readBytes(item.archiveUri)
        if (movedBytes.isEmpty() && item.compressedUri.isEmpty()) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        if (!movedBytes.isEmpty() && HashUtil.md5Hex(movedBytes) != item.movedContentHash) {
            item.status = "error"
            item.message = Copy.t("error.hash_mismatch")
            return false
        }

        var compressedUriStr = item.compressedUri
        var markerOk = false
        if (compressedUriStr.isNotEmpty()) {
            // compressed output already written on a previous attempt
            markerOk = ExifTagger.parseOrigMd5(writer.readUserComment(Uri.parse(compressedUriStr))) == origMd5
        }
        if (!markerOk) {
            if (movedBytes.isEmpty()) {
                item.status = "error"
                item.message = Copy.t("pipe.fail")
                return false
            }
            report(item, Copy.t("pipe.compress"))
            val parsed = MotionPhoto.parse(movedBytes)
            val still = MotionPhoto.stillBytes(movedBytes, parsed)
            var payload: ByteArray
            if (ArchivePlanner.isHeicName(item.name)) {
                val heic = CompressUtil.compressHeic(still, jpegQ)
                if (heic == null) {
                    item.status = "error"
                    item.message = Copy.t("pipe.heic_fail")
                    return false
                }
                payload = heic
            } else {
                payload = CompressUtil.compressJpeg(still, jpegQ)
            }
            // {stem}_{type}.jpg — English class suffix per the new naming rule
            val movedName = item.archivePath.substringAfterLast("/")
            val finalName = ArchivePlanner.resolveName(
                writer.existingNames(dir),
                ArchivePlanner.compressedName(movedName, clsKey)
            )
            var inserted: Uri? = null
            try {
                inserted = writer.insert(dir, finalName, "image/jpeg", payload)
            } catch (e: Exception) {
                item.status = "error"
                item.message = Copy.t("pipe.fail")
                return false
            }
            if (inserted == null) {
                item.status = "error"
                item.message = Copy.t("pipe.fail")
                return false
            }
            compressedUriStr = inserted.toString()
            item.compressedUri = compressedUriStr
            item.archivePath = dir + "/" + finalName
            item.compressedContentHash = HashUtil.md5Hex(payload)
            item.compressedSize = payload.size.toLong()
            item.motionPairId = origMd5

            // EXIF provenance marker (the origMd5 round-trip is the delete gate)
            writer.tagFile(
                inserted, still,
                ExifTagger.buildUserComment(
                    origMd5, clsKey, jpegQ,
                    ExifTagger.motionToken(parsed.isMotion, motionSplitOf(item, parsed))
                ),
                settings.stripGps
            )

            // person split: keep the motion MP4 next to the compressed still
            if (parsed.isMotion && clsKey == "person" && settings.personMotionSplit) {
                val trailer = MotionPhoto.trailerBytes(movedBytes, parsed)
                try {
                    writer.insert(dir, ArchivePlanner.motionVideoName(finalName), "video/mp4", trailer)
                    item.motionVideoContentHash = HashUtil.md5Hex(trailer)
                } catch (e: Exception) {
                    item.message = Copy.t("error.motion_failed")
                }
            }
        }

        // verify the compressed file carries the origMd5 marker before deleting
        if (compressedUriStr.isEmpty()) {
            item.status = "error"
            item.message = Copy.t("pipe.fail")
            return false
        }
        if (ExifTagger.parseOrigMd5(writer.readUserComment(Uri.parse(compressedUriStr))) != origMd5) {
            item.status = "error"
            item.message = Copy.t("pipe.skip")
            return false
        }

        // verified copy exists -> delete the moved original (and any leftover
        // phone original from a failed move)
        if (!movedBytes.isEmpty() && !writer.deleteOriginal(item.archiveUri)) {
            item.status = "retrying"
            item.message = Copy.t("queue.retrying")
            return false
        }
        writer.deleteOriginal(item.uri)

        // server log: this hash's original copy was deleted on this device
        report(item, Copy.t("queue.archiving"))
        val idempotencyKey = "local-shrunk:" + origMd5 + ":" + settings.deviceId
        val marked = api.markLocalShrunk(
            settings.deviceId, item.sourceFileId, item.mediaKind, item.name,
            origMd5, item.compressedContentHash,
            item.motionVideoContentHash, origMd5,
            item.originalSize, item.compressedSize,
            clsKey, jpegQ,
            item.localMode, item.archivePath, item.motionPolicy,
            !keepOriginalFor(item), idempotencyKey
        )
        if (!marked) {
            item.status = "retrying"
            item.message = Copy.t("queue.retrying")
            return false
        }
        var saved = item.originalSize - item.compressedSize
        if (saved < 0) saved = 0L
        item.savedBytes = saved
        item.status = "done"
        if (item.message.isEmpty()) item.message = Copy.t("settings.original.delete")
        return true
    }

    /** Matched videos: the move IS the job — no recompression, mark and finish. */
    private fun finishVideo(item: QueueItem): Boolean {
        report(item, Copy.t("queue.archiving"))
        val idempotencyKey = "local-shrunk:" + item.originalContentHash + ":" + settings.deviceId
        val marked = api.markLocalShrunk(
            settings.deviceId, item.sourceFileId, item.mediaKind, item.name,
            item.originalContentHash, item.compressedContentHash,
            "", item.originalContentHash,
            item.originalSize, item.compressedSize,
            item.qualityClass, 0,
            item.localMode, item.archivePath, item.motionPolicy,
            !keepOriginalFor(item), idempotencyKey
        )
        if (!marked) {
            item.status = "retrying"
            item.message = Copy.t("queue.retrying")
            return false
        }
        item.status = "done"
        item.message = Copy.t("video.move.note")
        return true
    }

    private fun keepOriginalFor(item: QueueItem): Boolean =
        item.localMode == "archive_local" && settings.originalPolicy == "keep_original"

    private fun motionSplitOf(item: QueueItem, parsed: MotionPhoto.Parsed): Boolean =
        parsed.isMotion && item.qualityClass == "person" && settings.personMotionSplit

    private fun report(item: QueueItem, phase: String) {
        val cb = progressCb
        if (cb != null) cb(phase, item.name, item.attempts, 1)
    }

    private fun readComment(bytes: ByteArray): String {
        try {
            return ExifInterface(ByteArrayInputStream(bytes)).getAttribute("UserComment") ?: ""
        } catch (e: Exception) {
            return ""
        }
    }
}