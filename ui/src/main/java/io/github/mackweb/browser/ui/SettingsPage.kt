package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.mackweb.browser.shields.ShieldsMode

class FilterRow(val title: String, val source: String, val rules: Int?, val license: String, val active: Boolean, val note: String)

/** Everything the settings page reads or changes. Implemented by the browser view. */
interface SettingsHost {
    /** The single-column page moved to [fragment] (a section) or back to the list (null): the tab address follows. */
    fun sectionShown(fragment: String?) {}
    val profiles: ProfileRepository
    val sites: SiteStore
    val search: SearchBook
    var shieldsDefault: ShieldsMode
    /** "Allow sign-in & SSO scripts": the Google, Microsoft and Apple sign-in allowlist in the filter. */
    var ssoProtection: Boolean
    /** Measured WebAuthn (passkey) support of the installed WebView. */
    val webAuthnStatus: String
    val autofillStatus: String
    /** "Allow sign-in & SSO cookies": third-party cookies on sign-in and meeting origins even in Strict. */
    var ssoCookies: Boolean
    /** "Fetch site icons from an icon service when a site has none": off means only the site itself is contacted. */
    var iconService: Boolean
    /** Data Saver / Fast Browse: Save-Data header, lazy images, no autoplay. Default off. */
    var dataSaver: Boolean
    /** "Auto-update filter lists" (on by default). */
    var autoUpdateLists: Boolean
    /** One row per filter list: title, where the copy in use came from, rule count (null when not loaded) and whether it is active. */
    fun filterListRows(): List<FilterRow>
    /** "Last updated: ..." text for the filter lists. */
    fun filterLastUpdated(): String
    /** Runs a conditional download of every needed list off the UI thread; [done] gets a one-line result on the UI thread. */
    fun checkFilterUpdates(done: (String) -> Unit)
    /** Skip YouTube sponsor segments (SponsorBlock), default off. */
    var sponsorBlock: Boolean
    var sponsorCategories: Set<String>
    var themeChoice: ThemeChoice
    var styleChoice: LayoutStyle
    var materialYou: Boolean
    var addressBar: io.github.mackweb.browser.engine.AddressBarPosition
    var verticalTabs: Boolean
    var dockClearance: io.github.mackweb.browser.engine.DockClearance
    var hideSystemBars: Boolean
    var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode
    var desktopByDefault: Boolean
    val canSplit: Boolean
    val splitOn: Boolean
    fun setSplit(on: Boolean)
    fun layoutReadout(): String
    fun blockedToday(): Int
    fun filterEngineName(): String
    fun engineName(): String
    fun appVersion(): String
    fun downloadCount(): Int
    /** 0 = Auto (8 connections), otherwise 1, 4, 8 or 16. */
    var downloadThreads: Int
    var downloadMax: Int
    var downloadWifiOnly: Boolean
    /** Settings > Downloads > Ask where to save files (the "Choose where to download" dialog). */
    var downloadAskWhere: Boolean
    /** Where downloads go when the dialog is off: "Downloads", "Downloads/Mack" or the name of a chosen folder. */
    fun downloadFolderLabel(): String
    /** True while the phone (Touch) chrome is applied; with a narrow window it makes Settings a single column. */
    val touchChrome: Boolean
    /** Same as the top-right Monitor/Phone button. */
    fun toggleLayout()

    fun switchProfile(id: String)
    fun showAddProfile()
    fun editProfile(id: String)
    fun setProfileColor(id: String, color: Int)
    fun removeProfile(id: String)
    fun clearProfileData(id: String)
    val googleAvailable: Boolean
    fun signInProfile(id: String)
    fun signOutProfile(id: String)
    fun googleWebActive(id: String): Boolean
    fun connectGoogleWeb(id: String)
    fun disconnectGoogleWeb(id: String)
    /** Bookmark sync works for the active profile when it is signed in with Google. */
    val canSyncBookmarks: Boolean
    fun syncStatus(id: String): String
    fun syncBookmarks(done: (String) -> Unit)
    fun browseAsGuest()

    fun openDownloads()
    fun openAutofillSettings()
    fun confirmClearData()
    fun clearHistory()
    fun resetAppearance()
    fun resetSitePermissions()
    fun prompt(title: String, initial: String, ok: (String) -> Unit)
    fun openAbout()
    fun close()
}

/**
 * Full-page settings: a left rail (icons only when the window is narrow, measured against the rail itself) and a searchable content column.
 * The section list, wording and the card shapes follow the active layout style through [Kit].
 */
class SettingsPage(private val context: Context, private var kit: Kit, private val host: SettingsHost) {
    enum class Section(val label: String, val icon: String) {
        PROFILES("Profiles", "user"), SEARCH("Search engine", "search"), PRIVACY("Privacy & Shields", "shield"), APPEARANCE("Appearance & Layout", "palette"),
        DOWNLOADS("Downloads", "download"), PERMISSIONS("Site permissions", "lock"), PASSWORDS("Passwords & Autofill", "key"),
        RESET("Reset & Clear data", "reset"), ABOUT("About", "info")
    }

    private class Entry(val keywords: String, val build: () -> View)

    val root = FrameLayout(context).apply { visibility = View.GONE; setBackgroundColor(kit.surfaceCanvas); isClickable = true }
    private var section = Section.PROFILES
    private var query = ""
    private var rail: LinearLayout? = null
    private var content: LinearLayout? = null
    private var iconOnly = false
    private val nav = io.github.mackweb.browser.engine.SinglePaneNav()
    private var single = false
    private var header: LinearLayout? = null
    private fun wantsSingle() = io.github.mackweb.browser.engine.PhoneLayout.singleColumn(
        (if (root.width > 0) root.width else context.resources.displayMetrics.widthPixels) / context.resources.displayMetrics.density, host.touchChrome)

    /** Back inside the single-column flow goes from a category to the list; false when there is nothing to step back to. */
    fun onBack(): Boolean = isOpen && single && query.isEmpty() && nav.back().also { if (it) renderSingle() }
    val isOpen get() = root.visibility == View.VISIBLE

    init {
        root.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or2, _ ->
            val w = r - l
            if (isOpen && wantsSingle() != single) { build(); return@addOnLayoutChangeListener }
            if (single) return@addOnLayoutChangeListener
            val narrow = w < kit.dp(220) * 3.2f // the rail keeps its labels while the content column can still be 2.2x as wide
            if (isOpen && (narrow != iconOnly || (r - l) != (or2 - ol))) { iconOnly = narrow; renderRail() }
            if (isOpen) fitContent()
        }
    }

    fun restyle(k: Kit) { kit = k; root.setBackgroundColor(k.surfaceCanvas); if (isOpen) build() }

    fun open(s: Section? = null) {
        if (s != null) { section = s; nav.open(s.name) } else nav.reset()
        query = ""; root.visibility = View.VISIBLE; build()
    }
    fun close() { root.visibility = View.GONE; host.close() }
    fun refresh() { if (isOpen) renderContent() }

    private fun build() {
        root.removeAllViews()
        single = wantsSingle()
        if (single) { buildSingle(); return }
        val row = LinearLayout(context)
        rail = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(kit.dp(10), kit.dp(14), kit.dp(10), kit.dp(10)); setBackgroundColor(kit.surfaceChrome) }
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(rail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        row.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT))
        val right = FrameLayout(context)
        val sv = ScrollView(context).apply { isFillViewport = true; addView(FrameLayout(context).apply { addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }) }
        right.addView(sv)
        row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        root.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        iconOnly = root.width in 1 until (kit.dp(220) * 3.2f).toInt()
        renderRail(); renderContent()
    }

    // ---- single column (phone): a category list, then one category full width under a "back to Settings" header ----

    private fun buildSingle() {
        rail = null
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(kit.surfaceChrome); setPadding(kit.dp(6), 0, kit.dp(12), 0) }
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(56)))
        col.addView(View(context).apply { setBackgroundColor(kit.line) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
        col.addView(ScrollView(context).apply { isFillViewport = true; addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        renderSingle()
    }

    private fun renderSingle() {
        val h = header ?: return; val c = content ?: return
        val detail = nav.current?.let { n -> Section.entries.firstOrNull { it.name == n } }.takeIf { query.isEmpty() }
        if (detail != null) section = detail
        if (query.isEmpty()) host.sectionShown(nav.fragment)
        h.removeAllViews()
        val back = kit.icon(if (detail != null) "back" else "close", kit.ink, 22).apply {
            setPadding(kit.dp(13), kit.dp(13), kit.dp(13), kit.dp(13)); background = kit.ripple(null, kit.dp(24))
            contentDescription = if (detail != null) "Back to Settings" else "Close settings"
            setOnClickListener { if (detail != null) { nav.back(); renderSingle() } else close() }
        }
        h.addView(back, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        h.addView(kit.text(if (detail != null) "Settings  \u203A  ${detail.label}" else "Settings", if (detail != null) 17f else 20f, kit.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(kit.dp(4), 0, 0, 0) })
        c.removeAllViews()
        c.setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(28))
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (detail == null) {
            c.addView(kit.searchField("Search settings") { q -> query = q.trim(); renderSingleResults() }.also { sf -> (sf.getChildAt(1) as? android.widget.EditText)?.setText(query) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(48)).apply { bottomMargin = kit.dp(8) })
        }
        c.addView(results, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderSingleResults()
    }

    private fun renderSingleResults() {
        val box = results ?: return
        box.removeAllViews()
        val detail = nav.current != null && query.isEmpty()
        when {
            detail -> addCards(box, entries(section))
            query.isNotEmpty() -> renderResults()
            else -> {
                val card = kit.card()
                Section.entries.forEachIndexed { i, s ->
                    if (i > 0) card.addView(kit.hairline(56))
                    card.addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(16), 0, kit.dp(12), 0); contentDescription = s.label; isClickable = true; background = kit.ripple(null)
                        addView(kit.icon(s.icon, kit.accent, 22), LinearLayout.LayoutParams(kit.dp(22), kit.dp(22)))
                        addView(kit.text(s.label, 16f, kit.ink).apply { setPadding(kit.dp(16), 0, 0, 0) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        addView(kit.icon("forward", kit.faint, 18), LinearLayout.LayoutParams(kit.dp(18), kit.dp(18)))
                        setOnClickListener { nav.open(s.name); renderSingle() }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(56)))
                }
                box.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
    }

    private fun renderRail() {
        val r = rail ?: return
        r.removeAllViews()
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(4), 0, kit.dp(4), kit.dp(10)) }
        head.addView(kit.icon("close", kit.mute, 18).apply { setPadding(kit.dp(9), kit.dp(9), kit.dp(9), kit.dp(9)); background = kit.ripple(null, kit.dp(20)); contentDescription = "Close settings"; setOnClickListener { close() } }, LinearLayout.LayoutParams(kit.dp(40), kit.dp(40)))
        if (!iconOnly) head.addView(kit.text("Settings", 20f, kit.ink, true).apply { setPadding(kit.dp(6), 0, 0, 0) })
        r.addView(head)
        for (s in Section.entries) {
            val on = s == section && query.isEmpty()
            val item = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), 0, kit.dp(12), 0); contentDescription = s.label
                background = kit.ripple(if (on) kit.shape(kit.accentSoft, kit.radius) else null)
                setOnClickListener { section = s; query = ""; renderRail(); renderContent() }
            }
            item.addView(kit.icon(s.icon, if (on) kit.accent else kit.mute, 20), LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)))
            if (!iconOnly) item.addView(kit.text(s.label, 14f, if (on) kit.accent else kit.ink, on).apply { setPadding(kit.dp(12), 0, 0, 0) })
            r.addView(item, LinearLayout.LayoutParams(if (iconOnly) kit.dp(44) else kit.dp(220), kit.dp(44)).apply { bottomMargin = kit.dp(2) })
        }
        if (!iconOnly) r.layoutParams = (r.layoutParams as LinearLayout.LayoutParams)
    }

    private fun renderContent() {
        if (single) { renderSingle(); return }
        val c = content ?: return
        c.removeAllViews()
        c.setPadding(kit.dp(20), kit.dp(16), kit.dp(20), kit.dp(32))
        c.addView(kit.searchField("Search settings") { q -> query = q.trim(); renderResults() }.also { sf ->
            (sf.getChildAt(1) as? android.widget.EditText)?.setText(query)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(44)).apply { bottomMargin = kit.dp(4) })
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        c.addView(results, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        renderResults()
        fitContent()
    }

    /** The column is at most 720 dp but never wider than the pane beside the rail, so a narrow window cannot clip it on both sides. */
    private fun fitContent() {
        val c = content ?: return
        val pane = (c.parent as? View)?.width ?: 0
        val lp = c.layoutParams as? FrameLayout.LayoutParams ?: return
        val w = if (pane > 0) minOf(kit.dp(720), pane) else ViewGroup.LayoutParams.MATCH_PARENT
        if (lp.width != w) { lp.width = w; c.layoutParams = lp }
    }

    private var results: LinearLayout? = null

    private fun renderResults() {
        val box = results ?: return
        box.removeAllViews()
        if (query.isEmpty()) { box.addView(heading(section.label)); addCards(box, entries(section)); renderRail(); return }
        var any = false
        for (s in Section.entries) {
            val hit = entries(s).filter { (it.keywords + " " + s.label).contains(query, true) }
            if (hit.isNotEmpty()) { any = true; box.addView(kit.section(s.label)); addCards(box, hit) }
        }
        if (!any) box.addView(kit.empty("search", "Nothing matches \"$query\"", "Try a shorter word, like cookies, layout or camera."))
        renderRail()
    }

    private fun heading(t: String) = kit.text(t, 22f, kit.ink, true).apply { setPadding(kit.dp(4), kit.dp(14), kit.dp(4), kit.dp(10)) }

    private fun addCards(box: LinearLayout, list: List<Entry>) {
        val card = kit.card()
        list.forEachIndexed { i, e -> if (i > 0) card.addView(kit.hairline(12)); card.addView(e.build()) }
        box.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun note(t: String) = kit.text(t, 12.5f, kit.mute).apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(12)) }
    private fun block(title: String, body: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14))
        addView(kit.text(title, 14f, kit.ink, true).apply { setPadding(0, 0, 0, kit.dp(8)) }); addView(body)
    }
    private fun engineBadge(e: io.github.mackweb.browser.engine.SearchEngine, size: Int = 28) = kit.engineIcon(e, size)

    private fun searchEntries(): List<Entry> {
        val sb = host.search
        val list = ArrayList<Entry>()
        sb.all().forEach { e ->
            list += Entry("search engine default ${e.name} ${e.keyword}") {
                val on = e.id == sb.defaultId
                val trailing = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    if (!e.builtIn) {
                        addView(kit.smallButton("Edit") { editEngine(e) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(30)).apply { marginEnd = kit.dp(6) })
                        addView(kit.smallButton("Delete", danger = true) { sb.delete(e.id); refresh() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(30)).apply { marginEnd = kit.dp(6) })
                    }
                    if (on) addView(kit.icon("check", kit.accent, 20))
                }
                kit.row(engineBadge(e), e.name, "Type ${e.keyword} and a space in the address bar", trailing) { sb.defaultId = e.id; refresh() }
            }
        }
        list += Entry("add custom search engine keyword url") { kit.row(kit.icon("userAdd", kit.accent), "Add search engine", "Name, keyword such as @yt, and a query URL with %s", null) { editEngine(null) } }
        list += Entry("search suggestions autocomplete privacy") {
            kit.toggleRow("Search suggestions", "Off by default. When on, what you type in the address bar is sent to ${sb.default.name} to suggest searches.", sb.suggestions, { sb.suggestions = it }, kit.icon("search", kit.mute))
        }
        return list
    }

    private fun editEngine(e: io.github.mackweb.browser.engine.SearchEngine?) {
        val (n, nf) = kit.field("Name", e?.name.orEmpty(), "My engine")
        val (k, kf) = kit.field("Keyword", e?.keyword.orEmpty(), "@yt")
        val (u, uf) = kit.field("Query URL (use %s for the search)", e?.template.orEmpty(), "https://example.com/search?q=%s")
        val err = kit.text("", 12f, kit.danger)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(n); addView(k); addView(u); addView(err) }
        kit.sheet(if (e == null) "Add search engine" else "Edit search engine", body, "Save") {
            val m = host.search.save(e?.id, nf.text.toString(), kf.text.toString(), uf.text.toString())
            if (m != null) { err.text = m; false } else { refresh(); true }
        }.show()
    }

    /** The filter-list breakdown with its "Last updated" line and the manual check button. */
    private fun filterListsBlock(): View {
        val b = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        b.addView(kit.text("Filter lists", 14f, kit.ink, true))
        b.addView(kit.text(host.filterEngineName(), 12f, kit.mute).apply { setPadding(0, kit.dp(2), 0, kit.dp(6)) })
        host.filterListRows().forEach { r ->
            val rules = r.rules?.let { "%,d rules".format(it) } ?: "-"
            b.addView(kit.text("${if (r.active) "•" else "○"} ${r.title}  ·  ${r.source}  ·  $rules", 12f, if (r.active) kit.ink else kit.faint).apply { setPadding(0, kit.dp(2), 0, 0) })
        }
        val last = kit.text(host.filterLastUpdated(), 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, kit.dp(6)) }
        b.addView(last)
        b.addView(kit.smallButton("Check for filter updates now") {
            last.text = "Checking…"
            host.checkFilterUpdates { msg -> last.text = msg; refresh() }
        })
        return b.apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14)) }
    }

    private fun sponsorCategories(): View {
        val b = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        b.addView(kit.text("Skip these segments", 14f, kit.ink, true))
        val labels = mapOf("sponsor" to "Sponsors (always on)", "intro" to "Intros", "outro" to "Outros", "selfpromo" to "Self-promotion")
        for (c in io.github.mackweb.browser.engine.SponsorBlock.CATEGORIES) {
            val on = c in host.sponsorCategories
            val cb = android.widget.CheckBox(context).apply { text = labels[c]; isChecked = on; setTextColor(kit.ink); isEnabled = c != "sponsor"
                setOnCheckedChangeListener { _, v -> host.sponsorCategories = if (v) host.sponsorCategories + c else host.sponsorCategories - c } }
            b.addView(cb)
        }
        return b.apply { setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(14)) }
    }

    private fun chevron() = kit.icon("chevron", kit.faint, 16)

    private fun entries(s: Section): List<Entry> = when (s) {
        Section.PROFILES -> profileEntries()
        Section.SEARCH -> searchEntries()
        Section.PRIVACY -> listOf(
            Entry("block trackers ads default shields standard strict off") {
                block("Block trackers & ads", kit.segmented(ShieldsMode.entries.map { it.label }, host.shieldsDefault.ordinal) { host.shieldsDefault = ShieldsMode.entries[it]; refresh() }.also { }) .also { b ->
                    b.addView(kit.text(when (host.shieldsDefault) {
                        ShieldsMode.STANDARD -> "Blocks known ads and third-party trackers."
                        ShieldsMode.STRICT -> "Also blocks social widgets, session replay, tag managers and third-party cookies. Some sites may break."
                        ShieldsMode.MAXIMUM -> "Strict plus an aggressive tracker and telemetry list (HaGeZi Multi PRO). Can break rare trackers, link shorteners and some sites."
                        ShieldsMode.OFF -> "No blocking by default. You can still turn Shields on for a single site."
                    }, 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("sign-in sso cookies google microsoft apple login allow") { kit.toggleRow("Allow sign-in & SSO cookies", "Strict keeps third-party cookies on Google, Microsoft, Apple, Meet and Teams sign-in pages so you stay signed in", host.ssoCookies, { host.ssoCookies = it }, kit.icon("key", kit.accent)) },
            Entry("sign-in sso scripts protection allowlist one tap google microsoft apple") { kit.toggleRow("Sign-in protection", "Lets Sign in with Google, One Tap and Microsoft or Apple sign-in scripts through the blocker, in Standard and Strict", host.ssoProtection, { host.ssoProtection = it }, kit.icon("shield", kit.accent)) },
            Entry("site icons favicon icon service duckduckgo bookmarks fetch") { kit.toggleRow("Icon service fallback", "Bookmarks load icons from the site itself. When a site has none, only its host name is sent to DuckDuckGo's icon service. Off: never.", host.iconService, { host.iconService = it }, kit.icon("shield", kit.mute)) },
            Entry("data saver fast browse save-data lazy images autoplay video preload bandwidth") { kit.toggleRow("Data Saver / Fast Browse", "Sends Save-Data: on with page loads, stops video autoplay and preloading, and lazy-loads images a page adds late. Nothing is blocked. Applies from the next page load.", host.dataSaver, { host.dataSaver = it }, kit.icon("download", kit.mute)) },
            Entry("blocked today counter statistics") { kit.row(kit.icon("trackers", kit.accent), "${host.blockedToday()} blocked today", "Ads and trackers stopped on this device") },
            Entry("auto update filter lists easylist ublock uassets quick fixes download") {
                kit.toggleRow("Auto-update filter lists", "Downloads fresh EasyList, EasyPrivacy and uBlock filter lists over HTTPS from easylist.to, ublockorigin.github.io, filters.adtidy.org and (Maximum only) raw.githubusercontent.com, on Wi-Fi or other unmetered networks only. Quick fixes about every 10 hours, the rest every 4 days. The short list of the developer's other projects (one small file from raw.githubusercontent.com, about once a day) is refreshed with them unless you hid that section. Off: nothing is fetched and lists stay as they are.", host.autoUpdateLists, { host.autoUpdateLists = it }, kit.icon("shield", kit.accent))
            },
            Entry("filter lists easylist easyprivacy rules engine breakdown last updated check now") { filterListsBlock() },
            Entry("sponsorblock sponsor segments youtube skip") {
                kit.toggleRow("Skip YouTube sponsor segments (SponsorBlock)", "Off by default. When on, a YouTube video you watch sends the first 4 hex characters of its hashed id to sponsor.ajay.app (not the video id) to look up segments, and skips them with an Undo chip. Nothing is sent while this is off.", host.sponsorBlock, { host.sponsorBlock = it; refresh() }, kit.icon("check", kit.accent))
            },
            *(if (host.sponsorBlock) arrayOf(
                Entry("sponsorblock intro outro self promotion categories") { sponsorCategories() },
            ) else emptyArray()),
            Entry("global privacy control gpc") { kit.row(kit.icon("check", kit.accent), "Global Privacy Control", "Sent with page loads and shown to sites as navigator.globalPrivacyControl (not added to images, scripts and other sub-requests)") },
            Entry("https upgrade secure") { kit.row(kit.icon("check", kit.accent), "Upgrade to HTTPS", "http links open securely when the site supports it") },
            Entry("tracking parameters clean links utm") { kit.row(kit.icon("check", kit.accent), "Clean tracking links", "Removes utm_, fbclid, gclid and similar parameters") },
            Entry("safe browsing malware phishing") { kit.row(kit.icon("check", kit.accent), "Safe Browsing", "Warns about dangerous sites") },
        )
        Section.APPEARANCE -> listOf(
            Entry("start page classic material you new tab clock to-do bookmarks home") {
                block("Start page", kit.segmented(listOf("Classic", "Material You"), if (host.materialYou) 1 else 0) { host.materialYou = it == 1 }).also { b ->
                    b.addView(kit.text("Classic: the Mack start page with Privacy stats, Turbo and meetings. Material You: Material You New Tab \u00B7 local, offline (wavy clock, To-Do, bookmarks, Google apps, AI tools). It applies to every new tab and to the Start Pages that are open now. The same switch is in each Start Page's Customize menu.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("theme light dark system night mode appearance") {
                block("Theme", kit.segmented(ThemeChoice.entries.map { it.label }, host.themeChoice.ordinal) { host.themeChoice = ThemeChoice.entries[it] }).also { b ->
                    b.addView(kit.text("System follows your device. Light and Dark override it for the browser and for pages that support a dark theme.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("layout style macos windows chromeos bar_dock centered classic shelf theme") {
                block("Layout style", kit.segmented(listOf("Auto", "macOS", "Win 11", "Win 10", "ChromeOS"), host.styleChoice.ordinal) { host.styleChoice = LayoutStyle.entries[it]; refresh() }).also { b ->
                    b.addView(kit.text("Matches your MackDex desktop layout: macOS, Windows 11, Windows 10 or ChromeOS. Automatic follows MackDex when it launches the browser.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("address bar position bottom top phone touch thumb") {
                val seg = kit.segmented(io.github.mackweb.browser.engine.AddressBarPosition.entries.map { it.label }, host.addressBar.ordinal) { host.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.entries[it] }
                if (!host.touchChrome) { seg.alpha = 0.4f; seg.isEnabled = false; disableTree(seg) }   // greyed out and inert in the desktop layout
                block("Address bar position", seg).also { b ->
                    b.addView(kit.text("Split puts the address bar on top and five navigation buttons at the bottom. Bottom and Top keep one single bar. The desktop layout always keeps it on top.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                    if (!host.touchChrome) {
                        b.addView(kit.text("Applies to Portrait / Mobile mode only. The desktop layout always keeps the address bar on top.", 12f, kit.warn).apply { setPadding(0, kit.dp(8), 0, 0) })
                        b.addView(kit.smallButton("Switch to the phone layout") { host.toggleLayout(); refresh() })
                    }
                }
            },
            Entry("dock clearance mackdex bottom bar above dock phone navigation") {
                block("Bottom bar above the MackDex dock", kit.segmented(io.github.mackweb.browser.engine.DockClearance.entries.map { it.label }, host.dockClearance.ordinal) { host.dockClearance = io.github.mackweb.browser.engine.DockClearance.entries[it] }).also { b ->
                    b.addView(kit.text("The MackDex dock floats over the bottom edge of the screen. Automatic lifts the phone layout's bottom bar above it when the browser was started from MackDex; Above dock always does, Off never.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("bookmarks bar favorites toolbar show hide new tab ctrl shift b") {
                block("Bookmarks bar", kit.segmented(io.github.mackweb.browser.engine.BookmarksBarMode.entries.map { it.label }, host.bookmarksBar.ordinal) { host.bookmarksBar = io.github.mackweb.browser.engine.BookmarksBarMode.entries[it] }).also { b ->
                    b.addView(kit.text("A row of your bookmarks under the address bar in the desktop layout. Ctrl+Shift+B shows or hides it.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("full screen hide system navigation buttons status bar immersive") { kit.toggleRow("Full-screen", "Hide Android's navigation buttons and status bar. Swipe from the screen edge to show them for a moment.", host.hideSystemBars, { host.hideSystemBars = it }, kit.icon("fullscreen", kit.mute)) },
            Entry("vertical tabs") { kit.toggleRow("Vertical tabs", "Tabs down the left side in the desktop layout", host.verticalTabs, { host.verticalTabs = it }, kit.icon("tab", kit.mute)) },
            Entry("split view") { kit.toggleRow("Split view", if (host.canSplit) "Two pages side by side" else "Needs a wider window", host.splitOn, { host.setSplit(it) }, kit.icon("split", kit.mute)).apply { alpha = if (host.canSplit) 1f else .5f; isEnabled = host.canSplit } },
            Entry("desktop site user agent") { kit.toggleRow("Request desktop sites", "Automatic layout: portrait uses mobile sites, landscape desktop sites, switched on each rotation. Your toggle holds until the next rotation or restart.", host.desktopByDefault, { host.desktopByDefault = it }, kit.icon("layout", kit.mute)) },
            Entry("layout readout window size aspect pointer keyboard") {
                block("Layout readout", kit.text(host.layoutReadout(), 11.5f, kit.ink).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) })
            },
        )
        Section.DOWNLOADS -> listOf(
            Entry("download connections threads parallel segmented speed") {
                val opts = listOf("Auto 8\u00D7" to 0, "4\u00D7" to 4, "16\u00D7" to 16, "1\u00D7 Single" to 1)
                block("Connections per download", kit.segmented(opts.map { it.first }, opts.indexOfFirst { it.second == host.downloadThreads }.coerceAtLeast(0)) { host.downloadThreads = opts[it].second }).also { b ->
                    b.addView(kit.text("A server that allows byte ranges is downloaded over several connections at once and the idle ones take over the biggest remaining part. Servers that refuse (429/503) lower this by themselves. Single stream is used when a server has no ranges.", 12f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
                }
            },
            Entry("download at the same time concurrent queue") {
                block("Downloads at the same time", kit.segmented(listOf("1", "2", "3", "4"), host.downloadMax - 1) { host.downloadMax = it + 1 })
            },
            Entry("download wi-fi only wifi mobile data") { kit.toggleRow("Wi-Fi only", "Downloads wait until you are on Wi-Fi or Ethernet", host.downloadWifiOnly, { host.downloadWifiOnly = it }, kit.icon("download", kit.mute)) },
            Entry("ask where to save files choose download folder dialog") { kit.toggleRow("Ask where to save files", "Show \"Choose where to download\" before each download, to rename the file or pick another folder", host.downloadAskWhere, { host.downloadAskWhere = it }, kit.icon("download", kit.mute)) },
            Entry("downloads folder location") { kit.row(kit.icon("download", kit.mute), "Download location", host.downloadFolderLabel() + " on this device") },
            Entry("downloads list open") { kit.row(kit.icon("download", kit.mute), "Downloads", "${host.downloadCount()} items", chevron()) { host.openDownloads() } },
        )
        Section.PERMISSIONS -> permissionEntries()
        Section.PASSWORDS -> listOf(
            Entry("autofill service password manager") { kit.row(kit.icon("key", kit.mute), "Autofill service", "Choose the app that fills passwords and cards", chevron()) { host.openAutofillSettings() } },
            Entry("passkeys webauthn credential manager runtime") { kit.row(kit.icon("key", kit.accent), "Passkeys (WebAuthn)", host.webAuthnStatus) },
            Entry("android autofill service status") { kit.row(kit.icon("key", kit.accent), "Android autofill", host.autofillStatus) },
            Entry("webview support passkeys credential manager autofill honest") { block("What works in this browser", kit.text("• Android autofill: supported. The browser tells the autofill service when a sign-in form is submitted, so it can offer to save.\n• Passkeys and Credential Manager: depend on the installed Android System WebView. Where it exposes the WebAuthn bridge, passkeys work; where it does not, the page falls back to a password. This browser cannot add support the WebView lacks.\n• Web sign-in: your Google, Microsoft and Apple sessions stay inside each profile; connect them from the profile card.", 12.5f, kit.mute)) },
            Entry("passwords stored never") { note("Mack Web Browser never stores passwords. Sign-in forms work with your Android autofill service, such as Google, Bitwarden or 1Password.") },
        )
        Section.RESET -> listOf(
            Entry("clear browsing data cookies cache history") { kit.row(kit.icon("trash", kit.danger), "Clear browsing data", "Cookies, site data and cache in every profile, plus history", kit.smallButton("Clear", danger = true) { host.confirmClearData() }) },
            Entry("history clear") { kit.row(kit.icon("history", kit.mute), "Clear history", "For the current profile", kit.smallButton("Clear", danger = true) { host.clearHistory() }) },
            Entry("reset appearance layout vertical tabs style") { kit.row(kit.icon("layout", kit.mute), "Reset appearance", "Automatic layout, horizontal tabs", kit.smallButton("Reset") { host.resetAppearance(); refresh() }) },
            Entry("reset site permissions camera microphone location popups") { kit.row(kit.icon("lock", kit.mute), "Reset site permissions", "Forget every saved site choice", kit.smallButton("Reset", danger = true) { host.resetSitePermissions(); refresh() }) },
        )
        Section.ABOUT -> listOf(
            Entry("version") { kit.row(kit.icon("info", kit.accent), "Mack Web Browser", "Version ${host.appVersion()} · GPL-3") },
            Entry("about support heart donate star discord feedback contact credits developer") { kit.row(kit.icon("heart", kit.heart), "About & Support", "The developer, ways to help, contact and credits", chevron()) { host.openAbout() } },
            Entry("engine webview chromium") { kit.row(kit.icon("tools", kit.mute), "Engine", host.engineName()) },
            Entry("filter lists adblock rust easylist") { kit.row(kit.icon("shield", kit.mute), "Filter engine", host.filterEngineName()) },
            Entry("webview limits x-requested-with header known") {
                block("Known WebView limit", kit.text("Android System WebView adds an X-Requested-With header carrying this app's id to requests. WebView 159 has no switch to remove it; the browser turns it off automatically on WebViews that support doing so.", 12.5f, kit.mute))
            },
            Entry("licenses credits smart dock mozilla brave easylist") {
                block("Credits", kit.text("Companion to MackDex, itself based on Smart Dock (axel358, GPL-3). Ad blocking uses brave/adblock-rust (MPL-2.0) with EasyList and EasyPrivacy (CC BY-SA 3.0).", 12.5f, kit.mute))
            },
        )
    }

    private fun profileEntries(): List<Entry> {
        val out = ArrayList<Entry>()
        out += Entry("add new profile") {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(4), 0, kit.dp(4), kit.dp(8)) }
            row.addView(kit.text("Each profile keeps its own cookies, logins, history, bookmarks, tabs and Shields modes. Google is the only account that signs a profile in; Sync stores bookmarks in a private folder of your own Google Drive.", 12.5f, kit.mute), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(kit.smallButton("+ Add profile", primary = true) { host.showAddProfile() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(36)).apply { marginStart = kit.dp(12) })
            row
        }
        for (p in host.profiles.all()) out += Entry("profile ${p.name} ${p.account?.email.orEmpty()} google sign in out rename color clear delete switch sync") {
            val active = host.profiles.activeId == p.id && !host.profiles.isGuest
            val acct = p.account
            val box = kit.card()
            box.addView(kit.row(kit.profileAvatar(p.name, p.color, host.profiles.avatarFile(p.id), 40, if (acct != null) p.color else 0), p.name,
                if (acct != null) "Google \u00b7 ${acct.email}" else "Local profile",
                if (active) kit.badge("Active", kit.accent, kit.accentSoft) else null))
            // colour dots: tapping one changes the profile colour at once
            box.addView(LinearLayout(context).apply { setPadding(kit.dp(12), 0, kit.dp(12), kit.dp(10)); addView(ProfileDialogs.colorDots(context, kit, p.color) { c -> host.setProfileColor(p.id, c); refresh() }) })
            box.addView(kit.hairline(12))
            // Google account (the profile's identity)
            if (acct != null) box.addView(kit.row(kit.icon("user", kit.ok), "Google account connected", acct.displayName.ifBlank { acct.email }, kit.smallButton("Sign out", danger = true) { host.signOutProfile(p.id); refresh() }))
            else box.addView(kit.row(kit.icon("user", kit.mute), "Not signed in", if (host.googleAvailable) "Sign in to show your Google name and photo" else "Google sign-in is not set up in this build",
                kit.smallButton("Sign in with Google", primary = true) { host.signInProfile(p.id) }))
            if (active && host.canSyncBookmarks) box.addView(kit.row(kit.icon("reset", kit.ink), "Sync bookmarks and shortcuts", host.syncStatus(p.id), kit.smallButton("Sync now", primary = true) { host.syncBookmarks { refresh() } }))
            // Google on the web (cookie jar of this profile only): subtle, optional
            val web = host.googleWebActive(p.id)
            box.addView(kit.row(kit.icon("meet", kit.faint, 20), if (web) "Google on the web: signed in" else "Google on the web (Meet, Gmail, Maps)", if (web) "Stays in this profile only" else "Optional \u00b7 opens Google\u2019s sign-in page in this profile",
                if (web) kit.smallButton("Disconnect", danger = true) { host.disconnectGoogleWeb(p.id); refresh() } else kit.smallButton("Sign in") { host.connectGoogleWeb(p.id) }))
            box.addView(kit.hairline(12))
            val acts = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(10)) }
            fun add(v: View) { acts.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(34)).apply { marginEnd = kit.dp(6) }) }
            if (!active) add(kit.smallButton("Switch", primary = true) { host.switchProfile(p.id); refresh() })
            add(kit.smallButton("Rename") { host.editProfile(p.id) })
            add(kit.smallButton("Clear data", danger = true) { host.clearProfileData(p.id) })
            add(kit.smallButton("Delete", danger = true) { host.removeProfile(p.id) }.apply { if (!host.profiles.canRemove(p.id)) alpha = .4f })
            box.addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(acts) })
            box
        }
        out += Entry("guest browse as guest ephemeral private") { kit.row(kit.icon("guest", kit.mute), "Browse as guest", "Nothing is kept when you leave the guest session", chevron()) { host.browseAsGuest() } }
        return out
    }

    private fun permissionEntries(): List<Entry> {
        val out = ArrayList<Entry>()
        out += Entry("defaults ask camera microphone location popups") { note("Camera and microphone ask each time. Location and pop-ups stay blocked until you allow them for a site. Choices made from a site's lock icon are listed here.") }
        val hosts = host.sites.hosts()
        if (hosts.isEmpty()) out += Entry("no sites saved") { kit.empty("lock", "No saved site choices", "When you allow or block something for a site, it shows up here.") }
        for (h in hosts) out += Entry("site $h permissions") {
            val c = host.sites.choices(h)
            fun lab(k: String, name: String) = c[k]?.let { v -> "$name ${Perm.entries.firstOrNull { it.name == v }?.label?.lowercase() ?: v.lowercase()}" }
            val desktop = c["desktop"]?.let { if (it == "ON") "desktop site" else "mobile site" }
            val summary = listOfNotNull(lab(SiteStore.CAMERA, "Camera"), lab(SiteStore.MIC, "Mic"), lab(SiteStore.LOCATION, "Location"), lab(SiteStore.POPUPS, "Pop-ups"), desktop).joinToString(" · ")
            kit.row(kit.siteIcon(h, 30), h, summary, kit.smallButton("Reset") { host.sites.clearHost(h); refresh() })
        }
        return out
    }
}

/** Makes a view and all its children ignore touches (used to grey out a setting that does not apply right now). */
private fun disableTree(v: android.view.View) {
    v.isEnabled = false; v.isClickable = false
    (v as? android.view.ViewGroup)?.let { g -> for (i in 0 until g.childCount) disableTree(g.getChildAt(i)) }
}
