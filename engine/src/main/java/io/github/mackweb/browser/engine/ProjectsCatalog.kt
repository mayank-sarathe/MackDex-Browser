package io.github.mackweb.browser.engine

import java.io.File
import java.io.IOException
import java.util.Properties

/**
 * "More from Dynamic Mack": the developer's other projects shown on the Start Pages and in About & Support > Projects.
 *
 * The list is one small JSON file in this repository (`docs/projects.json`). A copy ships inside the app, and a fresher one is fetched
 * from GitHub together with the filter lists (HTTPS, no cookies, unmetered network only, off with the same switch). Whatever arrives is
 * treated as untrusted text: it is parsed and validated here, shown as plain text only, and every link must point at the developer's own
 * GitHub account. A list that fails any check is dropped and the previous one stays.
 */
object ProjectsCatalog {
    const val URL = "https://raw.githubusercontent.com/mayank-sarathe/Mack-Web-Browser/main/docs/projects.json"
    const val HOST = "raw.githubusercontent.com"
    const val MAX_BYTES = 64 * 1024L
    const val MAX_PROJECTS = 8
    const val REFRESH_MS = 24 * 3600_000L
    /** Drawings bundled with the app; a project names one in `art`. Any other project gets a plain tile with its first letter. */
    val KNOWN_ART = setOf("mackdex", "visionpath")
    private val ACCENTS = setOf("blue", "coral")
    /** Links may only go to the developer's own public GitHub pages. */
    // No `%` and no `.` / `..` path segments: `mayank-sarathe/../someone-else/x` is read by a browser as someone else's page.
    private val LINK = Regex("^https://github\\.com/mayank-sarathe(/(?!\\.{1,2}(?:[/#]|$))[A-Za-z0-9._~-]+)*/?(#[A-Za-z0-9._~-]*)?$")
    private val ID = Regex("^[a-z0-9][a-z0-9-]{0,31}$")

    class Link(val label: String, val url: String)
    class Project(val id: String, val name: String, val tag: String, val accent: String, val art: String?, val headline: String, val body: String,
                  val points: List<String>, val note: String?, val links: List<Link>)

    /** Plain text only: control characters go, runs of white space collapse, and the length is capped. */
    private fun text(v: Any?, max: Int): String = (v as? String).orEmpty().replace(Regex("\\s+"), " ").filter { it >= ' ' && it != '\u007f' }.trim().take(max)

    /** The valid projects in [json], or null when it is not a usable list at all (bad JSON, wrong version, nothing valid). */
    fun parse(json: String): List<Project>? {
        if (json.length > MAX_BYTES) return null
        val root = try { MiniJson.parse(json) } catch (_: Throwable) { return null } as? Map<*, *> ?: return null
        if ((root["version"] as? Number)?.toInt() != 1) return null
        val out = ArrayList<Project>()
        val seen = HashSet<String>()
        for (raw in (root["projects"] as? List<*>).orEmpty()) {
            if (out.size >= MAX_PROJECTS) break
            val o = raw as? Map<*, *> ?: continue
            val id = (o["id"] as? String).orEmpty()
            val name = text(o["name"], 40); val headline = text(o["headline"], 140)
            val links = (o["links"] as? List<*>).orEmpty().mapNotNull { l ->
                val m = l as? Map<*, *> ?: return@mapNotNull null
                val url = (m["url"] as? String).orEmpty(); val label = text(m["label"], 40)
                if (label.isEmpty() || url.length > 200 || !LINK.matches(url)) null else Link(label, url)
            }.take(3)
            if (!ID.matches(id) || id in seen || name.isEmpty() || headline.isEmpty() || links.isEmpty()) continue
            seen += id
            out += Project(id, name, text(o["tag"], 32), (o["accent"] as? String)?.takeIf { it in ACCENTS } ?: "blue",
                (o["art"] as? String)?.takeIf { it in KNOWN_ART }, headline, text(o["body"], 320),
                (o["points"] as? List<*>).orEmpty().map { text(it, 200) }.filter { it.isNotEmpty() }.take(6), text(o["note"], 360).ifEmpty { null }, links)
        }
        return out.takeIf { it.isNotEmpty() }
    }
}

/**
 * Keeps the downloaded project list in [dir], with the same care as the filter lists: HTTPS only and only from [ProjectsCatalog.HOST]
 * (also after redirects), a conditional GET, a size cap, validation before anything is kept, and a temp-file-then-rename swap.
 */
class ProjectsUpdater(private val dir: File, private val http: FilterHttp, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "projects.json")
    private val metaFile = File(dir, "projects.meta")
    init { dir.mkdirs(); File(dir, "projects.json.tmp").delete() }

    private fun meta(): Properties = Properties().also { p -> try { if (metaFile.isFile) metaFile.inputStream().use { p.load(it) } } catch (_: Exception) {} }
    private fun saveMeta(etag: String?, lastModified: String?) {
        val p = Properties(); etag?.let { p.setProperty("etag", it) }; lastModified?.let { p.setProperty("lm", it) }; p.setProperty("checked", clock().toString())
        try { metaFile.outputStream().use { p.store(it, null) } } catch (_: IOException) {}
    }

    /** Never checked yet, or last checked a day or more ago. */
    fun due(): Boolean { val at = meta().getProperty("checked")?.toLongOrNull() ?: return true; return clock() - at >= ProjectsCatalog.REFRESH_MS }

    /** The projects to show: the downloaded list when it is still valid, else the copy that ships with the app ([bundled]). */
    fun current(bundled: String): List<ProjectsCatalog.Project> =
        (try { file.takeIf { it.isFile && it.length() in 1..ProjectsCatalog.MAX_BYTES }?.readText() } catch (_: IOException) { null })?.let { ProjectsCatalog.parse(it) }
            ?: ProjectsCatalog.parse(bundled).orEmpty()

    fun update(force: Boolean = false): UpdateOutcome {
        if (!force && !due()) return UpdateOutcome.SKIPPED
        val m = meta(); val have = file.isFile
        val reply = try { http.get(ProjectsCatalog.URL, if (have) m.getProperty("etag") else null, if (have) m.getProperty("lm") else null) }
        catch (_: IOException) { return UpdateOutcome.FAILED } catch (_: RuntimeException) { return UpdateOutcome.FAILED }
        reply.body.use { body ->
            if (!reply.finalUrl.startsWith("https://${ProjectsCatalog.HOST}/")) return UpdateOutcome.REJECTED
            if (reply.status == 304 && have) { saveMeta(m.getProperty("etag"), m.getProperty("lm")); return UpdateOutcome.NOT_MODIFIED }
            if (reply.status != 200 || body == null) return UpdateOutcome.FAILED
            if (reply.contentLength > ProjectsCatalog.MAX_BYTES) return UpdateOutcome.REJECTED
            val bytes = try {
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8 * 1024)
                while (true) { val n = body.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > ProjectsCatalog.MAX_BYTES) return UpdateOutcome.REJECTED }
                out.toByteArray()
            } catch (_: IOException) { return UpdateOutcome.FAILED }
            val textBody = String(bytes, Charsets.UTF_8)
            if (ProjectsCatalog.parse(textBody) == null) { saveMeta(m.getProperty("etag"), m.getProperty("lm")); return UpdateOutcome.REJECTED }   // keep the previous list
            val tmp = File(dir, "projects.json.tmp")
            return try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) { tmp.delete(); UpdateOutcome.FAILED } else { saveMeta(reply.etag, reply.lastModified); UpdateOutcome.UPDATED }
            } catch (_: IOException) { tmp.delete(); UpdateOutcome.FAILED }
        }
    }
}
