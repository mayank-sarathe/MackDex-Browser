package io.github.mackweb.browser.engine

/**
 * Links that belong to another app: `tel:`, `mailto:`, `upi:`, `intent:`, `market:`, `whatsapp:` and the like. The browser never opens
 * them by itself. The UI asks "Open in another app?" first, and only for a navigation of the whole page that the user started.
 * Pure JVM so the rules are unit-tested.
 */
object ExternalLinks {
    /** What the confirmation shows, and where to go when the user declines or no app answers. */
    class Link(val url: String, val scheme: String, /** Plain words for the dialog, e.g. "a phone call". */ val what: String, /** An http(s) page the link itself offers instead (`intent:` only). */ val fallback: String?)

    /** Never handed to another app: these either run code, read local data, or are the browser's own. */
    private val REFUSED = setOf("javascript", "data", "file", "content", "blob", "view-source", "vbscript", "filesystem", "about", "chrome", "chrome-extension",
        "http", "https", "ws", "wss", "ftp", InternalPage.SCHEME, InternalPage.LEGACY_SCHEME, "mdxhttp", CrashRecovery.EXTERNAL_SCHEME)

    private val WORDS = mapOf(
        "tel" to "a phone call", "sms" to "a text message", "smsto" to "a text message", "mms" to "a text message", "mailto" to "an email",
        "geo" to "a map", "upi" to "a UPI payment app", "market" to "the app store", "whatsapp" to "WhatsApp", "tg" to "Telegram",
    )
    private val FALLBACK = Regex("[#;]S\\.browser_fallback_url=([^;]+)")

    /** The link to ask about, or null when [url] is a web address, is refused outright, or is not a link at all. */
    fun parse(url: String): Link? {
        val scheme = UrlPolicy.schemeOf(url) ?: return null
        if (scheme in REFUSED || url.length > 8192) return null
        if (scheme == "intent") {
            // intent://host/path#Intent;scheme=...;package=...;S.browser_fallback_url=https%3A%2F%2F...;end
            if (!url.contains("#Intent;")) return null
            val fb = FALLBACK.find(url)?.groupValues?.get(1)?.let { try { java.net.URLDecoder.decode(it, "UTF-8") } catch (_: Exception) { null } }?.takeIf { UrlPolicy.isNavigable(it) }
            // Android uses the LAST `scheme=` when it parses the intent, so the wording and the refusal must look at every one.
            val schemes = Regex(";scheme=([a-zA-Z][a-zA-Z0-9+.-]*)").findAll(url).map { it.groupValues[1].lowercase() }.toList()
            if (schemes.any { it in REFUSED && it != "http" && it != "https" }) return null   // an intent: wrapper around file:, content: ...
            val inner = schemes.lastOrNull()
            return Link(url, scheme, WORDS[inner] ?: "another app", fb)
        }
        return Link(url, scheme, WORDS[scheme] ?: "another app", null)
    }

    /**
     * Whether the page may raise the question at all: only for the main frame, and only when the user tapped something or the address
     * arrived as a redirect of a navigation (a payment page that answers with `upi:`). A frame, an ad or a timer cannot.
     */
    fun mayAsk(mainFrame: Boolean, gesture: Boolean, redirect: Boolean): Boolean = mainFrame && (gesture || redirect)

    /**
     * Stops a page asking again and again. A redirect needs no tap, so a script could raise the question in a loop; after the user says
     * no (or after any question) the same tab stays quiet for [QUIET_MS].
     */
    class Throttle(private val clock: () -> Long = System::currentTimeMillis) {
        private val quietUntil = HashMap<Int, Long>()
        fun mayAsk(tabId: Int): Boolean = clock() >= (quietUntil[tabId] ?: 0L)
        fun asked(tabId: Int) { quietUntil[tabId] = clock() + QUIET_MS; if (quietUntil.size > 64) quietUntil.entries.removeAll { it.value < clock() } }
        companion object { const val QUIET_MS = 8_000L }
    }
}
