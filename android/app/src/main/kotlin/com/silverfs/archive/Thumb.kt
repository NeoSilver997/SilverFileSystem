package com.silverfs.archive

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** Small JPEG for classify-preview (spec §4.5: longest edge ≤ 512, q70). */
object Thumb {
    fun jpegBase64(activity: Activity, uri: String, maxEdge: Int = 512, quality: Int = 70): String {
        if (uri.isEmpty()) return ""
        return try {
            val parsed = Uri.parse(uri)
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            activity.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return ""
            val edge = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (edge / sample > maxEdge * 2) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val decoded = activity.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return ""
            val bmp = scale(decoded, maxEdge)
            try {
                val out = ByteArrayOutputStream()
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)) return ""
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } finally {
                if (bmp != decoded) bmp.recycle()
                decoded.recycle()
            }
        } catch (e: Exception) {
            ""
        }
    }


    /** Decode a small Bitmap for list thumbnails (UI). Caller may recycle. */
    fun bitmap(activity: Activity, uri: String, maxEdge: Int = 160): Bitmap? {
        if (uri.isEmpty()) return null
        return try {
            val parsed = Uri.parse(uri)
            val bounds = BitmapFactory.Options()
            bounds.inJustDecodeBounds = true
            activity.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val edge = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (edge / sample > maxEdge * 2) sample *= 2
            val opts = BitmapFactory.Options()
            opts.inSampleSize = sample
            val decoded = activity.contentResolver.openInputStream(parsed)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val bmp = scale(decoded, maxEdge)
            if (bmp != decoded) decoded.recycle()
            bmp
        } catch (e: Exception) {
            null
        }
    }
    private fun scale(src: Bitmap, maxEdge: Int): Bitmap {
        val edge = max(src.width, src.height)
        if (edge <= maxEdge || edge <= 0) return src
        val ratio = maxEdge.toFloat() / edge.toFloat()
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}

