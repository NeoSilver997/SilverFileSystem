package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplaceConfirmTest {
    @Test
    fun onlyReplaceModeAsks() {
        assertTrue(ReplaceConfirm.needsDialog("replace_local"))
        assertTrue(!ReplaceConfirm.needsDialog("archive_local"))
        assertTrue(!ReplaceConfirm.needsDialog("move_then_compress"))
        assertTrue(!ReplaceConfirm.needsDialog(""))
    }

    @Test
    fun copySaysThePhoneFileChanges() {
        assertEquals("会改本机照片簿文件；Server 原文件唔改", Copy.t("replace.confirm"))
        assertEquals("确认覆写", Copy.t("replace.confirm.yes"))
        assertEquals("返回", Copy.t("replace.confirm.no"))
    }
}
