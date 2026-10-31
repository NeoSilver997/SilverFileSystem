package com.silverfs.archive

import org.junit.Assert.*
import org.junit.Test

class GalleryListTest {
    private fun entry(name: String, size: Long, taken: Long, kind: String = "image") =
        MediaEntry("content://x/$name", name, size, if (kind == "video") "video/mp4" else "image/jpeg", taken, kind)

    private fun item(name: String, status: String, cls: String, size: Long = 1000, taken: Long = 10): QueueItem {
        val q = QueueItem()
        q.uri = "content://x/$name"
        q.name = name
        q.status = status
        q.qualityClass = cls
        q.originalSize = size
        q.capturedAt = taken
        q.mediaKind = if (cls == "video") "video" else "image"
        return q
    }

    @Test
    fun enrichMapsQueueStatus() {
        val entries = listOf(entry("a.jpg", 10, 100), entry("b.mp4", 20, 200, "video"))
        val queue = listOf(item("a.jpg", "queued", "person", 10, 100))
        val rows = GalleryList.enrich(entries, queue)
        assertEquals(2, rows.size)
        assertEquals(GalleryList.STATUS_PENDING, rows[0].status)
        assertEquals("person", rows[0].qualityClass)
        assertEquals(GalleryList.STATUS_UNCHECKED, rows[1].status)
        assertEquals("video", rows[1].qualityClass)
    }

    @Test
    fun filterByCategoryAndStatus() {
        val rows = listOf(
            GalleryRow(uri = "1", name = "p.jpg", size = 3, takenAt = 30, qualityClass = "person", status = "matched"),
            GalleryRow(uri = "2", name = "f.jpg", size = 2, takenAt = 20, qualityClass = "food", status = "pending"),
            GalleryRow(uri = "3", name = "r.jpg", size = 1, takenAt = 10, qualityClass = "docs", status = "not"),
            GalleryRow(uri = "4", name = "v.mp4", size = 9, takenAt = 40, kind = "video", qualityClass = "video", status = "unchecked")
        )
        assertEquals(1, GalleryList.filter(rows, "person", GalleryList.STATUS_ALL).size)
        assertEquals(1, GalleryList.filter(rows, "food", "pending").size)
        assertEquals(1, GalleryList.filter(rows, "docs", "not").size)
        assertEquals(1, GalleryList.filter(rows, "video", GalleryList.STATUS_ALL).size)
        assertEquals(1, GalleryList.filter(rows, GalleryList.CAT_ALL, "matched").size)
    }

    @Test
    fun sortByDateSizeName() {
        val rows = listOf(
            GalleryRow(uri = "1", name = "b.jpg", size = 30, takenAt = 10),
            GalleryRow(uri = "2", name = "a.jpg", size = 10, takenAt = 30),
            GalleryRow(uri = "3", name = "c.jpg", size = 20, takenAt = 20)
        )
        assertEquals(listOf("a.jpg", "c.jpg", "b.jpg"), GalleryList.sort(rows, GalleryList.SORT_DATE_DESC).map { it.name })
        assertEquals(listOf("b.jpg", "c.jpg", "a.jpg"), GalleryList.sort(rows, GalleryList.SORT_SIZE_DESC).map { it.name })
        assertEquals(listOf("a.jpg", "b.jpg", "c.jpg"), GalleryList.sort(rows, GalleryList.SORT_NAME_ASC).map { it.name })
    }

    @Test
    fun applyQueueFilters() {
        val items = listOf(
            item("p.jpg", "done", "person", 100, 50),
            item("f.jpg", "not_in_library", "food", 200, 40),
            item("x.jpg", "queued", "other", 50, 60)
        )
        val pending = GalleryList.applyQueue(items, GalleryList.CAT_ALL, GalleryList.STATUS_PENDING, GalleryList.SORT_SIZE_DESC)
        assertEquals(1, pending.size)
        assertEquals("x.jpg", pending[0].name)
        val food = GalleryList.applyQueue(items, "food", GalleryList.STATUS_ALL, GalleryList.SORT_NAME_ASC)
        assertEquals(1, food.size)
        assertEquals("f.jpg", food[0].name)
    }

    @Test
    fun receiptAliasMatchesDocs() {
        val rows = listOf(GalleryRow(uri = "1", name = "r.jpg", qualityClass = "docs", status = "matched"))
        assertEquals(1, GalleryList.filter(rows, "receipt", GalleryList.STATUS_ALL).size)
    }
}
