package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.Replacement
import io.github.mackweb.browser.engine.RequestFilter
import io.github.mackweb.browser.engine.SafeHosts
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The browser's request filter: per-site modes, blocked counters, tracking-parameter stripping.
 * Rules: never block a main frame, never block first-party requests, answer 204 (done by the engine), exempt meeting hosts.
 */
class ShieldsRequestFilter(context: Context, val sites: SiteShields = SiteShields(context), private val engine: FilterEngine = AdblockEngine.fromAssets(context) ?: HostListEngine.fromAssets(context)) : RequestFilter {
    private val blocked = ConcurrentHashMap<Int, AtomicInteger>()
    private val stripped = AtomicInteger()
    private val stats = context.getSharedPreferences("shield_stats", Context.MODE_PRIVATE)
    private val today = AtomicInteger(if (stats.getString("day", "") == day()) stats.getInt("count", 0) else 0)
    private var lastSave = 0L
    /** Called for every request adblock-rust really blocked (any thread), with the tab that made it. */
    @Volatile var onBlocked: ((tabId: Int, host: String) -> Unit)? = null
    /** Where "blocked today" comes from. The browser points it at the shared Shields history; until then the old per-day counter answers. */
    @Volatile var todayProvider: (() -> Int)? = null

    private fun day() = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    /** Requests blocked since local midnight, kept across restarts. */
    fun blockedToday(): Int = todayProvider?.invoke() ?: legacyBlockedToday()

    /** The counter this filter kept before the shared history existed; used once to carry today's number over. */
    fun legacyBlockedToday(): Int {
        if (stats.getString("day", "") != day()) { today.set(0); stats.edit().putString("day", day()).putInt("count", 0).apply() }
        return today.get()
    }

    private fun countToday() {
        val n = today.incrementAndGet()
        val now = System.currentTimeMillis()
        if (now - lastSave > 5000) { lastSave = now; stats.edit().putString("day", day()).putInt("count", n).apply() }
    }

    init { sites.onChanged = { (engine as? AdblockEngine)?.let { e -> val m = sites.usesMaximum(); if (m && !e.maximumWanted) { e.maximumWanted = true; e.reload() } else e.maximumWanted = m || e.maximumWanted } }; sites.onChanged?.invoke() }

    /** The adblock-rust engine, or null on the host-list fallback. */
    val adblock: AdblockEngine? get() = engine as? AdblockEngine
    val engineName: String get() = engine.name
    fun blockedCount(tabId: Int): Int = blocked[tabId]?.get() ?: 0
    fun strippedTotal(): Int = stripped.get()

    /** JS that injects a `display:none` stylesheet of cosmetic rules for [url]; null when off or nothing to hide. Safe to run twice. */
    fun cosmeticScript(url: String): String? {
        val eng = engine as? AdblockEngine ?: return null
        val host = hostOf(url) ?: return null
        val mode = sites.modeFor(host)
        if (mode == ShieldsMode.OFF || isMeetingHost(host) || SafeHosts.noPageEdits(host)) return null
        val all = eng.cosmeticSelectors(url, mode)
        val css = CosmeticCss.build(all)
        val text = CosmeticCss.textScript(CosmeticCss.textRules(all)) ?: ""
        if (css.isEmpty() && text.isEmpty()) return null
        val lit = JSONObject.quote(css)
        return "(function(){function a(){var d=document.documentElement;if(!d){return setTimeout(a,20)}if(document.getElementById('mdx-cosmetic'))return;var s=document.createElement('style');s.id='mdx-cosmetic';s.textContent=$lit;d.appendChild(s)}a()})();" + text
    }

    override fun onNavigation(tabId: Int, url: String) { blocked.remove(tabId) }

    private val pendingReplacement = ThreadLocal<Replacement?>()
    override fun replacementFor(tabId: Int, url: String): Replacement? = pendingReplacement.get().also { pendingReplacement.set(null) }

    /** Scriptlets for a main-frame page: only for http(s), never with Shields Off, never on sign-in / payment / meeting hosts. */
    override fun scriptletsFor(url: String): String {
        val eng = engine as? AdblockEngine ?: return ""
        if (!url.startsWith("https://") && !url.startsWith("http://")) return ""
        val host = hostOf(url) ?: return ""
        if (host == "appassets.androidplatform.net") return ""
        val mode = sites.modeFor(host)
        if (mode == ShieldsMode.OFF || isMeetingHost(host) || SafeHosts.noPageEdits(host)) return ""
        val code = eng.scriptlets(url, mode)
        // uBlock's scriptlets read a free variable `scriptletGlobals` (their own injector declares it); without it the first call to safeSelf() throws and that scriptlet silently does nothing.
        return if (code.isEmpty()) "" else "(function(){const scriptletGlobals={};\n$code\n})();"
    }

    override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean {
        pendingReplacement.set(null)
        if (isMainFrame || sourceUrl == null) return false
        val host = hostOf(url) ?: return false
        val pageHost = hostOf(sourceUrl) ?: return false
        val mode = sites.modeFor(pageHost)
        if (mode == ShieldsMode.OFF) return false
        val third = registrable(host) != registrable(pageHost)
        if (isMeetingHost(host)) return false
        // A page's own ad paths (a site's /banners/ads-*.gif, a first-party ad server) are blocked as the lists say, as Brave and uBlock do, but only by the full
        // engine and never on sign-in, payment or meeting pages, where a first-party path match could break the flow.
        if (!third && (engine !is AdblockEngine || !firstPartyBlockable(pageHost))) return false
        if (sites.ssoProtection && SsoAllowlist.covers(url, sourceUrl)) return false
        val hit = (engine as? AdblockEngine)?.let { e ->
            val v = e.verdict(url, pageHost, mode, null)
            if (v != null && v != "!") pendingReplacement.set(Replacement.fromDataUrl(v))
            v != null
        } ?: engine.matches(url, host, pageHost, third, mode)
        if (hit) { if (android.util.Log.isLoggable("MackDexShields", android.util.Log.DEBUG)) android.util.Log.d("MackDexShields", "blocked $url (page $pageHost)"); blocked.getOrPut(tabId) { AtomicInteger() }.incrementAndGet(); countToday(); onBlocked?.invoke(tabId, host) }
        return hit
    }

    override fun rewriteNavigation(url: String): String {
        val host = hostOf(url) ?: return url
        if (sites.modeFor(host) == ShieldsMode.OFF) return url
        val clean = TrackingParams.strip(url)
        if (clean != url) stripped.incrementAndGet()
        return clean
    }

    companion object {
        fun hostOf(url: String): String? = try { URI(url).host?.lowercase() } catch (_: Exception) { null }

        private val TWO_LEVEL = setOf("co.uk", "org.uk", "ac.uk", "gov.uk", "com.au", "net.au", "org.au", "co.in", "co.nz", "co.jp", "com.br", "com.cn", "co.za", "com.mx", "com.tr")

        /** eTLD+1 by heuristic (no public-suffix list shipped). */
        fun registrable(host: String): String {
            val p = host.split('.')
            if (p.size <= 2) return host
            val last2 = p.takeLast(2).joinToString(".")
            return if (last2 in TWO_LEVEL && p.size >= 3) p.takeLast(3).joinToString(".") else last2
        }

        /** Hosts the meeting products depend on: never blocked, whatever the list says. */
        private val MEETING = listOf("meet.google.com", "meet.googleapis.com", "teams.microsoft.com", "teams.live.com", "zoom.us", "zoomgov.com",
            "webex.com", "wbx2.com", "jitsi.org", "meet.jit.si", "8x8.vc", "gotomeeting.com", "bluejeans.com", "whereby.com", "zoho.in", "zoho.com")

        /** Whether first-party requests on [pageHost] may be blocked: not on sign-in, payment or meeting hosts. */
        fun firstPartyBlockable(pageHost: String) = !isMeetingHost(pageHost) && !SafeHosts.noPageEdits(pageHost)

        fun isMeetingHost(host: String) = MEETING.any { host == it || host.endsWith(".$it") }
    }
}
