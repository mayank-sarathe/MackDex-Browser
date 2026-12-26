package io.github.mackweb.browser.engine


/** Which URLs the browser will navigate to, and how typed text becomes a URL. Pure JVM so it is unit-tested. */
object UrlPolicy {
    const val SEARCH_TEMPLATE = "https://duckduckgo.com/?q="
    /** The Start Page tab (a new tab or Home): the browser draws its own page over this address. */
    const val BLANK = "about:blank"
    /** What typing `about:blank` opens: a truly empty page. The fragment keeps it apart from [BLANK], which shows the Start Page. */
    const val BLANK_PAGE = "about:blank#blank"

    private val DANGEROUS = Regex("^\\s*(javascript|data|file|content|intent|blob|view-source|vbscript|filesystem):", RegexOption.IGNORE_CASE)
    private val HAS_HTTP_SCHEME = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
    private val HOST_LIKE = Regex("^([\\w-]+\\.)+[a-zA-Z]{2,}(:\\d{1,5})?([/?#]\\S*)?$")
    private val IPV4 = Regex("^(\\d{1,3}\\.){3}\\d{1,3}(:\\d{1,5})?([/?#]\\S*)?$")
    private val LOCALHOST = Regex("^localhost(:\\d{1,5})?([/?#]\\S*)?$", RegexOption.IGNORE_CASE)

    private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):")
    // Chromium treats a backslash like a slash in http(s) addresses, so it ends the authority here too: otherwise
    // `http://shown.example\@other.example/` would be read as host `other.example` by this code and `shown.example` by the WebView.
    private val WEB_HOST = Regex("^https?://(?:[^/\\\\?#@]*@)?(\\[[^\\]]*\\]|[^/\\\\?#:]*)", RegexOption.IGNORE_CASE)
    /** The only shape of web address the browser loads: scheme, exactly `://`, then a host character. */
    private val WEB_FORM = Regex("^https?://[^/\\\\?#\\s]", RegexOption.IGNORE_CASE)
    private val LOOPBACK_V4 = Regex("^127(\\.\\d{1,3}){3}$")

    /** The lower-case scheme of [url], or null. Tolerant on purpose: `java.net.URI` throws on `|`, `{}`, `^` or a bad `%`, which real pages use. */
    fun schemeOf(url: String): String? = SCHEME.find(url)?.groupValues?.get(1)?.lowercase()

    /** The host of an http(s) address without strict parsing (see [schemeOf]); null for anything else. */
    fun webHostOf(url: String): String? = WEB_HOST.find(url)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    /** Only web pages (and about:blank) may be loaded. Everything else (intent:, file:, javascript: ...) is refused. */
    fun isNavigable(url: String): Boolean {
        if (url == BLANK || url == BLANK_PAGE) return true
        // Tolerant about what a path may contain, strict about the front: `http:/host`, `http:\\host`, a leading space or a control
        // character are all "fixed up" by Chromium into a real address, which would let them slip past the https upgrade below.
        if (url.any { it < ' ' || it == '\u007f' }) return false
        return WEB_FORM.containsMatchIn(url)
    }

    /** Hosts the user chose to open over plain http ("Try HTTP" on the error page), for this run of the app only. Never saved. */
    private val httpChosen: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    fun rememberHttpChoice(url: String) { webHostOf(url)?.lowercase()?.let { if (url.startsWith("http://", true)) httpChosen += it } }
    fun choseHttp(host: String): Boolean = host.lowercase() in httpChosen
    fun forgetHttpChoices() = httpChosen.clear()

    /** Loopback only. LAN addresses are not exempt: they get https like everything else (error page offers an escape). */
    fun isLoopback(host: String): Boolean =
        host.equals("localhost", true) || host.endsWith(".localhost", true) || host == "::1" || host == "[::1]" || LOOPBACK_V4.matches(host)   // not startsWith("127."): 127.example.com is not loopback

    /** Plain http becomes https, except for loopback. Anything else is returned unchanged. */
    fun upgradeToHttps(url: String): String {
        if (!url.startsWith("http://", ignoreCase = true)) return url
        val host = webHostOf(url) ?: return url
        // A site the user already opened over http stays on http: without this every link on an http-only site (a router, a Wi-Fi login
        // page) is upgraded again, fails again and shows the error page again.
        return if (isLoopback(host) || choseHttp(host)) url else "https://" + url.substring("http://".length)
    }

    fun isSecure(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /** Turn omnibox text into a URL: a web address, or a search. Never produces a non-web scheme. */
    fun resolveInput(input: String): String = resolveInput(input, null, emptyList())

    /** As above, but searches go to [engine] (default DuckDuckGo) and `@keyword query` goes to the engine that owns the keyword. */
    fun resolveInput(input: String, engine: SearchEngine?, engines: List<SearchEngine>): String {
        val text = input.trim()
        if (text.isEmpty()) return BLANK
        if (text.equals(BLANK, true) || text.equals(BLANK_PAGE, true)) return BLANK_PAGE   // never a web search for "about:blank"
        SearchEngines.parseBang(text, engines)?.let { return if (it.query.isEmpty()) BLANK else it.engine.urlFor(it.query) }
        if (InternalPage.parse(text) != null) return text   // the browser's own pages: the UI opens them as tabs
        if (DANGEROUS.containsMatchIn(text)) return search(text, engine)
        if (HAS_HTTP_SCHEME.matches(text)) return upgradeToHttps(text)
        if (LOCALHOST.matches(text) || (IPV4.matches(text) && text.startsWith("127."))) return "http://$text"
        if (IPV4.matches(text)) return "https://$text"
        if (HOST_LIKE.matches(text)) return "https://$text"
        return search(text, engine)
    }

    private fun search(text: String, engine: SearchEngine?) =
        engine?.urlFor(text) ?: (SEARCH_TEMPLATE + java.net.URLEncoder.encode(text, "UTF-8"))
}
