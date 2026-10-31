package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassPreviewTest {
    private fun photo(): QueueItem {
        val q = QueueItem()
        q.mediaKind = "image"
        q.qualityClass = "auto"
        return q
    }

    @Test
    fun serverClassReplacesAuto() {
        val q = photo()
        ClassPreview.applyServerClass(q, "food", false)
        assertEquals("food", q.qualityClass)
    }

    @Test
    fun pinnedClassStays() {
        val q = photo()
        q.qualityClass = "docs"
        ClassPreview.applyServerClass(q, "person", true)
        assertEquals("docs", q.qualityClass)
    }

    @Test
    fun unknownClassLeavesAuto() {
        val q = photo()
        ClassPreview.applyServerClass(q, "", false)
        assertEquals("auto", q.qualityClass)
    }

    @Test
    fun videoIsNeverReclassified() {
        val q = QueueItem()
        q.mediaKind = "video"
        q.qualityClass = "auto"
        ClassPreview.applyServerClass(q, "person", false)
        assertEquals("video", q.qualityClass)
    }
}

class UiPaletteTest {
    @Test
    fun dayAndNightDiffer() {
        val day = Ui.colorsFor(false)
        val night = Ui.colorsFor(true)
        assertTrue(day.bg != night.bg)
        assertTrue(day.text != day.bg)
        assertTrue(night.text != night.bg)
        assertEquals(0xFFFFFFFF.toInt(), day.onAccent)
    }
}
