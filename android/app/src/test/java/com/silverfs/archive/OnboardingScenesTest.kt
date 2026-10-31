package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingScenesTest {
    @Test
    fun threePagesAreRoleLookupMotion() {
        assertEquals("role", OnboardingScenes.key(0))
        assertEquals("lookup", OnboardingScenes.key(1))
        assertEquals("motion", OnboardingScenes.key(2))
    }
}
