package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchPreFilterTest {

    private fun item(name: String, size: Long, capturedAt: Long): QueueItem {
        val q = QueueItem()
        q.name = name
        q.originalSize = size
        q.capturedAt = capturedAt
        return q
    }

    @Test
    fun chunkRespectsServerCapOf100() {
        val many = mutableListOf<QueueItem>()
        for (i in 0 until 250) many.add(item("IMG_$i.jpg", 1000, 100))
        val chunks = BatchPreFilter.chunk(many)
        assertTrue(chunks.size == 3)
        assertTrue(chunks[0].size == 100)
        assertTrue(chunks[1].size == 100)
        assertTrue(chunks[2].size == 50)
        var seen = 0
        for (ch in chunks) seen += ch.size
        assertTrue(seen == 250)
    }

    @Test
    fun chunkNeverExceedsCapEvenWhenAskedTo() {
        val many = mutableListOf<QueueItem>()
        for (i in 0 until 130) many.add(item("IMG_$i.jpg", 10, 10))
        val chunks = BatchPreFilter.chunk(many, 500)
        assertTrue(chunks.size == 2)
        assertTrue(chunks[0].size == 100)
        assertTrue(chunks[1].size == 30)
    }

    @Test
    fun chunkOfEmptyIsEmpty() {
        assertTrue(BatchPreFilter.chunk(mutableListOf<QueueItem>()).isEmpty())
    }

    @Test
    fun payloadCarriesOnlyCheapFields() {
        val p = BatchPreFilter.payloadFor(item("IMG_9.jpg", 4321, 1234567890))
        assertEquals("IMG_9.jpg", p["name"])
        assertEquals(4321L, p["originalSize"])
        assertEquals(1234567890L, p["capturedAt"])
        assertTrue(!p.containsKey("originalContentHash"))
        assertTrue(!p.containsKey("originalQuickHash"))
        assertTrue(!p.containsKey("deviceId"))
    }

    @Test
    fun payloadCarriesDeviceIdForPerDeviceGate() {
        val p = BatchPreFilter.payloadFor(item("IMG_9.jpg", 4321, 0), "android-77aa")
        assertEquals("android-77aa", p["deviceId"])
    }

    @Test
    fun zeroValuesAreOmittedFromPayload() {
        val p = BatchPreFilter.payloadFor(item("IMG_9.jpg", 0, 0))
        assertTrue(p.size == 1)
        assertEquals("IMG_9.jpg", p["name"])
    }

    @Test
    fun terminalStatusesMapping() {
        assertEquals("not_in_library", BatchPreFilter.statusFor(LookupResult(LookupStatus.NOT_FOUND)))
        assertEquals("hash_mismatch", BatchPreFilter.statusFor(LookupResult(LookupStatus.NAME_MATCH_HASH_MISMATCH)))
        assertEquals("disambiguation", BatchPreFilter.statusFor(LookupResult(LookupStatus.NEEDS_DISAMBIGUATION)))
        assertEquals("skipped", BatchPreFilter.statusFor(LookupResult(LookupStatus.ALREADY_LOCAL_SHRUNK)))
        // needs_hash_verify is NOT terminal: batch has no hashes, pipeline re-checks.
        assertEquals("", BatchPreFilter.statusFor(LookupResult(LookupStatus.NEEDS_HASH_VERIFY)))
        // delete_requested is NOT terminal either: batch payloads carry no content
        // hash, so only the per-item lookup can see the tombstone -> recycle path.
        assertEquals("", BatchPreFilter.statusFor(LookupResult(LookupStatus.DELETE_REQUESTED)))
        assertEquals("", BatchPreFilter.statusFor(LookupResult(LookupStatus.MATCHED)))
        assertEquals("", BatchPreFilter.statusFor(LookupResult(LookupStatus.ERROR)))
    }

    @Test
    fun allAlreadyShrunkRequiresEverySelectedItem() {
        val a = item("a.jpg", 1, 1)
        val b = item("b.jpg", 1, 1)
        assertTrue(!BatchPreFilter.allAlreadyShrunk(emptyList()))
        assertTrue(!BatchPreFilter.allAlreadyShrunk(listOf(a, b)))
        BatchPreFilter.apply(a, LookupResult(LookupStatus.ALREADY_LOCAL_SHRUNK))
        assertTrue(!BatchPreFilter.allAlreadyShrunk(listOf(a, b)))
        BatchPreFilter.apply(b, LookupResult(LookupStatus.ALREADY_LOCAL_SHRUNK))
        assertTrue(BatchPreFilter.allAlreadyShrunk(listOf(a, b)))
        val missing = item("c.jpg", 1, 1)
        BatchPreFilter.apply(missing, LookupResult(LookupStatus.NOT_FOUND))
        assertTrue(!BatchPreFilter.allAlreadyShrunk(listOf(a, missing)))
        assertEquals("所选本机文件已压缩", Copy.t("empty.all_shrunk"))
    }

    @Test
    fun allNotInLibraryRequiresEverySelectedItem() {
        val a = item("a.jpg", 1, 1)
        val b = item("b.jpg", 1, 1)
        assertTrue(!BatchPreFilter.allNotInLibrary(emptyList()))
        assertTrue(!BatchPreFilter.allNotInLibrary(listOf(a, b)))
        BatchPreFilter.apply(a, LookupResult(LookupStatus.NOT_FOUND))
        assertTrue(!BatchPreFilter.allNotInLibrary(listOf(a, b)))
        BatchPreFilter.apply(b, LookupResult(LookupStatus.NOT_FOUND))
        assertTrue(BatchPreFilter.allNotInLibrary(listOf(a, b)))
        val shrunk = item("d.jpg", 1, 1)
        BatchPreFilter.apply(shrunk, LookupResult(LookupStatus.ALREADY_LOCAL_SHRUNK))
        assertTrue(!BatchPreFilter.allNotInLibrary(listOf(a, shrunk)))
        assertEquals("请先用备份 App 上传；本 App 唔会小未备份文件", Copy.t("empty.not_in_library"))
    }

    @Test
    fun applyShortCircuitsNonMatchedItems() {
        val q = item("IMG_1.jpg", 5000, 100)
        assertTrue(BatchPreFilter.apply(q, LookupResult(LookupStatus.NOT_FOUND)))
        assertEquals("not_in_library", q.status)
        assertTrue(q.message.isNotEmpty())
        assertTrue(!BatchPreFilter.apply(q, LookupResult(LookupStatus.MATCHED)))
        assertEquals("not_in_library", q.status)
    }

    @Test
    fun matchedItemStaysQueued() {
        val q = item("IMG_1.jpg", 5000, 100)
        assertTrue(!BatchPreFilter.apply(q, LookupResult(LookupStatus.ERROR)))
        assertEquals("queued", q.status)
    }

    @Test
    fun disambiguationKeepsCandidatePaths() {
        val q = item("IMG_1.jpg", 5000, 100)
        val r = LookupResult(LookupStatus.NEEDS_DISAMBIGUATION)
        r.candidates = listOf(mapOf("path" to "a/1.jpg"), mapOf("path" to "b/1.jpg"))
        assertTrue(BatchPreFilter.apply(q, r))
        assertEquals("disambiguation", q.status)
        assertEquals("a/1.jpg\nb/1.jpg", q.hints)
    }

    @Test
    fun deleteRequestedItemStaysQueuedSoItCanReachTheRecyclePath() {
        val q = item("IMG_1.jpg", 5000, 100)
        assertTrue(!BatchPreFilter.apply(q, LookupResult(LookupStatus.DELETE_REQUESTED)))
        assertEquals("queued", q.status)
    }
}
