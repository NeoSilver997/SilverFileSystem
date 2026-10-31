package com.silverfs.archive

import java.io.File
import org.json.JSONObject

/**
 * Cumulative savings counter (spec §8 Phase 2). The live queue is cleared by
 * "clear done", so totals are persisted separately: baseline (archived away) +
 * whatever is still in the queue = what the main screen shows.
 */
class StatsSnapshot(var savedBytes: Long = 0L, var doneCount: Int = 0)

class StatsStore(private val file: File) {

    fun load(): StatsSnapshot {
        val text = try {
            if (!file.exists()) ""
            else {
                val reader = java.io.BufferedReader(java.io.FileReader(file))
                try {
                    reader.readText()
                } finally {
                    reader.close()
                }
            }
        } catch (e: Exception) {
            ""
        }
        if (text.isEmpty()) return StatsSnapshot()
        try {
            val o = JSONObject(text)
            return StatsSnapshot(o.optLong("savedBytes", 0), o.optInt("doneCount", 0))
        } catch (e: Exception) {
            return StatsSnapshot()
        }
    }

    fun save(s: StatsSnapshot) {
        val o = JSONObject()
        o.put("savedBytes", s.savedBytes)
        o.put("doneCount", s.doneCount)
        try {
            java.io.BufferedWriter(java.io.FileWriter(file)).use { it.write(o.toString()) }
        } catch (e: Exception) {
            // best-effort persistence
        }
    }

    companion object {
        /** Baseline plus the live queue = totals shown on the main screen. */
        fun merged(baseline: StatsSnapshot, items: List<QueueItem>): StatsSnapshot {
            var saved = baseline.savedBytes
            var done = baseline.doneCount
            for (it in items) {
                if (it.status == "done") done += 1
                saved += it.savedBytes
            }
            return StatsSnapshot(saved, done)
        }
    }
}
