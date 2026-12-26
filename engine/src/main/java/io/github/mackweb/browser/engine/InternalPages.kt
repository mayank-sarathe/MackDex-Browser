package io.github.mackweb.browser.engine

/** The browser's own pages. Each one lives in a real tab under a `mack://` address (`mack://` is kept as an alias so old bookmarks and links still work). */
enum class InternalPage(val host: String, val title: String) {
    SETTINGS("settings", "Settings"),
    ABOUT("about", "About & Support"),
    DOWNLOADS("downloads", "Downloads"),
    HISTORY("history", "History"),
    BOOKMARKS("bookmarks", "Bookmarks"),
    SHIELDS("shields", "Shields history");

    val url: String get() = "$SCHEME://$host"

    companion object {
        const val SCHEME = "mack"
        /** The older scheme, still understood everywhere and rewritten to [SCHEME] when a page is shown. */
        const val LEGACY_SCHEME = "mackdex"

        /** True for any address in the browser's own scheme, old or new (also pages that do not exist, which show nothing). */
        fun hasInternalScheme(url: String?): Boolean {
            val u = url?.trimStart() ?: return false
            return u.startsWith("$SCHEME://", true) || u.startsWith("$LEGACY_SCHEME://", true)
        }

        /** [url] with the old scheme replaced by the new one, anything else unchanged. */
        fun canonical(url: String): String = if (url.startsWith("$LEGACY_SCHEME://", true)) "$SCHEME://" + url.substring(LEGACY_SCHEME.length + 3) else url

        private fun body(u: String): String? = when {
            u.startsWith("$SCHEME://") -> u.removePrefix("$SCHEME://")
            u.startsWith("$LEGACY_SCHEME://") -> u.removePrefix("$LEGACY_SCHEME://")
            else -> null
        }

        /** The page behind [url] (`mack://settings`, a trailing path or query is ignored), or null for anything else. */
        fun parse(url: String?): InternalPage? {
            val u = url?.trim()?.lowercase() ?: return null
            val host = (body(u) ?: return null).substringBefore('/').substringBefore('?').substringBefore('#')
            return entries.firstOrNull { it.host == host }
        }

        /** First path segment of an internal address (`mack://settings/appearance` gives "appearance"), or null. */
        fun section(url: String?): String? {
            val u = url?.trim()?.lowercase() ?: return null
            val rest = body(u) ?: return null
            val path = rest.substringBefore('?').substringBefore('#').substringAfter('/', "").substringBefore('/')
            // `mack://settings#profiles` and `mack://settings/profiles` name the same section.
            return path.ifEmpty { rest.substringAfter('#', "").substringBefore('?').substringBefore('/').ifEmpty { null } }
        }

        fun isInternal(url: String?) = parse(url) != null
    }
}

/** What the router needs to know about an open tab. */
data class TabRef(val id: Int, val url: String)

/** The router's decision for an internal address: bring a tab forward, or open a new one right after the active tab. */
sealed class InternalPlan {
    data class Switch(val tabId: Int) : InternalPlan()
    /** Open a new tab at [index] (right after the active tab; the end when nothing is active). */
    data class Open(val index: Int) : InternalPlan()
}

object InternalRouting {
    /** Smart tab reuse: a tab already showing [page] is reused; otherwise a new tab opens next to the active one. */
    fun plan(tabs: List<TabRef>, activeId: Int?, page: InternalPage): InternalPlan {
        tabs.firstOrNull { InternalPage.parse(it.url) == page }?.let { return InternalPlan.Switch(it.id) }
        val at = tabs.indexOfFirst { it.id == activeId }
        return InternalPlan.Open(if (at < 0) tabs.size else at + 1)
    }
}

/** The open-tab cap. The browser's own `mack://` pages are never blocked by it, so Settings, Downloads and the rest always open. */
object TabLimit {
    const val MAX_TABS = 12

    /** Whether a tab for [url] may open when [openCount] tabs are already open. */
    fun allows(url: String?, openCount: Int, max: Int = MAX_TABS) = openCount < max || InternalPage.isInternal(url)
}

/**
 * What a Start Page button asks the browser to open, as a bridge message `page:<name>[:<section>]`. The pages cannot use `open:mack://...`
 * (the WebView refuses every address that is not http or https), so this is the one way they reach the browser's own screens.
 */
object PageRoutes {
    private val settingsSections = setOf("privacy", "appearance", "downloads", "profiles", "search", "permissions", "passwords", "reset", "about")
    /** The tabs of About & Support a Start Page may open directly (`page:about:projects`). */
    private val aboutTabs = setOf("about", "projects", "support", "contact", "credits")

    fun parse(message: String): Pair<InternalPage, String?>? {
        if (!message.startsWith("page:")) return null
        val parts = message.removePrefix("page:").trim().lowercase().split(':')
        val page = InternalPage.entries.firstOrNull { it.host == parts[0] } ?: return null
        val section = parts.getOrNull(1)?.takeIf { (page == InternalPage.SETTINGS && it in settingsSections) || (page == InternalPage.ABOUT && it in aboutTabs) }
        return page to section
    }
}
