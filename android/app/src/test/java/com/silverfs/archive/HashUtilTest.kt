package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class HashUtilTest {

    @Test
    fun md5MatchesKnownVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", HashUtil.md5Hex("abc".toByteArray()))
    }

    @Test
    fun quickHashMatchesServerVectorSmallFile() {
        // node vector: 100-byte ramp (i & 0xFF)
        val data = ByteArray(100)
        for (i in 0 until 100) data[i] = (i and 0xFF).toByte()
        assertEquals("1bc5265928fd699f29b96c6cdc8da63e", HashUtil.quickHash(data))
    }

    @Test
    fun quickHashMatchesServerVectorLargeFile() {
        // node vector: 200000 bytes of (i * 7 + 13) & 0xFF
        val data = ByteArray(200000)
        for (i in 0 until 200000) data[i] = ((i * 7 + 13) and 0xFF).toByte()
        assertEquals("873f2837b21edb4299b5d7542c3ffdec", HashUtil.quickHash(data))
    }

    @Test
    fun quickHashFromStreamEqualsQuickHash() {
        val data = ByteArray(200000)
        for (i in 0 until 200000) data[i] = ((i * 7 + 13) and 0xFF).toByte()
        val fromBytes = HashUtil.quickHash(data)
        val fromStream = HashUtil.quickHashFromStream(ByteArrayInputStream(data), data.size.toLong())
        assertEquals(fromBytes, fromStream)
    }

    @Test
    fun md5HexStreamEqualsMd5Hex() {
        val data = "abc".toByteArray()
        assertEquals(HashUtil.md5Hex(data), HashUtil.md5HexStream(ByteArrayInputStream(data)))
    }

    @Test
    fun isMd5HexValidatesShape() {
        assertTrue(HashUtil.isMd5Hex("900150983cd24fb0d6963f7d28e17f72"))
        assertFalse(HashUtil.isMd5Hex("900150983cd24fb0d6963f7d28e17f7"))
        assertFalse(HashUtil.isMd5Hex("z00150983cd24fb0d6963f7d28e17f72"))
    }
}
