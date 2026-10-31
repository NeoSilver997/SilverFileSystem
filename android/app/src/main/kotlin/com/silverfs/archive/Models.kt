package com.silverfs.archive

/** Quality classes and archive sub-dirs per spec §5.1 (docs → receipt dir). */
enum class QualityClass(val key: String, val jpegQuality: Int, val archiveSubdir: String) {
    PERSON("person", 92, "person"),
    FOOD("food", 80, "food"),
    DOCS("docs", 60, "receipt"),
    OTHER("other", 75, "other"),
    VIDEO("video", 0, "video");

    companion object {
        fun fromKey(k: String): QualityClass = when (k) {
            "person" -> PERSON
            "food" -> FOOD
            "docs" -> DOCS
            "other" -> OTHER
            "video" -> VIDEO
            else -> OTHER
        }

        /**
         * Dual tag (spec §2.1): "person+food" etc. -> the class with the LOWER
         * jpegQuality (min(q1,q2)); ties keep the first label. Single keys pass through.
         */
        fun mergeKeys(k: String): String {
            val parts = k.replace(",", "+").replace("/", "+").split("+")
                .map { p -> p.trim().lowercase() }
                .filter { p -> p.isNotEmpty() }
            if (parts.size <= 1) return if (parts.isEmpty()) k else parts[0]
            var best = fromKey(parts[0])
            for (i in 1 until parts.size) {
                val c = fromKey(parts[i])
                // video has no JPEG quality of its own: rank it above every photo class
                val bq = if (best.key == "video") 101 else best.jpegQuality
                val cq = if (c.key == "video") 101 else c.jpegQuality
                if (cq < bq) best = c
            }
            return best.key
        }
    }
}

/** Server lookup statuses (spec §4.1 + delete-all-copy tombstone). */
enum class LookupStatus {
    MATCHED, NOT_FOUND, NAME_MATCH_HASH_MISMATCH, NEEDS_DISAMBIGUATION,
    ALREADY_LOCAL_SHRUNK, NEEDS_HASH_VERIFY, DELETE_REQUESTED, ERROR
}

class LookupResult(
    var status: LookupStatus = LookupStatus.ERROR,
    var fileId: Int = 0,
    var name: String = "",
    var size: Long = 0,
    var path: String = "",
    var matchType: String = "",
    var hashStrength: String = "",
    var safeToShrinkLocal: Boolean = false,
    var serverLabels: List<String> = mutableListOf(),
    var candidates: List<Map<String, Any>> = mutableListOf(),
    var shrunkAt: String = "",
    var shrunkDevice: String = "",
    var originalDeleted: Boolean = false,
    var deleteState: String = "",
    var savedBytes: Long = 0,
    var message: String = ""
) {
    fun isMatched(): Boolean = status == LookupStatus.MATCHED
}

class MotionInfo(
    var isMotion: Boolean = false,
    var trailerStart: Long = -1,
    var format: String = ""
)

class QueueItem(
    var id: String = "",
    var uri: String = "",
    var path: String = "",
    var name: String = "",
    var mediaKind: String = "image",
    var qualityClass: String = "other",
    var localMode: String = "archive_local",
    var originalContentHash: String = "",
    var originalQuickHash: String = "",
    var originalSize: Long = 0,
    var compressedContentHash: String = "",
    var compressedSize: Long = 0,
    var motionVideoContentHash: String = "",
    var motionPairId: String = "",
    var sourceFileId: Int = 0,
    var archivePath: String = "",
    var archiveUri: String = "",
    var movedContentHash: String = "",
    var compressedUri: String = "",
    var motionPolicy: String = "",
    var recycleUri: String = "",
    var recyclePath: String = "",
    var status: String = "queued",
    var message: String = "",
    var savedBytes: Long = 0,
    var attempts: Int = 0,
    var capturedAt: Long = 0,
    var createdAt: Long = 0,
    var hints: String = "",
    var motion: MotionInfo = MotionInfo()
)

class Settings(
    var serverUrl: String = "http://10.0.2.2:4001",
    var username: String = "",
    var deviceId: String = "",
    var localMode: String = "move_then_compress",
    var archiveRoot: String = "Pictures/SilverFS_Archive",
    var recycleRoot: String = "Pictures/SilverFS_Recycle",
    var originalPolicy: String = "keep_original",
    var wifiOnly: Boolean = true,
    var personMotionSplit: Boolean = true,
    var stripGps: Boolean = false,
    var qualityOverrides: MutableMap<String, Int> = mutableMapOf(),
    var autoScan: Boolean = false,
    var lastScanAt: Long = 0,
    var onboarded: Boolean = false,
    var mediaPermissionAsked: Boolean = false,
    var rememberPassword: Boolean = true
)
