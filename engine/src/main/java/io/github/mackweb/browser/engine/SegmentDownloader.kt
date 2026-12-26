package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** What the downloader controller needs from any kind of job. */
interface DownloadJob {
    fun pause()
    fun cancel()
    fun run(): HttpDownloadJob.Result
    val total: Long
    val validator: String?
    /** Connections in use right now (1 for a single stream). */
    val activeThreads: Int get() = 1
    fun segments(): List<SegmentView> = emptyList()
}

/**
 * A segmented, resumable HTTP download written straight into one pre-allocated file at the right offsets (no part files to merge, nothing
 * held in memory). [probe] decides between ranges and a single stream; a server without ranges, an unknown size or a `200` where `206` was
 * asked all end in the plain [HttpDownloadJob], so the file always arrives. Original code, MPL/GPL-free of any third-party downloader.
 *
 * [planFile] holds the saved segment map; [validator] (ETag or Last-Modified) rides as If-Range so a file that changed on the server is
 * restarted from zero instead of being stitched from two versions.
 */
class SegmentDownloader(
    private var url: String, private val part: File, private val planFile: File, private val userAgent: String?, private val referer: String?,
    private val cookies: (String) -> String?, private val onProgress: (done: Long, total: Long) -> Unit,
    private val threads: Int, private val backoff: HostBackoff = HostBackoff(),
    override var validator: String? = null, override var total: Long = -1L,
    private val minChunk: Long = SegmentPlan.DEFAULT_MIN_CHUNK, private val saveEveryMs: Long = 1000,
    private val stallMs: Long = 5_000, private val rampMs: Long = 700, private val requestChunk: Long = 4L * 1024 * 1024, private val log: (String) -> Unit = {},
) : DownloadJob {
    @Volatile private var stop: HttpDownloadJob.Outcome? = null
    @Volatile private var plan: SegmentPlan? = null
    @Volatile private var single: HttpDownloadJob? = null
    private val active = AtomicInteger(0)
    /** Every connection that is open right now, so a stalled download can drop them all at once (see the watchdog in [work]). */
    private val openConns = java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
    @Volatile private var kickedAt = 0L
    @Volatile private var lastThrottleAt = 0L
    override val activeThreads get() = if (single != null) 1 else active.get()
    override fun segments(): List<SegmentView> = plan?.view().orEmpty()
    override fun pause() { stop = HttpDownloadJob.Outcome.PAUSED; single?.pause() }
    override fun cancel() { stop = HttpDownloadJob.Outcome.CANCELED; single?.cancel() }

    /** True once the final decision was "single stream", so callers can remember that this host does not do ranges. */
    @Volatile var usedSingleStream = false; private set
    @Volatile var restartedFromZero = false; private set
    @Volatile var lastHttpCode = 0; private set
    @Volatile var effectiveThreads = threads; private set

    private val host get() = runCatching { URL(url).host }.getOrDefault("")

    private class Abort(val outcome: HttpDownloadJob.Outcome, override val message: String, val code: Int = 0) : Exception(message)
    private class Restart : Exception("restart")

    override fun run(): HttpDownloadJob.Result {
        stop = null
        var tries = 0
        while (true) {
            try { return runOnce() }
            catch (e: Restart) {
                restartedFromZero = true; part.delete(); planFile.delete(); validator = null
                if (++tries > 1) return fallbackSingle("Server did not keep the file stable; using one connection", restarted = true)
            }
            catch (e: Abort) { saveState(); return HttpDownloadJob.Result(e.outcome, e.message) }
            catch (e: IOException) { saveState(); return HttpDownloadJob.Result(if (stop == HttpDownloadJob.Outcome.CANCELED) HttpDownloadJob.Outcome.CANCELED else HttpDownloadJob.Outcome.FAILED, e.message ?: "Network error") }
        }
    }

    private fun runOnce(): HttpDownloadJob.Result {
        var p: SegmentPlan? = null
        val saved = PlanState.load(planFile)
        if (saved != null && part.exists() && part.length() == saved.total) {
            val restored = SegmentPlan.restore(saved.total, minChunk, saved.segments)
            if (restored.isConsistent()) { p = restored; total = saved.total; validator = saved.validator ?: validator }
        }
        if (p == null) {
            planFile.delete()
            val info = probe() ?: return fallbackSingle("")
            if (!info.rangeOk || info.total <= 0) return fallbackSingle("")
            total = info.total; validator = info.validator ?: validator
            part.parentFile?.mkdirs()
            RandomAccessFile(part, "rw").use { it.setLength(total) }
            effectiveThreads()
            p = SegmentPlan.create(total, 1, minChunk)   // one range; extra workers join by bisecting it (see the ramp in [work])
        }
        plan = p
        saveState()
        if (p.isComplete) return finish(p)
        return work(p)
    }

    private fun effectiveThreads(): Int = backoff.limit(host, threads.coerceAtLeast(1)).also { effectiveThreads = it }

    private fun work(p: SegmentPlan): HttpDownloadJob.Result {
        val want = AtomicInteger(effectiveThreads())
        val failure = java.util.concurrent.atomic.AtomicReference<Abort?>(null)
        val needRestart = AtomicBoolean(false)
        val progress = java.util.concurrent.atomic.AtomicLong(p.downloaded)
        val chan = RandomAccessFile(part, "rw")
        val pool = ArrayList<Thread>()
        val running = AtomicInteger(0)
        chan.use { raf ->
            val channel = raf.channel
            fun worker(index: Int) {
                running.incrementAndGet(); active.incrementAndGet()
                try {
                    while (failure.get() == null && !needRestart.get() && stop == null) {
                        if (index >= want.get() && index > 0) return
                        val seg = p.acquire() ?: return
                        try { runSegment(p, seg, channel, progress, want, index, needRestart); attemptMap.remove(seg.id) }
                        catch (a: Abort) { p.release(seg); failure.compareAndSet(null, a); return }
                        catch (t: Throttled) {
                            p.release(seg)
                            if (throttles.incrementAndGet() > 40) { failure.compareAndSet(null, Abort(HttpDownloadJob.Outcome.FAILED, "Server keeps refusing parallel connections", 429)); return }
                            continue
                        }
                        catch (e: IOException) {
                            p.release(seg)
                            val kicked = System.currentTimeMillis() - kickedAt < 2_000   // dropped on purpose by the stall watchdog: not the segment's fault
                            val a = if (kicked) 1 else attempts(seg)
                            log("worker $index seg ${seg.id} ${e.javaClass.simpleName}: ${e.message} (attempt $a${if (kicked) ", watchdog" else ""})")
                            if (a > 4) { failure.compareAndSet(null, Abort(HttpDownloadJob.Outcome.FAILED, e.message ?: "Network error")); return }
                            Thread.sleep(if (kicked) 100L else 600L * a)
                            continue
                        }
                        if (stop != null || needRestart.get()) { p.release(seg); return }
                        p.finish(seg)
                    }
                } finally { running.decrementAndGet(); active.decrementAndGet() }
            }
            fun startWorkers(upTo: Int) { while (pool.size < upTo) { val i = pool.size; pool.add(Thread({ worker(i) }, "mdx-seg-$i").also { it.start() }) } }
            startWorkers(1)
            // Ramp: begin with one connection and double only while the extra connections really add speed. A link that is the bottleneck stays on
            // one or two connections (no pointless requests that servers answer with 429 or silence); a server that throttles each connection
            // climbs to the limit within a few seconds.
            var ramping = want.get() > 1; var rampAt = System.currentTimeMillis(); var rampBytes = progress.get(); var rampRate = 0.0
            var lastSave = System.currentTimeMillis()
            var lastBytes = progress.get(); var movedAt = lastSave; var kicks = 0
            while (pool.any { it.isAlive }) {
                Thread.sleep(150)
                val bytes = progress.get()
                onProgress(bytes.coerceAtMost(total), total)
                val now = System.currentTimeMillis()
                if (now - lastSave >= saveEveryMs) { saveState(); lastSave = now }
                if (ramping && now - rampAt >= rampMs) {
                    val rate = (bytes - rampBytes) * 1000.0 / (now - rampAt)
                    if (rate > 0) {
                        if ((pool.size == 1 || rate >= rampRate * 1.15) && pool.size < want.get() && stop == null) {
                            val prev = pool.size; val next = minOf(prev * 2, want.get()); startWorkers(next); log("ramp: ${"%.1f".format(rate / 1e6)} MB/s on $prev -> $next connections")
                        } else { ramping = false; log("ramp: settled at ${pool.size} connections, ${"%.1f".format(rate / 1e6)} MB/s") }
                        rampRate = rate
                    }
                    rampAt = now; rampBytes = bytes
                }
                // Watchdog: some servers and Wi-Fi paths leave a connection open but silent. A read timeout would take 10+ s per socket; instead,
                // when no byte has landed for stallMs, drop every open connection so the workers reconnect at once.
                if (bytes != lastBytes) { lastBytes = bytes; movedAt = now; kicks = 0 }
                else if (now - lastThrottleAt < stallMs) movedAt = now   // waiting out a 429/503 is not a stall
                else if (stop == null && now - movedAt >= stallMs) {
                    if (++kicks > 8) { failure.compareAndSet(null, Abort(HttpDownloadJob.Outcome.FAILED, "Connection stalled")); break }
                    kickedAt = now; movedAt = now; ramping = false
                    // Several connections and nothing arriving: the server dislikes parallel requests (silence is how some rate limiters say no), so go down a step too.
                    if (running.get() >= 2) { want.set(backoff.slowDown(host, want.get())); effectiveThreads = want.get() }
                    log("stall: no bytes for ${stallMs}ms, reconnecting ${openConns.size} connection(s) (kick $kicks)")
                    openConns.forEach { runCatching { it.disconnect() } }
                }
            }
            pool.forEach { it.join() }
            // A finished download is copied out straight away from the page cache; only a partial file needs to be forced to disk.
            if (failure.get() != null || stop != null || needRestart.get()) channel.force(false)
        }
        saveState()
        if (needRestart.get()) throw Restart()
        failure.get()?.let { throw it }
        stop?.let { return HttpDownloadJob.Result(it) }
        return finish(p)
    }

    private class Throttled : IOException("throttled")
    private val throttles = AtomicInteger(0)
    private val lastStep = java.util.concurrent.atomic.AtomicLong(0)
    private val attemptMap = java.util.concurrent.ConcurrentHashMap<Int, Int>()
    private fun attempts(seg: Segment) = attemptMap.merge(seg.id, 1) { a, b -> a + b } ?: 1

    private fun finish(p: SegmentPlan): HttpDownloadJob.Result {
        if (!p.verifyComplete()) return HttpDownloadJob.Result(HttpDownloadJob.Outcome.FAILED, "Download incomplete")
        if (part.length() != total) return HttpDownloadJob.Result(HttpDownloadJob.Outcome.FAILED, "File size mismatch")
        planFile.delete()
        onProgress(total, total)
        return HttpDownloadJob.Result(HttpDownloadJob.Outcome.COMPLETED, restarted = restartedFromZero)
    }

    private fun saveState() {
        val p = plan ?: return
        if (total <= 0) return
        try { planFile.parentFile?.mkdirs(); PlanState.save(planFile, PlanState(url, total, validator, p.view())) } catch (_: IOException) {}
    }

    private fun fallbackSingle(why: String, restarted: Boolean = false): HttpDownloadJob.Result {
        usedSingleStream = true; plan = null; planFile.delete()
        val job = HttpDownloadJob(url, part, userAgent, cookies, onProgress, validator, if (total > 0) total else -1L, referer)
        single = job
        if (stop != null) return HttpDownloadJob.Result(stop!!)
        val r = job.run()
        total = job.total; validator = job.validator
        return if (restarted && r.outcome == HttpDownloadJob.Outcome.COMPLETED) HttpDownloadJob.Result(r.outcome, r.message, true) else r
    }

    // ---- network ----

    private fun open(target: String, setup: (HttpURLConnection) -> Unit): HttpURLConnection {
        var current = target
        repeat(6) {
            val c = HttpHops.open(current)
            openConns.add(c)
            c.instanceFollowRedirects = false; c.connectTimeout = 8_000; c.readTimeout = 12_000
            userAgent?.let { c.setRequestProperty("User-Agent", it) }
            referer?.let { c.setRequestProperty("Referer", it) }
            cookies(current)?.let { c.setRequestProperty("Cookie", it) }
            c.setRequestProperty("Accept-Encoding", "identity")
            setup(c)
            val code = try { c.responseCode } catch (e: IOException) { release(c); throw e }
            if (code in 300..399 && c.getHeaderField("Location") != null) { val to = c.getHeaderField("Location"); release(c); current = HttpHops.next(current, to); return@repeat }
            return c
        }
        throw IOException("Too many redirects")
    }

    private fun release(c: HttpURLConnection) { openConns.remove(c); runCatching { c.disconnect() } }

    /** One probe, for "Refresh link": the size and validator the new URL serves (throws on HTTP errors). */
    fun check(): ProbeInfo = probe() ?: ProbeInfo(false, -1L, null)

    private fun probe(): ProbeInfo? {
        if (stop != null) throw Abort(stop!!, "")
        var info: ProbeInfo? = null
        try {
            val c = open(url) { it.requestMethod = "HEAD" }
            try {
                lastHttpCode = c.responseCode
                info = RangeProbe.fromHead(c.responseCode, c.getHeaderField("Accept-Ranges"), c.getHeaderFieldLong("Content-Length", -1L), c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
                if (info == null && c.responseCode in 400..499 && c.responseCode !in listOf(403, 405, 501)) throw Abort(HttpDownloadJob.Outcome.FAILED, "Server answered HTTP ${c.responseCode}", c.responseCode)
            } finally { release(c) }
        } catch (e: IOException) { if (stop != null) throw Abort(stop!!, "") }
        if (info != null && info.rangeOk) return info
        val c = open(url) { it.setRequestProperty("Range", "bytes=0-0") }
        try {
            lastHttpCode = c.responseCode
            if (c.responseCode >= 400) throw Abort(HttpDownloadJob.Outcome.FAILED, "Server answered HTTP ${c.responseCode}", c.responseCode)
            return RangeProbe.fromRangeZero(c.responseCode, c.getHeaderField("Content-Range"), c.getHeaderFieldLong("Content-Length", -1L), c.getHeaderField("ETag"), c.getHeaderField("Last-Modified"))
        } finally { release(c) }
    }

    /**
     * A range is fetched in requests of at most [requestChunk] bytes on the same keep-alive connection. One request for the whole range would let the
     * server keep sending past the point where another worker takes over the far half (a split), and those bytes are thrown away: 5-6% of a 383 MB
     * download on a fast CDN. With bounded requests a split only wastes bytes when less than a chunk remained.
     */
    private fun runSegment(p: SegmentPlan, seg: Segment, channel: java.nio.channels.FileChannel, progress: java.util.concurrent.atomic.AtomicLong,
                           want: AtomicInteger, index: Int, needRestart: AtomicBoolean) {
        while (stop == null && !needRestart.get() && seg.written < seg.end) runRequest(p, seg, channel, progress, want, index, needRestart)
    }

    private fun runRequest(p: SegmentPlan, seg: Segment, channel: java.nio.channels.FileChannel, progress: java.util.concurrent.atomic.AtomicLong,
                           want: AtomicInteger, index: Int, needRestart: AtomicBoolean) {
        val first = seg.written
        if (first >= seg.end) return
        val reqEnd = minOf(seg.end, first + requestChunk)
        val t0 = System.currentTimeMillis()
        val c = open(url) { conn ->
            conn.setRequestProperty("Range", "bytes=$first-${reqEnd - 1}")
            HttpHops.ifRange(validator)?.let { conn.setRequestProperty("If-Range", it) }
        }
        log("worker $index seg ${seg.id} ${first}-${reqEnd} answered ${c.responseCode} in ${System.currentTimeMillis() - t0}ms")
        try {
            val code = c.responseCode; lastHttpCode = code
            when {
                code == 206 -> {
                    val start = Regex("bytes\\s+(\\d+)-").find(c.getHeaderField("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
                    if (start != first || HttpHops.changed(validator, c.getHeaderField("ETag"))) { needRestart.set(true); return }
                }
                code == 200 -> { needRestart.set(true); return } // asked for a range, got the whole (maybe changed) file
                ThreadPolicy.isThrottle(code) -> {
                    val now = System.currentTimeMillis(); lastThrottleAt = now
                    val prev = lastStep.get()
                    if (now - prev > 3000 && lastStep.compareAndSet(prev, now)) { want.set(backoff.slowDown(host, want.get())); effectiveThreads = want.get() }
                    val wait = (c.getHeaderField("Retry-After")?.toLongOrNull() ?: 1L).coerceIn(1L, 5L)
                    Thread.sleep(wait * 1000)
                    throw Throttled()
                }
                code == 416 -> { if (seg.written >= seg.end) return; throw Abort(HttpDownloadJob.Outcome.FAILED, "Server answered HTTP 416", 416) }
                else -> throw Abort(HttpDownloadJob.Outcome.FAILED, if (ThreadPolicy.isExpired(code)) "Link expired (HTTP $code)" else "Server answered HTTP $code", code)
            }
            val buf = ByteArray(64 * 1024)
            c.inputStream.use { ins ->
                while (stop == null && !needRestart.get()) {
                    val n = ins.read(buf); if (n < 0) break
                    val grant = p.reserve(seg, n)
                    if (grant > 0) {
                        var off = seg.written; val bb = ByteBuffer.wrap(buf, 0, grant)
                        while (bb.hasRemaining()) off += channel.write(bb, off)
                        p.wrote(seg, grant); progress.addAndGet(grant.toLong())
                    }
                    if (grant < n || seg.reserved >= seg.end || seg.reserved >= reqEnd) break // the rest of this range now belongs to another worker, or this request is read
                }
            }
            if (stop == null && !needRestart.get() && seg.written < minOf(seg.end, reqEnd)) throw IOException("Connection closed early")
        } finally { release(c) }
    }
}
