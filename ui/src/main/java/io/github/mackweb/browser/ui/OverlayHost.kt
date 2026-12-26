package io.github.mackweb.browser.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.edit
import io.github.mackweb.browser.engine.BrowserEngine
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.shields.ShieldsMode
import io.github.mackweb.browser.shields.ShieldsRequestFilter

/** What the full-page tools need from the chrome that holds them. Implemented by [BrowserView]; set once by the composition root. */
interface ShellOps {
    val canSplit: Boolean
    val splitOn: Boolean
    fun toggleSplit()
    fun layoutReadout(): String
    fun applyLayout()
    /** The top-right switch: phone layout <-> desktop layout. */
    fun toggleOrientation()
    fun showPanel(id: String)
    /** Hides the sidebar and the tab grid (a full page is about to cover them). */
    fun hideTransients()
    fun confirmClearData()
    fun focusPage()
    /** Full-screen video from a page: [view] fills the window until [hideCustomView]. */
    fun showCustomView(view: View, onHidden: () -> Unit)
    fun hideCustomView(callEngine: Boolean)
}

/**
 * The full-page and docked tools: Settings, About & Support, Developer tools, device mode, task manager, first-run tour and the
 * coordinates tool. It owns each tool and the host adapters they need, so the chrome only has to add their views and ask them to close.
 */
class OverlayHost(
    private val context: Context, private val theme: ChromeTheme, private val prefs: SharedPreferences,
    private val engine: BrowserEngine, private val host: BrowserHost, private val shields: ShieldsRequestFilter, private val sites: SiteStore,
    private val search: SearchBook, private val model: TabsModel, private val tabs: TabController, private val thumbs: Thumbnails,
    private val sharingTab: () -> EngineTab?, private val session: ProfileSession, private val defaults: PageDefaults,
    private val layoutPrefs: LayoutPrefs, private val signals: UiSignals, private val policy: SitePolicy,
) {
    /** "Open in another app?" for tel:, upi:, intent: ... links (see [ExternalLinkPrompt]). */
    val externalLinks = ExternalLinkPrompt(context, { theme.kit }, { signals.toast(it) })
    /** Set once in the composition root, after the chrome exists. */
    lateinit var shell: ShellOps
    /** Opens the browser's own pages as tabs. Set once in the composition root. */
    lateinit var router: InternalPagesRouter
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    private val current get() = model.current
    var dockInset = 0
        private set
    var dockSide = 0
        private set

    private fun appVersion() = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }

    val coordTool = CoordTool(context, kit, object : CoordHost {
        override val currentTab: EngineTab? get() = current
        override fun hasLocationPermission() = host.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        override fun requestLocationPermission(done: (Boolean) -> Unit) = host.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), done)
        override fun openUrl(url: String) { tabs.openTab(url) }
    })

    val devTools: DevTools = DevTools(context, kit, object : DevHost {
        override val currentTab: EngineTab? get() = current
        override var remoteDebugging: Boolean
            get() = engine.remoteDebugging
            set(v) { engine.remoteDebugging = v }
        override fun close() { model.tabs.forEach { it.setRequestLogging(false) }; current?.view?.requestFocus() }
        override fun tabCounts() = Triple(model.size, model.tabs.count { !it.isSleeping }, thumbs.sizeBytes.toLong())
        override fun sleepInactive(): Int {
            var n = 0
            model.tabs.toList().forEach { t -> if (t !== current && t !== model.split && t !== sharingTab() && !t.isSleeping) { t.sleep(); n++ } }
            signals.refreshStrip(); return n
        }
        override fun trimCache() { thumbs.evictAll(); System.gc() }
        override fun shieldsLabel(host: String) = shields.sites.modeFor(host).label
        override fun permissionsLabel(host: String): String {
            val p = listOf("Camera" to SiteStore.CAMERA to Perm.ASK, "Microphone" to SiteStore.MIC to Perm.ASK, "Location" to SiteStore.LOCATION to Perm.BLOCK, "Popups" to SiteStore.POPUPS to Perm.BLOCK)
            return p.joinToString(" · ") { (a, d) -> "${a.first} ${sites.perm(host, a.second, d, current?.isPrivate == true).name.lowercase()}" }
        }
        override fun docked(inset: Int, side: Int) { if (inset >= 0) { dockInset = inset; dockSide = side }; signals.applyPagesFrame() }
        override fun toggleDeviceMode() { deviceMode.toggle() }
    })

    val deviceMode: DeviceMode = DeviceMode(context, kit, { devTools.ctx }, { current }, { signals.applyPagesFrame() })

    val onboarding: Onboarding = Onboarding(context, kit, object : OnboardingHost {
        override var desktopDefault: Boolean
            get() = defaults.desktopMode
            set(v) { defaults.setDesktopMode(v) }
        override var shieldsDefault: ShieldsMode
            get() = shields.sites.defaultMode
            set(v) { shields.sites.defaultMode = v }
        override fun openMeetings() { shell.showPanel("meetings") }
        override fun finished() { prefs.edit { putBoolean(PrefKeys.ONBOARDED, true) } }
    })

    val taskManager: TaskManager = TaskManager(context, kit, object : TaskHost {
        override fun tabs() = model.tabs.toList()
        override val currentTab: EngineTab? get() = current
        override fun blocked(tab: EngineTab) = shields.blockedCount(tab.id)
        override fun sleep(tab: EngineTab) {
            if (tab === current || tab === model.split || tab === sharingTab()) { signals.toast("This tab is in use"); return }
            tab.sleep(); signals.refreshStrip()
        }
        override fun end(tab: EngineTab) = tabs.closeTab(tab)
        override fun select(tab: EngineTab) = tabs.select(tab)
        override fun thumbnailBytes() = thumbs.sizeBytes
        override fun profileName(tab: EngineTab) = session.profiles.all().firstOrNull { session.profiles.engineProfile(it.id) == tab.profile }?.name ?: "Profile"
        override fun close() { current?.view?.requestFocus() }
    })

    val about: AboutPage = AboutPage(context, kit, object : AboutHost {
        override fun appVersion() = this@OverlayHost.appVersion()
        override fun engineName() = engine.name
        override fun filterEngineName() = shields.engineName
        override fun projects() = io.github.mackweb.browser.shields.ProjectsManager.of(context).current()
        override fun blockedToday() = shields.blockedToday()
        override fun close() { router.close(io.github.mackweb.browser.engine.InternalPage.ABOUT) }
    })

    /** Set by the shell: true while the phone (Touch) chrome is applied. */
    var touchProbe: () -> Boolean = { false }

    val settings: SettingsPage = SettingsPage(context, kit, object : SettingsHost {
        override val touchChrome get() = touchProbe()
        override fun toggleLayout() { shell.toggleOrientation() }
        override fun sectionShown(fragment: String?) { if (router.setFragment(io.github.mackweb.browser.engine.InternalPage.SETTINGS, fragment)) signals.refreshToolbar(true) }
        override val profiles get() = session.profiles
        override val sites get() = this@OverlayHost.sites
        override val search get() = this@OverlayHost.search
        override var shieldsDefault: ShieldsMode
            get() = shields.sites.defaultMode
            set(v) { shields.sites.defaultMode = v }
        override val webAuthnStatus: String get() = engine.webAuthenticationStatus
        override val autofillStatus: String get() = context.getSystemService(android.view.autofill.AutofillManager::class.java)?.let {
            if (it.isAutofillSupported && it.hasEnabledAutofillServices()) "On: your autofill service fills and saves sign-in forms" else if (it.isAutofillSupported) "No autofill service selected. Choose one below" else "Not supported on this device"
        } ?: "Not supported on this device"
        override var autoUpdateLists: Boolean
            get() = io.github.mackweb.browser.shields.FilterManager.of(context).autoUpdate
            set(v) { io.github.mackweb.browser.shields.FilterManager.of(context).autoUpdate = v }
        override fun filterListRows(): List<FilterRow> = shields.adblock?.breakdown()?.map { FilterRow(it.list.title, it.source, it.rules, it.list.license, it.active, it.list.note) }.orEmpty()
        override fun filterLastUpdated(): String {
            val m = io.github.mackweb.browser.shields.FilterManager.of(context)
            val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            val updated = if (m.lastUpdated > 0) "Last updated: ${fmt.format(java.util.Date(m.lastUpdated))}" else "Last updated: never (using the lists bundled with this version)"
            return if (m.lastCheck > 0) "$updated · checked ${fmt.format(java.util.Date(m.lastCheck))}${if (m.lastSummary.isNotEmpty()) " (${m.lastSummary})" else ""}" else updated
        }
        override fun checkFilterUpdates(done: (String) -> Unit) {
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            Thread({
                val r = try { io.github.mackweb.browser.shields.FilterManager.of(context).checkNow() } catch (e: Throwable) { null }
                val failed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.FAILED || it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.REJECTED } ?: -1
                val changed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.UPDATED } ?: 0
                h.post { done(if (r == null) "Could not check for updates." else if (failed > 0 && changed == 0) "Could not reach $failed list(s); kept the previous copies." else if (changed > 0) "Updated $changed list(s)." else "Already up to date.") }
            }, "mdx-filter-check").start()
        }
        override var sponsorBlock: Boolean
            get() = SponsorBlockController.of(context).enabled
            set(v) { SponsorBlockController.of(context).enabled = v }
        override var sponsorCategories: Set<String>
            get() = SponsorBlockController.of(context).categories
            set(v) { SponsorBlockController.of(context).categories = v }
        override var ssoProtection: Boolean
            get() = shields.sites.ssoProtection
            set(v) { shields.sites.ssoProtection = v }
        override var ssoCookies: Boolean
            get() = shields.sites.ssoCookies
            set(v) { shields.sites.ssoCookies = v }
        override var dataSaver: Boolean
            get() = prefs.getBoolean(PrefKeys.DATA_SAVER, io.github.mackweb.browser.engine.DataSaver.DEFAULT_ON)
            set(v) { prefs.edit().putBoolean(PrefKeys.DATA_SAVER, v).apply(); engine.dataSaver = v }
        override var iconService: Boolean
            get() = prefs.getBoolean(PrefKeys.FAVICON_SERVICE, true)
            set(v) { prefs.edit().putBoolean(PrefKeys.FAVICON_SERVICE, v).apply() }
        override var themeChoice: ThemeChoice
            get() = theme.choice
            set(v) { theme.setChoice(v) }
        override var styleChoice: LayoutStyle
            get() = layoutPrefs.styleChoice
            set(v) { layoutPrefs.styleChoice = v; shell.applyLayout() }
        override var hideSystemBars: Boolean
            get() = layoutPrefs.hideSystemBars
            set(v) { layoutPrefs.hideSystemBars = v; shell.applyLayout() }
        override var dockClearance: io.github.mackweb.browser.engine.DockClearance
            get() = layoutPrefs.dockClearance
            set(v) { layoutPrefs.dockClearance = v; shell.applyLayout() }
        override var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode
            get() = layoutPrefs.bookmarksBar
            set(v) { layoutPrefs.bookmarksBar = v; shell.applyLayout() }
        override var materialYou: Boolean
            get() = layoutPrefs.materialYou
            set(v) { layoutPrefs.materialYou = v }
        override var addressBar: io.github.mackweb.browser.engine.AddressBarPosition
            get() = layoutPrefs.addressBar
            set(v) { layoutPrefs.addressBar = v; shell.applyLayout() }
        override var verticalTabs: Boolean
            get() = layoutPrefs.verticalTabs
            set(v) { layoutPrefs.verticalTabs = v; shell.applyLayout() }
        override var desktopByDefault: Boolean
            get() = defaults.desktopMode
            set(v) { defaults.setDesktopMode(v) }
        override val canSplit get() = shell.canSplit
        override val splitOn get() = shell.splitOn
        override fun setSplit(on: Boolean) { if (on != shell.splitOn) shell.toggleSplit() }
        override fun layoutReadout() = shell.layoutReadout()
        override fun blockedToday() = shields.blockedToday()
        override fun filterEngineName() = shields.engineName
        override fun engineName() = engine.name
        override fun appVersion() = this@OverlayHost.appVersion()
        private val dlPrefs = DownloadPrefs(prefs)
        override var downloadThreads: Int
            get() = dlPrefs.threads
            set(v) { dlPrefs.threads = v }
        override var downloadMax: Int
            get() = dlPrefs.maxConcurrent
            set(v) { dlPrefs.maxConcurrent = v }
        override var downloadWifiOnly: Boolean
            get() = dlPrefs.wifiOnly
            set(v) { dlPrefs.wifiOnly = v }
        override var downloadAskWhere: Boolean
            get() = dlPrefs.askWhere
            set(v) { dlPrefs.askWhere = v }
        override fun downloadFolderLabel() = io.github.mackweb.browser.engine.SavePaths.label(dlPrefs.target)
        override fun downloadCount() = session.store.downloads().size
        // Switching closes the old profile's tabs, Settings included: bring Settings back so the page does not vanish under the tap.
        override fun switchProfile(id: String) { session.switchProfile(id); openSettings(SettingsPage.Section.PROFILES) }
        override fun showAddProfile() = session.showAddProfile()
        override fun editProfile(id: String) = session.editProfile(id)
        override fun setProfileColor(id: String, color: Int) { session.profiles.setColor(id, color); session.listener.profileChanged() }
        override fun removeProfile(id: String) = session.removeProfile(id)
        override fun clearProfileData(id: String) = session.clearProfileData(id)
        override val googleAvailable get() = session.googleAvailable
        override fun signInProfile(id: String) = session.signIn(id)
        override fun signOutProfile(id: String) { session.signOutProfile(id); signals.toast("Signed out. This profile is local again") }
        override fun googleWebActive(id: String) = session.accounts.hasSession(id, WebProvider.GOOGLE)
        override fun connectGoogleWeb(id: String) = session.connectWebFor(id)
        override fun disconnectGoogleWeb(id: String) = session.disconnectWeb(id)
        override val canSyncBookmarks get() = session.canSync()
        override fun syncStatus(id: String) = session.syncStatus(id)
        override fun syncBookmarks(done: (String) -> Unit) = session.syncBookmarks(done)
        override fun browseAsGuest() { session.browseAsGuest() }
        override fun openDownloads() { router.open(io.github.mackweb.browser.engine.InternalPage.DOWNLOADS) }
        override fun openAutofillSettings() {
            try { context.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))) }
            catch (_: Exception) { try { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_: Exception) { signals.toast("Open Android Settings, then Passwords & autofill") } }
        }
        override fun confirmClearData() = shell.confirmClearData()
        override fun clearHistory() { session.store.clearHistory(); signals.toast("History cleared") }
        override fun resetAppearance() {
            theme.setChoice(ThemeChoice.SYSTEM)
            layoutPrefs.styleChoice = LayoutStyle.AUTO; layoutPrefs.addressBar = io.github.mackweb.browser.engine.AddressBarPosition.BOTTOM; layoutPrefs.verticalTabs = false
            shell.applyLayout(); signals.toast("Appearance reset")
        }
        override fun resetSitePermissions() { sites.clearAll(); policy.forgetMediaChoices(); signals.toast("Site permissions reset") }
        override fun prompt(title: String, initial: String, ok: (String) -> Unit) = kit.prompt(title, initial, ok)
        override fun openAbout() { router.open(io.github.mackweb.browser.engine.InternalPage.ABOUT) }
        override fun close() { router.close(io.github.mackweb.browser.engine.InternalPage.SETTINGS) }
    })

    /** Every overlay view, added on top of the page area in this order. */
    val views: List<Pair<View, FrameLayout.LayoutParams>> get() = listOf(
        deviceMode.bar to FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(46), Gravity.TOP),
        devTools.root to FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(260), Gravity.BOTTOM),
        onboarding.root to full(), taskManager.root to full(),
        coordTool.pill to FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(14) },
    )
    private fun full() = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

    /** Re-skins every tool after a theme or layout change. */
    fun restyle() {
        val k = kit
        settings.restyle(k); about.restyle(k); coordTool.restyle(k); devTools.restyle(k); deviceMode.restyle(k); onboarding.restyle(k); taskManager.restyle(k)
    }

    fun openSettings(section: SettingsPage.Section?) { shell.hideTransients(); taskManager.close(); router.open(io.github.mackweb.browser.engine.InternalPage.SETTINGS, section?.name?.lowercase()) }
    fun openAbout() { shell.hideTransients(); taskManager.close(); router.open(io.github.mackweb.browser.engine.InternalPage.ABOUT) }

    fun toggleDevTools() {
        if (devTools.isOpen) { devTools.close(); return }
        model.tabs.forEach { it.setRequestLogging(true) }
        devTools.open()
        signals.applyPagesFrame()
    }

    fun toggleTaskManager() { if (taskManager.isOpen) taskManager.close() else { shell.hideTransients(); taskManager.open() } }

    /** Closes the topmost tool. Returns true if one was open. */
    fun closeTop(): Boolean {
        if (onboarding.isOpen) { prefs.edit { putBoolean(PrefKeys.ONBOARDED, true) }; onboarding.hide(); return true }
        if (taskManager.isOpen) { taskManager.close(); return true }
        if (devTools.isOpen) { devTools.close(); signals.applyPagesFrame(); return true }
        if (deviceMode.isOn) { deviceMode.off(); return true }
        return false
    }

    /** Closes the tools that point at tabs (profile switch). */
    fun closeAll() { devTools.close(); taskManager.close() }

    /** Insets the page area for a docked DevTools panel and applies the device-mode viewport (scaled to fit). */
    fun applyPagesFrame(pages: View) {
        val lp = pages.layoutParams as? FrameLayout.LayoutParams ?: return
        val bodyV = pages.parent as? View ?: return
        val bw = bodyV.width; val bh = bodyV.height
        if (bw <= 0 || bh <= 0) return
        val rightInset = if (devTools.isOpen && dockSide == 1) dockInset else 0
        val bottomInset = if (devTools.isOpen && dockSide == 0) dockInset else 0
        val topInset = if (deviceMode.isOn) dp(46) else 0
        val availW = bw - rightInset; val availH = bh - bottomInset - topInset
        if (deviceMode.isOn) {
            val w = dp(deviceMode.effW); val h = dp(deviceMode.effH)
            val sc = minOf(1f, availW.toFloat() / w, availH.toFloat() / h)
            lp.width = w; lp.height = h; lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = ((availW - w * sc) / 2f - w * (1 - sc) / 2f).toInt(); lp.topMargin = topInset + ((availH - h * sc) / 2f - h * (1 - sc) / 2f).toInt(); lp.rightMargin = 0; lp.bottomMargin = 0
            pages.pivotX = w / 2f; pages.pivotY = h / 2f; pages.scaleX = sc; pages.scaleY = sc
            pages.elevation = dp(6).toFloat()
        } else {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.height = FrameLayout.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.NO_GRAVITY
            lp.leftMargin = 0; lp.topMargin = 0; lp.rightMargin = rightInset; lp.bottomMargin = bottomInset
            pages.scaleX = 1f; pages.scaleY = 1f; pages.elevation = 0f
        }
        pages.layoutParams = lp
    }
}
