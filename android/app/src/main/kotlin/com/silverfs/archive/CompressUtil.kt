package com.silverfs.archive

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * On-device JPEG re-encode at the class quality (person 92 / food 80 / docs 60 / other 75).
 * HEIC is decoded and re-encoded to JPEG by the same path (API 29+ decode).
 * Never upscales; if decode fails or the result is not smaller, the input bytes are kept.
 */
object CompressUtil {

    fun compressJpeg(bytes: ByteArray, quality: Int): ByteArray {
        if (bytes.isEmpty()) return bytes
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) return bytes
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val result = out.toByteArray()
        out.close()
        if (result.isEmpty() || result.size >= bytes.size) return bytes
        return result
    }

    /**
     * HEIC/HEIF (spec §10.5): decode then re-encode JPEG at the class quality.
     * null = decode failure -> the pipeline must show the item in the fail column
     * instead of silently keeping HEIC bytes under a JPEG mime.
     * Unlike compressJpeg, the JPEG output is kept even if not smaller (the container
     * changes to JPEG, so returning the HEIC input would be wrong bytes for the mime).
     */
    fun compressHeic(bytes: ByteArray, quality: Int): ByteArray? {
        if (bytes.isEmpty()) return null
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bitmap == null) return null
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        val result = out.toByteArray()
        out.close()
        if (result.isEmpty()) return null
        return result
    }
}
