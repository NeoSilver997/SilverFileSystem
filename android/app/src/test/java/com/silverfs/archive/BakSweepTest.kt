package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BakSweepTest {

    @Test
    fun planDeletesOnlyBaksWhoseArchiveCopyExists() {
        val doomed = BakSweep.plan(
            listOf("BAK_IMG_1.jpg", "BAK_IMG_2.jpg", "IMG_3.jpg"),
            setOf("IMG_1.jpg")
        )
        assertEquals(1, doomed.size)
        assertEquals("BAK_IMG_1.jpg", doomed[0])
    }

    @Test
    fun planKeepsOrphanBaksAndBarePrefix() {
        val doomed = BakSweep.plan(listOf("BAK_ORPHAN.jpg", "BAK_"), setOf("IMG_1.jpg"))
        assertTrue(doomed.isEmpty())
    }

    @Test
    fun planPreservesEnumerationOrder() {
        val doomed = BakSweep.plan(
            listOf("BAK_C.jpg", "BAK_A.jpg", "BAK_B.jpg"),
            setOf("A.jpg", "B.jpg", "C.jpg")
        )
        assertEquals(listOf("BAK_C.jpg", "BAK_A.jpg", "BAK_B.jpg"), doomed)
    }

    @Test
    fun safeToDeleteFalseForNonBakAndOrphan() {
        assertTrue(!BakSweep.safeToDelete("IMG_1.jpg", setOf("IMG_1.jpg")))
        assertTrue(!BakSweep.safeToDelete("BAK_IMG_9.jpg", setOf("IMG_1.jpg")))
        assertTrue(!BakSweep.safeToDelete("BAK_", setOf("")))
    }

    @Test
    fun safeToDeleteTrueWhenArchiveCopyPresent() {
        assertTrue(BakSweep.safeToDelete("BAK_IMG_1.jpg", setOf("IMG_1.jpg")))
    }
}
