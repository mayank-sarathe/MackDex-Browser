package io.github.mackweb.browser.engine

import android.os.Bundle
import android.view.View

/** The seam between browser chrome and the rendering engine. WebView today; GeckoView could slot in later. */
interface BrowserEngine {
    val name: String
    fun createTab(request: TabRequest, listener: TabListener): EngineTab

    /** Cookies, site storage, cache and form data of every profile. History and bookmarks are the UI's business. */
    fun clearBrowsingData()

    /** False when the WebView cannot keep separate cookie jars per profile; then extra profiles must not be created. */
    val supportsProfiles: Boolean get() = true

    /** Cookie header to send with a download for [url], or null. */
    fun cookiesFor(url: String, profile: String = Profiles.DEFAULT): String?

    /** Chrome DevTools over USB (`chrome://inspect`) for every WebView. Off by default; the user turns it on in Developer tools. */
    var remoteDebugging: Boolean

    /** What this WebView supports for passkeys (WebAuthn), as measured at runtime. Shown in Settings. */
    val webAuthenticationStatus: String get() = "Unknown"

    /** Deletes a named profile's cookies, storage and cache. Refused (returns false) while a tab still uses it. */
    fun deleteProfile(name: String): Boolean

    /** Deletes cookies and site storage of one profile but keeps the profile itself. */
    fun clearProfileData(profile: String) {}

    /** Writes cookies to disk now, for [profile] or (null) every profile. Chromium otherwise flushes on a timer and can lose a fresh sign-in. */
    fun flushCookies(profile: String? = null) {}

    /** True when [profile]'s cookie jar holds any cookie for one of [urls]. */
    fun hasCookies(profile: String, urls: List<String>): Boolean = false

    /** Expires every cookie that [urls] can see in [profile]'s jar only (other profiles and other sites are untouched). */
    fun clearSiteCookies(profile: String, urls: List<String>) {}

    /** Builds one idle spare view for [profile] (never the private profile) so the next new tab opens faster. Optional. */
    fun warmUp(profile: String) {}

    /** Drops the spare view (profile switch, sign-out, guest). */
    fun releaseWarm() {}

    /** Android `onTrimMemory`: free what can be rebuilt. */
    fun onTrimMemory(level: Int) {}

    /** Data Saver (Save-Data header, lazy images, no autoplay). Applies to pages loaded afterwards. */
    var dataSaver: Boolean
        get() = false
        set(_) {}

    /** Deletes everything the private profile stored (cookies, storage, cache). Call when the last private tab is gone. */
    fun deletePrivateData()
}

/** Rules about creating profiles that depend on what the engine can isolate. */
object ProfilePolicy {
    /** A user-facing reason why a new profile must not be created, or null when it may be. */
    fun createBlockedReason(supportsProfiles: Boolean): String? =
        if (supportsProfiles) null else "This Android WebView cannot keep profiles apart, so extra profiles are off. Update Android System WebView to use them."
}

object Profiles {
    const val DEFAULT = "default"
    /** Incognito: a separate engine profile, deleted when the last private tab closes (and on every start). */
    const val PRIVATE = "private"
}

data class TabRequest(
    val profile: String = Profiles.DEFAULT,
    val desktopMode: Boolean = true,
    val zoomPercent: Int = 100,
    val popupsAllowed: Boolean = false,
    val blockThirdPartyCookies: Boolean = false,
) {
    val isPrivate: Boolean get() = profile == Profiles.PRIVATE
}

/**
 * A named channel between page JavaScript and native code (`addWebMessageListener`, never `addJavascriptInterface`).
 * Only pages whose origin matches [allowedOrigins] get the object, and [acceptOrigin] is checked again in native code.
 */
data class PageBridge(
    val name: String,
    val allowedOrigins: Set<String>,
    val documentStartScript: String? = null,
    val acceptOrigin: (String) -> Boolean = { true },
)

enum class MediaKind { CAMERA, MICROPHONE }

enum class LoadError { NETWORK, TLS, CRASHED }

interface TabListener {
    fun onUrlChanged(tab: EngineTab, url: String)
    fun onTitleChanged(tab: EngineTab, title: String)
    fun onFaviconChanged(tab: EngineTab) {}

    /** Page `console.*` output and uncaught errors (developer tools). [level] is log, info, warn, error or debug. */
    fun onConsoleMessage(tab: EngineTab, level: String, message: String, source: String, line: Int) {}

    /** One request seen by the engine, for the network log. [status] is 0 when the engine does not know it. Runs on a background thread. */
    fun onRequestSeen(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) {}
    fun onProgressChanged(tab: EngineTab, progress: Int)
    fun onNavigationStateChanged(tab: EngineTab)
    fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError)

    /** A page asked for a new window (user gesture only). Return the tab that should host it, or null to refuse. */
    fun onCreateTab(opener: EngineTab): EngineTab?
    fun onCloseRequested(tab: EngineTab)

    /** A new page load began in the main frame (not fired for same-document navigation such as pushState). */
    fun onPageStarted(tab: EngineTab, url: String) {}

    /** A plain-http navigation was rewritten to https. */
    fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) {}
    /** The page navigated to a link another app handles (`tel:`, `upi:`, `intent:` ...). Nothing has been opened; the UI must ask first. */
    fun onExternalLink(tab: EngineTab, link: ExternalLinks.Link) {}

    /** A message from a [PageBridge]. Main frame only, origin already checked. */
    fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {}

    /** [activeIndex] is 1-based, 0 when nothing matched. */
    fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) {}

    /** A page wants camera and/or microphone. Call [decision] exactly once with the kinds to allow (empty = deny). */
    fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) = decision(emptySet())

    /** A page asked for the file picker. Call [result] exactly once with the chosen content URIs (null = cancelled). */
    fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, multiple: Boolean, result: (List<String>?) -> Unit) = result(null)

    /** Full-screen video (or other custom view). [onHidden] must be called when the chrome removes it. */
    fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) { onHidden() }
    fun onHideCustomView(tab: EngineTab) {}

    /** A page wants the device location. Call [decision] once. Default: deny. */
    fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) = decision(false)

    /** A window.open() without a user gesture was refused. */
    fun onPopupBlocked(tab: EngineTab) {}

    /**
     * The user asked for a context menu (long-press on a link or image, right-click, Menu key). [x]/[y] are view pixels inside the tab;
     * [fromMouse] is true for a secondary click. Not called when there is nothing for a menu to say and the system should keep the gesture.
     */
    fun onContextMenuRequested(tab: EngineTab, probe: ContextProbe, fromMouse: Boolean) {}

    fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {}
}

interface EngineTab {
    val id: Int
    /** Opens a connection to [origin] early (user-initiated only; see [Preconnect]). Default: nothing. */
    fun preconnect(origin: String) {}
    val view: View
    val url: String
    val title: String
    val progress: Int
    val canGoBack: Boolean
    val canGoForward: Boolean
    val desktopMode: Boolean
    val isErrorPage: Boolean
    /** A TLS problem with the shown page (certificate error, blocked protocol), or null. See [SecurityIssue]. */
    val securityIssue: SecurityIssue? get() = null
    /** The user chose "Proceed anyway" for [securityIssue]'s host: remember it for this session and load the page. */
    fun proceedAnyway() {}
    /** Loads the plain-HTTP twin of a page whose HTTPS protocol is blocked (explicit user choice; HTTPS-first is skipped for this one load). */
    fun tryHttp() {}
    /** Takes the exception for this host back and reloads (the error page returns). */
    fun revokeSslException() {}
    val isPrivate: Boolean

    /** Engine profile this tab lives in. */
    val profile: String
    val userAgent: String

    /** The page's icon once the page has reported one, else null. */
    val favicon: android.graphics.Bitmap?

    /** A sleeping tab has no WebView running; [view] must be re-added to its parent after [wake]. */
    val isSleeping: Boolean
    fun sleep()
    fun wake()

    fun loadUrl(url: String)

    /** Shows [CrashRecovery]'s "This page stopped unexpectedly" page for [url] (a tab opened to replace one whose renderer died). Never reloads by itself. Default: nothing. */
    fun showCrashed(url: String) {}

    /** The built-in new-tab page. Reported as about:blank with the title "Meetings home". */
    fun loadHomePage(html: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stop()
    fun setDesktopMode(enabled: Boolean)
    fun setZoomPercent(percent: Int)

    /** Lets pages that do not have a dark theme of their own be darkened to match the browser (when the WebView supports it). */
    fun setDarkTheme(dark: Boolean) {}
    fun setPopupsAllowed(allowed: Boolean)
    fun setThirdPartyCookies(enabled: Boolean)

    /** Writes this tab's profile cookies to disk now. */
    fun flushCookies() {}

    /** Silences every audio and video element of the page (and of pages it later loads) while true. */
    val isMuted: Boolean get() = false
    fun setMuted(muted: Boolean) {}

    /** True while the page is playing sound that is not muted. Refreshed by [refreshAudio]. */
    val isAudible: Boolean get() = false
    fun refreshAudio() {}

    /** Asks for the context menu where the pointer last touched (keyboard: Shift+F10 / Menu). */
    fun requestContextMenuAtLastPoint() {}

    /** How far the page is scrolled, in view pixels, for reopening a closed tab where it was. */
    val scrollOffset: Int get() = 0

    /** A print adapter for Android's Print / Save as PDF dialog, or null when the engine cannot print. */
    fun printAdapter(jobName: String): android.print.PrintDocumentAdapter? = null

    /** Height of the whole page in view pixels (full-page screenshots). 0 when unknown. */
    val contentHeightPx: Int get() = 0

    /** Runs JavaScript in the current page (userscripts). Fire and forget. */
    fun runScript(js: String)

    /** The network log costs a callback per request: only report while developer tools are open. */
    fun setRequestLogging(on: Boolean)

    /** TLS certificate of the current page (issuer, subject, validity), or null for non-HTTPS pages. */
    fun certificate(): CertInfo?

    /** Developer tools: bypass the HTTP cache for this tab. */
    fun setDisableCache(on: Boolean)

    /** Developer tools: user-agent override (null restores the normal one). Applies to the next load. */
    fun setUserAgentOverride(ua: String?)

    /** Runs JavaScript and hands back its JSON-encoded result (developer tools console). */
    fun evaluate(js: String, result: (String?) -> Unit)

    fun find(query: String)
    fun findNext(forward: Boolean)
    fun clearFind()

    fun postToPage(bridge: String, text: String)
    fun postToPage(bridge: String, bytes: ByteArray)

    fun saveState(): Bundle?
    fun restoreState(state: Bundle)
    fun onPause()
    fun onResume()
    fun destroy()
}

/** Hook for the shields. [shouldBlock] runs for every sub-resource and navigation request, on a background thread. */
interface RequestFilter {
    fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean

    /** A main-frame page load began in [tabId]: per-page counters reset here. */
    fun onNavigation(tabId: Int, url: String) {}

    /** Lets the shields clean a main-frame URL (tracking parameters) before it loads. Return [url] unchanged to leave it. */
    fun rewriteNavigation(url: String): String = url

    /** For a request [shouldBlock] just refused: a stand-in body to answer with (a `$redirect` rule matched) instead of a 204. Same thread, straight after. */
    fun replacementFor(tabId: Int, url: String): Replacement? = null

    /**
     * JavaScript to run in a page of [url] before its own scripts (anti-adblock scriptlets such as set-constant and json-prune), or ""
     * when Shields are off for the site, the site is a sign-in / payment / meeting host, or no list rule applies. Never null.
     */
    fun scriptletsFor(url: String): String = ""

    companion object {
        val ALLOW_ALL = object : RequestFilter {
            override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean) = false
        }
    }
}

/** What the hit test and the selection probe found under the pointer. [viewWidth]/[viewHeight] let the chrome turn x/y into page fractions. */
data class ContextProbe(
    val x: Int, val y: Int, val viewWidth: Int, val viewHeight: Int,
    val linkUrl: String? = null, val linkText: String? = null, val imageUrl: String? = null, val selection: String? = null, val editable: Boolean = false,
)

/** Summary of a TLS certificate for the Security panel. */
data class CertInfo(val issuedTo: String, val issuedBy: String, val validFrom: Long, val validUntil: Long)
