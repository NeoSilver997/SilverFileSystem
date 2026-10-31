package com.silverfs.archive

/**
 * Review-screen class from POST /api/archive/classify-preview.
 * A class the user already picked is left alone. Videos are never reclassified.
 */
object ClassPreview {
    fun applyServerClass(item: QueueItem, serverClass: String, pinned: Boolean) {
        if (item.mediaKind == "video") {
            item.qualityClass = "video"
            return
        }
        if (pinned) return
        val key = serverClass.trim().lowercase()
        if (key == "person" || key == "food" || key == "docs" || key == "other") {
            item.qualityClass = QualityClass.mergeKeys(key)
        }
    }
}
