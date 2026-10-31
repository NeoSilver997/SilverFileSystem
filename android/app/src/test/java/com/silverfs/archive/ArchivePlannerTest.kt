package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.text.Regex

class ArchivePlannerTest {

    @Test
    fun docsClassMapsToReceiptDir() {
        assertEquals("receipt/2026-10", ArchivePlanner.monthDir("docs", "2026-10"))
        assertEquals("person/2026-10", ArchivePlanner.monthDir("person", "2026-10"))
        assertEquals("video/2026-01", ArchivePlanner.monthDir("video", "2026-01"))
    }

    @Test
    fun badMonthFallsBackToCurrent() {
        val dir = ArchivePlanner.monthDir("other", "not-a-month")
        assertTrue(Regex("^other/[0-9]{4}-[0-9]{2}$").matches(dir))
    }

    @Test
    fun currentMonthShape() {
        assertTrue(Regex("^[0-9]{4}-[0-9]{2}$").matches(ArchivePlanner.currentMonth(System.currentTimeMillis())))
    }

    @Test
    fun collisionSuffixes() {
        val existing = setOf("IMG_100.jpg", "IMG_100_1.jpg")
        assertEquals("IMG_100_2.jpg", ArchivePlanner.resolveName(existing, "IMG_100.jpg"))
        assertEquals("IMG_999.jpg", ArchivePlanner.resolveName(existing, "IMG_999.jpg"))
    }

    @Test
    fun noExtensionName() {
        assertEquals("IMG_1_1", ArchivePlanner.resolveName(setOf("IMG_1"), "IMG_1"))
    }

    @Test
    fun motionVideoNameMatchesSpec() {
        assertEquals("IMG_100_motion.mp4", ArchivePlanner.motionVideoName("IMG_100.jpg"))
        assertEquals("IMG_100_motion.mp4", ArchivePlanner.motionVideoName("IMG_100.jpeg"))
    }

    @Test
    fun heicDetectionCoversHeifAndCase() {
        assertTrue(ArchivePlanner.isHeicName("IMG_100.heic"))
        assertTrue(ArchivePlanner.isHeicName("IMG_100.HEIC"))
        assertTrue(ArchivePlanner.isHeicName("IMG_100.heif"))
        assertTrue(!ArchivePlanner.isHeicName("IMG_100.jpg"))
        assertTrue(!ArchivePlanner.isHeicName("IMG_100.mp4"))
        assertTrue(!ArchivePlanner.isHeicName("IMG_100"))
    }

    @Test
    fun heicArchiveNameBecomesJpeg() {
        assertEquals("IMG_100.jpg", ArchivePlanner.toJpegName("IMG_100.heic"))
        assertEquals("IMG_100.jpg", ArchivePlanner.toJpegName("IMG_100.HEIC"))
        assertEquals("IMG_100.jpg", ArchivePlanner.toJpegName("IMG_100.heif"))
        // no extension: name untouched
        assertEquals("IMG_100", ArchivePlanner.toJpegName("IMG_100"))
    }

    @Test
    fun compressedNameAddsEnglishTypeSuffix() {
        assertEquals("IMG_123_person.jpg", ArchivePlanner.compressedName("IMG_123.jpg", "person"))
        assertEquals("IMG_9_receipt.jpg", ArchivePlanner.compressedName("IMG_9.heic", "docs"))
        assertEquals("IMG_5_food.jpg", ArchivePlanner.compressedName("IMG_5.jpeg", "food"))
        assertEquals("IMG_7_other.jpg", ArchivePlanner.compressedName("IMG_7", "other"))
        // videos keep their name (no recompression)
        assertEquals("MOV_1.mp4", ArchivePlanner.compressedName("MOV_1.mp4", "video"))
    }

    @Test
    fun displayPathShape() {
        assertEquals("archive/receipt/2026-10/IMG_1.jpg", ArchivePlanner.displayPath("docs", "2026-10", "IMG_1.jpg"))
    }
}
