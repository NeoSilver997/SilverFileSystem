package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsStoreTest {

    private fun doneItem(saved: Long): QueueItem {
        val q = QueueItem()
        q.status = "done"
        q.savedBytes = saved
        return q
    }

    @Test
    fun mergedAddsBaselineAndLiveQueue() {
        val baseline = StatsSnapshot(1000L, 3)
        val items = listOf(doneItem(200L), doneItem(300L), QueueItem())
        val totals = StatsStore.merged(baseline, items)
        assertEquals(1500L, totals.savedBytes)
        assertTrue(totals.doneCount == 5)
    }

    @Test
    fun clearDoneAccumulatesIntoBaseline() {
        // "clear done" drops these; their contribution must survive in the baseline.
        val live = listOf(doneItem(5000L), doneItem(250L), QueueItem())
        val before = StatsStore.merged(StatsSnapshot(), live)
        assertEquals(5250L, before.savedBytes)
        assertTrue(before.doneCount == 2)

        val baseline = StatsSnapshot(before.savedBytes, before.doneCount)
        val afterClear = StatsStore.merged(baseline, mutableListOf())
        assertEquals(5250L, afterClear.savedBytes)
        assertTrue(afterClear.doneCount == 2)
    }

    @Test
    fun nonDoneItemsContributeNothingToDoneCount() {
        val items = listOf(QueueItem(), QueueItem(), doneItem(1L))
        val totals = StatsStore.merged(StatsSnapshot(), items)
        assertTrue(totals.doneCount == 1)
    }
}

class ArchiveVerifierTest {

    @Test
    fun pathSplit() {
        assertEquals("Pictures/SilverFS_Archive/person/2026-10", ArchiveVerifier.dirOf("Pictures/SilverFS_Archive/person/2026-10/IMG_1.jpg"))
        assertEquals("IMG_1.jpg", ArchiveVerifier.nameOf("Pictures/SilverFS_Archive/person/2026-10/IMG_1.jpg"))
        assertEquals("", ArchiveVerifier.dirOf("IMG_1.jpg"))
        assertEquals("IMG_1.jpg", ArchiveVerifier.nameOf("IMG_1.jpg"))
    }

    @Test
    fun missingDetectsGoneArchives() {
        val present = setOf("IMG_1.jpg", "IMG_2.jpg")
        val miss = ArchiveVerifier.missing(listOf("IMG_1.jpg", "IMG_2.jpg", "IMG_3.jpg"), present)
        assertTrue(miss.size == 1)
        assertEquals("IMG_3.jpg", miss[0])
        assertTrue(ArchiveVerifier.missing(listOf("IMG_1.jpg"), present).isEmpty())
    }
}
