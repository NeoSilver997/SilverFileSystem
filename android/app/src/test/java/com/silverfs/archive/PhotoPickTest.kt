package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoPickTest {
    @Test
    fun clipWinsOverSingle() {
        val uris = PhotoPick.urisFrom(
            "content://one",
            listOf("content://one", "content://two", "")
        )
        assertEquals(listOf("content://one", "content://two"), uris)
    }

    @Test
    fun singleUsedWhenClipEmpty() {
        assertEquals(listOf("content://only"), PhotoPick.urisFrom("content://only", listOf()))
    }

    @Test
    fun capsAtMax() {
        val many = mutableListOf<String>()
        for (i in 0 until 50) many.add("content://$i")
        assertEquals(PhotoPick.MAX, PhotoPick.urisFrom(null, many).size)
    }

    @Test
    fun kindFromMimeAndName() {
        assertEquals("video", PhotoPick.kindFor("video/mp4", "clip.jpg"))
        assertEquals("video", PhotoPick.kindFor("", "VID.MOV"))
        assertEquals("image", PhotoPick.kindFor("image/jpeg", "IMG.jpg"))
    }

    @Test
    fun motionHeadDetected() {
        val head = "....MotionPhoto=\"1\"....".toByteArray(Charsets.ISO_8859_1)
        assertTrue(PhotoPick.declaresMotion(head))
        assertTrue(!PhotoPick.declaresMotion("plain jpeg".toByteArray()))
    }

}
