package com.silverfs.archive

import android.app.Activity
import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * MediaStore writes for the archive (spec §5.1/§5.3) + EXIF provenance tagging (§5.2).
 * archive_local: insert new files under Pictures/SilverFS_Archive/{type}/{YYYY-MM}/.
 * replace_local: overwrite the original content URI in place.
 * Videos matched by lookup are copied as-is (no recompress) into video/{YYYY-MM}/.
 */
class ArchiveWriter(private val activity: Activity) {
    private val resolver: ContentResolver = activity.getContentResolver()

    private val copyTags = arrayOf(
        "Make", "Model", "Software", "Orientation",
        "DateTimeOriginal", "DateTimeDigitized", "DateTime",
        "SubsecTimeOriginal", "SubsecTimeDigitized",
        "OffsetTimeOriginal", "OffsetTimeDigitized", "OffsetTime",
        "ExposureTime", "FNumber", "FocalLength", "FocalLength35mm", "DigitalZoom", "Lens",
        "Flash", "MeteringMode", "WhiteBalance", "ColorSpace", "Scene", "CFA_Pattern",
        "Artist", "Copyright", "ImageDescription", "XMP_LastChangeDate"
    )

    private val gpsTags = arrayOf(
        "GPSLatitude", "GPSLongitude", "GPSLatitudeRef", "GPSLongitudeRef",
        "GPSAltitude", "GPSAltitudeRef", "GPSImgDirection", "GPSImgDirectionRef",
        "GPSDestBearing", "GPSTimeStamp"
    )

    /** Insert new bytes under relativePath (MediaStore RELATIVE_PATH, or a picked folder tree). */
    fun insert(relativePath: String, displayName: String, mime: String, bytes: ByteArray): Uri {
        val tree = ArchivePaths.tree(relativePath)
        if (tree != null) return insertTree(tree, ArchivePaths.sub(relativePath), displayName, mime, bytes)
        val folder = Uri.parse(
            if (mime.startsWith("video")) "content://media/external/videos/media"
            else "content://media/external/images/media"
        )
        val values = ContentValues()
        values.put("_display_name", displayName)
        values.put("mime_type", mime)
        values.put("RELATIVE_PATH", relativePath)
        val uri = resolver.insert(folder, values)
        if (uri == null) throw RuntimeException("cannot insert $displayName under $relativePath")
        val os = resolver.openOutputStream(uri)
        if (os == null) throw RuntimeException("cannot open output stream for $displayName")
        try {
            os.write(bytes)
        } finally {
            os.close()
        }
        return uri
    }

    /** Display names already present in the target folder (conservative _1/_2 collision suffixes). */
    fun existingNames(relativePath: String): Set<String> {
        val tree = ArchivePaths.tree(relativePath)
        if (tree != null) return treeNames(tree, ArchivePaths.sub(relativePath))
        val out = mutableSetOf<String>()
        for (folderUri in arrayOf(
            Uri.parse("content://media/external/images/media"),
            Uri.parse("content://media/external/videos/media")
        )) {
            val folder = DocumentFile.fromSingleUri(activity, folderUri) ?: continue
            for (f in folder.listFiles()) {
                val n = f.name
                if (n != null) out.add(n)
            }
        }
        return out
    }

    private fun openTreeDir(treeUri: String, sub: String): DocumentFile {
        var dir = DocumentFile.fromTreeUri(activity, Uri.parse(treeUri))
            ?: throw RuntimeException("cannot open archive folder")
        for (seg in ArchivePaths.segments(sub)) {
            val next = dir.findFile(seg)
            dir = if (next != null && next.isDirectory) next
            else dir.createDirectory(seg) ?: throw RuntimeException("cannot create $seg")
        }
        return dir
    }

    private fun insertTree(treeUri: String, sub: String, displayName: String, mime: String, bytes: ByteArray): Uri {
        val dir = openTreeDir(treeUri, sub)
        val previous = dir.findFile(displayName)
        if (previous != null) previous.delete()
        val file = dir.createFile(mime, displayName)
            ?: throw RuntimeException("cannot create $displayName")
        val os = resolver.openOutputStream(file.uri)
            ?: throw RuntimeException("cannot open output stream for $displayName")
        try {
            os.write(bytes)
        } finally {
            os.close()
        }
        return file.uri
    }

    private fun treeNames(treeUri: String, sub: String): Set<String> {
        val out = mutableSetOf<String>()
        val dir = try {
            openTreeDir(treeUri, sub)
        } catch (e: Exception) {
            return out
        }
        for (f in dir.listFiles()) {
            val n = f.name
            if (n != null) out.add(n)
        }
        return out
    }

    /** BAK_* copies left by bak_then_delete (name + URI), for the cleanup sweep. */
    fun listBakFiles(): List<MediaEntry> {
        val out = mutableListOf<MediaEntry>()
        for (folderUri in arrayOf(
            Uri.parse("content://media/external/images/media"),
            Uri.parse("content://media/external/videos/media")
        )) {
            val folder = DocumentFile.fromSingleUri(activity, folderUri) ?: continue
            for (f in folder.listFiles()) {
                val n = f.name ?: continue
                if (!n.startsWith("BAK_")) continue
                val mime = f.getType() ?: ""
                out.add(MediaEntry(f.uri.toString(), n, f.length(), mime, f.lastModified(), if (mime.startsWith("video")) "video" else "image"))
            }
        }
        return out
    }

    /** Read the whole original file (photos/videos on the phone are small enough). */
    fun readBytes(uri: String): ByteArray {
        val input = resolver.openInputStream(Uri.parse(uri))
        if (input == null) return ByteArray(0)
        try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            input.close()
        }
    }

    /** Overwrite the original content URI in place (replace_local). */
    fun replaceOriginal(uri: String, bytes: ByteArray): Boolean {
        val os = resolver.openOutputStream(Uri.parse(uri))
        if (os == null) return false
        try {
            os.write(bytes)
        } finally {
            os.close()
        }
        return true
    }

    /** Copy selected EXIF from the original still + write the UserComment marker. */
    fun tagFile(uri: Uri, origBytes: ByteArray, userComment: String, stripGps: Boolean) {
        val pfd = resolver.openFileDescriptor(uri, "rw")
        if (pfd == null) return
        try {
            try {
                val exif = ExifInterface(pfd.fileDescriptor)
                try {
                    val src = ExifInterface(ByteArrayInputStream(origBytes))
                    for (tag in copyTags) {
                        val v = src.getAttribute(tag)
                        if (v != null) exif.setAttribute(tag, v)
                    }
                    if (!stripGps) {
                        for (tag in gpsTags) {
                            val v = src.getAttribute(tag)
                            if (v != null) exif.setAttribute(tag, v)
                        }
                    } else {
                        for (tag in gpsTags) exif.setAttribute(tag, null)
                    }
                } catch (e: Exception) {
                    // original had no parseable EXIF: still stamp the marker
                }
                exif.setAttribute("UserComment", userComment)
                exif.saveAttributes()
            } catch (e: Exception) {
                // best-effort tagging: never fail the pipeline over EXIF
            }
        } finally {
            pfd.close()
        }
    }

    /** Read back UserComment (verify step for delete_after_verify). */
    fun readUserComment(uri: Uri): String {
        val pfd = resolver.openFileDescriptor(uri, "r")
        if (pfd == null) return ""
        try {
            return ExifInterface(pfd.fileDescriptor).getAttribute("UserComment") ?: ""
        } finally {
            pfd.close()
        }
    }

    /** Copy the original bytes untouched into the .bak dir, then delete the original. */
    fun backupThenDelete(item: QueueItem, origBytes: ByteArray, archiveRoot: String): Boolean {
        val mime = if (item.mediaKind == "video") "video/mp4" else "image/jpeg"
        try {
            insert(ArchivePaths.join(archiveRoot, ".bak"), "BAK_" + item.name, mime, origBytes)
        } catch (e: Exception) {
            return false
        }
        return deleteOriginal(item.uri)
    }

    fun deleteOriginal(uri: String): Boolean {
        val df = DocumentFile.fromSingleUri(activity, Uri.parse(uri)) ?: return false
        return df.delete()
    }
}
