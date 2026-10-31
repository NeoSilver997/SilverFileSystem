package com.silverfs.archive

/** Today-card counts that are not a queue status (spec §12.2 D). */
object TodaySummary {
    /**
     * Person motion clips: a stored short video, a split policy, or a person
     * Live photo that will be split. Strip-only photos are stills.
     */
    fun motionCount(items: List<QueueItem>, personSplit: Boolean): Int {
        var n = 0
        for (it in items) {
            if (isPersonMotion(it, personSplit)) n += 1
        }
        return n
    }

    fun isPersonMotion(it: QueueItem, personSplit: Boolean): Boolean {
        if (it.motionVideoContentHash.isNotEmpty()) return true
        if (it.motionPolicy == "split") return true
        if (it.motionPolicy == "strip" || it.motionPolicy == "none") return false
        return personSplit && it.motion.isMotion && it.qualityClass == "person"
    }
}
