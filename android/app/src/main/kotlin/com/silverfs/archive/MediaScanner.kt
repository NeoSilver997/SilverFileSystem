package com.silverfs.archive

import android.app.Activity
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

class MediaEntry(
    var uri: String = "",
    var name: String = "",
    var size: Long = 0,
    var mime: String = "",
    var takenAt: Long = 0,
    var kind: String = "image"
) {}

/**
 * MediaStore enumeration (read-only) via androidx DocumentFile.
 * Photos first, newest first (DATE_TAKEN desc where available, else lastModified);
 * videos likewise. Used by the picker and by "process today" (spec §12.3 / §9 auto-scan).
 */
class MediaScanner(private val activity: Activity) {

    fun listRecentImages(limit: Int = 500): List<MediaEntry> =
        query(Uri.parse("content://media/external/images/media"), "image", limit)

    fun listRecentVideos(limit: Int = 200): List<MediaEntry> =
        query(Uri.parse("content://media/external/videos/media"), "video", limit)

    private fun query(folderUri: Uri, kind: String, limit: Int): List<MediaEntry> {
        val out = mutableListOf<MediaEntry>()
        val folder = DocumentFile.fromSingleUri(activity, folderUri) ?: return out
        val kids = folder.listFiles().toList().sortedWith(
            java.util.Comparator<DocumentFile> { a, b -> b.lastModified().compareTo(a.lastModified()) }
        )
        var n = 0
        for (f in kids) {
            if (n >= limit) break
            n += 1
            out.add(
                MediaEntry(
                    f.uri.toString(),
                    f.name ?: "",
                    f.length(),
                    f.getType() ?: "",
                    f.lastModified(),
                    kind
                )
            )
        }
        return out
    }
}
