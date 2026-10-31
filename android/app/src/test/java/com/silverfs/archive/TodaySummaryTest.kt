package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Test

class TodaySummaryTest {
    @Test
    fun countsPersonMotionClips() {
        val split = QueueItem()
        split.motionPolicy = "split"
        val stored = QueueItem()
        stored.motionVideoContentHash = "abc"
        val waiting = QueueItem()
        waiting.qualityClass = "person"
        waiting.motion.isMotion = true
        val strip = QueueItem()
        strip.motionPolicy = "strip"
        strip.motion.isMotion = true
        strip.qualityClass = "person"
        val other = QueueItem()
        other.qualityClass = "other"
        other.motion.isMotion = true
        val items = listOf(split, stored, waiting, strip, other)
        assertEquals(3, TodaySummary.motionCount(items, true))
        assertEquals(2, TodaySummary.motionCount(items, false))
        assertEquals(0, TodaySummary.motionCount(emptyList(), true))
        assertEquals("人物短片", Copy.t("main.motion"))
    }
}
