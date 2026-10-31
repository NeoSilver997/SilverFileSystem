package com.silverfs.archive

/**
 * Batch lookup pre-filter (spec §4.2 / §8 Phase 2).
 * Sends name + originalSize + capturedAt only (no bytes are read yet), chunked to the
 * server's 100-item cap. The server answers name-first; results are index-aligned with
 * the request, so a terminal status (not_found / hash mismatch / disambiguation /
 * already shrunk) short-circuits the per-item pipeline: the photo is never read,
 * hashed, or compressed. Matched items stay queued and get the authoritative
 * content-hash lookup inside Pipeline.process.
 */
object BatchPreFilter {
    const val MAX_BATCH = 100

    fun chunk(items: List<QueueItem>, size: Int = MAX_BATCH): List<List<QueueItem>> {
        val cap = if (size < 1) MAX_BATCH else if (size > MAX_BATCH) MAX_BATCH else size
        val out = mutableListOf<List<QueueItem>>()
        var i = 0
        while (i < items.size) {
            val end = if (i + cap < items.size) i + cap else items.size
            out.add(items.subList(i, end).toList())
            i += cap
        }
        return out
    }

    fun payloadFor(it: QueueItem, deviceId: String = ""): Map<String, Any> {
        val m = mutableMapOf<String, Any>()
        m["name"] = it.name
        if (it.originalSize > 0) m["originalSize"] = it.originalSize
        if (it.capturedAt > 0) m["capturedAt"] = it.capturedAt
        if (deviceId.isNotEmpty()) m["deviceId"] = deviceId
        return m
    }

    /** Queue status implied by a batch result; "" = keep queued (pipeline re-checks). */
    fun statusFor(r: LookupResult): String = when (r.status) {
        LookupStatus.NOT_FOUND -> "not_in_library"
        LookupStatus.NAME_MATCH_HASH_MISMATCH -> "hash_mismatch"
        LookupStatus.NEEDS_DISAMBIGUATION -> "disambiguation"
        LookupStatus.ALREADY_LOCAL_SHRUNK -> "skipped"
        // needs_hash_verify is NOT terminal: the batch request carries no hashes,
        // so the server can only answer name-only here. The pipeline re-looks-up
        // with the real content hashes and gets the authoritative verdict.
        LookupStatus.NEEDS_HASH_VERIFY -> ""
        else -> ""
    }

    /** Newline-separated library paths when the server needs the user to pick one. */
    fun candidatePaths(r: LookupResult): String {
        val lines = mutableListOf<String>()
        for (c in r.candidates) {
            val p = c["path"]
            if (p != null && p.toString().isNotEmpty()) lines.add(p.toString())
        }
        return lines.joinToString("\n")
    }

    /**
     * True when the selection is non-empty and every item was already shrunk.
     * A video or any other status keeps the normal review path.
     */
    fun allAlreadyShrunk(items: List<QueueItem>): Boolean {
        if (items.isEmpty()) return false
        for (it in items) {
            if (it.status != "skipped") return false
        }
        return true
    }

    /**
     * True when the selection is non-empty and every item is missing from the library.
     * A video or any other status keeps the normal review path.
     */
    fun allNotInLibrary(items: List<QueueItem>): Boolean {
        if (items.isEmpty()) return false
        for (it in items) {
            if (it.status != "not_in_library") return false
        }
        return true
    }

    /** Applies a batch verdict to the queue item. true = terminal, skip the pipeline. */
    fun apply(it: QueueItem, r: LookupResult): Boolean {
        val s = statusFor(r)
        if (s.isEmpty()) return false
        it.status = s
        it.message = when (s) {
            "not_in_library" -> Copy.t("conflict.not_found")
            "hash_mismatch" -> Copy.t("error.hash_mismatch")
            "disambiguation" -> Copy.t("conflict.disambiguation")
            "skipped" -> Copy.t("status.already_shrunk")
            else -> Copy.t("chip.unsafe")
        }
        if (s == "disambiguation") it.hints = candidatePaths(r)
        return true
    }
}
