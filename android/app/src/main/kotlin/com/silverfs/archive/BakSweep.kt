package com.silverfs.archive

/**
 * bak 清理策略 (spec §5.3 bak_then_delete / §9 Q4). A BAK_ copy is only removable
 * once the compressed archive copy of the same base name exists, so a crash
 * mid-pipeline never leaves the phone with neither original nor archive.
 */
object BakSweep {
    const val PREFIX = "BAK_"

    /** Names safe to delete, in enumeration order. */
    fun plan(bakNames: List<String>, archiveNames: Set<String>): List<String> {
        val out = mutableListOf<String>()
        for (n in bakNames) {
            if (!n.startsWith(PREFIX)) continue
            val base = n.substring(PREFIX.length)
            if (base.isEmpty()) continue
            if (archiveNames.contains(base)) out.add(n)
        }
        return out
    }

    fun safeToDelete(bakName: String, archiveNames: Set<String>): Boolean {
        if (!bakName.startsWith(PREFIX)) return false
        val base = bakName.substring(PREFIX.length)
        return base.isNotEmpty() && archiveNames.contains(base)
    }
}
