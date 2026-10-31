package com.silverfs.archive

import android.content.Intent

/**
 * System photo picker (spec §12.2 E).
 * Uses the platform PICK_IMAGES action, which is the Android photo picker
 * on API 33 and the Android 11+ backport. Callers fall back to OPEN_DOCUMENT.
 */
object PhotoPick {
    const val REQUEST = 42
    const val MAX = 40
    const val ACTION = "android.provider.action.PICK_IMAGES"
    const val EXTRA_MAX = "android.provider.extra.PICK_IMAGES_MAX"

    fun systemIntent(): Intent {
        val intent = Intent(ACTION)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        intent.putExtra(EXTRA_MAX, MAX)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return intent
    }

    fun documentIntent(): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        return intent
    }

    /** Clip URIs win when present. A lone data URI is used only when the clip is empty. */
    fun urisFrom(single: String?, clip: List<String>): List<String> {
        val out = mutableListOf<String>()
        for (u in clip) {
            if (u.isNotEmpty() && !out.contains(u)) out.add(u)
        }
        if (out.isEmpty() && single != null && single.isNotEmpty()) out.add(single)
        if (out.size > MAX) return out.subList(0, MAX)
        return out
    }

    fun kindFor(mime: String, name: String): String {
        val m = mime.lowercase()
        val n = name.lowercase()
        if (m.startsWith("video") || n.endsWith(".mp4") || n.endsWith(".mov") ||
            n.endsWith(".mkv") || n.endsWith(".webm") || n.endsWith(".3gp")) return "video"
        return "image"
    }

    /** True when a JPEG head declares a motion-photo trailer. */
    fun declaresMotion(head: ByteArray): Boolean {
        if (head.isEmpty()) return false
        val n = if (head.size > 512 * 1024) 512 * 1024 else head.size
        val text = String(head, 0, n, Charsets.ISO_8859_1)
        return text.contains("MotionPhoto") || text.contains("MicroVideo")
    }
}
