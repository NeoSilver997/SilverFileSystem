package com.silverfs.archive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchivePathsTest {
    @Test
    fun mediaStorePathJoinsWithSlash() {
        assertEquals(
            "Pictures/SilverFS_Archive/person/2026-10",
            ArchivePaths.join("Pictures/SilverFS_Archive", "person/2026-10")
        )
        assertNull(ArchivePaths.tree("Pictures/SilverFS_Archive/person/2026-10"))
    }

    @Test
    fun treeUriKeepsSubfolderApartFromTheUri() {
        val root = "content://com.android.externalstorage.documents/tree/primary%3AArchive"
        val joined = ArchivePaths.join(root, "person/2026-10")
        assertEquals(root, ArchivePaths.tree(joined))
        assertEquals("person/2026-10", ArchivePaths.sub(joined))
        assertEquals(listOf("person", "2026-10"), ArchivePaths.segments(ArchivePaths.sub(joined)))
    }

    @Test
    fun recycleDefaultJoinsMonth() {
        assertEquals(
            "Pictures/SilverFS_Recycle/2026-10",
            ArchivePaths.join(ArchivePaths.RECYCLE_DEFAULT, "2026-10")
        )
    }

    @Test
    fun segmentsDropParentEscapes() {
        assertEquals(listOf("person"), ArchivePaths.segments("../person/./"))
        assertTrue(ArchivePaths.isTree("content://tree"))
        assertTrue(!ArchivePaths.isTree(ArchivePaths.DEFAULT))
    }
}
