package com.silverfs.archive

import kotlin.text.Regex

/**
 * Archive layout (spec §5.1):
 *   Pictures/SilverFS_Archive/{person|food|receipt|other|video}/{YYYY-MM}/{name}
 * Collision suffixes _1/_2. Month from EXIF DateTimeOriginal / DATE_TAKEN, else mtime, else now.
 * Pure path logic (unit-tested); actual IO lives in ArchiveWriter.
 */
object ArchivePlanner {

    /** e.g. "person/2026-10" (docs class maps to the receipt dir). */
    fun monthDir(qualityClassKey: String, month: String): String {
        val cls = QualityClass.fromKey(qualityClassKey)
        val mm = if (Regex("^[0-9]{4}-[0-9]{2}$").matches(month)) month else currentMonth(System.currentTimeMillis())
        return "${cls.archiveSubdir}/$mm"
    }

    fun currentMonth(nowMs: Long): String {
        val cal = java.util.Calendar.getInstance()
        cal.time = java.util.Date(nowMs)
        return String.format("%04d-%02d", cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1)
    }

    /**
     * Pick the final file name inside the month dir, adding _1/_2.. on collision.
     * existing: names already present in that dir.
     */
    fun resolveName(existing: Set<String>, basename: String): String {
        val dot = basename.lastIndexOf('.')
        val stem = if (dot > 0) basename.substring(0, dot) else basename
        val ext = if (dot > 0) basename.substring(dot) else ""
        var candidate = basename
        var n = 1
        while (existing.contains(candidate)) {
            candidate = stem + "_" + n + ext
            n += 1
            if (n > 999) break
        }
        return candidate
    }

    /** HEIC/HEIF source (spec §10.5): decoded to JPEG, so the archive copy is .jpg. */
    fun isHeicName(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".heic") || n.endsWith(".heif")
    }

    fun toJpegName(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        return name.substring(0, dot) + ".jpg"
    }

    /**
     * Compressed output name (move-then-compress flow): {stem}_{type}.jpg where
     * type is the English class dir (person/food/receipt/other). Videos keep their name.
     * e.g. IMG_123.jpg + person -> IMG_123_person.jpg; IMG_9.heic + docs -> IMG_9_receipt.jpg
     */
    fun compressedName(basename: String, qualityClassKey: String): String {
        if (qualityClassKey == "video") return basename
        val dot = basename.lastIndexOf('.')
        val stem = if (dot > 0) basename.substring(0, dot) else basename
        return stem + "_" + QualityClass.fromKey(qualityClassKey).archiveSubdir + ".jpg"
    }

    /** Person motion MP4 name: {stem}_motion.mp4 in the SAME person month dir. */
    fun motionVideoName(basename: String): String {
        val dot = basename.lastIndexOf('.')
        val stem = if (dot > 0) basename.substring(0, dot) else basename
        return stem + "_motion.mp4"
    }

    /** Relative path for UI display, e.g. archive/person/2026-10/IMG_x.jpg */
    fun displayPath(qualityClassKey: String, month: String, filename: String): String {
        val cls = QualityClass.fromKey(qualityClassKey)
        return "archive/${cls.archiveSubdir}/$month/$filename"
    }
}
