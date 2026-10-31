package com.silverfs.archive

/**
 * Gallery browse row: MediaStore entry enriched with queue status / class.
 * Pure helpers for filter + sort (spec §12.2 E enhanced).
 */
class GalleryRow(
    var uri: String = "",
    var name: String = "",
    var size: Long = 0,
    var takenAt: Long = 0,
    var kind: String = "image",
    var qualityClass: String = "",
    var status: String = "unchecked",
    var queueId: String = "",
    var selected: Boolean = false
)

object GalleryList {
    const val CAT_ALL = "all"
    const val STATUS_ALL = "all"
    const val STATUS_MATCHED = "matched"
    const val STATUS_NOT = "not"
    const val STATUS_PENDING = "pending"
    const val STATUS_UNCHECKED = "unchecked"

    const val SORT_DATE_DESC = "date_desc"
    const val SORT_DATE_ASC = "date_asc"
    const val SORT_SIZE_DESC = "size_desc"
    const val SORT_SIZE_ASC = "size_asc"
    const val SORT_NAME_ASC = "name_asc"
    const val SORT_NAME_DESC = "name_desc"

    fun bucketStatus(queueStatus: String): String = when (queueStatus) {
        "queued", "retrying", "pending_compress", "lookup", "compressing",
        "replacing", "archiving", "disambiguation" -> STATUS_PENDING
        "done", "skipped" -> STATUS_MATCHED
        "not_in_library", "hash_mismatch" -> STATUS_NOT
        else -> if (queueStatus.isEmpty()) STATUS_UNCHECKED else STATUS_PENDING
    }

    fun enrich(entries: List<MediaEntry>, queue: List<QueueItem>): List<GalleryRow> {
        val byUri = HashMap<String, QueueItem>()
        for (q in queue) {
            if (q.uri.isNotEmpty()) byUri[q.uri] = q
        }
        val out = ArrayList<GalleryRow>(entries.size)
        for (e in entries) {
            val q = byUri[e.uri]
            val row = GalleryRow()
            row.uri = e.uri
            row.name = e.name
            row.size = e.size
            row.takenAt = e.takenAt
            row.kind = e.kind
            if (q != null) {
                row.queueId = q.id
                row.qualityClass = if (q.mediaKind == "video") "video"
                else if (q.qualityClass == "auto" || q.qualityClass.isEmpty()) ""
                else QualityClass.mergeKeys(q.qualityClass)
                row.status = bucketStatus(q.status)
            } else {
                row.qualityClass = if (e.kind == "video") "video" else ""
                row.status = STATUS_UNCHECKED
            }
            out.add(row)
        }
        return out
    }

    fun matchesCategory(row: GalleryRow, category: String): Boolean {
        if (category == CAT_ALL || category.isEmpty()) return true
        if (category == "video") return row.kind == "video" || row.qualityClass == "video"
        if (row.kind == "video") return false
        if (row.qualityClass.isEmpty()) return false
        val key = if (category == "receipt") "docs" else category
        return row.qualityClass == key || row.qualityClass == category
    }

    fun matchesStatus(row: GalleryRow, status: String): Boolean {
        if (status == STATUS_ALL || status.isEmpty()) return true
        return row.status == status
    }

    fun filter(
        rows: List<GalleryRow>,
        category: String = CAT_ALL,
        status: String = STATUS_ALL
    ): List<GalleryRow> {
        val out = ArrayList<GalleryRow>()
        for (r in rows) {
            if (!matchesCategory(r, category)) continue
            if (!matchesStatus(r, status)) continue
            out.add(r)
        }
        return out
    }

    fun sort(rows: List<GalleryRow>, by: String): List<GalleryRow> {
        val copy = rows.toMutableList()
        when (by) {
            SORT_DATE_ASC -> copy.sortWith(compareBy({ it.takenAt }, { it.name.lowercase() }))
            SORT_SIZE_DESC -> copy.sortWith(compareByDescending<GalleryRow> { it.size }.thenBy { it.name.lowercase() })
            SORT_SIZE_ASC -> copy.sortWith(compareBy({ it.size }, { it.name.lowercase() }))
            SORT_NAME_ASC -> copy.sortWith(compareBy { it.name.lowercase() })
            SORT_NAME_DESC -> copy.sortWith(compareByDescending { it.name.lowercase() })
            else -> copy.sortWith(compareByDescending<GalleryRow> { it.takenAt }.thenBy { it.name.lowercase() })
        }
        return copy
    }

    fun apply(
        rows: List<GalleryRow>,
        category: String = CAT_ALL,
        status: String = STATUS_ALL,
        sortBy: String = SORT_DATE_DESC
    ): List<GalleryRow> = sort(filter(rows, category, status), sortBy)

    /** Queue-only filter/sort for the Queue tab (same keys). */
    fun filterQueue(
        items: List<QueueItem>,
        category: String = CAT_ALL,
        status: String = STATUS_ALL
    ): List<QueueItem> {
        val out = ArrayList<QueueItem>()
        for (it in items) {
            val cat = if (it.mediaKind == "video") "video"
            else if (it.qualityClass == "auto" || it.qualityClass.isEmpty()) ""
            else QualityClass.mergeKeys(it.qualityClass)
            val row = GalleryRow(
                uri = it.uri, name = it.name, size = it.originalSize,
                takenAt = if (it.capturedAt > 0) it.capturedAt else it.createdAt,
                kind = it.mediaKind, qualityClass = cat, status = bucketStatus(it.status)
            )
            if (!matchesCategory(row, category)) continue
            if (!matchesStatus(row, status)) continue
            out.add(it)
        }
        return out
    }

    fun sortQueue(items: List<QueueItem>, by: String): List<QueueItem> {
        val copy = items.toMutableList()
        fun ts(it: QueueItem) = if (it.capturedAt > 0) it.capturedAt else it.createdAt
        when (by) {
            SORT_DATE_ASC -> copy.sortWith(compareBy({ ts(it) }, { it.name.lowercase() }))
            SORT_SIZE_DESC -> copy.sortWith(compareByDescending<QueueItem> { it.originalSize }.thenBy { it.name.lowercase() })
            SORT_SIZE_ASC -> copy.sortWith(compareBy({ it.originalSize }, { it.name.lowercase() }))
            SORT_NAME_ASC -> copy.sortWith(compareBy { it.name.lowercase() })
            SORT_NAME_DESC -> copy.sortWith(compareByDescending { it.name.lowercase() })
            else -> copy.sortWith(compareByDescending<QueueItem> { ts(it) }.thenBy { it.name.lowercase() })
        }
        return copy
    }

    fun applyQueue(
        items: List<QueueItem>,
        category: String = CAT_ALL,
        status: String = STATUS_ALL,
        sortBy: String = SORT_DATE_DESC
    ): List<QueueItem> = sortQueue(filterQueue(items, category, status), sortBy)
}
