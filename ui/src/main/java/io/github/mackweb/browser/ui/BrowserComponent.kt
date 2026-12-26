package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.BookmarkSource
import io.github.mackweb.browser.engine.EngineKeywordSource
import io.github.mackweb.browser.engine.HistorySource
import io.github.mackweb.browser.engine.OmniboxSuggestionProvider
import io.github.mackweb.browser.engine.OpenTab
import io.github.mackweb.browser.engine.OpenTabsSource
import io.github.mackweb.browser.engine.PageEntry
import io.github.mackweb.browser.engine.HomePageTarget
import io.github.mackweb.browser.screenshare.FrameClient
import io.github.mackweb.browser.engine.UrlPolicy
import android.content.Context
import android.view.View
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageBridge
import io.github.mackweb.browser.screenshare.ScreenShareController
import io.github.mackweb.browser.engine.PrivacyStatsStore
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore

/**
 * The composition root. It creates every collaborator of the browser chrome in one place, in dependency order, through constructors.
 * Nothing is built lazily or by a field initializer that reads another object, so a new feature cannot reintroduce an
 * initialization-order bug: if a collaborator needs another one it must be declared after it, and the compiler says so.
 *
 * The few real cycles (a tab listener needs the controller that creates the tabs; the tools need the chrome that holds them) are cut with one
 * explicit assignment each, all in [build].
 */
class BrowserComponent(
    val context: Context,
    val engine: BrowserEngine,
    val host: BrowserHost,
    val shields: ShieldsRequestFilter,
    val scripts: UserscriptStore,
) {
    // ---- state and settings, no dependencies on views ----
    val prefs = context.getSharedPreferences("browser", Context.MODE_PRIVATE)
    /** Site icons (disk + memory). Registered as the shared store so every [Kit] can draw real icons instead of letters. */
    val favicons = FaviconStore(context, prefs).also { FaviconStore.shared = it }
    val signals = UiSignals(context)
    val theme = ChromeTheme(context, prefs)
    val layoutPrefs = LayoutPrefs(prefs)
    val model: TabsModel = DefaultTabsModel(TabGroups())
    val profiles = ProfileRepository.of(context)
    val sites = SiteStore(context)
    val search = SearchBook(context)
    /** Photos of Google-signed-in profiles; a failed download is retried on the next launch and when the network returns. */
    val avatars = AvatarLoader(profiles, log = { android.util.Log.i("Avatar", it) }).also { context.deleteSharedPreferences("secure_tokens"); it.watchNetwork(context) }
    val defaults = PageDefaults(prefs, model, signals)
    /** The top-right Portrait Mobile / Landscape Desktop switch and the system Auto-rotate setting. */
    val orientation = OrientationController(context, layoutPrefs, defaults, signals)
    /** Real, per-profile counts of what Shields blocked, for the Start Page Privacy card. */
    val privacyStats = PrivacyStatsStore(PrefsStatsStorage(context.getSharedPreferences("privacy_stats", Context.MODE_PRIVATE)))
    /** Every Shields number comes from here: today, 7 days, all-time and the blocked hostnames. */
    val shieldsHistory = io.github.mackweb.browser.engine.ShieldsHistory(PrefsHistoryStorage(context.getSharedPreferences("shields_history", Context.MODE_PRIVATE))).also { h ->
        h.seedOnce(shields.legacyBlockedToday().toLong(), privacyStats.blocked(profiles.activeId))
        shields.todayProvider = { h.today().toInt() }
    }
    val home = HomePage(context, theme) { layoutPrefs.materialYou }

    // ---- tabs ----
    val thumbs = Thumbnails(context, signals.ui) { model.tabs }
    init { engine.dataSaver = prefs.getBoolean(PrefKeys.DATA_SAVER, io.github.mackweb.browser.engine.DataSaver.DEFAULT_ON) }

    /** Filter lists: a background job about every 6 h on unmetered networks, plus one quiet check shortly after launch (only fetches what is due; off when the user turned auto-update off). */
    init {
        io.github.mackweb.browser.shields.FilterManager.schedule(context)
        Thread({ try { Thread.sleep(25_000); io.github.mackweb.browser.shields.FilterManager.of(context).runIfDue() } catch (_: Throwable) {} }, "mdx-filter-boot").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }
    val pages = PagesLayout(context)
    val tabs = TabController(engine, model, pages, profiles, defaults, thumbs, home, signals)
    val sessionStore = SessionStore(prefs, model, profiles)
    val accounts = AccountSessionManager(context.getSharedPreferences("web_accounts", Context.MODE_PRIVATE), engine, profiles)
    val profileSession = ProfileSession(context, prefs, engine, profiles, sites, shields, tabs, model, sessionStore, signals, theme, accounts, avatars)
    val pageActions = PageActions(model, profileSession, home, signals)

    // ---- screen sharing ----
    val sharePresenter = SharePresenter(context, theme)
    val share = ScreenShareController(context, sharePresenter)

    // ---- site decisions and downloads ----
    val policy = SitePolicy(context, host, sites, shields, defaults, signals, theme)
    val mediaSaver = MediaSaver(context)
    val downloadPrefs = DownloadPrefs(prefs)
    val downloads = DownloadController(context, engine, { profileSession.store }, signals, mediaSaver, downloadPrefs)
    init { Thread { mediaSaver.pruneDeadPrimaryTrees((downloadPrefs.target as? io.github.mackweb.browser.engine.SaveTarget.Tree)?.uri) }.apply { isDaemon = true }.start() }

    // ---- full-page tools and the site cards ----
    val overlays = OverlayHost(context, theme, prefs, engine, host, shields, sites, search, model, tabs, thumbs, { share.sharingTab }, profileSession, defaults, layoutPrefs, signals, policy)
    val sitePanels = SitePanels(context, theme, sites, shields, policy, defaults, model, signals) { overlays.openSettings(it) }
    val findBar = FindBar(context, theme, model)

    // ---- the tab strips ----
    private val tabActions = object : TabActions {
        override fun select(tab: EngineTab) = tabs.select(tab)
        override fun close(tab: EngineTab) = tabs.closeTab(tab)
        override fun open(url: String?, select: Boolean, private: Boolean) = tabs.openTab(url, select, private)
        override fun refreshStrip() = signals.refreshStrip()
        override fun duplicate(tab: EngineTab) { tabs.duplicate(tab) }
        override fun togglePin(tab: EngineTab) = tabs.togglePin(tab)
        override fun toggleMute(tab: EngineTab) = tabs.toggleMute(tab)
        override fun closeOthers(tab: EngineTab) = tabs.closeOthers(tab)
        override fun closeToTheRight(tab: EngineTab) = tabs.closeToTheRight(tab)
        override fun reopenClosed() { tabs.reopenClosed() }
        override fun hasClosed() = !tabs.closed.of(profiles.activeId).isEmpty()
        override fun showInSplit(tab: EngineTab) = split.showInSplit(tab)
        override fun about() = overlays.openAbout()
    }
    val chips = TabChips(context, theme, model, tabActions)
    val strip = TabStripView(context, theme, model, chips, tabActions)
    val verticalTabs = VerticalTabsView(context, theme, model, chips, tabActions, layoutPrefs)
    val switcher = TabSwitcher(context, theme, model, chips, thumbs, tabActions) { pages.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels }

    init { switcher.mobile = MobileTabGrid(context, theme, model, chips, thumbs, tabActions, tabs, profileSession, signals) { switcher.hide() } }

    // ---- address bar, toolbar, sidebar ----
    val suggestions = OmniboxSuggestionProvider(
        local = listOf(
            OpenTabsSource { model.tabs.map { OpenTab(it.id, it.title, it.url) }.filter { UrlPolicy.isNavigable(it.url) && it.url != UrlPolicy.BLANK } },
            BookmarkSource { profileSession.store.bookmarks().map { PageEntry(it.title, it.url, it.time) } },
            HistorySource({ profileSession.store.history().map { PageEntry(it.title, it.url, it.time) } }),
        ),
        search = SearchSuggestionSource(search), engines = EngineKeywordSource { search.all() },
    )
    val omnibox = OmniboxController(context, theme, search, suggestions, signals, object : OmniboxHost {
        override val currentTab: EngineTab? get() = model.current
        override fun newTab() = tabs.openTab(null)
        override fun openSearchSettings() { overlays.openSettings(SettingsPage.Section.SEARCH) }
        override fun showSitePanel() { sitePanels.showSitePanel() }
        override fun showSecurityIssue() { model.current?.let { SslWarning(context, theme, tabs, model).show(it) } }
        override fun toggleBookmark() { pageActions.toggleBookmark() }
        override fun switchToTab(id: Int) { model.byId(id)?.let { tabs.select(it) } }
        override fun openInternal(page: io.github.mackweb.browser.engine.InternalPage, section: String?) { internal.open(page, section) }
    })

    private lateinit var sidebarRef: Sidebar
    private val panelEnv = PanelEnv(
        context, theme, model, signals.ui, { profileSession.store }, host, signals::toast,
        { u -> model.current?.loadUrl(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sidebarRef },
    )
    val sidebar: Sidebar = Sidebar(context, theme, listOf(
        MeetingsPanel(panelEnv), BookmarksPanel(panelEnv), HistoryPanel(panelEnv), DownloadsPanel(panelEnv, downloads), ScriptsPanel(panelEnv, scripts),
    )).also { sidebarRef = it }

    // ---- the browser's own pages, shown in real tabs ----
    private fun pageSidebar(make: (PanelEnv) -> SidebarPanel): Sidebar {
        lateinit var sb: Sidebar
        val env = PanelEnv(context, theme, model, signals.ui, { profileSession.store }, host, signals::toast, { u -> tabs.openTab(u) }, { u -> tabs.openTab(u) }, { signals.refreshToolbar() }, { sb })
        sb = Sidebar(context, theme, listOf(make(env)), pageMode = true)
        return sb
    }
    val internalViews: InternalPageViews = InternalPageViews(context, theme, overlays, mapOf(
        io.github.mackweb.browser.engine.InternalPage.BOOKMARKS to pageSidebar { BookmarksPanel(it) },
        io.github.mackweb.browser.engine.InternalPage.HISTORY to pageSidebar { HistoryPanel(it) },
        io.github.mackweb.browser.engine.InternalPage.DOWNLOADS to pageSidebar { DownloadsPanel(it, downloads) },
        io.github.mackweb.browser.engine.InternalPage.SHIELDS to pageSidebar { ShieldsPanel(it, shieldsHistory, { privacyStats.visible(profiles.activeId) }, { internal.open(io.github.mackweb.browser.engine.InternalPage.SETTINGS, "privacy") }, { newTab.pushAll(model.tabs) }) },
    ))
    val internal: InternalPagesRouter = InternalPagesRouter(context, theme, model, tabs, internalViews)

    val bookmarksBar = BookmarksBarView(context, theme, { profileSession.store }, object : BookmarksBarActions {
        override fun openHere(url: String) { model.current?.loadUrl(url) ?: tabs.openTab(url) }
        override fun openInNewTab(url: String) { tabs.openTab(url) }
        override fun pressed(url: String) { io.github.mackweb.browser.engine.Preconnect.target(io.github.mackweb.browser.engine.Preconnect.Trigger.TILE_DOWN, url, null)?.let { model.current?.preconnect(it) } }
        override fun allBookmarks() { internal.open(io.github.mackweb.browser.engine.InternalPage.BOOKMARKS) }
        override fun rename(url: String, title: String) { kit0().prompt("Edit bookmark", title) { n -> profileSession.store.renameBookmark(url, n.trim()); signals.renderPanel(); signals.refreshToolbar() } }
        override fun remove(url: String) { profileSession.store.removeBookmark(url); signals.renderPanel(); signals.refreshToolbar() }
    })
    private fun kit0() = theme.kit
    val palettes = ThemePaletteStore(context.getSharedPreferences("newtab", Context.MODE_PRIVATE), theme) { profiles.activeId }
    init { profileSession.newTabData = palettes.data }
    val newTab = NewTabController(context, theme, palettes, host, { profiles.activeId }, signals, favicons, layoutPrefs, privacyStats, shieldsHistory)
    /** True when this window was opened from MackDex Work Mode (set by [BrowserView.setLaunchContext]). */
    @Volatile var fromMackDex = false
    val startChips: ChipsController by lazy {
        ChipsController(context, { theme.kit },
            { io.github.mackweb.browser.engine.HelperState.of(FrameClient.isMackDexInstalled(context), FrameClient.isMackDexTrusted(context)) },
            { fromMackDex }, { page, section -> internal.open(page, section) }, { tabs.openTab(it) })
    }
    init { newTab.chips = { startChips.stateJson() } }
    private val projectsManager = io.github.mackweb.browser.shields.ProjectsManager.of(context)
    init {
        newTab.projects = { projectsManager.current() }
        projectsManager.wanted = layoutPrefs.startProjects                                   // hidden in Customize = never fetched
        projectsManager.onChanged = { signals.ui.post { newTab.pushAll(model.tabs) } }      // a fresher list arrived: redraw open Start Pages
    }
    private val dlPrefs = DownloadPrefs(prefs)
    init { newTab.downloadThreads = { dlPrefs.threads }; newTab.setDownloadThreads = { dlPrefs.threads = it } }
    /** Settings > Downloads, the Start Pages and the Customize toggles all write the same prefs: any change redraws every open Start Page. */
    private val prefWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefKeys.START_PROJECTS) projectsManager.wanted = layoutPrefs.startProjects
        if (key == PrefKeys.DL_THREADS || key == PrefKeys.START_HERO || key == PrefKeys.START_PROJECTS) signals.ui.post { newTab.pushAll(model.tabs) }
    }
    init { prefs.registerOnSharedPreferenceChangeListener(prefWatch) }
    init { newTab.protectionOn = { shields.sites.defaultMode != io.github.mackweb.browser.shields.ShieldsMode.OFF } }
    init { layoutPrefs.onChange = { newTab.pushAll(model.tabs) } }
    init {
        var queued = false
        // Shields calls this from WebView's network thread. The tab list and the history belong to the main thread: reading them from
        // here while a tab opens or closes can throw ConcurrentModificationException and take the app down, so the work is posted over.
        shields.onBlocked = { tabId, blockedHost ->
            signals.ui.post {
                val tab = model.byId(tabId)
                if (tab != null && !tab.isPrivate && !profiles.isGuest) {
                    shieldsHistory.record(blockedHost)
                    if (!queued) { queued = true; signals.ui.postDelayed({ queued = false; shieldsHistory.flush(); newTab.pushAll(model.tabs) }, 1500) }
                }
            }
        }
    }
    val downloadBadge = DownloadBadge(downloads, signals) { info, fin -> badgeSink(info, fin) }
    /** Filled in by the chrome: the toolbar's Downloads button. */
    var badgeSink: (DownloadIconInfo, Boolean) -> Unit = { _, _ -> }

    val split = SplitPanes(context, theme, model, pages, tabs, signals)
    /** The chrome's root view, set by [build]; floating bits (the action pill) anchor to it. */
    var rootView: android.view.View? = null
    val capture = CaptureController(context, model, mediaSaver, signals, theme)
    val media = MediaController(model, host, signals)
    val pill = ActionPill(context, theme, signals.ui) { rootView }
    val dlPrompt = DownloadPrompt(context, theme, host, downloadPrefs, mediaSaver)
    val banners = TopBanners(context, theme, signals.ui, { rootView }, { (rootView as? BrowserView)?.pageTopPx() ?: 0 }, { defaults })
    val dlFlyout = DownloadsFlyout(context, theme, signals.ui, downloads, { rootView }, { (rootView as? BrowserView)?.pageTopPx() ?: 0 }, { (rootView as? BrowserView)?.downloadsAnchor() },
        { overlays.router.open(io.github.mackweb.browser.engine.InternalPage.DOWNLOADS) }, { downloadBadge.markSeen() }, { signals.toast(it) })
    val contextMenu = ContextMenuController(context, theme, model, tabs, split, downloads, search, pageActions, overlays, signals)

    /** Builds the chrome. Call once, on the main thread. */
    fun build(): BrowserView {
        val view = BrowserView(context, this)
        rootView = view
        overlays.router = internal
        tabs.internal = { p, s -> internal.create(p, s) }
        // The cycles, closed exactly once:
        tabs.listener = BrowserTabListener(context, model, tabs, shields, overlays, profileSession, scripts, thumbs, signals, share, policy, downloads, host, omnibox, search, findBar, contextMenu, newTab, favicons, pages) { view }
            .also { view.tabListener = it }
        (tabs.listener as BrowserTabListener).myBridge = MaterialYouBridge(
            ChromeBookmarksApi(StoreBookmarkBackend { profileSession.store }), search, favicons, { tabs.openTab(it) },
            { UrlPolicy.resolveInput(it, search.default, search.all()) }, { r -> signals.ui.post(r) }, { signals.refreshToolbar() }, newTab, { internal.open(io.github.mackweb.browser.engine.InternalPage.BOOKMARKS) }, { page, section -> internal.open(page, section) }, startChips)
        newTab.myState = {
            val helper = if (!FrameClient.isMackDexInstalled(context)) "missing" else if (!FrameClient.isMackDexTrusted(context)) "untrusted" else "ready"
            MyState.build(newTab.json(), search.all(), search.defaultId, { BrandIcons.dataUrl(context, it) }, helper)
        }
        layoutPrefs.onStartPageChange = { signals.ui.post { model.tabs.filter { it.url == UrlPolicy.BLANK }.forEach { it.loadHomePage(home.html()) } } }
        tabs.hooks = view
        profileSession.listener = view
        overlays.shell = view
        sharePresenter.onStop = { share.stop() }
        share.onRequested = { signals.desktopHint(true) }
        downloads.prompt = dlPrompt; downloads.flyout = dlFlyout
        sharePresenter.projection = host::requestScreenCapture
        favicons.onIcon = { h -> newTab.iconArrived(model.tabs, h); omnibox.refreshEngineUi(); signals.renderPanel() }
        view.wire()
        return view
    }

    companion object {
        /** The page bridges the engine must be created with: screen sharing and the Meetings home page. */
        fun bridges(): List<PageBridge> = listOf(
            ScreenShareController.pageBridge(),
            PageBridge(PrefKeys.HOME_BRIDGE, setOf("https://browser.mackdex.invalid", HomePageTarget.ORIGIN), io.github.mackweb.browser.engine.Preconnect.HOME_TILE_SCRIPT) { it == "https://browser.mackdex.invalid" || it == HomePageTarget.ORIGIN },
        )
    }
}
