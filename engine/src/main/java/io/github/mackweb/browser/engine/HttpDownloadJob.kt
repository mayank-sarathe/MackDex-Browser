package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

enum class DownloadState { QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELED;
    val isActive get() = this == QUEUED || this == RUNNING
    val canPause get() = this == QUEUED || this == RUNNING
    val canResume get() = this == PAUSED || this == FAILED
    val canCancel get() = this == QUEUED || this == RUNNING || this == PAUSED
    val isFinished get() = this == COMPLETED || this == CANCELED
}

/** Opening download connections and following redirects by hand, for web addresses only. */
object HttpHops {
    /**
     * An HTTP(S) connection to [address]. Anything else (`ftp:`, `file:`, `jar:` ...) is an [IOException], which every download path
     * already reports as a failed download; a plain cast would throw ClassCastException on a worker thread and take the app down.
     */
    fun open(address: String): HttpURLConnection {
        val u = URL(address)
        if (!u.protocol.equals("http", true) && !u.protocol.equals("https", true)) throw IOException("The server redirected to a ${u.protocol}: address, which cannot be downloaded")
        return u.openConnection() as? HttpURLConnection ?: throw IOException("Not a web address")
    }
    /**
     * The validator to send as `If-Range`, or null. A weak ETag (`W/"..."`) is not allowed there: strict servers answer 200 with the whole
     * file, which looked like "the file changed" and threw the partial download away. Without If-Range the range is still honoured.
     */
    fun ifRange(validator: String?): String? = validator?.takeUnless { it.trimStart().startsWith("W/", ignoreCase = true) }

    /** True when a ranged answer carries a different ETag than the one the partial file was started with (checked by hand for weak ETags). */
    fun changed(validator: String?, answerEtag: String?): Boolean =
        validator != null && answerEtag != null && validator.trimStart().startsWith("W/", true) && answerEtag.trim() != validator.trim()

    /** The address a `Location` header points to, resolved against [current]; an [IOException] when it leaves http/https. */
    fun next(current: String, location: String): String {
        val u = URL(URL(current), location)
        if (!u.protocol.equals("http", true) && !u.protocol.equals("https", true)) throw IOException("The server redirected to a ${u.protocol}: address, which cannot be downloaded")
        return u.toString()
    }
}

/** What to do with the bytes after asking a server for `Range: bytes=<offset>-`. */
sealed class RangePlan {
    /** Append to the partial file, [total] is the full size (-1 unknown). */
    class Resume(val total: Long) : RangePlan()
    /** Start from byte 0 (the server ignored or rejected the range); truncate the partial file. */
    class Restart(val total: Long) : RangePlan()
    /** The partial file already is the whole file. */
    object AlreadyComplete : RangePlan()
    class Fail(val code: Int) : RangePlan()

    companion object {
        private val contentRange = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
        private val unsatisfied = Regex("bytes\\s+\\*/(\\d+)", RegexOption.IGNORE_CASE)

        fun decide(offset: Long, code: Int, contentRangeHeader: String?, contentLength: Long): RangePlan = when {
            code == 206 -> {
                val m = contentRangeHeader?.let { contentRange.find(it) }
                val start = m?.groupValues?.get(1)?.toLongOrNull()
                val total = m?.groupValues?.get(3)?.toLongOrNull() ?: -1L
                if (start == offset) Resume(total) else Restart(total)
            }
            code == 200 -> Restart(contentLength)
            code == 416 -> {
                val total = contentRangeHeader?.let { unsatisfied.find(it) }?.groupValues?.get(1)?.toLongOrNull()
                if (offset > 0 && total != null && total == offset) AlreadyComplete else Restart(-1L)
            }
            else -> Fail(code)
        }
    }
}

/**
 * One resumable HTTP(S) download into [part]. [run] blocks; call [pause] or [cancel] from any thread and it returns at the next buffer.
 * Resuming is just calling [run] again: the length of [part] is the offset, sent as a Range header (with If-Range when the server gave
 * a validator), and [RangePlan] decides whether the server honoured it. Redirects are followed by hand so cookies are looked up for
 * each host and never leak across hosts.
 */
class HttpDownloadJob(
    private val url: String, private val part: File, private val userAgent: String?,
    private val cookies: (String) -> String?, private val onProgress: (done: Long, total: Long) -> Unit,
    override var validator: String? = null, override var total: Long = -1L,
    /** Sent on every hop, as the segmented downloader does: hosts that check hot-linking refuse a download without it. */
    private val referer: String? = null,
) : DownloadJob {
    enum class Outcome { COMPLETED, PAUSED, CANCELED, FAILED }
    class Result(val outcome: Outcome, val message: String = "", val restarted: Boolean = false)

    @Volatile private var stop: Outcome? = null
    override fun pause() { stop = Outcome.PAUSED }
    override fun cancel() { stop = Outcome.CANCELED }

    override fun run(): Result {
        stop = null
        var offset = if (part.exists()) part.length() else 0L
        var current = url
        try {
            repeat(MAX_REDIRECTS + 1) {
                val conn = HttpHops.open(current)
                try {
                    conn.instanceFollowRedirects = false; conn.connectTimeout = 15_000; conn.readTimeout = 20_000
                    userAgent?.let { conn.setRequestProperty("User-Agent", it) }
                    referer?.let { conn.setRequestProperty("Referer", it) }
                    cookies(current)?.let { conn.setRequestProperty("Cookie", it) }
                    conn.setRequestProperty("Accept-Encoding", "identity")
                    if (offset > 0) { conn.setRequestProperty("Range", "bytes=$offset-"); HttpHops.ifRange(validator)?.let { conn.setRequestProperty("If-Range", it) } }
                    val code = conn.responseCode
                    if (code in 300..399 && conn.getHeaderField("Location") != null) {
                        current = HttpHops.next(current, conn.getHeaderField("Location")); return@repeat
                    }
                    val length = conn.getHeaderFieldLong("Content-Length", -1L)
                    val plan = RangePlan.decide(offset, code, conn.getHeaderField("Content-Range"), length)
                    validator = conn.getHeaderField("ETag") ?: conn.getHeaderField("Last-Modified") ?: validator
                    return when (plan) {
                        is RangePlan.Fail -> Result(Outcome.FAILED, "Server answered HTTP ${plan.code}")
                        RangePlan.AlreadyComplete -> { onProgress(offset, offset); Result(Outcome.COMPLETED) }
                        is RangePlan.Restart -> { val restarted = offset > 0; offset = 0; part.delete(); total = plan.total; copy(conn.inputStream, 0L, restarted) }
                        is RangePlan.Resume -> { total = if (plan.total >= 0) plan.total else if (length >= 0) offset + length else -1L; copy(conn.inputStream, offset, false) }
                    }
                } finally { conn.disconnect() }
            }
            return Result(Outcome.FAILED, "Too many redirects")
        } catch (e: IOException) { return Result(if (stop == Outcome.CANCELED) Outcome.CANCELED else Outcome.FAILED, e.message ?: "Network error") }
    }

    private fun copy(input: InputStream, start: Long, restarted: Boolean): Result {
        part.parentFile?.mkdirs()
        RandomAccessFile(part, "rw").use { out ->
            out.seek(start); var done = start
            val buf = ByteArray(32 * 1024)
            input.use { ins ->
                while (true) {
                    stop?.let { return Result(it, restarted = restarted) }
                    val n = ins.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n; onProgress(done, total)
                }
            }
            if (total >= 0 && done < total) return Result(Outcome.FAILED, "Connection closed early", restarted)
            return Result(Outcome.COMPLETED, restarted = restarted)
        }
    }

    private companion object { const val MAX_REDIRECTS = 5 }
}

/** What the chrome shows while a video plays: hidden in Picture-in-Picture, back when the window grows again. */
class PipChrome {
    var inPip = false; private set
    var fullscreenVideo = false
    /** True once a page has a video that is currently playing. */
    var videoPlaying = false
    val chromeVisible get() = !inPip && !fullscreenVideo
    /** Leaving the app while a video plays should float it instead of pausing. */
    val shouldAutoEnter get() = videoPlaying && !inPip
    val canEnter get() = (videoPlaying || fullscreenVideo) && !inPip
    fun onPipChanged(on: Boolean) { inPip = on }
}

/** Which download rows "Clear finished" / "Clear all" remove. Finished = completed, failed or canceled; running, queued and paused rows stay unless everything is cleared. */
object DownloadClear {
    fun removes(state: DownloadState, all: Boolean) = all || state == DownloadState.COMPLETED || state == DownloadState.FAILED || state == DownloadState.CANCELED
}
