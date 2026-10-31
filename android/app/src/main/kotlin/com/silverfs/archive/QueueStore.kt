package com.silverfs.archive

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline queue + settings persistence (spec §7/§10). JSON files in the app data dir;
 * survives crashes so "retry" can resume without re-scanning.
 */
class QueueStore(private val file: File) {

    fun load(): MutableList<QueueItem> {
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
        return parse(text)
    }

    fun save(items: List<QueueItem>) {
        val arr = JSONArray()
        for (it in items) arr.put(toJson(it))
        try {
            java.io.BufferedWriter(java.io.FileWriter(file)).use { it.write(arr.toString()) }
        } catch (e: Exception) {
            // best-effort persistence
        }
    }

    private fun parse(text: String): MutableList<QueueItem> {
        val out = mutableListOf<QueueItem>()
        if (text.isEmpty()) return out
        try {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) out.add(fromJson(arr.getJSONObject(i)))
        } catch (e: Exception) {
            return out
        }
        return out
    }

    private fun toJson(it: QueueItem): JSONObject {
        val o = JSONObject()
        o.put("id", it.id)
        o.put("uri", it.uri)
        o.put("path", it.path)
        o.put("name", it.name)
        o.put("mediaKind", it.mediaKind)
        o.put("qualityClass", it.qualityClass)
        o.put("localMode", it.localMode)
        o.put("originalContentHash", it.originalContentHash)
        o.put("originalQuickHash", it.originalQuickHash)
        o.put("originalSize", it.originalSize)
        o.put("compressedContentHash", it.compressedContentHash)
        o.put("compressedSize", it.compressedSize)
        o.put("motionVideoContentHash", it.motionVideoContentHash)
        o.put("motionPairId", it.motionPairId)
        o.put("sourceFileId", it.sourceFileId)
        o.put("archivePath", it.archivePath)
        o.put("archiveUri", it.archiveUri)
        o.put("movedContentHash", it.movedContentHash)
        o.put("compressedUri", it.compressedUri)
        o.put("motionPolicy", it.motionPolicy)
        o.put("recycleUri", it.recycleUri)
        o.put("recyclePath", it.recyclePath)
        o.put("status", it.status)
        o.put("message", it.message)
        o.put("savedBytes", it.savedBytes)
        o.put("attempts", it.attempts)
        o.put("capturedAt", it.capturedAt)
        o.put("createdAt", it.createdAt)
        o.put("hints", it.hints)
        o.put("isMotion", it.motion.isMotion)
        return o
    }

    private fun fromJson(o: JSONObject): QueueItem {
        val it = QueueItem()
        it.id = o.optString("id", "")
        it.uri = o.optString("uri", "")
        it.path = o.optString("path", "")
        it.name = o.optString("name", "")
        it.mediaKind = o.optString("mediaKind", "image")
        it.qualityClass = o.optString("qualityClass", "other")
        it.localMode = o.optString("localMode", "archive_local")
        it.originalContentHash = o.optString("originalContentHash", "")
        it.originalQuickHash = o.optString("originalQuickHash", "")
        it.originalSize = o.optLong("originalSize", 0)
        it.compressedContentHash = o.optString("compressedContentHash", "")
        it.compressedSize = o.optLong("compressedSize", 0)
        it.motionVideoContentHash = o.optString("motionVideoContentHash", "")
        it.motionPairId = o.optString("motionPairId", "")
        it.sourceFileId = o.optInt("sourceFileId", 0)
        it.archivePath = o.optString("archivePath", "")
        it.archiveUri = o.optString("archiveUri", "")
        it.movedContentHash = o.optString("movedContentHash", "")
        it.compressedUri = o.optString("compressedUri", "")
        it.motionPolicy = o.optString("motionPolicy", "")
        it.recycleUri = o.optString("recycleUri", "")
        it.recyclePath = o.optString("recyclePath", "")
        it.status = o.optString("status", "queued")
        it.message = o.optString("message", "")
        it.savedBytes = o.optLong("savedBytes", 0)
        it.attempts = o.optInt("attempts", 0)
        it.capturedAt = o.optLong("capturedAt", 0)
        it.createdAt = o.optLong("createdAt", 0)
        it.hints = o.optString("hints", "")
        it.motion.isMotion = o.optBoolean("isMotion", false)
        return it
    }
}
