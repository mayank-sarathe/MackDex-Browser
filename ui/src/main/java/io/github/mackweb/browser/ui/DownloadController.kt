package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.net.Uri
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DataUrl
import io.github.mackweb.browser.engine.DownloadNames
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.FileNames
import io.github.mackweb.browser.engine.SaveTarget
import io.github.mackweb.browser.engine.DownloadJob
import io.github.mackweb.browser.engine.DownloadNotifier
import io.github.mackweb.browser.engine.HostBackoff
import io.github.mackweb.browser.engine.HttpDownloadJob
import io.github.mackweb.browser.engine.PlanState
import io.github.mackweb.browser.engine.SegmentDownloader
import io.github.mackweb.browser.engine.SegmentView
import io.github.mackweb.browser.engine.ThreadPolicy
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Downloads with real controls. http(s) goes through [HttpDownloadJob] (resumable, carries the tab's profile cookies and user agent),
 * `data:` is decoded here, `blob:` is read out of the page by [BlobFetcher]. Every route ends the same way: a partial file in app storage,
 * then one copy into the public Downloads folder through [MediaSaver]. Private-tab downloads are listed for this session only.
 * Downloads run while the browser process lives; after a restart unfinished http downloads show as Paused and can be resumed.
 */
class DownloadController(
    private val context: Context, private val engine: BrowserEngine, private val store: () -> BrowserStore, private val signals: UiSignals,
    private val saver: MediaSaver, private val dlPrefs: DownloadPrefs,
) {
    init { DownloadHub.controller = this }
    /** Downloads this controller stopped because the network went away or became metered; they continue by themselves when it is back. */
    private val heldByNetwork: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val netWatch = object : android.net.ConnectivityManager.NetworkCallback() {
        private fun changed() { if (DownloadHub.controller === this@DownloadController) signals.ui.post { networkChanged() } else stop() }
        fun stop() { runCatching { context.getSystemService(android.net.ConnectivityManager::class.java)?.unregisterNetworkCallback(this) } }
        override fun onAvailable(network: android.net.Network) = changed()
        override fun onLost(network: android.net.Network) = changed()
        override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) = changed()
    }
    init { runCatching { context.getSystemService(android.net.ConnectivityManager::class.java)?.registerDefaultNetworkCallback(netWatch) } }

    private fun isOnline(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** The network changed: stop what may not run on it ("Wi-Fi only" on mobile data, or no network), continue what was waiting for it. */
    private fun networkChanged() {
        val online = isOnline(); val wifi = onWifi()
        if (io.github.mackweb.browser.engine.DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, wifi)) {
            if (!online) return   // jobs fail by themselves when the connection is gone; onJobEnd turns that into "Waiting for network"
            val why = io.github.mackweb.browser.engine.DownloadNetworkRules.reason(dlPrefs.wifiOnly, online)
            live.filter { it.value.job != null && !it.value.blob }.keys.forEach { id -> pause(id); heldByNetwork += id; update(id) { it.copy(error = why) } }
            waiting.toList().forEach { id -> waiting.remove(id); heldByNetwork += id; update(id) { it.copy(state = DownloadState.PAUSED.name, error = why) } }   // queued ones wait too
            signals.renderPanel()
        } else {
            val ids = heldByNetwork.toList(); heldByNetwork.clear()
            ids.forEach { id -> if (find(id) != null) run(id) }
            if (ids.isNotEmpty()) signals.renderPanel()
        }
    }
    /** The "Choose where to download" dialog and the floating "Downloading file..." pill; set by the composition root. */
    var prompt: DownloadPrompt? = null
    var flyout: DownloadsFlyout? = null
    /** What the list shows for one row: the saved record plus live progress. */
    class Row(val d: BrowserStore.Download, val state: DownloadState, val done: Long, val total: Long, val bytesPerSecond: Double,
              val segs: List<SegmentView> = emptyList(), val threads: Int = 0, val saving: Boolean = false) {
        val stage get() = io.github.mackweb.browser.engine.DownloadStages.of(state, done, total, bytesPerSecond, saving)
        /** The saved link has expired (403/410): offer "Refresh link". */
        val linkExpired get() = state == DownloadState.FAILED && d.kind == "http" && (d.error?.contains("expired", true) == true || d.error?.contains("HTTP 40") == true && d.error?.let { Regex("HTTP (401|403|410)").containsMatchIn(it) } == true)
    }

    private class Live(val store: BrowserStore?) {
        @Volatile var done = 0L; @Volatile var total = -1L; @Volatile var speed = 0.0; @Volatile var saving = false
        val meter = io.github.mackweb.browser.engine.SpeedMeter(); @Volatile var job: DownloadJob? = null; @Volatile var resumeWanted = false; @Volatile var blob = false
        var lastT = 0L; var lastDone = 0L
    }

    private val live = ConcurrentHashMap<Long, Live>()
    private val privateRows = CopyOnWriteArrayList<BrowserStore.Download>()
    private val pool = Executors.newCachedThreadPool()
    private val backoff = HostBackoff()
    private val waiting = java.util.concurrent.ConcurrentLinkedQueue<Long>()
    private val referers = ConcurrentHashMap<Long, String>()
    private val ui get() = signals.ui
    private fun toast(t: String) = signals.toast(t)
    private val partDir get() = File(context.getExternalFilesDir(null) ?: context.cacheDir, "partial").also { it.mkdirs() }
    private fun partOf(id: Long) = File(partDir, "$id.part")
    private fun planOf(id: Long) = File(partDir, "$id.seg")

    // ---- list ----

    fun rows(): List<Row> = (privateRows.toList() + store().downloads()).map { row(it) }

    private fun row(d: BrowserStore.Download): Row {
        val lv = live[d.id]
        var state = runCatching { DownloadState.valueOf(d.state) }.getOrDefault(DownloadState.FAILED)
        if (state.isActive && lv == null) state = if (d.kind == "http") DownloadState.PAUSED else DownloadState.FAILED // the process died under it
        if (lv?.job != null) return Row(d, state, lv.done, lv.total.takeIf { it > 0 } ?: d.total, lv.speed, lv.job?.segments().orEmpty(), lv.job?.activeThreads ?: 0, lv.saving)
        val saved = if (d.kind == "http" && state != DownloadState.COMPLETED) PlanState.load(planOf(d.id)) else null
        val kept = saved?.segments?.sumOf { it.written - it.start } ?: lv?.done ?: d.done
        return Row(d, state, kept, lv?.total?.takeIf { it > 0 } ?: saved?.total ?: d.total, lv?.speed ?: 0.0, saved?.segments.orEmpty(), 0, lv?.saving ?: false)
    }

    fun find(id: Long): BrowserStore.Download? = privateRows.firstOrNull { it.id == id } ?: store().downloads().firstOrNull { it.id == id }

    private fun put(d: BrowserStore.Download, to: BrowserStore?) {
        if (d.priv) { val i = privateRows.indexOfFirst { it.id == d.id }; if (i >= 0) privateRows[i] = d else privateRows.add(0, d) }
        else (to ?: store()).putDownload(d)
    }

    private fun update(id: Long, f: (BrowserStore.Download) -> BrowserStore.Download) {
        val lv = live[id]; val d = find(id) ?: return
        put(f(d), lv?.store ?: store())
    }

    private fun newId() = System.currentTimeMillis() * 1000 + (System.nanoTime() % 1000)

    // ---- starting ----

    /** Entry point from the engine. blob: and data: downloads lose the page's `download="name"`, so it is asked back from the page first. */
    fun request(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            tab.evaluate("((Date.now()-(window.__mdxDlAt||0))<8000)?(window.__mdxDl||''):''") { r ->
                val n = try { org.json.JSONTokener(r ?: "\"\"").nextValue() as? String } catch (_: Exception) { null }
                val cd = if (contentDisposition?.contains("filename", true) == true || n.isNullOrBlank()) contentDisposition else "attachment; filename=\"" + n.replace("\"", "") + "\""
                dispatch(tab, url, userAgent, cd, mimeType, contentLength)
            }
        } else dispatch(tab, url, userAgent, contentDisposition, mimeType, contentLength)
    }

    private fun dispatch(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
        val scheme = url.substringBefore(':').lowercase()
        when (scheme) {
            "http", "https" -> ask(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, url, tab) { name, to -> startHttp(tab, url, name, mimeType, userAgent, to) }
            "data" -> {
                val data = DataUrl.decode(url) ?: return toast("This download could not be read")
                val name = DownloadNames.resolve(url, contentDisposition, mimeType ?: data.mime)
                ask(name, data.bytes.size.toLong(), null, tab) { n, to -> saveData(tab, n, data, to) }
            }
            "blob" -> ask(DownloadNames.resolve(url, contentDisposition, mimeType), contentLength, null, tab) { name, to -> startBlob(tab, url, name, mimeType, to) }
            else -> toast("This download type is not supported")
        }
    }

    /**
     * "Choose where to download" (when Settings > Downloads > Ask where to save files is on), otherwise straight to the last chosen folder.
     * The dialog opens at once; for http the real size is asked with a quick HEAD request while it is open.
     */
    private fun ask(name: String, size: Long, probeUrl: String?, tab: EngineTab, go: (String, SaveTarget) -> Unit) {
        val p = prompt
        val start = { n: String, t: SaveTarget -> go(finalName(n, t), t) }
        if (!dlPrefs.askWhere || p == null) { start(FileNames.sanitize(name), dlPrefs.target); return }
        p.show(name, size, probeUrl?.let { u -> { cb: (Long) -> Unit -> probeSize(u, tab, cb) } }, start)
    }

    private fun probeSize(url: String, tab: EngineTab, cb: (Long) -> Unit) = pool.execute {
        val total = try {
            SegmentDownloader(url, File(context.cacheDir, "probe.part"), File(context.cacheDir, "probe.seg"), tab.userAgent, tab.url.takeIf { it.startsWith("http") },
                { u -> cookiesOnMain(u, tab.profile) }, { _, _ -> }, 1, backoff).check().total
        } catch (_: Exception) { -1L }
        ui.post { cb(total) }
    }

    /** [name] made unique in the target folder (and among downloads still running into it): `file (1).dat`. */
    private fun finalName(name: String, target: SaveTarget): String {
        val busy = rows().filter { !it.state.isFinished() && dlPrefs.targetOf(it.d.id) == target }.map { it.d.name }
        val unique = FileNames.unique(name, saver.existingNames(target) + busy)
        if (unique != name) toast("A file named $name is already there: using $unique")
        return unique
    }
    private fun DownloadState.isFinished() = this == DownloadState.COMPLETED || this == DownloadState.FAILED || this == DownloadState.CANCELED

    private fun base(tab: EngineTab, url: String, name: String, mime: String?, kind: String, ua: String?) =
        BrowserStore.Download(newId(), name, if (kind == "http") url else tab.url, kind, mime, DownloadState.QUEUED.name, 0, -1, null, null,
            tab.profile, ua ?: tab.userAgent, null, tab.isPrivate)

    private fun startHttp(tab: EngineTab, url: String, name: String, mime: String?, ua: String?, to: SaveTarget) {
        val d = base(tab, url, name, mime, "http", ua)
        dlPrefs.setTargetOf(d.id, to)
        live[d.id] = Live(if (tab.isPrivate) null else store()); put(d, live[d.id]?.store); tab.url.takeIf { it.startsWith("http") }?.let { referers[d.id] = it }; flyout?.onDownloadStarted(); run(d.id)
    }

    private fun saveData(tab: EngineTab, name: String, data: DataUrl, to: SaveTarget) {
        val d = base(tab, "", name, data.mime, "data", null).copy(done = data.bytes.size.toLong(), total = data.bytes.size.toLong())
        dlPrefs.setTargetOf(d.id, to); flyout?.onDownloadStarted()
        val lv = Live(if (tab.isPrivate) null else store()); lv.saving = true; live[d.id] = lv; put(d, lv.store)
        pool.execute {
            try {
                val p = saver.saveDownload(data.bytes, name, data.mime, dlPrefs.targetOf(d.id))
                ui.post { finishSaved(d.id, p.uri?.toString(), if (p.uri == null) "Android would not save the file" else null, p.fellBack) }
            } catch (t: Throwable) { android.util.Log.w("MdxDl", "save failed: $t"); ui.post { finishSaved(d.id, null, "Could not save the file") } }
        }
    }

    private fun startBlob(tab: EngineTab, url: String, name: String, mime: String?, to: SaveTarget) {
        val d = base(tab, url, name, mime, "blob", null)
        dlPrefs.setTargetOf(d.id, to)
        val lv = Live(if (tab.isPrivate) null else store()); lv.blob = true; live[d.id] = lv; put(d.copy(state = DownloadState.RUNNING.name), lv.store); flyout?.onDownloadStarted()
        BlobFetcher(tab, url, partOf(d.id), ui,
            onProgress = { done, total -> track(d.id, done, total) },
            onDone = { m -> update(d.id) { it.copy(mime = m ?: it.mime) }; saveFromPart(d.id) },
            onError = { msg -> live[d.id]?.let { it.speed = 0.0 }; update(d.id) { it.copy(state = DownloadState.FAILED.name, error = msg) }; signals.renderPanel() }).start()
    }

    // ---- http job ----

    /** The WebView cookie jar may only be touched on the main thread; the download thread waits for it (a few milliseconds). */
    private fun cookiesOnMain(url: String, profile: String): String? {
        var out: String? = null; val latch = java.util.concurrent.CountDownLatch(1)
        ui.post { try { out = engine.cookiesFor(url, profile) } catch (_: Exception) {} finally { latch.countDown() } }
        latch.await(3, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    private fun track(id: Long, done: Long, total: Long) {
        val lv = live[id] ?: return; val now = System.currentTimeMillis()
        lv.done = done; lv.total = total
        lv.speed = lv.meter.add(now, done).let { if (it > 0.0) it else lv.speed }
        if (now - lv.lastT >= 5_000) { lv.lastT = now; android.util.Log.i("MdxDl", "speed: done=$done shown=${lv.speed.toLong()} B/s") }
    }

    private fun run(id: Long) {
        val d = find(id) ?: return; val lv = live.getOrPut(id) { Live(if (d.priv) null else store()) }
        if (lv.job != null) { lv.resumeWanted = true; return }
        if (dlPrefs.wifiOnly && !onWifi()) {
            toast("Waiting for Wi-Fi (Settings > Downloads > Wi-Fi only)")
            heldByNetwork += id   // continues by itself when Wi-Fi is back
            update(id) { it.copy(state = DownloadState.PAUSED.name, error = "Waiting for Wi-Fi") }; signals.renderPanel(); return
        }
        if (runningCount() >= dlPrefs.maxConcurrent) {
            if (!waiting.contains(id)) waiting.add(id)
            update(id) { it.copy(state = DownloadState.QUEUED.name, error = null) }; signals.renderPanel(); return
        }
        start(id, d, lv)
    }

    private fun runningCount() = live.values.count { it.job != null }

    private fun onWifi(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !dlPrefs.notifAsked && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            dlPrefs.notifAsked = true
            (context as? android.app.Activity)?.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4107)
        }
    }

    private fun start(id: Long, d: BrowserStore.Download, lv: Live) {
        askNotifications(); DownloadService.ensure(context)
        update(id) { it.copy(state = DownloadState.RUNNING.name, error = null) }
        val part = partOf(id); val plan = planOf(id)
        val saved = PlanState.load(plan)
        val threads = dlPrefs.effectiveThreads
        val legacyPartial = part.exists() && part.length() > 0 && !plan.exists()   // a single-stream partial from an older build: keep and finish it that way
        val segmented = plan.exists() || (threads > 1 && !legacyPartial)
        lv.done = saved?.segments?.sumOf { it.written - it.start } ?: if (segmented) 0L else part.length(); lv.meter.reset(); lv.speed = 0.0
        val cookies = { u: String -> cookiesOnMain(u, d.profile) }
        val progress = { done: Long, total: Long -> track(id, done, total) }
        val origin = runCatching { val u = java.net.URI(d.url); "${u.scheme}://${u.host}/" }.getOrNull()
        val job: DownloadJob = if (segmented) SegmentDownloader(d.url, part, plan, d.ua, referers[id] ?: origin, cookies, progress, threads.coerceAtLeast(2).let { if (dlPrefs.threads == 1) 1 else it }, backoff, d.etag, d.total, log = { android.util.Log.i("MdxDl", it) })
        else HttpDownloadJob(d.url, part, d.ua, cookies, progress, d.etag, d.total, referers[id] ?: origin)
        lv.job = job
        pool.execute {
            // run() reports network trouble as a FAILED result; anything else it throws must also end as a failed row, not a dead app
            val r = try { job.run() } catch (t: Throwable) { android.util.Log.w("MdxDl", "job died: $t"); HttpDownloadJob.Result(HttpDownloadJob.Outcome.FAILED, "Download failed") }
            ui.post { onJobEnd(id, job, r) }
        }
    }

    /** Starts waiting downloads while there is room. */
    private fun startNext() {
        while (runningCount() < dlPrefs.maxConcurrent) {
            val next = waiting.poll() ?: return
            val d = find(next) ?: continue
            if (DownloadState.valueOf(d.state) != DownloadState.QUEUED) continue
            // A queued download must obey "Wi-Fi only" and a missing network too: it used to start on mobile data when its turn came.
            val online = isOnline()
            if (io.github.mackweb.browser.engine.DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, onWifi())) {
                heldByNetwork += next
                update(next) { it.copy(state = DownloadState.PAUSED.name, error = io.github.mackweb.browser.engine.DownloadNetworkRules.reason(dlPrefs.wifiOnly, online)) }
                continue
            }
            val lv = live.getOrPut(next) { Live(if (d.priv) null else store()) }
            if (lv.job == null) start(next, d, lv)
        }
    }

    private fun onJobEnd(id: Long, job: DownloadJob, r: HttpDownloadJob.Result) {
        // The row was deleted while its job ran: there is nothing to update, but a queued download may now start.
        val lv = live[id] ?: run { startNext(); signals.renderPanel(); return }
        lv.job = null; lv.speed = 0.0
        val part = partOf(id)
        when (r.outcome) {
            HttpDownloadJob.Outcome.PAUSED -> {
                // a pause by the user clears any "Waiting for ..." note; a pause by the network watcher keeps it
                update(id) { it.copy(state = DownloadState.PAUSED.name, done = lv.done, total = job.total, etag = job.validator, error = if (id in heldByNetwork) it.error else null) }
                if (lv.resumeWanted) { lv.resumeWanted = false; run(id) }
            }
            HttpDownloadJob.Outcome.CANCELED -> { part.delete(); planOf(id).delete(); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) }; live.remove(id) }
            // The connection dropped: that is a wait, not a failure. The bytes are kept and it continues when the network is back.
            HttpDownloadJob.Outcome.FAILED -> if (!isOnline()) { heldByNetwork += id; update(id) { it.copy(state = DownloadState.PAUSED.name, error = "Waiting for network", done = lv.done, total = job.total, etag = job.validator) } }
                else update(id) { it.copy(state = DownloadState.FAILED.name, error = r.message, done = lv.done, total = job.total, etag = job.validator) }
            HttpDownloadJob.Outcome.COMPLETED -> { update(id) { it.copy(done = part.length(), total = part.length(), etag = job.validator) }; saveFromPart(id) }
        }
        startNext()
        signals.renderPanel()
    }

    // ---- service and notification hooks ----

    /** Totals over what is moving right now, for the notification. Safe to call from the main thread. */
    fun liveSummary(): DownloadNotifier.Summary {
        val running = live.values.filter { it.job != null }
        val withSize = running.filter { it.total > 0 }
        return DownloadNotifier.Summary(running.size, waiting.size, withSize.sumOf { it.done }, withSize.sumOf { it.total }, running.sumOf { it.speed },
            running.sumOf { it.job?.activeThreads ?: 0 }, running.size)
    }

    fun pauseAll() {
        heldByNetwork.clear()   // "Pause all" also covers downloads that were only waiting for the network
        live.values.forEach { it.resumeWanted = false }
        waiting.toList().forEach { w -> waiting.remove(w); update(w) { it.copy(state = DownloadState.PAUSED.name) } }
        live.values.forEach { it.job?.pause() }
    }

    fun cancelAll() {
        waiting.toList().forEach { cancel(it) }
        live.keys.toList().forEach { cancel(it) }
    }

    /** Swaps in a fresh link for a failed/expired download when it serves the same file, then continues from the saved bytes. */
    fun refreshLink(id: Long, newUrl: String, done: (String?) -> Unit) {
        val d = find(id) ?: return done("Download not found")
        if (!newUrl.startsWith("http://") && !newUrl.startsWith("https://")) return done("Paste a full http(s) link")
        pool.execute {
            val msg: String? = try {
                val probe = SegmentDownloader(newUrl, partOf(id), planOf(id), d.ua, referers[id], { u -> cookiesOnMain(u, d.profile) }, { _, _ -> }, 1, backoff)
                val info = probe.check()
                val saved = PlanState.load(planOf(id))
                val knownTotal = saved?.total ?: d.total
                val knownTag = saved?.validator ?: d.etag
                if (knownTotal > 0 && info.total > 0 && !ThreadPolicy.sameFile(knownTotal, knownTag, info.total, info.validator)) "That link serves a different file (size or version differs)"
                else {
                    saved?.let { PlanState.save(planOf(id), PlanState(newUrl, it.total, it.validator ?: info.validator, it.segments)) }
                    ui.post { update(id) { it.copy(url = newUrl, state = DownloadState.PAUSED.name, error = null, etag = it.etag ?: info.validator) }; run(id); signals.renderPanel() }
                    null
                }
            } catch (e: Exception) { e.message?.takeIf { it.isNotBlank() } ?: "Could not reach that link" }
            ui.post { done(msg) }
        }
    }

    private fun saveFromPart(id: Long) {
        val d = find(id) ?: return; val part = partOf(id)
        // A blob download has no job to stop, so it can finish after Cancel deleted its part file: there is nothing to save then.
        if (d.state == DownloadState.CANCELED.name || !part.exists()) { live.remove(id); signals.renderPanel(); return }
        live[id]?.saving = true; signals.renderPanel()
        pool.execute {
            // Anything thrown here (file gone, provider refused, storage full) must end as a failed row, never as a dead app.
            try {
                val t0 = System.currentTimeMillis(); val len = part.length()
                val p = saver.saveDownload(part, d.name, d.mime, dlPrefs.targetOf(id))
                android.util.Log.i("MdxDl", "published ${len} bytes in ${System.currentTimeMillis() - t0} ms")
                if (p.uri != null) part.delete()
                ui.post { finishSaved(id, p.uri?.toString(), if (p.uri == null) "Android would not save the file" else null, p.fellBack) }
            } catch (t: Throwable) {
                android.util.Log.w("MdxDl", "save failed: $t")
                ui.post { finishSaved(id, null, "Could not save the file") }
            }
        }
    }

    private fun finishSaved(id: Long, uri: String?, error: String?, fellBack: Boolean = false) {
        val lv = live.remove(id)
        update(id) {
            val size = maxOf(it.total, it.done, lv?.done ?: 0, lv?.total ?: 0)
            it.copy(state = (if (uri != null) DownloadState.COMPLETED else DownloadState.FAILED).name, uri = uri, error = error, done = size, total = size)
        }
        val d = find(id)
        if (fellBack) {
            toast("That folder is gone, so it was saved to Downloads")
            (dlPrefs.target as? SaveTarget.Tree)?.let { saver.forgetTree(it.uri); dlPrefs.target = SaveTarget.Downloads("") }   // the next download starts on Downloads, not on a dead folder
        }
        if (uri != null && d != null && flyout?.isShowing != true) signals.showPill("Saved ${d.name}", listOf("Open" to { saver.open(uri, d.mime) }, "Share" to { saver.share(uri, d.mime) }))
        signals.renderPanel()
    }

    // ---- controls ----

    fun pause(id: Long) { heldByNetwork.remove(id); waiting.remove(id); live[id]?.resumeWanted = false; live[id]?.job?.pause(); update(id) { it.copy(state = DownloadState.PAUSED.name) }; live[id]?.speed = 0.0 }
    fun resume(id: Long) { val d = find(id) ?: return; if (d.kind == "http") run(id) }
    fun cancel(id: Long) {
        val lv = live[id]
        heldByNetwork.remove(id); waiting.remove(id)
        if (lv?.job != null) lv.job?.cancel() else { partOf(id).delete(); planOf(id).delete(); live.remove(id); update(id) { it.copy(state = DownloadState.CANCELED.name, done = 0) } }
    }
    fun retry(id: Long) {
        val d = find(id) ?: return; if (d.kind != "http") return
        if (d.state == DownloadState.CANCELED.name) { partOf(id).delete(); planOf(id).delete(); update(id) { it.copy(done = 0, total = -1, etag = null) } }
        run(id)
    }
    fun open(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) { if (!saver.open(d.uri, d.mime)) toast("No app can open this file") } else toast("The file is gone") }
    fun share(id: Long) { val d = find(id) ?: return; if (!d.uri.isNullOrBlank() && saver.exists(d.uri)) saver.share(d.uri, d.mime) else toast("The file is gone") }

    /** Removes the entry. For a finished download this also deletes the saved file; for a running one it stops it first. */
    fun delete(id: Long) {
        val d = find(id) ?: return
        heldByNetwork.remove(id); waiting.remove(id); live[id]?.job?.cancel(); live.remove(id); partOf(id).delete(); planOf(id).delete()
        if (d.state == DownloadState.COMPLETED.name) saver.delete(d.uri)
        dlPrefs.forgetTarget(id)
        if (d.priv) privateRows.removeAll { it.id == id } else store().removeDownload(id)
    }

    /**
     * "Clear finished" (all = false) drops completed, failed and canceled rows and leaves running and paused ones alone; "Clear all" also cancels those.
     * Files already saved are kept unless [deleteFiles]. Returns how many rows went.
     */
    fun clear(all: Boolean, deleteFiles: Boolean): Int {
        var n = 0
        rows().filter { io.github.mackweb.browser.engine.DownloadClear.removes(it.state, all) }.forEach { r ->
            val d = r.d; val id = d.id
            heldByNetwork.remove(id); waiting.remove(id); live[id]?.job?.cancel(); live.remove(id); partOf(id).delete(); planOf(id).delete()
            if (deleteFiles && d.state == DownloadState.COMPLETED.name) saver.delete(d.uri)
            dlPrefs.forgetTarget(id)
            if (d.priv) privateRows.removeAll { it.id == id } else store().removeDownload(id)
            n++
        }
        return n
    }

    /** Pre-Step-4 ContextMenu hook kept for callers that only know a URL. */
    fun exists(d: BrowserStore.Download) = saver.exists(d.uri)
}
