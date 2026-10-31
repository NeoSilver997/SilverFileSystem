package com.silverfs.archive

import org.junit.Assert.assertTrue
import org.junit.Test

class AutoScanTest {

    private fun entry(uri: String, takenAt: Long): MediaEntry {
        val e = MediaEntry()
        e.uri = uri
        e.takenAt = takenAt
        return e
    }

    @Test
    fun selectKeepsOnlyNewerThanWatermark() {
        val entries = listOf(entry("u1", 300L), entry("u2", 200L), entry("u3", 100L))
        val picked = AutoScan.select(entries, 150L, mutableSetOf<String>())
        assertTrue(picked.size == 2)
        assertEquals2(picked[0].uri, "u1")
        assertEquals2(picked[1].uri, "u2")
    }

    @Test
    fun selectSkipsAlreadyQueuedUris() {
        val entries = listOf(entry("u1", 300L), entry("u2", 200L))
        val picked = AutoScan.select(entries, 0L, mutableSetOf("u1"))
        assertTrue(picked.size == 1)
        assertEquals2(picked[0].uri, "u2")
    }

    @Test
    fun selectIgnoresBlankUrisAndRespectsLimit() {
        val entries = mutableListOf<MediaEntry>()
        entries.add(entry("", 999L))
        for (i in 0 until 400) entries.add(entry("u$i", 500L - i))
        val picked = AutoScan.select(entries, 0L, mutableSetOf<String>())
        assertTrue(picked.size == 300)
        assertEquals2(picked[0].uri, "u0")
    }

    @Test
    fun watermarkAdvancesOverEverythingEnumerated() {
        val entries = listOf(entry("u1", 900L), entry("u2", 400L))
        assertEquals2(AutoScan.watermarkAfter(entries, 500L), 900L)
        assertEquals2(AutoScan.watermarkAfter(entries, 1200L), 1200L)
        assertEquals2(AutoScan.watermarkAfter(mutableListOf<MediaEntry>(), 777L), 777L)
    }

    @Test
    fun replaceModeDoesNotAutoEnqueue() {
        assertTrue(!AutoScan.allowsAutoEnqueue("replace_local"))
        assertTrue(AutoScan.allowsAutoEnqueue("archive_local"))
        assertTrue(AutoScan.allowsAutoEnqueue("move_then_compress"))
        assertTrue(Copy.t("auto_scan.replace_hold").contains("不自动加入"))
    }

    @Test
    fun matchedOnlyPolicy() {
        assertTrue(AutoScan.keepForAuto(QueueItem(), LookupResult(LookupStatus.MATCHED)))
        assertTrue(!AutoScan.keepForAuto(QueueItem(), LookupResult(LookupStatus.NOT_FOUND)))
        assertTrue(!AutoScan.keepForAuto(QueueItem(), LookupResult(LookupStatus.NAME_MATCH_HASH_MISMATCH)))
        // network failure keeps the item queued so the pipeline can retry the lookup
        assertTrue(AutoScan.keepForAuto(QueueItem(), LookupResult(LookupStatus.ERROR)))
    }

    private fun assertEquals2(actual: Any, expected: Any) {
        assertTrue(actual == expected)
    }
}
