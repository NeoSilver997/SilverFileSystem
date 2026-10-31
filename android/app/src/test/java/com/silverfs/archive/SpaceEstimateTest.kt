package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceEstimateTest {
    @Test
    fun videoIsNotRecompressed() {
        assertEquals(8_000_000L, SpaceEstimate.compressedBytes(8_000_000L, 75, true))
    }

    @Test
    fun higherQualityStaysLarger() {
        val low = SpaceEstimate.compressedBytes(10_000_000L, 60, false)
        val high = SpaceEstimate.compressedBytes(10_000_000L, 92, false)
        assertTrue(high > low)
        assertTrue(high < 10_000_000L)
    }

    @Test
    fun emptyStaysEmpty() {
        assertEquals(0L, SpaceEstimate.compressedBytes(0L, 92, false))
    }
}
