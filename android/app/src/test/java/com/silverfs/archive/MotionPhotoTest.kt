package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionPhotoTest {

    private fun concat(parts: List<ByteArray>): ByteArray {
        var total = 0
        for (p in parts) total += p.size
        val out = ByteArray(total)
        var at = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, at, p.size)
            at += p.size
        }
        return out
    }

    /** Minimal fake MP4 box: BE length + "ftyp" + body. */
    private fun mp4Box(body: ByteArray): ByteArray {
        val len = (body.size + 8)
        val head = ByteArray(8)
        head[0] = ((len shr 24) and 0xFF).toByte()
        head[1] = ((len shr 16) and 0xFF).toByte()
        head[2] = ((len shr 8) and 0xFF).toByte()
        head[3] = (len and 0xFF).toByte()
        for (i in 0 until 4) head[4 + i] = "ftyp".toByteArray()[i]
        return concat(listOf(head, body))
    }

    @Test
    fun plainJpegIsNotMotion() {
        val data = concat(listOf("FFD8E0FF".toByteArray(), ByteArray(64)))
        val p = MotionPhoto.parse(data)
        assertFalse(p.isMotion)
        assertEquals(data.size, MotionPhoto.stillBytes(data, p).size)
        assertEquals(0, MotionPhoto.trailerBytes(data, p).size)
    }

    @Test
    fun gContainerPaddingLocatesTrailer() {
        val jpeg = ByteArray(50)
        val xmp = ("<x:xmpmeta><rdf:RDF>" +
            "<GContainer:Items GContainer:LocalFile=\"true\" GContainer:SeparateImage=\"true\" GContainer:Padding=\"12\"/>" +
            "</rdf:RDF></x:xmpmeta>").toByteArray()
        val mp4 = mp4Box(ByteArray(4)) // 12 bytes total
        val data = concat(listOf(jpeg, xmp, mp4))
        val p = MotionPhoto.parse(data)
        assertTrue(p.isMotion)
        assertEquals("GContainer", p.format)
        assertEquals((data.size - 12).toLong(), p.trailerStart)
        // still = everything before the trailer (XMP packet stays with the still JPEG)
        assertEquals((data.size - 12), MotionPhoto.stillBytes(data, p).size)
        assertEquals(12, MotionPhoto.trailerBytes(data, p).size)
    }

    @Test
    fun microVideoOffsetLocatesTrailer() {
        val jpeg = ByteArray(50)
        val xmp = ("<x:xmpmeta><rdf:RDF>" +
            "<rdf:Description MicroVideo=\"1\" MicroVideoOffset=\"12\"/>" +
            "</rdf:RDF></x:xmpmeta>").toByteArray()
        val mp4 = mp4Box(ByteArray(4))
        val data = concat(listOf(jpeg, xmp, mp4))
        val p = MotionPhoto.parse(data)
        assertTrue(p.isMotion)
        assertEquals("MicroVideo", p.format)
        assertEquals((data.size - 12).toLong(), p.trailerStart)
    }

    @Test
    fun gMetaStaticRangeLocatesTrailer() {
        val jpeg = ByteArray(100)
        val xmp = ("<x:xmpmeta><rdf:RDF>" +
            "<GMeta:Items><rdf:li GMeta:Semantic=\"GMeta:StaticImage\" GMeta:Bytes:Start=\"0\" GMeta:Bytes:Length=\"100\"/>" +
            "<rdf:li GMeta:Semantic=\"GMeta:MotionPhoto\" GMeta:Bytes:Start=\"100\" GMeta:Bytes:Length=\"12\"/></GMeta:Items>" +
            "</rdf:RDF></x:xmpmeta>").toByteArray()
        val mp4 = mp4Box(ByteArray(4))
        val data = concat(listOf(jpeg, xmp, mp4))
        val p = MotionPhoto.parse(data)
        assertTrue(p.isMotion)
        assertEquals("GMeta", p.format)
        // parser semantics: trailer = size - (still.start + still.length)
        assertEquals((data.size - 100).toLong(), p.trailerStart)
    }

    @Test
    fun legacyGItemsFallsBackToFtypScanWithCaptureIdHeader() {
        val jpeg = ByteArray(50)
        val xmp = ("<x:xmpmeta><rdf:RDF>" +
            "<G:Items><rdf:li G:Item=\"LocalFile\"/></G:Items>" +
            "</rdf:RDF></x:xmpmeta>").toByteArray()
        val header = "ExpectedCaptureId:abc".toByteArray()
        val mp4 = mp4Box(ByteArray(4))
        val data = concat(listOf(jpeg, xmp, header, mp4))
        val p = MotionPhoto.parse(data)
        assertTrue(p.isMotion)
        assertEquals("G:Items", p.format)
        assertEquals((jpeg.size + xmp.size).toLong(), p.trailerStart)
        assertEquals(header.size + mp4.size, MotionPhoto.trailerBytes(data, p).size)
    }
}
