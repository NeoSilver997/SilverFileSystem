package com.silverfs.archive

/**
 * replace_local overwrites the phone album file. The server original stays.
 * Enqueue must wait for an explicit confirm (spec §12.2 I).
 */
object ReplaceConfirm {
    fun needsDialog(localMode: String): Boolean = localMode == "replace_local"
}
