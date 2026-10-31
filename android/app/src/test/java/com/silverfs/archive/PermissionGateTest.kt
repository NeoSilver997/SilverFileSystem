package com.silverfs.archive

import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionGateTest {
    @Test
    fun firstAskUsesTheDialog() {
        assertTrue(!PermissionGate.openSystemSettings(false, false))
    }

    @Test
    fun denialOpensSystemSettings() {
        assertTrue(PermissionGate.openSystemSettings(true, false))
        assertTrue(PermissionGate.openSystemSettings(false, true))
    }
}
