package com.silverfs.archive

/**
 * Local before/after size for the compress preview (spec §12.2 G).
 * Videos are moved as-is, so the estimate stays at the original size.
 * Photos use a straight quality curve: q40 ≈ 12%, q100 ≈ 55%.
 */
object SpaceEstimate {
    fun compressedBytes(original: Long, jpegQuality: Int, video: Boolean): Long {
        if (original <= 0) return 0
        if (video) return original
        val q = if (jpegQuality < 40) 40 else if (jpegQuality > 100) 100 else jpegQuality
        val ratio = 0.12 + (q - 40) * (0.43 / 60.0)
        var out = (original.toDouble() * ratio).toLong()
        if (out < 1) out = 1
        if (out > original) out = original
        return out
    }
}
