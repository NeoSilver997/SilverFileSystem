package com.silverfs.archive

import kotlin.text.Regex

/**
 * EXIF provenance marker (spec §5.2).
 * UserComment: SilverFS-Android-Local;v=1;origMd5=<32hex>;qualityClass=<..>;jpegQ=<n>;motion=<split|strip|none>
 * The runtime tag copying (androidx.exifinterface) lives in ArchiveWriter;
 * the string format itself is pure and unit-tested here.
 */
object ExifTagger {
    const val MARKER = "SilverFS-Android-Local"

    fun buildUserComment(origMd5: String, qualityClass: String, jpegQuality: Int, motion: String): String {
        if (!isMd5(origMd5)) throw IllegalArgumentException("origMd5 must be 32-hex")
        return "$MARKER;v=1;origMd5=$origMd5;qualityClass=$qualityClass;jpegQ=$jpegQuality;motion=$motion"
    }

    /** motion token: split (person) / strip (others) / none (no trailer). */
    fun motionToken(isMotion: Boolean, split: Boolean): String =
        if (!isMotion) "none" else if (split) "split" else "strip"

    /** Parse back the origMd5 (used by delete_after_verify checks and debug lookup). */
    fun parseOrigMd5(userComment: String): String {
        val mm = java.util.regex.Pattern.compile("origMd5=([0-9a-f]{32})").matcher(userComment)
        if (!mm.find()) return ""
        return mm.group(1) ?: ""
    }

    fun isMarked(userComment: String): Boolean = userComment.contains("$MARKER;v=1;")

    private fun isMd5(s: String): Boolean = s.length == 32 && Regex("^[0-9a-f]+$").matches(s)
}
