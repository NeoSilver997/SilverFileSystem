package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Test

class QualityClassTest {

    @Test
    fun singleKeyPassesThrough() {
        assertEquals("person", QualityClass.mergeKeys("person"))
        assertEquals("docs", QualityClass.mergeKeys("docs"))
        assertEquals("", QualityClass.mergeKeys(""))
    }

    @Test
    fun dualTagTakesConservativeClass() {
        // spec §2.1: min(q1,q2) — person 92, food 80, docs 60, other 75
        assertEquals("food", QualityClass.mergeKeys("person+food"))
        assertEquals("food", QualityClass.mergeKeys("food+person"))
        assertEquals("docs", QualityClass.mergeKeys("person+docs"))
        assertEquals("docs", QualityClass.mergeKeys("food+docs"))
        assertEquals("other", QualityClass.mergeKeys("person+other"))
        assertEquals("docs", QualityClass.mergeKeys("docs+other"))
    }

    @Test
    fun tripleTagStillMinimum() {
        assertEquals("docs", QualityClass.mergeKeys("person+food+docs"))
        assertEquals("other", QualityClass.mergeKeys("person+other+food"))
    }

    @Test
    fun separatorsAndCaseAreNormalised() {
        assertEquals("food", QualityClass.mergeKeys("person,food"))
        assertEquals("food", QualityClass.mergeKeys("person/food"))
        assertEquals("food", QualityClass.mergeKeys(" Person + FOOD "))
        assertEquals("food", QualityClass.mergeKeys("person++food"))
    }

    @Test
    fun videoNeverOutranksPhotoClasses() {
        assertEquals("food", QualityClass.mergeKeys("video+food"))
        assertEquals("food", QualityClass.mergeKeys("food+video"))
        assertEquals("video", QualityClass.mergeKeys("video+video"))
    }

    @Test
    fun unknownLabelsFallBackToOther() {
        assertEquals("other", QualityClass.mergeKeys("cat+dog"))
        assertEquals("other", QualityClass.mergeKeys("person+cat"))
    }
}
