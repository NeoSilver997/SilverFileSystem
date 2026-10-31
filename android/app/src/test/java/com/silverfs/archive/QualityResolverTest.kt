package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityResolverTest {

    @Test
    fun resolveKeepsClassDefaultWhenNoOverride() {
        assertEquals(92, QualityResolver.resolve("person", mapOf(), 92))
        assertEquals(75, QualityResolver.resolve("other", mapOf(), 75))
    }

    @Test
    fun resolveAppliesOverrideInRange() {
        assertEquals(95, QualityResolver.resolve("person", mapOf("person" to 95), 92))
        assertEquals(65, QualityResolver.resolve("docs", mapOf("docs" to 65), 60))
    }

    @Test
    fun resolveClampsOverrideToSaneBand() {
        assertEquals(QualityResolver.MIN_Q, QualityResolver.resolve("docs", mapOf("docs" to 10), 60))
        assertEquals(QualityResolver.MAX_Q, QualityResolver.resolve("docs", mapOf("docs" to 150), 60))
        assertEquals(40, QualityResolver.resolve("docs", mapOf("docs" to 40), 60))
        assertEquals(100, QualityResolver.resolve("docs", mapOf("docs" to 100), 60))
    }

    @Test
    fun parseOverridesKeepsValidPairsAndDropsJunk() {
        val out = QualityResolver.parseOverrides("person=95, docs=65, junk, x=10")
        assertTrue(out.size == 2)
        assertEquals(95, out["person"])
        assertEquals(65, out["docs"])
    }

    @Test
    fun parseOverridesTrimsAndLowercasesKeys() {
        val out = QualityResolver.parseOverrides(" PERSON = 95 ,Food=85")
        assertTrue(out.size == 2)
        assertEquals(95, out["person"])
        assertEquals(85, out["food"])
    }

    @Test
    fun parseOverridesDropsOutOfRangeAndMalformedValues() {
        assertTrue(QualityResolver.parseOverrides("person=30, other=120").isEmpty())
        assertTrue(QualityResolver.parseOverrides("person=abc, =95, food=").isEmpty())
        assertTrue(QualityResolver.parseOverrides("").isEmpty())
    }
}
