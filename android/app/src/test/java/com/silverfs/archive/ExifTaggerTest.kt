package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifTaggerTest {

    @Test
    fun buildsSpecFormat() {
        val md5 = "900150983cd24fb0d6963f7d28e17f72"
        val s = ExifTagger.buildUserComment(md5, "person", 92, "split")
        assertEquals("SilverFS-Android-Local;v=1;origMd5=$md5;qualityClass=person;jpegQ=92;motion=split", s)
    }

    @Test
    fun roundTripsOrigMd5() {
        val md5 = "873f2837b21edb4299b5d7542c3ffdec"
        val s = ExifTagger.buildUserComment(md5, "docs", 60, "strip")
        assertEquals(md5, ExifTagger.parseOrigMd5(s))
    }

    @Test
    fun detectsMarker() {
        val md5 = "900150983cd24fb0d6963f7d28e17f72"
        val s = ExifTagger.buildUserComment(md5, "other", 75, "none")
        assertTrue(ExifTagger.isMarked(s))
        assertFalse(ExifTagger.isMarked("some other comment"))
        assertFalse(ExifTagger.isMarked(""))
    }

    @Test
    fun motionTokens() {
        assertEquals("none", ExifTagger.motionToken(false, true))
        assertEquals("split", ExifTagger.motionToken(true, true))
        assertEquals("strip", ExifTagger.motionToken(true, false))
    }

    @Test
    fun rejectsBadMd5() {
        try {
            ExifTagger.buildUserComment("nope", "person", 92, "none")
            throw AssertionError("should have thrown")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun parseOrigMd5OnGarbage() {
        assertEquals("", ExifTagger.parseOrigMd5("no marker here"))
    }
}
