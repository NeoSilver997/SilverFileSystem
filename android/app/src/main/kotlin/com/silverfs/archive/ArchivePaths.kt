package com.silverfs.archive

import android.content.Intent

/**
 * Archive root is either a MediaStore relative path
 * (Pictures/SilverFS_Archive) or a persisted folder-picker tree URI.
 * A tree plus a subfolder is joined with a newline so the URI is not corrupted.
 */
object ArchivePaths {
    const val DEFAULT = "Pictures/SilverFS_Archive"
    const val RECYCLE_DEFAULT = "Pictures/SilverFS_Recycle"
    const val TREE_REQUEST = 43
    const val RECYCLE_REQUEST = 44

    fun isTree(root: String): Boolean = root.startsWith("content://")

    fun join(root: String, sub: String): String {
        val child = sub.trim('/')
        if (!isTree(root)) {
            if (child.isEmpty()) return root
            return if (root.endsWith("/")) root + child else root + "/" + child
        }
        val base = root.substringBefore('\n')
        return if (child.isEmpty()) base else base + "\n" + child
    }

    fun tree(path: String): String? {
        if (!path.startsWith("content://")) return null
        val i = path.indexOf('\n')
        return if (i < 0) path else path.substring(0, i)
    }

    fun sub(path: String): String {
        if (!path.startsWith("content://")) return path
        val i = path.indexOf('\n')
        return if (i < 0) "" else path.substring(i + 1)
    }

    fun segments(sub: String): List<String> =
        sub.split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }

    fun treeIntent(): Intent {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        return intent
    }
}
