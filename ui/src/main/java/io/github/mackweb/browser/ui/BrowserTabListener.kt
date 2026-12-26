package io.github.mackweb.browser.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.LoadError
import io.github.mackweb.browser.engine.TabListener
import io.github.mackweb.browser.engine.UrlPolicy
import io.github.mackweb.browser.screenshare.FrameClient
import io.github.mackweb.browser.screenshare.ScreenShareController
import io.github.mackweb.browser.shields.ShieldsRequestFilter
import io.github.mackweb.browser.userscripts.UserscriptStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Everything a page tells the browser: URL and title changes, load progress, console and request logging for DevTools, popups,
 * permission questions, downloads, full-screen video and messages from the built-in start page. Routes each to the object that owns the answer.
 */
class BrowserTabListener(
    private val context: Context, private val model: TabsModel, private val tabs: TabController, private val shields: ShieldsRequestFilter,
    private val overlays: OverlayHost, private val session: ProfileSession, private val scripts: UserscriptStore, private val thumbs: Thumbnails,
    private val signals: UiSignals, private val share: ScreenShareController, private val policy: SitePolicy, private val downloads: DownloadController,
    private val host: BrowserHost, private val omnibox: OmniboxController, private val search: SearchBook, private val findBar: FindBar, private val contextMenu: ContextMenuController, private val newTab: NewTabController, private val favicons: FaviconStore,
    private val pages: View, private val shell: () -> ShellOps,
) : TabListener {
    /** The Material You Start Page's `chrome.*` backend; set by the composition root. */
    var myBridge: MaterialYouBridge? = null
    private val ui get() = signals.ui
    private val current get() = model.current
    private fun toast(t: String) = signals.toast(t)

    /** SponsorBlock (off by default; the controller does nothing until the user turns it on). */
    val sponsorBlock = SponsorBlockController.of(context)

    override fun onUrlChanged(tab: EngineTab, url: String) { model.loadingRequested -= tab.id; if (tab === current) signals.refreshToolbar(); sponsorBlock.onPage(tab, url); signals.sessionChanged() }
    override fun onContextMenuRequested(tab: EngineTab, probe: io.github.mackweb.browser.engine.ContextProbe, fromMouse: Boolean) = contextMenu.show(tab, probe, fromMouse)
    override fun onTitleChanged(tab: EngineTab, title: String) = signals.refreshStrip()
    // A private tab leaves nothing on disk, so its site icon is not saved (the strip still shows it from the live tab).
    override fun onFaviconChanged(tab: EngineTab) { if (!tab.isPrivate) favicons.capture(tab.url, tab.favicon); signals.refreshStrip() }

    override fun onProgressChanged(tab: EngineTab, progress: Int) {
        if (progress in 20..100 && !tab.isErrorPage && UrlPolicy.isNavigable(tab.url)) shields.cosmeticScript(tab.url)?.let { tab.runScript(it) }
        if (progress in 30..100) sponsorBlock.onPage(tab, tab.url)
        if (progress == 100) { overlays.devTools.onPageFinished(tab); tabs.pageFinished(tab) }
        // A sign-in may just have completed: write cookies now instead of waiting for Chromium's timer.
        if (progress == 100 && io.github.mackweb.browser.engine.AuthCookiePolicy.isAuthHost(io.github.mackweb.browser.shields.ShieldsRequestFilter.hostOf(tab.url))) tab.flushCookies()
        if (progress == 100 && !tab.isErrorPage && tab.url != UrlPolicy.BLANK && UrlPolicy.isNavigable(tab.url)) {
            if (!tab.isPrivate) session.store.addHistory(tab.title, tab.url)
            runUserscripts(tab)
            ui.postDelayed({ if (tab === current && !tab.isSleeping) thumbs.captureThumb(tab) }, 900)
        }
        if (progress in 1..99 || progress == 100) ui.removeCallbacks(badgeTick).also { if (progress < 100 && tab === current) ui.postDelayed(badgeTick, 800) }
        if (tab === current) signals.refreshToolbar()
    }

    private val badgeTick = object : Runnable { override fun run() { signals.refreshToolbar(); if ((current?.progress ?: 100) < 100) ui.postDelayed(this, 800) } }

    private val scriptsRan = HashSet<Int>() // tabs whose current page already got its userscripts (progress hits 100 more than once)
    fun forget(tab: EngineTab) { scriptsRan.remove(tab.id) }

    private fun runUserscripts(tab: EngineTab) {
        if (!scriptsRan.add(tab.id)) return
        for (sc in scripts.scriptsFor(tab.url)) {
            val js = "(function(){try{\n" + sc.source + "\n}catch(e){console.error('userscript \"" + sc.name.replace("\\", "").replace("\"", "") + "\" failed',e)}})();"
            tab.runScript(js)
        }
    }

    override fun onPageStarted(tab: EngineTab, url: String) {
        if (url.startsWith("data:")) return
        scriptsRan.remove(tab.id)
        overlays.devTools.onNavigation(tab)
        policy.apply(tab, url)
        share.onTabNavigated(tab) // a new page load ends a share: the shim lived in the old page
        if (tab === current) signals.ui.post { signals.desktopHint(false) }
    }

    override fun onNavigationStateChanged(tab: EngineTab) { if (tab === current) signals.refreshToolbar() }
    override fun onConsoleMessage(tab: EngineTab, level: String, message: String, source: String, line: Int) { overlays.devTools.onConsole(tab, level, message, source, line) }
    override fun onRequestSeen(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) { overlays.devTools.onRequest(tab, method, url, kind, blocked, status) }

    override fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError) {
        if (error == LoadError.CRASHED) {
            // The dead WebView cannot be reused. Replace it in the same place by a tab that says what happened and offers Reload.
            // Never reopen the URL automatically: Meet crashed every 2 seconds, so that was an endless loop that looked like a swallowed link.
            val url = failingUrl ?: tab.url
            val at = model.tabs.indexOf(tab)
            val ok = UrlPolicy.isNavigable(url) && url != UrlPolicy.BLANK
            // A one-for-one swap: it must work at the tab limit too, and a private tab stays private (its address must never reach the saved session).
            val shown = tabs.openTab(null, select = model.current === tab, private = tab.isPrivate, popup = ok, insertAt = if (at >= 0) at else null, replacing = true)
            if (ok) shown?.showCrashed(url)
            tabs.closeTab(tab)   // the dead WebView goes away even if no replacement could be made
        }
    }

    override fun onCreateTab(opener: EngineTab): EngineTab? = tabs.openTab(null, private = opener.isPrivate, popup = true)
    override fun onCloseRequested(tab: EngineTab) = tabs.closeTab(tab)
    override fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) { toast("Upgraded to https") }
    /** Only the tab in front may ask: a background tab cannot raise a dialog over the page the user is looking at. */
    override fun onExternalLink(tab: EngineTab, link: io.github.mackweb.browser.engine.ExternalLinks.Link) { if (tab === current) overlays.externalLinks.ask(tab, link) }

    override fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {
        when (bridge) {
            ScreenShareController.BRIDGE -> share.onPageMessage(tab, origin, message)
            PrefKeys.HOME_BRIDGE -> onHomeMessage(tab, message)
        }
    }

    private fun onHomeMessage(tab: EngineTab, message: String) {
        if (message.startsWith("pre:")) { io.github.mackweb.browser.engine.Preconnect.target(io.github.mackweb.browser.engine.Preconnect.Trigger.TILE_DOWN, message.removePrefix("pre:").take(2048), null)?.let { tab.preconnect(it) }; return }
        if (myBridge?.handle(tab, message) == true) return
        if (newTab.handle(tab, message)) return
        when {
            message.startsWith("open:") -> tab.loadUrl(UrlPolicy.resolveInput(message.removePrefix("open:"), search.default, search.all()))
            message == "engine" -> omnibox.showEnginePicker(pages)
            message == "paste" -> {
                val text = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                    ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().take(2000)
                tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "paste").put("text", text).toString())
            }
            message == "status" -> {
                val helper = when {
                    !FrameClient.isMackDexInstalled(context) -> "missing"
                    !FrameClient.isMackDexTrusted(context) -> "untrusted"
                    else -> "ready"
                }
                tab.postToPage(PrefKeys.HOME_BRIDGE, JSONObject().put("type", "status")
                    .put("helper", helper)
                    .put("blockedToday", shields.blockedToday())
                    .put("engine", omnibox.engineJson())
                    .put("newtab", newTab.json())
                    .put("bookmarks", JSONArray().also { a -> session.store.bookmarks().take(12).forEach { e -> a.put(JSONObject().put("t", e.title).put("u", e.url)) } })
                    .put("icons", favicons.iconsJson(session.store.bookmarks().take(12).mapNotNull { favicons.hostOf(it.url) }))
                    .toString())
            }
        }
    }

    override fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) = findBar.onResult(tab, activeIndex, total)

    override fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<io.github.mackweb.browser.engine.MediaKind>, decision: (Set<io.github.mackweb.browser.engine.MediaKind>) -> Unit) = policy.onMediaPermissionRequest(tab, origin, kinds, decision)

    override fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) =
        downloads.request(tab, url, userAgent, contentDisposition, mimeType, contentLength)

    override fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) = host.pickFiles(acceptTypes, multiple, result)

    override fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) = shell().showCustomView(view, onHidden)
    override fun onHideCustomView(tab: EngineTab) = shell().hideCustomView(callEngine = false)

    override fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) = policy.onGeolocationRequest(tab, origin, decision)

    override fun onPopupBlocked(tab: EngineTab) { toast("Popup blocked. Allow popups for this site in Site settings.") }
}
