package com.silverfs.archive

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import kotlin.text.Regex
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * SilverFS server REST client (spec §4). Bearer JWT auth.
 * Endpoints: /api/auth/login, /api/auth/verify, /api/archive/lookup (+batch),
 * /api/archive/mark-local-shrunk, /api/archive/classify-preview, /api/archive/pair/:id,
 * /api/archive/mark-local-recycled, /api/archive/delete-bin/purge (delete-all-copy flow).
 */
class ApiClient(private var baseUrl: String, private var token: String = "") {

    fun setBaseUrl(u: String) { baseUrl = u.trim().replace(Regex("/+$"), "") }
    fun setToken(t: String) { token = t }
    fun hasToken(): Boolean = token.isNotEmpty()

    /** Why the last call failed -- the phone shows this instead of a bare
     * "not logged in", so network / TLS / cleartext / credential causes are
     * distinguishable on the device. */
    private var lastErr = ""

    fun lastError(): String = lastErr

    /** Failure log: logcat (adb logcat -s silverfs) plus api.log in the app
     * data dir, so a failure that only flashes past on the phone stays
     * inspectable afterwards. Never logs the password or the token. */
    var logFile: java.io.File? = null

    private fun log(msg: String) {
        Log.e("silverfs", msg)
        val f = logFile
        if (f == null) return
        try {
            val w = java.io.FileWriter(f, true)
            try {
                w.write(java.util.Date().toString() + " " + msg + "\n")
            } finally {
                w.close()
            }
        } catch (e: Exception) {}
    }

    private fun host(): String = try {
        URL(baseUrl).host
    } catch (e: Exception) {
        baseUrl
    }

    /** POST /api/auth/login -> token */
    fun login(username: String, password: String): String {
        val body = JSONObject()
        body.put("username", username)
        body.put("password", password)
        val resp = request("POST", "/api/auth/login", body, false)
        if (resp == null) return ""
        if (!resp.has("success")) {
            lastErr = resp.optString("error", "")
            log("login rejected: " + lastErr)
            return ""
        }
        val t = resp.optString("token", "")
        if (t.isEmpty()) {
            lastErr = "login ok but no token in response"
            log(lastErr)
        }
        return t
    }

    fun verify(): Boolean {
        val resp = request("GET", "/api/auth/verify", null, true)
        val ok = resp != null && resp.optBoolean("valid", false)
        if (!ok) log("verify failed: " + (if (lastErr.isEmpty()) "token invalid" else lastErr))
        return ok
    }

    /** True when the server answers at all (including 401). Does not send a password. */
    fun reachable(): Boolean {
        val resp = request("GET", "/api/auth/verify", null, false)
        return resp != null
    }

    /** POST /api/archive/lookup (name-first gate). deviceId makes already_local_shrunk per-device. */
    fun lookup(name: String, originalContentHash: String, originalQuickHash: String,
               originalSize: Long, capturedAt: Long, deviceId: String, pathHint: String): LookupResult {
        val body = JSONObject()
        body.put("name", name)
        if (originalContentHash.isNotEmpty()) body.put("originalContentHash", originalContentHash)
        if (originalQuickHash.isNotEmpty()) body.put("originalQuickHash", originalQuickHash)
        if (originalSize > 0) body.put("originalSize", originalSize)
        if (capturedAt > 0) body.put("capturedAt", capturedAt)
        if (deviceId.isNotEmpty()) body.put("deviceId", deviceId)
        if (pathHint.isNotEmpty()) body.put("pathHint", pathHint)
        val resp = request("POST", "/api/archive/lookup", body, true)
        return parseLookup(resp)
    }

    /** POST /api/archive/lookup/batch (max 100 per spec). */
    fun lookupBatch(items: List<Map<String, Any>>): List<LookupResult> {
        val arr = JSONArray()
        for (it in items) {
            val o = JSONObject()
            for ((k, v) in it) o.put(k, v)
            arr.put(o)
        }
        val body = JSONObject()
        body.put("items", arr)
        val resp = request("POST", "/api/archive/lookup/batch", body, true)
        if (resp == null) return mutableListOf()
        val out = mutableListOf<LookupResult>()
        val results = resp.optJSONArray("results")
        if (results != null) {
            for (i in 0 until results.length()) out.add(parseLookup(results.getJSONObject(i)))
        }
        return out
    }

    /** POST /api/archive/mark-local-shrunk (metadata only; idempotent). */
    fun markLocalShrunk(deviceId: String, sourceFileId: Int, mediaKind: String, name: String,
                        originalContentHash: String, compressedContentHash: String,
                        motionVideoContentHash: String, motionPairId: String,
                        originalSize: Long, compressedSize: Long, qualityClass: String,
                        jpegQuality: Int, localMode: String, archiveRelativePath: String,
                        motionPolicy: String, originalDeleted: Boolean, idempotencyKey: String): Boolean {
        val body = JSONObject()
        body.put("deviceId", deviceId)
        if (sourceFileId > 0) body.put("sourceFileId", sourceFileId)
        if (mediaKind.isNotEmpty()) body.put("mediaKind", mediaKind)
        if (name.isNotEmpty()) body.put("name", name)
        if (originalContentHash.isNotEmpty()) body.put("originalContentHash", originalContentHash)
        if (compressedContentHash.isNotEmpty()) body.put("compressedContentHash", compressedContentHash)
        if (motionVideoContentHash.isNotEmpty()) body.put("motionVideoContentHash", motionVideoContentHash)
        if (motionPairId.isNotEmpty()) body.put("motionPairId", motionPairId)
        if (originalSize > 0) body.put("originalSize", originalSize)
        if (compressedSize > 0) body.put("compressedSize", compressedSize)
        if (qualityClass.isNotEmpty()) body.put("qualityClass", qualityClass)
        if (jpegQuality > 0) body.put("jpegQuality", jpegQuality)
        if (localMode.isNotEmpty()) body.put("localMode", localMode)
        if (archiveRelativePath.isNotEmpty()) body.put("archiveRelativePath", archiveRelativePath)
        if (motionPolicy.isNotEmpty()) body.put("motionPolicy", motionPolicy)
        if (originalDeleted) body.put("originalDeleted", true)
        if (idempotencyKey.isNotEmpty()) body.put("idempotencyKey", idempotencyKey)
        val resp = request("POST", "/api/archive/mark-local-shrunk", body, true)
        return resp != null && resp.optBoolean("ok", false)
    }

    /**
     * POST /api/archive/mark-local-recycled (delete-all-copy flow): the device
     * moved its copy into Pictures/SilverFS_Recycle; bumps the server tombstone
     * marked -> recycled. Metadata only, idempotent.
     */
    fun markLocalRecycled(deviceId: String, contentHash: String, quickHash: String,
                          fileId: Int, name: String, mediaKind: String, size: Long,
                          recycleRelativePath: String, idempotencyKey: String): Boolean {
        val body = JSONObject()
        body.put("deviceId", deviceId)
        if (contentHash.isNotEmpty()) body.put("contentHash", contentHash)
        if (quickHash.isNotEmpty()) body.put("quickHash", quickHash)
        if (fileId > 0) body.put("fileId", fileId)
        if (name.isNotEmpty()) body.put("name", name)
        if (mediaKind.isNotEmpty()) body.put("mediaKind", mediaKind)
        if (size > 0) body.put("size", size)
        if (recycleRelativePath.isNotEmpty()) body.put("recycleRelativePath", recycleRelativePath)
        if (idempotencyKey.isNotEmpty()) body.put("idempotencyKey", idempotencyKey)
        val resp = request("POST", "/api/archive/mark-local-recycled", body, true)
        return resp != null && resp.optBoolean("ok", false)
    }

    /**
     * POST /api/archive/delete-bin/purge — permanent delete ONLY after the user
     * confirmed (confirm=true). Library originals are never deleted server-side;
     * this clears tombstones + marks device recycle events purged.
     */
    fun purgeDeleteBin(confirm: Boolean, all: Boolean, hashes: List<String>, deviceId: String): Boolean {
        if (!confirm) return false
        val body = JSONObject()
        body.put("confirm", true)
        if (all) {
            body.put("all", true)
        } else {
            val arr = JSONArray()
            for (h in hashes) arr.put(h)
            body.put("hashes", arr)
        }
        if (deviceId.isNotEmpty()) body.put("deviceId", deviceId)
        val resp = request("POST", "/api/archive/delete-bin/purge", body, true)
        return resp != null && resp.optBoolean("ok", false)
    }

    /**
     * POST /api/archive/classify-preview -> qualityClass key (never persists server-side).
     * A library file id uses stored tags. Otherwise a small JPEG (base64) is classified.
     */
    fun classifyPreview(sourceFileId: Int, thumbnailBase64: String = ""): String {
        if (sourceFileId <= 0 && thumbnailBase64.isEmpty()) return ""
        val body = JSONObject()
        if (sourceFileId > 0) body.put("sourceFileId", sourceFileId)
        else body.put("thumbnailBase64", thumbnailBase64)
        val resp = request("POST", "/api/archive/classify-preview", body, true)
        if (resp == null) return ""
        return resp.optString("qualityClass", "")
    }

    /** GET /api/archive/pair/:motionPairId */
    fun pair(motionPairId: String): List<JSONObject> {
        val resp = request("GET", "/api/archive/pair/" + motionPairId, null, true)
        if (resp == null) return mutableListOf()
        val out = mutableListOf<JSONObject>()
        val events = resp.optJSONArray("events")
        if (events != null) for (i in 0 until events.length()) out.add(events.getJSONObject(i))
        return out
    }

    private fun parseLookup(o: JSONObject?): LookupResult {
        if (o == null) return LookupResult(LookupStatus.ERROR)
        val r = LookupResult()
        r.status = statusOf(o.optString("status", "error"))
        r.fileId = o.optInt("fileId", 0)
        r.name = o.optString("name", "")
        r.size = o.optLong("size", 0)
        r.path = o.optString("path", "")
        r.matchType = o.optString("matchType", "")
        r.hashStrength = o.optString("hashStrength", "")
        r.safeToShrinkLocal = o.optBoolean("safeToShrinkLocal", false)
        val labels = o.optJSONArray("serverLabels")
        if (labels != null) {
            val ls = mutableListOf<String>()
            for (i in 0 until labels.length()) ls.add(labels.getString(i))
            r.serverLabels = ls
        }
        val cands = o.optJSONArray("candidates")
        if (cands != null) {
            val cs = mutableListOf<Map<String, Any>>()
            for (i in 0 until cands.length()) cs.add(jsonToMap(cands.getJSONObject(i)))
            r.candidates = cs
        }
        r.shrunkAt = o.optString("shrunkAt", "")
        r.shrunkDevice = o.optString("deviceId", "")
        r.originalDeleted = o.optBoolean("originalDeleted", false)
        r.deleteState = o.optString("state", "")
        r.savedBytes = o.optLong("savedBytes", 0)
        val err = o.optString("error", "")
        r.message = if (err.isNotEmpty()) err else o.optString("hint", "")
        return r
    }

    private fun jsonToMap(o: JSONObject): Map<String, Any> {
        val out = mutableMapOf<String, Any>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = o.get(k)
        }
        return out
    }

    private fun statusOf(s: String): LookupStatus = when (s) {
        "matched" -> LookupStatus.MATCHED
        "not_found" -> LookupStatus.NOT_FOUND
        "name_match_hash_mismatch" -> LookupStatus.NAME_MATCH_HASH_MISMATCH
        "needs_disambiguation" -> LookupStatus.NEEDS_DISAMBIGUATION
        "already_local_shrunk" -> LookupStatus.ALREADY_LOCAL_SHRUNK
        "needs_hash_verify" -> LookupStatus.NEEDS_HASH_VERIFY
        "delete_requested" -> LookupStatus.DELETE_REQUESTED
        else -> LookupStatus.ERROR
    }

    private fun request(method: String, path: String, body: JSONObject?, needAuth: Boolean): JSONObject? {
        if (needAuth && token.isEmpty()) {
            lastErr = "no token yet (login first)"
            log("SKIP " + method + " " + path + " -> " + lastErr)
            return null
        }
        lastErr = ""
        return try {
            val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
            conn.setConnectTimeout(15000)
            conn.setReadTimeout(30000)
            if (body != null) {
                val payload = body.toString().toByteArray(java.nio.charset.StandardCharsets.UTF_8)
                conn.doOutput = true
                // fixed length instead of chunked: some reverse proxies reject
                // a chunked POST body before the route ever runs.
                conn.setFixedLengthStreamingMode(payload.size)
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Accept", "application/json")
                if (needAuth) conn.setRequestProperty("Authorization", "Bearer " + token)
                conn.outputStream.use { it.write(payload) }
            } else {
                if (needAuth) conn.setRequestProperty("Authorization", "Bearer " + token)
            }
            val code = conn.responseCode
            val stream = if (code < 400) conn.inputStream else conn.errorStream
            val text = if (stream == null) "" else stream.use {
                java.io.BufferedReader(java.io.InputStreamReader(it, "UTF-8")).readText()
            }
            if (code >= 400) {
                try {
                    val j = JSONObject(text)
                    if (j.has("error") || j.has("status")) {
                        lastErr = j.optString("error", "")
                        log(method + " " + path + " @" + host() + " -> HTTP " + code + ": " + lastErr)
                        return j
                    }
                } catch (e: JSONException) {}
                lastErr = "HTTP " + code
                log(method + " " + path + " @" + host() + " -> " + lastErr +
                    " (non-JSON body: " + text.take(160) + ")")
                return JSONObject().apply { put("status", "error"); put("error", "HTTP " + code) }
            }
            JSONObject(text)
        } catch (e: Exception) {
            lastErr = describe(e)
            log(method + " " + path + " @" + host() + " -> " + lastErr)
            null
        }
    }

    /** Maps the transport-level exception to something a user can act on. */
    private fun describe(e: Exception): String {
        val s = e.toString()
        val low = s.lowercase()
        if (low.contains("clear-text") || low.contains("cleartext")) {
            return "Android blocked http:// -- use https:// or a LAN IP with cleartext enabled: " + s
        }
        if (low.contains("ssl") || low.contains("certificate") || low.contains("handshake")) {
            return "TLS handshake failed (check the cert chain / clock): " + s
        }
        if (low.contains("refused") || low.contains("unreachable") || low.contains("timed out") ||
            low.contains("resolve")) {
            return "server not reachable from the phone (localhost is not; try http://10.0.2.2:4001 (emu) or https://medialib2.tcghk.trade): " + s
        }
        return s
    }
}
