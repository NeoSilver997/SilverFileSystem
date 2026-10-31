package com.silverfs.archive

/**
 * Archive verification scan (spec §8 Phase 2). Cross-checks done items'
 * archivePath display names against MediaStore display names (read-only);
 * anything missing is reported per directory, never auto-"fixed".
 */
class ArchiveVerifier(private val writer: ArchiveWriter) {

    class VerifyReport(
        var checked: Int = 0,
        var missing: Int = 0,
        var missingByDir: MutableMap<String, List<String>> = mutableMapOf()
    )

    fun verify(items: List<QueueItem>): VerifyReport {
        val expected = mutableMapOf<String, MutableList<String>>()
        for (it in items) {
            if (it.status != "done" || it.archivePath.isEmpty()) continue
            val d = dirOf(it.archivePath)
            if (d.isEmpty()) continue
            var list = expected[d]
            if (list == null) {
                list = mutableListOf<String>()
                expected[d] = list
            }
            list.add(nameOf(it.archivePath))
        }
        val present = writer.existingNames("")
        val report = VerifyReport()
        report.checked = expected.size
        for (entry in expected) {
            val miss = missing(entry.value, present)
            if (miss.isEmpty()) continue
            report.missingByDir[entry.key] = miss
            report.missing += miss.size
        }
        return report
    }

    companion object {
        fun dirOf(archivePath: String): String {
            val i = archivePath.lastIndexOf('/')
            return if (i <= 0) "" else archivePath.substring(0, i)
        }

        fun nameOf(archivePath: String): String {
            val i = archivePath.lastIndexOf('/')
            return if (i < 0) archivePath else archivePath.substring(i + 1)
        }

        fun missing(expected: List<String>, present: Set<String>): List<String> {
            val out = mutableListOf<String>()
            for (n in expected) {
                if (!present.contains(n)) out.add(n)
            }
            return out
        }
    }
}
