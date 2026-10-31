package com.silverfs.archive

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.method.PasswordTransformationMethod
import android.view.ViewGroup
import android.widget.*
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.util.Calendar
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Single-screen app (spec §12): onboarding -> login -> permission gate ->
 * main (today CTA) -> queue -> settings. zh-HK copy deck via Copy.t().
 */
class Main : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    // Views must be built in onCreate: during the Activity constructor the
    // context (mContext) is not attached yet, so `LinearLayout(this)` NPEs.
    private lateinit var root: LinearLayout
    private lateinit var navBar: LinearLayout
    private lateinit var statusLabel: TextView
    private lateinit var queueLabel: TextView
    private lateinit var progress: ProgressBar
    private var busy = false
    private var screen = ""
    private var uiGen = 0
    private val drafts = mutableListOf<QueueItem>()
    private val galleryRows = mutableListOf<GalleryRow>()
    private var galleryCat = GalleryList.CAT_ALL
    private var galleryStatus = GalleryList.STATUS_ALL
    private var gallerySort = GalleryList.SORT_DATE_DESC
    private var queueCat = GalleryList.CAT_ALL
    private var queueStatus = GalleryList.STATUS_ALL
    private var queueSort = GalleryList.SORT_DATE_DESC
    private val pinnedClassIds = mutableSetOf<String>()
    private var settings = Settings()
    private var settingsFile: File? = null
    private var store: QueueStore? = null
    private var stats: StatsStore? = null
    private var api: ApiClient? = null
    private var pipeline: Pipeline? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        statusLabel = TextView(this)
        queueLabel = TextView(this)
        progress = ProgressBar(this)
        Copy.load()
        val dir = getFilesDir()
        settingsFile = File(dir, "settings.json")
        settings = loadSettings(settingsFile)
        if (settings.deviceId.isEmpty()) {
            settings.deviceId = "android-" + randomHex()
            saveSettings()
        }
        api = ApiClient(settings.serverUrl)
        api!!.logFile = File(dir, "api.log")
        store = QueueStore(File(dir, "queue.json"))
        stats = StatsStore(File(dir, "stats.json"))
        val writer = ArchiveWriter(this)
        pipeline = Pipeline(this, api!!, store!!, writer, settings)
        pipeline!!.progressCb = { phase, name, done, total ->
            runOnUiThread {
                progress.setMax(if (total > 0) total else 1)
                progress.setProgress(done)
                statusLabel.text = "$phase · $name"
            }
        }

        root.setBackgroundColor(Ui.BG)
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16))
        Ui.styleLabel(statusLabel)
        statusLabel.setTextSize(15f)
        Ui.styleMuted(queueLabel)
        queueLabel.setTextSize(13f)
        Ui.styleProgress(progress)
        progress.setMax(1)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        )
        scroll.addView(root)
        navBar = LinearLayout(this)
        navBar.orientation = LinearLayout.HORIZONTAL
        navBar.setBackgroundColor(Ui.SURFACE)
        navBar.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        val shell = LinearLayout(this)
        shell.orientation = LinearLayout.VERTICAL
        shell.setBackgroundColor(Ui.BG)
        shell.addView(scroll)
        shell.addView(navBar)
        setContentView(shell)
        // Re-apply after DecorView exists so insets appearance does not NPE.
        Ui.apply(this)

        if (!settings.onboarded) {
            showOnboarding(0)
        } else if (!api!!.hasToken()) {
            showLogin()
        } else if (!hasMediaPermission()) {
            showPermission()
        } else {
            showMain()
            if (settings.autoScan) {
                statusLabel.text = Copy.t("auto_scan.running")
                worker.execute { autoScanRun() }
            }
        }
    }

    // ---- screens ----------------------------------------------------------

    override fun onResume() {
        super.onResume()
        if (screen == "permission" && hasMediaPermission()) showMain()
    }

    private fun clearScreen() {
        uiGen += 1
        screen = ""
        root.removeAllViews()
        navBar.removeAllViews()
        root.addView(Ui.text(this, Copy.t("app.name"), 22f, true))
        root.addView(statusLabel)
        root.addView(progress)
        root.addView(queueLabel)
    }

    private fun showNav(selected: String) {
        navBar.removeAllViews()
        navBar.addView(Ui.navButton(this, Copy.t("nav.shrink"), selected == "shrink") { showMain() })
        navBar.addView(Ui.navButton(this, Copy.t("nav.gallery"), selected == "gallery") { showGallery() })
        navBar.addView(Ui.navButton(this, Copy.t("nav.queue"), selected == "queue") { showQueue() })
        navBar.addView(Ui.navButton(this, Copy.t("nav.settings"), selected == "settings") { showSettings() })
    }

    private fun styleField(e: EditText) {
        e.setTextColor(Ui.TEXT)
        e.setHintTextColor(Ui.MUTED)
        e.minHeight = Ui.dp(this, 48)
    }

    private fun body(text: String, size: Float): TextView {
        val t = Ui.text(this, text, size, false)
        t.setTextColor(Ui.TEXT)
        root.addView(t)
        return t
    }

    private fun button(label: String, action: () -> Unit): Button {
        val b = Ui.button(this, label, action)
        root.addView(b)
        return b
    }

    private fun showOnboarding(page: Int) {
        clearScreen()
        val titles = arrayOf(
            Copy.t("onboarding.role.title"),
            Copy.t("onboarding.lookup.title"),
            Copy.t("onboarding.motion.title")
        )
        val bodies = arrayOf(
            Copy.t("onboarding.role.body"),
            Copy.t("onboarding.lookup.body"),
            Copy.t("onboarding.motion.body")
        )
        root.addView(Ui.dots(this, page, 3))
        val art = OnboardingArt(this, page)
        art.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            Ui.dp(this, 180)
        )
        root.addView(art)
        body(titles[page], 19f)
        body(bodies[page], 15f)
        if (page < 2) {
            button(Copy.t("onboarding.cta.next")) { showOnboarding(page + 1) }
        } else {
            button(Copy.t("onboarding.cta.start")) {
                settings.onboarded = true
                saveSettings()
                showLogin()
            }
        }
    }

    private fun showLogin() {
        clearScreen()
        body(Copy.t("login.title"), 19f)
        body(Copy.t("login.url.hint"), 12f)
        val url = EditText(this)
        url.setText(settings.serverUrl)
        styleField(url)
        root.addView(url)
        // Quick fills: emu loopback to host PC, or public HTTPS tunnel.
        button("Emu 本機 http://10.0.2.2:4001") {
            url.setText("http://10.0.2.2:4001")
        }
        button("公開 https://medialib2.tcghk.trade") {
            url.setText("https://medialib2.tcghk.trade")
        }
        val user = EditText(this)
        user.setHint("username")
        user.setText(settings.username)
        styleField(user)
        root.addView(user)
        val pass = EditText(this)
        pass.setHint("password")
        styleField(pass)
        // mask: every typed char renders as a bullet, getText() still returns
        // the real password (transformations are display-only).
        pass.transformationMethod = PasswordTransformationMethod.getInstance()
        // Prefill from Keystore-backed vault when the user opted in.
        if (settings.rememberPassword) {
            val saved = CredStore.loadPassword(this)
            if (saved.isNotEmpty()) pass.setText(saved)
        }
        root.addView(pass)
        val remember = Ui.check(this, Copy.t("login.remember"), settings.rememberPassword) { }
        root.addView(remember)
        body(Copy.t("login.err_hint"), 12f)
        button(Copy.t("login.test")) {
            if (busy) return@button
            busy = true
            val base = url.text.toString()
            val a = api!!
            statusLabel.text = Copy.t("login.test")
            worker.execute {
                a.setBaseUrl(base)
                val ok = a.reachable()
                runOnUiThread {
                    busy = false
                    if (settings.serverUrl != base) {
                        settings.serverUrl = base
                        saveSettings()
                    }
                    statusLabel.text = if (ok) Copy.t("login.test_ok")
                    else Copy.t("login.not_logged_in") +
                        if (a.lastError().isEmpty()) "" else " · " + a.lastError()
                }
            }
        }
        button(Copy.t("login.cta")) {
            if (busy) {
                statusLabel.text = Copy.t("queue.retrying")
            } else {
                busy = true
                val base = url.text.toString()
                val u = user.text.toString()
                val pwd = pass.text.toString()
                val keep = remember.isChecked
                val a = api!!
                worker.execute {
                    a.setBaseUrl(base)
                    val token = a.login(u, pwd)
                    var ok = false
                    if (token.isNotEmpty()) {
                        a.setToken(token)
                        ok = a.verify()
                    }
                    runOnUiThread {
                        busy = false
                        if (ok) {
                            settings.serverUrl = base
                            settings.username = u
                            settings.rememberPassword = keep
                            saveSettings()
                            if (keep) {
                                CredStore.savePassword(this, pwd)
                            } else {
                                CredStore.clearPassword(this)
                            }
                            // wipe the typed field after save; vault keeps it if remember
                            pass.setText("")
                            statusLabel.text = Copy.t("login.cta") + " ✓"
                            if (hasMediaPermission()) showMain() else showPermission()
                        } else {
                            val reason = a.lastError()
                            statusLabel.text = Copy.t("login.not_logged_in") +
                                if (reason.isEmpty()) "" else " · " + reason
                        }
                    }
                }
            }
        }
        button(Copy.t("login.log_cta")) { showLog("") }
    }

    private fun showMain() {
        clearScreen()
        showNav("shrink")
        body(Copy.t("main.today"), 16f)
        body(Copy.t("main.banner"), 13f)
        val items = store!!.load()
        var pending = 0
        var pendingC = 0
        var notLib = 0
        var skipped = 0
        var recycled = 0
        var errored = 0
        for (it in items) {
            if (it.status == "queued" || it.status == "retrying") pending += 1
            else if (it.status == "pending_compress") pendingC += 1
            else if (it.status == "not_in_library") notLib += 1
            else if (it.status == "skipped") skipped += 1
            else if (it.status == "recycled") recycled += 1
            else if (it.status == "error") errored += 1
        }
        val totals = StatsStore.merged(stats!!.load(), items)
        val motion = TodaySummary.motionCount(items, settings.personMotionSplit)
        val card = Ui.card(this)
        card.addView(Ui.text(this,
            Copy.t("main.pending") + " " + pending + "\n" +
                Copy.t("main.pending_compress") + " " + pendingC + "\n" +
                Copy.t("space.saved") + " " + mb(totals.savedBytes) + "\n" +
                Copy.t("main.motion") + " " + motion + "\n" +
                Copy.t("main.not_in_library") + " " + notLib +
                " · " + Copy.t("main.skipped") + " " + skipped +
                " · " + Copy.t("main.done") + " " + totals.doneCount +
                " · " + Copy.t("main.recycle") + " " + recycled +
                " · " + Copy.t("main.error") + " " + errored,
            14f, true))
        root.addView(card)
        if (items.isEmpty()) body(Copy.t("empty.queue"), 13f)
        body(Copy.t("mode.archive"), 12f)
        if (settings.autoScan && !AutoScan.allowsAutoEnqueue(settings.localMode)) {
            body(Copy.t("auto_scan.replace_hold"), 13f)
        }
        button(Copy.t("main.cta")) { showPicker() }
        button(Copy.t("main.cta.today")) { confirmReplaceThen { enqueueToday() } }
        button(Copy.t("main.cta.gallery")) { showGallery() }
        button(Copy.t("queue.bulk.compress_pending")) { compressPending() }
        button(Copy.t("main.verify")) { verifyArchive() }
        if (recycled > 0) button(Copy.t("nav.recycle")) { showRecycle() }
        if (errored > 0) button(Copy.t("nav.log")) { showLog("") }
    }

    // ---- failure log (api.log + logcat) ---------------------------------

    private fun showLog(reason: String) {
        clearScreen()
        body(Copy.t("log.title"), 19f)
        if (reason.isNotEmpty()) body(reason, 13f)
        val f = if (api != null) api!!.logFile else null
        if (f == null || !f.exists()) {
            body(Copy.t("log.empty"), 13f)
        } else {
            val sb = StringBuilder()
            for (line in tailLines(f, 25)) sb.append(line).append("\n")
            body(sb.toString(), 11f)
        }
        body(Copy.t("log.note"), 12f)
        button(Copy.t("log.close")) {
            if (api != null && api!!.hasToken()) showMain() else showLogin()
        }
    }

    private fun tailLines(f: File, n: Int): List<String> {
        val all = mutableListOf<String>()
        val reader = java.io.BufferedReader(java.io.FileReader(f))
        try {
            var line = reader.readLine()
            while (line != null) {
                all.add(line.toString())
                if (all.size > 400) all.removeAt(0)
                line = reader.readLine()
            }
        } catch (e: Exception) {
        } finally {
            reader.close()
        }
        return all.drop(if (all.size > n) all.size - n else 0)
    }

    private fun enqueueToday() {
        if (busy) return
        if (!hasMediaPermission()) {
            showPermission()
            return
        }
        if (offlineBlocked()) return
        busy = true
        statusLabel.text = Copy.t("queue.lookup")
        val scanner = MediaScanner(this)
        val a = api!!
        val pl = pipeline!!
        val st = store!!
        worker.execute worker@{
            val images = scanner.listRecentImages(500)
            val videos = scanner.listRecentVideos(200)
            val start = startOfToday()
                val items = st.load()
                val known = mutableSetOf<String>()
                for (it in items) known.add(it.uri)
                val newOnes = mutableListOf<QueueItem>()
                for (e in images + videos) {
                    if (e.takenAt < start) continue
                    if (known.contains(e.uri)) continue
                    known.add(e.uri)
                    val q = QueueItem()
                    q.id = "q" + Integer.toHexString(e.uri.hashCode())
                    q.uri = e.uri
                    q.name = e.name
                    q.mediaKind = e.kind
                    q.originalSize = e.size
                    q.capturedAt = e.takenAt
                    q.createdAt = System.currentTimeMillis()
                    q.qualityClass = "auto"
                    q.localMode = settings.localMode
                    q.status = "queued"
                    items.add(q)
                    newOnes.add(q)
                }
                if (newOnes.isEmpty()) {
                    runOnUiThread {
                        busy = false
                        showEmptyToday()
                    }
                    return@worker
                }
                // batch lookup gate (spec §4.2, max 100/request): drop anything the
                // library cannot confirm before a single byte is read or compressed.
                var ruledOut = 0
                for (ch in BatchPreFilter.chunk(newOnes)) {
                    val payloads = mutableListOf<Map<String, Any>>()
                    for (q in ch) payloads.add(BatchPreFilter.payloadFor(q, settings.deviceId))
                    val results = a.lookupBatch(payloads)
                    for (i in ch.indices) {
                        if (i >= results.size) continue
                        if (BatchPreFilter.apply(ch[i], results[i])) ruledOut += 1
                    }
                }
                st.save(items)
                runOnUiThread {
                    busy = false
                    statusLabel.text = Copy.t("main.cta") + " +" + newOnes.size +
                        " · " + Copy.t("main.not_in_library") + " " + ruledOut
                }
                // phase 1: server-verified originals move into the archive dir
                pl.runMovePass(items)
                // phase 2: background compress job over pending_compress items
                pl.runCompressPass(items)
                runOnUiThread { showQueue() }
        }
    }

    private fun showEmptyToday() {
        clearScreen()
        showNav("shrink")
        body(Copy.t("main.today"), 16f)
        body(Copy.t("empty.today"), 15f)
        button(Copy.t("main.cta")) { showPicker() }
        button(Copy.t("nav.back")) { showMain() }
    }

    /** Background compress job (phase 2): pending_compress -> done. */
    private fun compressPending() {
        if (busy) return
        if (offlineBlocked()) return
        busy = true
        statusLabel.text = Copy.t("queue.compressing")
        val st = store!!
        val pl = pipeline!!
        worker.execute {
            val items = st.load()
            pl.runCompressPass(items)
            runOnUiThread {
                busy = false
                showQueue()
            }
        }
    }

    private fun showQueue() {
        clearScreen()
        showNav("queue")
        body(Copy.t("queue.title"), 19f)
        addFilterBars(
            queueCat, queueStatus, queueSort,
            onCat = { queueCat = it; showQueue() },
            onStatus = { queueStatus = it; showQueue() },
            onSort = { queueSort = it; showQueue() }
        )
        val items = GalleryList.applyQueue(store!!.load(), queueCat, queueStatus, queueSort)
        body(Copy.t("gallery.count") + " " + items.size, 12f)
        if (items.isEmpty()) {
            body(Copy.t("empty.queue"), 13f)
            button(Copy.t("main.cta")) { showPicker() }
            button(Copy.t("main.cta.gallery")) { showGallery() }
        } else {
            for (it in items) {
                val meta = statusText(it.status) + " · " + mb(it.originalSize) +
                    (if (it.qualityClass.isNotEmpty() && it.qualityClass != "auto") " · " + it.qualityClass else "")
                val open = it
                val row = Ui.mediaRow(
                    this, it.name, meta, false, false, null
                ) { showItem(open) }
                root.addView(row)
                bindThumb(row, it.uri)
                if (it.savedBytes > 0) {
                    body(mb(it.originalSize) + " → " + mb(it.compressedSize) + "  −" + mb(it.savedBytes), 12f)
                }
                if (it.motionPolicy == "split" || it.motionVideoContentHash.isNotEmpty()) {
                    val sub = Ui.text(this, Copy.t("queue.motion.sub"), 12f, false)
                    sub.contentDescription = Copy.t("a11y.motion.split")
                    root.addView(sub)
                }
            }
        }
        button(Copy.t("queue.bulk.retry")) {
            val its = store!!.load()
            for (it in its) {
                if (it.status == "retrying" || it.status == "error") it.status = "queued"
            }
            store!!.save(its)
            statusLabel.text = Copy.t("queue.retrying")
        }
        button(Copy.t("queue.bulk.compress_pending")) { compressPending() }
        button(Copy.t("queue.bulk.pause")) {
            val its = store!!.load()
            for (it in its) {
                if (it.status == "queued" || it.status == "retrying") it.status = "paused"
            }
            store!!.save(its)
            statusLabel.text = Copy.t("queue.paused")
        }
        button(Copy.t("queue.bulk.clear_done")) {
            val its = store!!.load()
            val kept = mutableListOf<QueueItem>()
            var droppedSaved = 0L
            var droppedDone = 0
            var droppedPurged = 0
            for (it in its) {
                if (it.status == "done") {
                    droppedSaved += it.savedBytes
                    droppedDone += 1
                } else if (it.status == "purged") {
                    droppedPurged += 1
                } else {
                    kept.add(it)
                }
            }
            store!!.save(kept)
            if (droppedDone > 0 || droppedSaved > 0) {
                val s = stats!!.load()
                s.savedBytes += droppedSaved
                s.doneCount += droppedDone
                stats!!.save(s)
            }
            statusLabel.text = Copy.t("queue.done") +
                if (droppedPurged > 0) " · " + Copy.t("recycle.purged") + " " + droppedPurged else ""
        }
        button(Copy.t("queue.bulk.clear_bak")) { clearBak() }
    }

    // ---- bak cleanup (spec §5.3 / §9 Q4) ---------------------------------

    private fun clearBak() {
        if (busy) return
        busy = true
        statusLabel.text = Copy.t("bak.sweep")
        val writer = ArchiveWriter(this)
        worker.execute {
            val baks = writer.listBakFiles()
            val archiveNames = writer.existingNames("")
            val names = mutableListOf<String>()
            for (b in baks) names.add(b.name)
            val doomed = BakSweep.plan(names, archiveNames)
            var deleted = 0
            for (b in baks) {
                if (!doomed.contains(b.name)) continue
                if (writer.deleteOriginal(b.uri)) deleted += 1
            }
            runOnUiThread {
                busy = false
                statusLabel.text = Copy.t("bak.cleared") + ": " + deleted +
                    " · " + Copy.t("bak.kept") + ": " + (baks.size - doomed.size)
            }
        }
    }

    // ---- recycle bin + confirm purge (delete-all-copy) ---------------------

    private var purgeArmed = false
    private var purgeArmedAt = 0L

    private fun showRecycle() {
        clearScreen()
        body(Copy.t("recycle.title"), 19f)
        body(Copy.t("recycle.note"), 13f)
        val items = store!!.load()
        val inBin = items.filter { it -> it.status == "recycled" }
        if (inBin.isEmpty()) {
            body(Copy.t("recycle.empty_state"), 13f)
        } else {
            val sb = StringBuilder()
            for (it in inBin) {
                sb.append(it.name)
                sb.append("  ")
                sb.append(if (it.recyclePath.isNotEmpty()) it.recyclePath else Copy.t("status.recycled"))
                sb.append("\n")
            }
            body(sb.toString(), 12f)
        }
        body(Copy.t("recycle.kept_note"), 12f)
        button(Copy.t("recycle.purge")) { purgeRecycle(false) }
        button(Copy.t("recycle.empty")) { purgeRecycle(true) }
        button(Copy.t("nav.back")) { showMain() }
    }

    /**
     * Two-tap confirm (web /delete-bin parity): first tap arms for 20s, second
     * executes. The server tombstone flips to purged first; only then are the
     * local bin copies (and any leftover originals) deleted. Library originals
     * are never touched here (server purge reports libraryFilesDeleted=0).
     */
    private fun purgeRecycle(all: Boolean) {
        val now = System.currentTimeMillis()
        if (!purgeArmed) {
            purgeArmed = true
            purgeArmedAt = now
            statusLabel.text = Copy.t("recycle.confirm")
            return
        }
        if (now - purgeArmedAt > 20_000L) {
            purgeArmed = false
            statusLabel.text = Copy.t("recycle.confirm")
            return
        }
        purgeArmed = false
        if (busy) return
        if (offlineBlocked()) return
        busy = true
        statusLabel.text = Copy.t("recycle.purging")
        val st = store!!
        val a = api!!
        val writer = ArchiveWriter(this)
        worker.execute {
            val items = st.load()
            val doomed = items.filter { it -> it.status == "recycled" }
            val hashes = mutableListOf<String>()
            for (it in doomed) {
                if (it.originalContentHash.isNotEmpty()) hashes.add(it.originalContentHash)
            }
            val ok = if (all) a.purgeDeleteBin(true, true, listOf(), settings.deviceId)
            else if (!hashes.isEmpty()) a.purgeDeleteBin(true, false, hashes, settings.deviceId)
            else false
            var deleted = 0
            if (ok) {
                for (it in doomed) {
                    if (writer.deleteOriginal(it.recycleUri)) deleted += 1
                    writer.deleteOriginal(it.uri)
                    it.status = "purged"
                    it.message = Copy.t("recycle.purged")
                }
                st.save(items)
            }
            runOnUiThread {
                busy = false
                if (ok) {
                    statusLabel.text = Copy.t("recycle.purged") + ": " + deleted +
                        " · " + Copy.t("recycle.library_safe")
                    showRecycle()
                } else {
                    statusLabel.text = Copy.t("recycle.purge_failed")
                }
            }
        }
    }

    // ---- auto-scan observer (spec §8 Phase 2) ------------------------------

    private fun autoScanRun() {
        if (!AutoScan.allowsAutoEnqueue(settings.localMode)) {
            runOnUiThread { statusLabel.text = Copy.t("auto_scan.replace_hold") }
            return
        }
        if (offlineBlockedBg()) {
            runOnUiThread { statusLabel.text = Copy.t("settings.wifi_only") }
            return
        }
        val scanner = MediaScanner(this)
        val a = api!!
        val st = store!!
        val pl = pipeline!!
        val images = scanner.listRecentImages(300)
        val videos = scanner.listRecentVideos(150)
        val all = images + videos
        if (all.isEmpty()) return
        val items = st.load()
        val known = mutableSetOf<String>()
        for (it in items) known.add(it.uri)
        val picked = AutoScan.select(all, settings.lastScanAt, known)
        val newOnes = mutableListOf<QueueItem>()
        for (e in picked) {
            val q = QueueItem()
            q.id = "q" + Integer.toHexString(e.uri.hashCode())
            q.uri = e.uri
            q.name = e.name
            q.mediaKind = e.kind
            q.originalSize = e.size
            q.capturedAt = e.takenAt
            q.createdAt = System.currentTimeMillis()
            q.qualityClass = "auto"
            q.localMode = settings.localMode
            q.status = "queued"
            items.add(q)
            newOnes.add(q)
        }
        // matched-only: the batch verdict decides what survives auto-enqueue.
        var kept = 0
        for (ch in BatchPreFilter.chunk(newOnes)) {
            val payloads = mutableListOf<Map<String, Any>>()
            for (q in ch) payloads.add(BatchPreFilter.payloadFor(q, settings.deviceId))
            val results = a.lookupBatch(payloads)
            for (i in ch.indices) {
                if (i >= results.size) continue
                if (AutoScan.keepForAuto(ch[i], results[i])) kept += 1
            }
        }
        st.save(items)
        settings.lastScanAt = AutoScan.watermarkAfter(all, settings.lastScanAt)
        saveSettings()
        if (kept == 0) return
        pl.runMovePass(items)
        pl.runCompressPass(items)
    }

    // ---- archive verification (spec §8 Phase 2) ----------------------------

    private fun verifyArchive() {
        if (busy) return
        busy = true
        statusLabel.text = Copy.t("verify.scanning")
        val st = store!!
        val verifier = ArchiveVerifier(ArchiveWriter(this))
        worker.execute {
            val report = verifier.verify(st.load())
            runOnUiThread {
                busy = false
                statusLabel.text =
                    if (report.missing == 0) Copy.t("verify.ok") + ": " + report.checked
                    else Copy.t("verify.missing") + ": " + report.missing
            }
        }
    }


    // ---- gallery browse (filter / sort / thumbnails) ---------------------

    private fun addFilterBars(
        cat: String, status: String, sort: String,
        onCat: (String) -> Unit,
        onStatus: (String) -> Unit,
        onSort: (String) -> Unit
    ) {
        body(Copy.t("gallery.filter.cat"), 12f)
        val catRow = Ui.chipRow(this)
        val cats = listOf(
            GalleryList.CAT_ALL to "gallery.cat.all",
            "person" to "gallery.cat.person",
            "food" to "gallery.cat.food",
            "docs" to "gallery.cat.receipt",
            "other" to "gallery.cat.other",
            "video" to "gallery.cat.video"
        )
        for ((k, label) in cats) {
            catRow.addView(Ui.filterChip(this, Copy.t(label), cat == k) { onCat(k) })
        }
        root.addView(Ui.scrollRow(this, catRow))
        body(Copy.t("gallery.filter.status"), 12f)
        val stRow = Ui.chipRow(this)
        val statuses = listOf(
            GalleryList.STATUS_ALL to "gallery.status.all",
            GalleryList.STATUS_MATCHED to "gallery.status.matched",
            GalleryList.STATUS_NOT to "gallery.status.not",
            GalleryList.STATUS_PENDING to "gallery.status.pending",
            GalleryList.STATUS_UNCHECKED to "gallery.status.unchecked"
        )
        for ((k, label) in statuses) {
            stRow.addView(Ui.filterChip(this, Copy.t(label), status == k) { onStatus(k) })
        }
        root.addView(Ui.scrollRow(this, stRow))
        body(Copy.t("gallery.sort"), 12f)
        val sortRow = Ui.chipRow(this)
        val sorts = listOf(
            GalleryList.SORT_DATE_DESC to (Copy.t("gallery.sort.date") + "↓"),
            GalleryList.SORT_DATE_ASC to (Copy.t("gallery.sort.date") + "↑"),
            GalleryList.SORT_SIZE_DESC to (Copy.t("gallery.sort.size") + "↓"),
            GalleryList.SORT_SIZE_ASC to (Copy.t("gallery.sort.size") + "↑"),
            GalleryList.SORT_NAME_ASC to (Copy.t("gallery.sort.name") + "A"),
            GalleryList.SORT_NAME_DESC to (Copy.t("gallery.sort.name") + "Z")
        )
        for ((k, label) in sorts) {
            sortRow.addView(Ui.filterChip(this, label, sort == k) { onSort(k) })
        }
        root.addView(Ui.scrollRow(this, sortRow))
    }

    private fun bindThumb(row: android.widget.LinearLayout, uri: String) {
        val thumb = row.tag as? android.widget.ImageView ?: return
        if (uri.isEmpty()) return
        thumb.tag = uri
        worker.execute {
            val bmp = Thumb.bitmap(this, uri, 160)
            runOnUiThread {
                if (thumb.tag == uri && bmp != null) thumb.setImageBitmap(bmp)
            }
        }
    }

    private fun showGallery() {
        if (!hasMediaPermission()) {
            showPermission()
            return
        }
        clearScreen()
        showNav("gallery")
        body(Copy.t("gallery.title"), 19f)
        if (galleryRows.isEmpty() && !busy) {
            body(Copy.t("gallery.loading"), 13f)
            busy = true
            val st = store!!
            worker.execute {
                val scanner = MediaScanner(this)
                val entries = scanner.listRecentImages(400) + scanner.listRecentVideos(150)
                val rows = GalleryList.enrich(entries, st.load())
                runOnUiThread {
                    busy = false
                    galleryRows.clear()
                    galleryRows.addAll(rows)
                    showGallery()
                }
            }
            return
        }
        addFilterBars(
            galleryCat, galleryStatus, gallerySort,
            onCat = { galleryCat = it; showGallery() },
            onStatus = { galleryStatus = it; showGallery() },
            onSort = { gallerySort = it; showGallery() }
        )
        val visible = GalleryList.apply(galleryRows, galleryCat, galleryStatus, gallerySort)
        val selected = visible.count { it.selected }
        body(
            Copy.t("gallery.count") + " " + visible.size + " · " +
                Copy.t("gallery.meta") + " " + selected + " selected",
            12f
        )
        button(Copy.t("gallery.select_all")) {
            for (r in visible) r.selected = true
            showGallery()
        }
        button(Copy.t("gallery.clear_sel")) {
            for (r in galleryRows) r.selected = false
            showGallery()
        }
        button(Copy.t("gallery.compress_sel")) { compressGallerySelection() }
        button(Copy.t("main.cta")) { showPicker() }
        if (visible.isEmpty()) {
            body(Copy.t("gallery.empty"), 13f)
        } else {
            val cap = if (visible.size > 120) 120 else visible.size
            for (i in 0 until cap) {
                val r = visible[i]
                val statusLabel = when (r.status) {
                    GalleryList.STATUS_MATCHED -> Copy.t("gallery.status.matched")
                    GalleryList.STATUS_NOT -> Copy.t("gallery.status.not")
                    GalleryList.STATUS_PENDING -> Copy.t("gallery.status.pending")
                    GalleryList.STATUS_UNCHECKED -> Copy.t("gallery.status.unchecked")
                    else -> r.status
                }
                val cls = if (r.qualityClass.isNotEmpty()) r.qualityClass else "-"
                val meta = statusLabel + " · " + mb(r.size) + " · " + cls
                val row = Ui.mediaRow(
                    this, r.name, meta, r.selected, true,
                    { on -> r.selected = on },
                    {
                        r.selected = !r.selected
                        showGallery()
                    }
                )
                root.addView(row)
                bindThumb(row, r.uri)
            }
            if (visible.size > cap) {
                body("… +" + (visible.size - cap), 12f)
            }
        }
    }

    private fun compressGallerySelection() {
        val picked = galleryRows.filter { it.selected }
        if (picked.isEmpty()) {
            statusLabel.text = Copy.t("picker.empty")
            return
        }
        drafts.clear()
        pinnedClassIds.clear()
        for (r in picked) {
            val q = QueueItem()
            q.id = "q" + Integer.toHexString(r.uri.hashCode())
            q.uri = r.uri
            q.name = r.name
            q.mediaKind = r.kind
            q.originalSize = r.size
            q.capturedAt = r.takenAt
            q.createdAt = System.currentTimeMillis()
            q.qualityClass = if (r.kind == "video") "video"
            else if (r.qualityClass.isNotEmpty()) r.qualityClass
            else "auto"
            q.localMode = settings.localMode
            q.status = "queued"
            drafts.add(q)
        }
        for (r in galleryRows) r.selected = false
        prepareReview()
    }

    private fun showSettings() {
        clearScreen()
        showNav("settings")
        body(Copy.t("settings.title"), 19f)
        body(Copy.t("settings.note.no_server_recompress"), 13f)
        body(Copy.t("settings.connection"), 14f)
        body("URL: " + settings.serverUrl, 13f)
        body(Copy.t("settings.device_id") + ": " + settings.deviceId, 13f)
        button(Copy.t("settings.archive_pick")) { pickFolder(ArchivePaths.TREE_REQUEST) }
        body(Copy.t("settings.archive_root") + ": " + folderLabel(settings.archiveRoot), 13f)
        if (ArchivePaths.isTree(settings.archiveRoot)) {
            button(Copy.t("settings.archive_default")) {
                releaseTree(settings.archiveRoot)
                settings.archiveRoot = ArchivePaths.DEFAULT
                saveSettings()
                showSettings()
            }
        }
        button(Copy.t("settings.recycle_pick")) { pickFolder(ArchivePaths.RECYCLE_REQUEST) }
        body(Copy.t("settings.recycle_root") + ": " + folderLabel(settings.recycleRoot), 13f)
        if (ArchivePaths.isTree(settings.recycleRoot)) {
            button(Copy.t("settings.recycle_default")) {
                releaseTree(settings.recycleRoot)
                settings.recycleRoot = ArchivePaths.RECYCLE_DEFAULT
                saveSettings()
                showSettings()
            }
        }
        body(Copy.t("settings.local_mode"), 14f)
        button(localModeLabel()) {
            settings.localMode = when (settings.localMode) {
                "archive_local" -> "replace_local"
                "replace_local" -> "move_then_compress"
                else -> "archive_local"
            }
            saveSettings()
            showSettings()
        }
        if (settings.localMode == "replace_local") body(Copy.t("replace.confirm"), 13f)
        body(Copy.t("settings.original.keep"), 14f)
        button(originalPolicyLabel()) {
            settings.originalPolicy = when (settings.originalPolicy) {
                "keep_original" -> "delete_after_verify"
                "delete_after_verify" -> "bak_then_delete"
                else -> "keep_original"
            }
            saveSettings()
            showSettings()
        }
        root.addView(Ui.check(this, Copy.t("settings.wifi_only"), settings.wifiOnly) {
            settings.wifiOnly = it
            saveSettings()
        })
        root.addView(Ui.check(this, Copy.t("settings.motion"), settings.personMotionSplit) {
            settings.personMotionSplit = it
            saveSettings()
        })
        root.addView(Ui.check(this, Copy.t("settings.gps_strip"), settings.stripGps) {
            settings.stripGps = it
            saveSettings()
        })
        root.addView(Ui.check(this, Copy.t("settings.auto_scan"), settings.autoScan) {
            settings.autoScan = it
            saveSettings()
        })
        body(
            Copy.t("settings.last_scan") + ": " +
                (if (settings.lastScanAt > 0) java.util.Date(settings.lastScanAt).toString() else "-"),
            12f
        )
        body(Copy.t("settings.privacy"), 12f)
        body(Copy.t("settings.about"), 12f)
        button(Copy.t("settings.logout")) {
            api!!.setToken("")
            statusLabel.text = Copy.t("login.not_logged_in")
            showLogin()
        }
        val q = EditText(this)
        q.setHint("person=95, docs=65")
        q.setText(overridesText())
        styleField(q)
        root.addView(q)
        button(Copy.t("settings.quality_apply")) {
            val parsed = QualityResolver.parseOverrides(q.text.toString())
            settings.qualityOverrides.clear()
            settings.qualityOverrides.putAll(parsed)
            saveSettings()
            statusLabel.text = Copy.t("settings.quality") + " → " + overridesText()
        }
    }

    // ---- picker / review / preview / conflicts (spec §12.2 E–I) -----------

    private fun showPermission() {
        clearScreen()
        screen = "permission"
        body(Copy.t("permission.title"), 19f)
        body(Copy.t("permission.body"), 15f)
        button(Copy.t("permission.cta")) { onPermissionClick() }
    }

    private fun onPermissionClick() {
        var rationale = false
        for (p in mediaPerms()) {
            if (shouldShowRequestPermissionRationale(p)) rationale = true
        }
        if (PermissionGate.openSystemSettings(settings.mediaPermissionAsked, rationale)) {
            openAppSettings()
            return
        }
        settings.mediaPermissionAsked = true
        saveSettings()
        requestPermissions(mediaPerms(), 41)
    }

    private fun openAppSettings() {
        try {
            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.data = Uri.fromParts("package", packageName, null)
            startActivity(intent)
        } catch (e: Exception) {
            statusLabel.text = Copy.t("permission.body")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 41) return
        if (hasMediaPermission()) showMain()
        else {
            settings.mediaPermissionAsked = true
            saveSettings()
            statusLabel.text = Copy.t("permission.body")
        }
    }

    private fun showPicker() {
        try {
            startActivityForResult(PhotoPick.systemIntent(), PhotoPick.REQUEST)
        } catch (e: Exception) {
            try {
                startActivityForResult(PhotoPick.documentIntent(), PhotoPick.REQUEST)
            } catch (e2: Exception) {
                statusLabel.text = Copy.t("picker.empty")
                showMain()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == ArchivePaths.TREE_REQUEST) {
            onPickedFolder(resultCode, data, settings.archiveRoot) { settings.archiveRoot = it }
            return
        }
        if (requestCode == ArchivePaths.RECYCLE_REQUEST) {
            onPickedFolder(resultCode, data, settings.recycleRoot) { settings.recycleRoot = it }
            return
        }
        if (requestCode != PhotoPick.REQUEST) return
        if (resultCode != RESULT_OK || data == null) {
            showMain()
            return
        }
        val clip = mutableListOf<String>()
        val items = data.clipData
        if (items != null) {
            for (i in 0 until items.itemCount) {
                val u = items.getItemAt(i).uri
                if (u != null) clip.add(u.toString())
            }
        }
        val uris = PhotoPick.urisFrom(data.data?.toString(), clip)
        drafts.clear()
        pinnedClassIds.clear()
        for (u in uris) {
            val parsed = Uri.parse(u)
            try {
                contentResolver.takePersistableUriPermission(parsed, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // The photo picker grant lasts without a persistable permission.
            }
            val doc = DocumentFile.fromSingleUri(this, parsed)
            val name = if (doc != null && !doc.name.isNullOrEmpty()) doc.name!! else "photo"
            val mime = doc?.type ?: ""
            val q = QueueItem()
            q.id = "q" + Integer.toHexString(u.hashCode())
            q.uri = u
            q.name = name
            q.mediaKind = PhotoPick.kindFor(mime, name)
            q.originalSize = if (doc == null) 0L else doc.length()
            q.capturedAt = if (doc == null) 0L else doc.lastModified()
            q.createdAt = System.currentTimeMillis()
            q.qualityClass = if (q.mediaKind == "video") "video" else "auto"
            q.localMode = settings.localMode
            q.status = "queued"
            drafts.add(q)
        }
        if (drafts.isEmpty()) {
            statusLabel.text = Copy.t("picker.empty")
            showMain()
        } else {
            prepareReview()
        }
    }

    /** Lookup file ids, then classify-preview, before the user confirms a class. */
    private fun prepareReview() {
        if (drafts.isEmpty()) {
            showReview()
            return
        }
        if (offlineBlocked()) {
            showReview()
            return
        }
        if (busy) return
        busy = true
        clearScreen()
        val gen = uiGen
        body(Copy.t("review.title"), 19f)
        body(Copy.t("queue.lookup"), 13f)
        button(Copy.t("nav.back")) {
            busy = false
            uiGen += 1
            showPicker()
        }
        val a = api!!
        val batch = drafts.toList()
        worker.execute {
            val photos = batch.filter { q -> q.mediaKind != "video" && !pinnedClassIds.contains(q.id) }
            for (ch in BatchPreFilter.chunk(photos)) {
                val payloads = mutableListOf<Map<String, Any>>()
                for (q in ch) payloads.add(BatchPreFilter.payloadFor(q, settings.deviceId))
                val results = a.lookupBatch(payloads)
                for (i in ch.indices) {
                    if (i >= results.size) continue
                    val lr = results[i]
                    val id = lr.fileId
                    if (id > 0) ch[i].sourceFileId = id
                    BatchPreFilter.apply(ch[i], lr)
                }
            }
            if (BatchPreFilter.allAlreadyShrunk(batch)) {
                runOnUiThread {
                    if (gen != uiGen) return@runOnUiThread
                    busy = false
                    drafts.clear()
                    pinnedClassIds.clear()
                    showAllShrunk()
                }
                return@execute
            }
            if (BatchPreFilter.allNotInLibrary(batch)) {
                runOnUiThread {
                    if (gen != uiGen) return@runOnUiThread
                    busy = false
                    drafts.clear()
                    pinnedClassIds.clear()
                    showNotInLibrary()
                }
                return@execute
            }
            for (q in photos) {
                val server = if (q.sourceFileId > 0) a.classifyPreview(q.sourceFileId)
                else a.classifyPreview(0, Thumb.jpegBase64(this, q.uri))
                ClassPreview.applyServerClass(q, server, pinnedClassIds.contains(q.id))
            }
            for (q in batch) {
                if (q.mediaKind == "video") q.qualityClass = "video"
                else q.motion.isMotion = PhotoPick.declaresMotion(readHead(q.uri))
            }
            runOnUiThread {
                if (gen != uiGen) return@runOnUiThread
                busy = false
                showReview()
            }
        }
    }

    private fun showAllShrunk() {
        clearScreen()
        showNav("shrink")
        body(Copy.t("empty.all_shrunk"), 15f)
        button(Copy.t("nav.back")) { showMain() }
    }

    private fun showNotInLibrary() {
        clearScreen()
        showNav("shrink")
        body(Copy.t("empty.not_in_library"), 15f)
        button(Copy.t("nav.back")) { showMain() }
    }

    private fun showReview() {
        clearScreen()
        body(Copy.t("review.title"), 19f)
        body(Copy.t("review.override"), 12f)
        for (q in drafts) {
            val card = Ui.card(this)
            card.addView(Ui.text(this, q.name, 15f, true))
            if (q.motion.isMotion) {
                val split = q.qualityClass == "person" && settings.personMotionSplit
                val badge = Ui.chip(this, if (split) Copy.t("motion.badge.split") else Copy.t("motion.badge.strip"))
                badge.contentDescription = if (split) Copy.t("a11y.motion.split") else Copy.t("a11y.motion.strip")
                card.addView(badge)
            }
            card.addView(Ui.chip(this, qualityChip(q)))
            if (q.mediaKind != "video" && q.qualityClass != "auto" && !pinnedClassIds.contains(q.id)) {
                card.addView(Ui.text(this, Copy.t("review.from_server"), 12f, false))
            }
            if (q.mediaKind != "video") {
                for (k in listOf("person", "food", "docs", "other")) {
                    card.addView(Ui.button(this, Copy.t("quality.chip." + k)) {
                        q.qualityClass = k
                        pinnedClassIds.add(q.id)
                        showReview()
                    })
                }
                val split = q.qualityClass == "person" && settings.personMotionSplit
                val line = Ui.text(
                    this,
                    if (split) Copy.t("review.motion.split") else Copy.t("review.motion.strip"),
                    12f, false
                )
                line.contentDescription = if (split) Copy.t("a11y.motion.split") else Copy.t("a11y.motion.strip")
                card.addView(line)
            } else {
                card.addView(Ui.text(this, Copy.t("video.move.note"), 12f, false))
            }
            root.addView(card)
        }
        button(Copy.t("preview.title")) { showPreview() }
        button(Copy.t("nav.back")) { showPicker() }
    }

    private fun showPreview() {
        clearScreen()
        body(Copy.t("preview.title"), 19f)
        var willSave = 0L
        for (q in drafts) {
            val video = q.mediaKind == "video"
            val qn = if (video) 0 else QualityResolver.resolve(
                q.qualityClass, settings.qualityOverrides, QualityClass.fromKey(q.qualityClass).jpegQuality
            )
            val after = SpaceEstimate.compressedBytes(q.originalSize, qn, video)
            val saved = if (after >= q.originalSize) 0L else q.originalSize - after
            willSave += saved
            val card = Ui.card(this)
            card.addView(Ui.text(this, q.name, 15f, true))
            card.addView(Ui.chip(this, qualityChip(q)))
            card.addView(Ui.text(this, mb(q.originalSize) + " → " + mb(after), 16f, true))
            val split = !video && q.qualityClass == "person" && settings.personMotionSplit
            val note = if (video) Copy.t("video.move.note")
            else if (split) Copy.t("preview.motion.split")
            else Copy.t("preview.motion.strip")
            val line = Ui.text(this, note, 12f, false)
            if (!video) {
                line.contentDescription = if (split) Copy.t("a11y.motion.split") else Copy.t("a11y.motion.strip")
            }
            card.addView(line)
            root.addView(card)
        }
        body(Copy.t("space.will_save") + " " + mb(willSave), 16f)
        button(Copy.t("preview.cta")) { confirmReplaceThen { enqueueDrafts() } }
        button(Copy.t("nav.back")) { showReview() }
    }

    /** replace_local changes the phone file. Archive and move modes enqueue at once. */
    private fun confirmReplaceThen(action: () -> Unit) {
        if (!ReplaceConfirm.needsDialog(settings.localMode)) {
            action()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(Copy.t("settings.mode.replace"))
            .setMessage(Copy.t("replace.confirm"))
            .setPositiveButton(Copy.t("replace.confirm.yes")) { _, _ -> action() }
            .setNegativeButton(Copy.t("replace.confirm.no"), null)
            .show()
    }

    private fun enqueueDrafts() {
        val items = store!!.load()
        val known = mutableSetOf<String>()
        for (it in items) known.add(it.uri)
        var added = 0
        for (q in drafts) {
            if (known.contains(q.uri)) continue
            q.localMode = settings.localMode
            q.status = "queued"
            items.add(q)
            known.add(q.uri)
            added += 1
        }
        store!!.save(items)
        drafts.clear()
        statusLabel.text = Copy.t("preview.cta") + " +" + added
        showQueue()
    }

    private fun showItem(it: QueueItem) {
        clearScreen()
        body(it.name, 18f)
        root.addView(Ui.chip(this, statusText(it.status)))
        when (it.status) {
            "not_in_library" -> {
                body(Copy.t("conflict.not_found"), 14f)
                body(Copy.t("empty.not_in_library"), 13f)
            }
            "hash_mismatch" -> body(Copy.t("error.hash_mismatch"), 14f)
            "skipped" -> {
                body(Copy.t("status.already_shrunk"), 14f)
                if (it.savedBytes > 0) body(Copy.t("space.saved") + " " + mb(it.savedBytes), 14f)
            }
            "disambiguation" -> {
                body(Copy.t("conflict.disambiguation"), 14f)
                val paths = it.hints.split("\n").filter { p -> p.isNotEmpty() }
                if (paths.isEmpty()) body(it.message, 13f)
                for (p in paths) {
                    button(p) {
                        it.path = p
                        it.status = "queued"
                        it.message = ""
                        store!!.save(store!!.load().also { all ->
                            for (row in all) {
                                if (row.id == it.id) {
                                    row.path = p
                                    row.status = "queued"
                                    row.message = ""
                                    row.hints = it.hints
                                }
                            }
                        })
                        showQueue()
                    }
                }
            }
            else -> {
                if (it.message.isNotEmpty()) body(it.message, 13f)
                if (it.motionPolicy == "split") body(Copy.t("preview.motion.split"), 13f)
            }
        }
        button(Copy.t("nav.back")) { showQueue() }
    }

    private fun readHead(uri: String): ByteArray {
        return try {
            val input = contentResolver.openInputStream(Uri.parse(uri)) ?: return ByteArray(0)
            input.use {
                val buf = ByteArray(256 * 1024)
                var off = 0
                while (off < buf.size) {
                    val n = it.read(buf, off, buf.size - off)
                    if (n < 0) break
                    off += n
                }
                if (off == buf.size) buf else buf.copyOf(off)
            }
        } catch (e: Exception) {
            ByteArray(0)
        }
    }

    private fun qualityChip(q: QueueItem): String {
        if (q.mediaKind == "video" || q.qualityClass == "video") return Copy.t("video.move.note")
        if (q.qualityClass == "auto" || q.qualityClass.isEmpty()) return Copy.t("review.class_pending")
        val key = "quality.chip." + QualityClass.fromKey(q.qualityClass).key
        val label = Copy.t(key)
        return if (label == key) q.qualityClass else label
    }

    private fun pickFolder(request: Int) {
        try {
            startActivityForResult(ArchivePaths.treeIntent(), request)
        } catch (e: Exception) {
            statusLabel.text = Copy.t("picker.empty")
            showSettings()
        }
    }

    private fun onPickedFolder(resultCode: Int, data: Intent?, current: String, assign: (String) -> Unit) {
        val uri = if (resultCode == RESULT_OK) data?.data else null
        if (uri == null) {
            showSettings()
            return
        }
        val granted = data!!.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        val flags = if (granted != 0) granted
        else Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
        } catch (e: Exception) {
            // Keep the URI anyway; the grant may already be persistable.
        }
        releaseTree(current)
        assign(uri.toString())
        saveSettings()
        showSettings()
    }

    private fun releaseTree(root: String) {
        if (!ArchivePaths.isTree(root)) return
        try {
            contentResolver.releasePersistableUriPermission(
                Uri.parse(root),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            // The grant may already be gone.
        }
    }

    private fun folderLabel(root: String): String {
        if (!ArchivePaths.isTree(root)) return root
        val doc = DocumentFile.fromTreeUri(this, Uri.parse(root))
        val name = doc?.name
        return if (name.isNullOrEmpty()) root else name
    }

    private fun localModeLabel(): String = when (settings.localMode) {
        "replace_local" -> Copy.t("settings.mode.replace")
        "move_then_compress" -> Copy.t("settings.mode.move")
        else -> Copy.t("settings.mode.archive")
    }

    private fun originalPolicyLabel(): String = when (settings.originalPolicy) {
        "delete_after_verify" -> Copy.t("settings.original.delete")
        "bak_then_delete" -> Copy.t("settings.original.bak")
        else -> Copy.t("settings.original.keep")
    }

    private fun mediaPerms(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun hasMediaPermission(): Boolean {
        for (p in mediaPerms()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false
        }
        return true
    }

    private fun onWifi(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun offlineBlocked(): Boolean {
        if (!settings.wifiOnly || onWifi()) return false
        statusLabel.text = Copy.t("settings.wifi_only")
        return true
    }

    private fun offlineBlockedBg(): Boolean = settings.wifiOnly && !onWifi()

    // ---- helpers ----------------------------------------------------------

    private fun statusText(s: String): String = when (s) {
        "queued" -> Copy.t("queue.awaiting_library")
        "lookup" -> Copy.t("queue.lookup")
        "compressing" -> Copy.t("queue.compressing")
        "archiving" -> Copy.t("queue.archiving")
        "pending_compress" -> Copy.t("status.pending_compress")
        "done" -> Copy.t("queue.done")
        "skipped" -> Copy.t("queue.skipped")
        "error" -> Copy.t("queue.error")
        "retrying" -> Copy.t("queue.retrying")
        "paused" -> Copy.t("queue.paused")
        "not_in_library" -> Copy.t("status.not_in_library")
        "hash_mismatch" -> Copy.t("status.hash_mismatch")
        "disambiguation" -> Copy.t("conflict.disambiguation")
        "needs_hash_verify" -> Copy.t("chip.unsafe")
        "recycled" -> Copy.t("status.recycled")
        "purged" -> Copy.t("recycle.purged")
        else -> s
    }

    private fun mb(n: Long): String {
        val v = n.toDouble() / (1024.0 * 1024.0)
        if (v >= 10) return "%.0f MB".format(v)
        return "%.1f MB".format(v)
    }

    private fun overridesText(): String {
        if (settings.qualityOverrides.isEmpty()) return "-"
        val parts = mutableListOf<String>()
        for ((k, v) in settings.qualityOverrides) parts.add(k + "=" + v)
        return parts.joinToString(", ")
    }

    private fun startOfToday(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun randomHex(): String {
        val r = java.util.Random(System.currentTimeMillis())
        return Math.abs(r.nextLong()).toString(16) + Math.abs(r.nextLong()).toString(16)
    }

    private fun loadSettings(f: File?): Settings {
        val s = Settings()
        if (f == null || !f.exists()) return s
        try {
            val reader = java.io.BufferedReader(java.io.FileReader(f))
            var text = ""
            try {
                text = reader.readText()
            } finally {
                reader.close()
            }
            val o = JSONObject(text)
            s.serverUrl = o.optString("serverUrl", s.serverUrl)
            s.username = o.optString("username", s.username)
            s.deviceId = o.optString("deviceId", s.deviceId)
            s.localMode = o.optString("localMode", s.localMode)
            s.archiveRoot = o.optString("archiveRoot", s.archiveRoot)
            s.recycleRoot = o.optString("recycleRoot", s.recycleRoot)
            s.originalPolicy = o.optString("originalPolicy", s.originalPolicy)
            s.wifiOnly = o.optBoolean("wifiOnly", s.wifiOnly)
            s.stripGps = o.optBoolean("stripGps", s.stripGps)
            s.personMotionSplit = o.optBoolean("personMotionSplit", s.personMotionSplit)
            s.autoScan = o.optBoolean("autoScan", s.autoScan)
            s.lastScanAt = o.optLong("lastScanAt", s.lastScanAt)
            val qo = o.optJSONObject("qualityOverrides")
            if (qo != null) {
                val qk = qo.keys()
                while (qk.hasNext()) {
                    val k = qk.next()
                    s.qualityOverrides[k] = qo.optInt(k, 0)
                }
            }
            s.onboarded = o.optBoolean("onboarded", false)
            s.mediaPermissionAsked = o.optBoolean("mediaPermissionAsked", false)
            s.rememberPassword = o.optBoolean("rememberPassword", true)
        } catch (e: Exception) {
            // keep defaults
        }
        return s
    }

    private fun saveSettings() {
        if (settingsFile == null) return
        try {
            val o = JSONObject()
            o.put("serverUrl", settings.serverUrl)
            o.put("username", settings.username)
            o.put("deviceId", settings.deviceId)
            o.put("localMode", settings.localMode)
            o.put("archiveRoot", settings.archiveRoot)
            o.put("recycleRoot", settings.recycleRoot)
            o.put("originalPolicy", settings.originalPolicy)
            o.put("wifiOnly", settings.wifiOnly)
            o.put("stripGps", settings.stripGps)
            o.put("personMotionSplit", settings.personMotionSplit)
            o.put("autoScan", settings.autoScan)
            o.put("lastScanAt", settings.lastScanAt)
            if (!settings.qualityOverrides.isEmpty()) {
                val qo = JSONObject()
                for ((k, v) in settings.qualityOverrides) qo.put(k, v)
                o.put("qualityOverrides", qo)
            }
            o.put("onboarded", settings.onboarded)
            o.put("mediaPermissionAsked", settings.mediaPermissionAsked)
            o.put("rememberPassword", settings.rememberPassword)
            val w = java.io.BufferedWriter(java.io.FileWriter(settingsFile!!))
            try {
                w.write(o.toString())
            } finally {
                w.close()
            }
        } catch (e: Exception) {
            // best-effort
        }
    }
}
