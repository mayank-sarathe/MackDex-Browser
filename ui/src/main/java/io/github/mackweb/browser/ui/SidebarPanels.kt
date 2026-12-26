package io.github.mackweb.browser.ui

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.ScrollView
import android.widget.EditText
import android.widget.Switch
import android.widget.ProgressBar
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.view.inputmethod.EditorInfo
import io.github.mackweb.browser.engine.BookmarkIO
import io.github.mackweb.browser.engine.HistoryLogic
import io.github.mackweb.browser.userscripts.UserscriptStore
import io.github.mackweb.browser.screenshare.FrameClient
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.shields.ShieldsRequestFilter


/** The Meetings page: join by link and shortcuts to the meeting services. */
class MeetingsPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "meetings"; override val label = "Meetings"; override val icon = "meet"; override val searchHint: String? = null
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private fun openTab(u: String) = env.openTab(u)
    private fun hostOf(u: String) = ShieldsRequestFilter.hostOf(u)
    private fun toast(t: String) = env.toast(t)

    override fun render(body: LinearLayout, query: String) {
        val panelBody = body
        val join = kit.card(12)
        join.addView(kit.text("Join a meeting", 14f, kit.ink, true).apply { setPadding(0, 0, 0, dp(8)) })
        val input = EditText(context).apply { hint = "Paste a meeting link"; setSingleLine(); textSize = 14f; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            setTextColor(kit.ink); setHintTextColor(kit.faint)
            background = kit.shape(kit.surfacePill, kit.radius); setPadding(dp(12), 0, dp(12), 0); imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI }
        join.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        val go = { val u = UrlPolicy.resolveInput(input.text.toString())
            if (UrlPolicy.isNavigable(u) && u != UrlPolicy.BLANK) { openTab(u); env.sidebar().hide() } else toast("Not a valid link") }
        join.addView(kit.smallButton("Join", primary = true) { go() }, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8) })
        val helper = FrameClient.isMackDexTrusted(context)
        join.addView(kit.text(if (helper) "Screen sharing is ready through MackDex. Pages always ask first." else "Screen sharing needs MackDex installed and trusted.", 12f, kit.mute).apply { setPadding(0, dp(8), 0, 0) })
        panelBody.addView(join, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        panelBody.addView(kit.section("Open a service"))
        val services = listOf("Google Meet" to "https://meet.google.com/", "Microsoft Teams" to "https://teams.microsoft.com/", "Zoom" to "https://zoom.us/join",
            "Webex" to "https://www.webex.com/", "Jitsi Meet" to "https://meet.jit.si/", "Zoho Meeting" to "https://meeting.zoho.in/")
        k.listCard(panelBody, services) { (n, u) -> kit.row(BrandIcons.meeting(context, n)?.let { d -> android.widget.ImageView(context).apply { setImageDrawable(d); layoutParams = LayoutParams(dp(30), dp(30)) } } ?: kit.letterBadge(n, 30), n, hostOf(u), k.iconButton("external", "Open $n", 32) { openTab(u); env.sidebar().hide() }) { openTab(u); env.sidebar().hide() } }
    }
}

class BookmarksPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "bookmarks"; override val label = "Bookmarks"; override val icon = "star"; override val searchHint: String? = "Search bookmarks"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = store.bookmarks().filter { k.matches(query, it.title, it.url) }
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "bookmark" else "bookmarks"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Import") { importBookmarks() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Export") { exportBookmarks() })
        body.addView(bar)
        if (list.isEmpty()) k.emptyState(body, "star", if (query.isEmpty()) "No bookmarks yet" else "No matches", if (query.isEmpty()) "Tap the star in the address bar, or import an HTML bookmarks file from another browser." else "Nothing matches that search.")
        else k.listCard(body, list) { e -> k.pageRow(e.title, e.url, "Remove bookmark") { store.removeBookmark(e.url); env.sidebar().renderBody(); env.refreshToolbar() } }
    }

    /** At most 8 MB: a bookmarks file is a few hundred kilobytes, and a wrong file must not exhaust memory. */
    private fun readCapped(input: java.io.InputStream): String {
        val buf = ByteArray(8_000_000); var n = 0
        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return String(buf, 0, n, Charsets.UTF_8)
    }

    private fun importBookmarks() {
        env.host.pickFiles(listOf("text/html", "application/xhtml+xml", "text/plain"), false) { uris ->
            val u = uris?.firstOrNull() ?: return@pickFiles
            Thread {
                val marks = try { context.contentResolver.openInputStream(Uri.parse(u))?.use { BookmarkIO.parse(readCapped(it)) } } catch (_: Exception) { null }
                env.ui.post {
                    if (marks == null) env.toast("Could not read that file")
                    else if (marks.isEmpty()) env.toast("No bookmarks found in that file")
                    else { val n = store.importBookmarks(marks.map { BrowserStore.Entry(it.title, it.url) }); env.toast("Imported $n new ${if (n == 1) "bookmark" else "bookmarks"}" + if (n < marks.size) " (${marks.size - n} already saved)" else ""); env.sidebar().render(); env.refreshToolbar() }
                }
            }.start()
        }
    }

    private fun exportBookmarks() {
        val list = store.bookmarks()
        if (list.isEmpty()) { env.toast("No bookmarks to export"); return }
        env.host.saveFile("mackdex-bookmarks.html", "text/html") { uri ->
            if (uri == null) return@saveFile
            Thread {
                val ok = try { context.contentResolver.openOutputStream(Uri.parse(uri))?.use { it.write(BookmarkIO.export(list.map { BookmarkIO.Mark(it.title, it.url) }).toByteArray(Charsets.UTF_8)) } != null } catch (_: Exception) { false }
                env.ui.post { env.toast(if (ok) "Exported ${list.size} bookmarks" else "Could not save the file") }
            }.start()
        }
    }
}

class HistoryPanel(private val env: PanelEnv) : SidebarPanel {
    override val id = "history"; override val label = "History"; override val icon = "history"; override val searchHint: String? = "Search history"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = store.history().filter { k.matches(query, it.title, it.url) }
        if (list.isEmpty()) { k.emptyState(body, "history", if (query.isEmpty()) "History is empty" else "No matches", if (query.isEmpty()) "Pages you visit show up here. Private tabs are never recorded." else "Nothing in your history matches that search."); return }
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "page" else "pages"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Clear last hour") { val n = store.clearLastHour(); env.toast(if (n == 0) "Nothing visited in the last hour" else "Cleared $n ${if (n == 1) "page" else "pages"}"); env.sidebar().renderBody() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Clear all", danger = true) {
            // Cannot be undone, so it asks first.
            StyledDialog.show(context, kit, "Clear all history?", store.history().size.let { n -> "All $n visited ${if (n == 1) "page" else "pages"} in this profile's history will be removed" + (if (query.isNotEmpty()) ", not only the ones this search shows" else "") + ". This cannot be undone." }, positive = "Clear all", danger = true) { store.clearHistory(); env.sidebar().renderBody() }
        })
        body.addView(bar)
        HistoryLogic.group(list, { it.time }, System.currentTimeMillis()).forEach { (bucket, items) ->
            body.addView(kit.section(bucket.label))
            k.listCard(body, items) { e -> k.pageRow(e.title, e.url, null, null) }
        }
    }
}

class DownloadsPanel(private val env: PanelEnv, private val downloads: DownloadController) : SidebarPanel {
    override val id = "downloads"; override val label = "Downloads"; override val icon = "download"; override val searchHint: String? = "Search downloads"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)
    private val store get() = env.store()

    override fun render(body: LinearLayout, query: String) {
        val list = downloads.rows().filter { k.matches(query, it.d.name, it.d.url) }
        if (list.isEmpty()) { k.emptyState(body, "download", if (query.isEmpty()) "No downloads yet" else "No matches", if (query.isEmpty()) "Files you download are saved to your Downloads folder." else "No download matches that search."); return }
        var active = false
        views.clear(); segBars.clear(); chips.clear(); lastSig = signature(downloads.rows())
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        bar.addView(kit.text("${list.size} ${if (list.size == 1) "download" else "downloads"}", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(kit.smallButton("Clear finished") { confirmClear(all = false) }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        bar.addView(kit.smallButton("Clear all", danger = true) { confirmClear(all = true) })
        body.addView(bar)
        val card = kit.card()
        list.forEachIndexed { i, r -> if (i > 0) card.addView(kit.hairline(12)); if (row(card, r)) active = true }
        body.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        env.ui.removeCallbacks(tick)
        if (active) env.ui.postDelayed(tick, 500)
    }

    // Progress is updated in place. Rebuilding the rows twice a second would replace the buttons under a finger and lose the press.
    private val views = HashMap<Long, Pair<TextView, ProgressBar?>>()
    private val segBars = HashMap<Long, SegmentBar>()
    private val chips = HashMap<Long, TextView>()
    private val expanded = HashSet<Long>()
    private var lastSig = ""
    private fun signature(rows: List<DownloadController.Row>) = rows.joinToString("|") { "${it.d.id}:${it.state}" }
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!env.sidebar().isShowing(id)) return
            val rows = downloads.rows()
            if (signature(rows) != lastSig) { env.sidebar().renderBody(); return }
            rows.forEach { r -> views[r.d.id]?.let { (t, p) -> t.text = statusText(r); p?.progress = if (r.total > 0) (r.done * 1000 / r.total).toInt().coerceIn(0, 1000) else 0 }; segBars[r.d.id]?.set(r.segs, r.total); chips[r.d.id]?.text = chipText(r) }
            if (rows.any { it.state.isActive }) env.ui.postDelayed(this, 500)
        }
    }

    private fun statusText(r: DownloadController.Row): String {
        val d = r.d
        return when (r.state) {
            DownloadState.COMPLETED -> "Saved to Downloads \u00B7 " + ByteFormat.size(maxOf(r.total, r.done))
            DownloadState.FAILED -> "Failed" + (d.error?.let { " \u00B7 $it" } ?: "") + if (r.done > 0) " \u00B7 ${ByteFormat.size(r.done)} kept" else ""
            DownloadState.CANCELED -> "Canceled"
            DownloadState.PAUSED -> (d.error?.takeIf { it.startsWith("Waiting for") } ?: "Paused") + " \u00B7 " + (if (r.total > 0) "${ByteFormat.size(r.done)} of ${ByteFormat.size(r.total)}" else ByteFormat.size(r.done))
            else -> {
                val rate = ByteFormat.rate(r.bytesPerSecond)
                val eta = if (r.total > r.done) io.github.mackweb.browser.engine.DownloadNotifier.eta(r.total - r.done, r.bytesPerSecond) else ""
                (if (r.total > 0) "${ByteFormat.size(r.done)} of ${ByteFormat.size(r.total)}" else ByteFormat.size(r.done)) + (if (rate.isNotEmpty()) " \u00B7 $rate" else "") + (if (eta.isNotEmpty()) " \u00B7 $eta" else "")
            }
        }
    }

    /** Asks first. Saved files stay on the device unless the box is ticked; "Clear all" also stops running and paused downloads. */
    private fun confirmClear(all: Boolean) = DownloadDialogs.confirmClear(context, kit, downloads, all, { env.toast(it) }) { env.sidebar().renderBody() }

    private fun askNewLink(id: Long) = DownloadDialogs.askNewLink(context, kit, downloads, id, { env.toast(it) }) { env.sidebar().renderBody() }

    private fun chipText(r: DownloadController.Row): String {
        val t = io.github.mackweb.browser.engine.DownloadNotifier.threadChip(if (r.state.isActive) r.threads else 0)
        return if (t.isEmpty() || r.segs.size < 2) t else t + if (r.d.id in expanded) " \u25B4" else " \u25BE"
    }

    /** One downloads row: name, size and speed in tabular numerals, a progress bar, and the buttons that fit the state. Returns true while it is moving. */
    private fun row(into: LinearLayout, r: DownloadController.Row): Boolean {
        val d = r.d; val st = r.state; val http = d.kind == "http"
        val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(10), dp(10), dp(8)) }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(kit.icon("download", if (st == DownloadState.FAILED) kit.danger else kit.accent, 22), LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(d.name, 14f, kit.ink, false, 1))
        val statusView = kit.tnum(kit.text(statusText(r), 12f, if (st == DownloadState.FAILED) kit.danger else kit.mute, false, 1))
        col.addView(statusView)
        top.addView(col, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val chip = kit.badge(chipText(r)); chips[d.id] = chip; chip.visibility = if (chipText(r).isEmpty()) android.view.View.GONE else android.view.View.VISIBLE
        top.addView(chip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        row.addView(top)
        val canExpand = (st.isActive || st == DownloadState.PAUSED) && r.segs.size > 1 && r.total > 0
        if (canExpand) { row.isClickable = true; row.setOnClickListener { if (!expanded.add(d.id)) expanded.remove(d.id); env.sidebar().renderBody() } }
        var bar: ProgressBar? = null
        if (canExpand && d.id in expanded) {
            val sb = SegmentBar(context, kit.line, if (st == DownloadState.PAUSED) kit.mute else kit.accent).also { it.set(r.segs, r.total) }; segBars[d.id] = sb
            row.addView(sb, LayoutParams(LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(8) })
        } else if ((st.isActive || st == DownloadState.PAUSED) && r.total > 0) {
            bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000; progress = (r.done * 1000 / r.total).toInt().coerceIn(0, 1000); progressTintList = ColorStateList.valueOf(if (st == DownloadState.PAUSED) kit.mute else kit.accent)
            }
            row.addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(8) })
        }
        views[d.id] = statusView to bar
        val actions = LinearLayout(context).apply { gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        fun add(label: String, primary: Boolean = false, danger: Boolean = false, run: () -> Unit) =
            actions.addView(kit.smallButton(label, primary = primary, danger = danger) { run(); env.sidebar().renderBody() }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginStart = dp(8) })
        when (st) {
            DownloadState.COMPLETED -> { add("Open", primary = true) { downloads.open(d.id) }; add("Share") { downloads.share(d.id) }
                // Delete on a finished download also removes the saved file from the device, so it asks first.
                actions.addView(kit.smallButton("Delete", danger = true) {
                    StyledDialog.show(context, kit, "Delete this download?", "\"${d.name}\" will be removed from the list and the saved file will be deleted from your device.", positive = "Delete", danger = true) { downloads.delete(d.id); env.sidebar().renderBody() }
                }, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginStart = dp(8) }) }
            DownloadState.QUEUED, DownloadState.RUNNING -> { if (http) add("Pause", primary = true) { downloads.pause(d.id) }; add("Cancel", danger = true) { downloads.cancel(d.id) } }
            DownloadState.PAUSED -> { add("Resume", primary = true) { downloads.resume(d.id) }; add("Cancel", danger = true) { downloads.cancel(d.id) } }
            DownloadState.FAILED, DownloadState.CANCELED -> { if (r.linkExpired) add("Refresh link", primary = true) { askNewLink(d.id) }; if (http) add("Retry", primary = r.linkExpired.not()) { downloads.retry(d.id) }; add("Delete", danger = true) { downloads.delete(d.id) } }
        }
        row.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        into.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        return st.isActive
    }
}

class ScriptsPanel(private val env: PanelEnv, private val scripts: UserscriptStore) : SidebarPanel {
    override val id = "scripts"; override val label = "Scripts"; override val icon = "code"; override val searchHint: String? = "Search scripts"
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)

    override fun render(body: LinearLayout, query: String) {
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(4), 0, dp(8)) }
        head.addView(kit.text("Userscripts run in the page after it loads.", 12f, kit.mute), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(kit.smallButton("Add script", primary = true) { showAdd() })
        body.addView(head)
        val list = scripts.all().filter { k.matches(query, it.name, it.matches.joinToString(" ")) }
        if (list.isEmpty()) { k.emptyState(body, "code", if (query.isEmpty()) "No scripts yet" else "No matches", if (query.isEmpty()) "Add a userscript to change how a site looks or behaves. Chrome extensions are not supported." else "No script matches that search."); return }
        k.listCard(body, list) { sc ->
            val sw = Switch(context).apply { isChecked = sc.enabled; setOnCheckedChangeListener { _, on -> scripts.setEnabled(sc.id, on) } }
            val del = k.iconButton("trash", "Delete ${sc.name}", 32, kit.danger) { scripts.remove(sc.id); env.sidebar().renderBody() }
            val right = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; addView(sw); addView(del) }
            kit.row(kit.icon("code", kit.accent, 22), sc.name, sc.matches.joinToString(", "), right)
        }
    }

    private fun showAdd() {
        val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val name = EditText(context).apply { hint = "Name" ; setSingleLine() }
        val pats = EditText(context).apply { hint = "URL patterns, e.g. https://example.com/*"; setSingleLine() }
        val code = EditText(context).apply { hint = "JavaScript (max 20 KB)"; minLines = 5; gravity = Gravity.TOP; textSize = 12f; typeface = android.graphics.Typeface.MONOSPACE }
        form.addView(name); form.addView(pats); form.addView(code)
        lateinit var dialog: android.app.Dialog
        listOf(name, pats, code).forEach { it.setTextColor(kit.ink); it.setHintTextColor(kit.faint); it.background = kit.shape(android.graphics.Color.TRANSPARENT, kit.radius, kit.line); it.setPadding(dp(12), dp(10), dp(12), dp(10)) }
        form.removeAllViews()
        form.addView(name, LinearLayout.LayoutParams(-1, -2))
        form.addView(pats, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        form.addView(code, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        form.setPadding(0, 0, 0, 0)
        dialog = StyledDialog.show(context, kit, "Add userscript", content = form, positive = "Save", autoClose = false) {
            val err = scripts.add(name.text.toString(), pats.text.toString(), code.text.toString())
            if (err != null) env.toast(err) else { dialog.dismiss(); env.sidebar().renderBody() }
        }
    }
}
