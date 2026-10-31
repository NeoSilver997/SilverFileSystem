package com.silverfs.archive

/**
 * Auto-scan observer (spec §8 Phase 2 / §9 auto-scan). Enumerates MediaStore newest-first,
 * keeps only entries captured after the persisted watermark and not already queued,
 * and advances the watermark over everything enumerated so the next run never rescans.
 * Enqueue policy is matched-only: the batch pre-filter verdict decides what survives.
 */
object AutoScan {
    const val DEFAULT_LIMIT = 300

    fun select(entries: List<MediaEntry>, watermarkMs: Long, knownUris: Set<String>, limit: Int = DEFAULT_LIMIT): List<MediaEntry> {
        val out = mutableListOf<MediaEntry>()
        for (e in entries) {
            if (out.size >= limit) break
            if (e.takenAt <= watermarkMs) continue
            if (e.uri.isEmpty()) continue
            if (knownUris.contains(e.uri)) continue
            out.add(e)
        }
        return out
    }

    /** Watermark advances to the newest enumerated capture time (never regresses). */
    fun watermarkAfter(entries: List<MediaEntry>, current: Long): Long {
        var w = current
        for (e in entries) {
            if (e.takenAt > w) w = e.takenAt
        }
        return w
    }

    /** Auto-enqueue keeps items the batch pre-filter could not rule out. */
    fun keepForAuto(it: QueueItem, r: LookupResult): Boolean =
        BatchPreFilter.statusFor(r).isEmpty()

    /**
     * replace_local changes the phone file, so auto-scan must not enqueue.
     * Those photos stay for the shrink screen confirm.
     */
    fun allowsAutoEnqueue(localMode: String): Boolean =
        !ReplaceConfirm.needsDialog(localMode)
}
