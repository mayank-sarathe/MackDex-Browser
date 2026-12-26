package io.github.mackweb.browser.engine

import java.security.MessageDigest

/**
 * SponsorBlock (https://sponsor.ajay.app, GPL-3.0 client / CC BY-NC-SA 4.0 database): looks segments up by the first four hex characters
 * of SHA-256(videoId), so the video being watched is never sent, only a prefix shared by about a hundred other videos.
 * Default OFF; nothing here runs, and no request is made, unless the user turns it on.
 */
object SponsorBlock {
    const val DEFAULT_ON = false
    const val API = "https://sponsor.ajay.app/api/skipSegments/"
    /** Categories the user can pick. `sponsor` alone by default. */
    val CATEGORIES = listOf("sponsor", "intro", "outro", "selfpromo")
    val DEFAULT_CATEGORIES = setOf("sponsor")

    class Segment(val start: Double, val end: Double, val category: String, val uuid: String)

    /** First four lowercase hex characters of SHA-256 of the ASCII video id. */
    fun hashPrefix(videoId: String): String =
        MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }.substring(0, 4)

    private val ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** The 11-character id of a YouTube watch / shorts / embed / youtu.be URL, or null for anything else (home, search, other sites). */
    fun videoIdOf(url: String?): String? {
        if (url == null) return null
        val u = try { java.net.URI(url) } catch (_: Exception) { return null }
        if (u.scheme != "https") return null
        val host = (u.host ?: return null).lowercase().removePrefix("www.").removePrefix("m.")
        val path = u.path.orEmpty()
        val id = when {
            host == "youtube.com" && path == "/watch" -> u.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.substring(2)
            host == "youtube.com" && (path.startsWith("/shorts/") || path.startsWith("/embed/") || path.startsWith("/live/")) -> path.split('/').getOrNull(2)
            host == "youtu.be" -> path.removePrefix("/").substringBefore('/')
            else -> null
        }
        return id?.takeIf { ID.matches(it) }
    }

    /** The lookup URL for [videoId]: the hash prefix and the wanted categories, skip-type actions only. */
    fun requestUrl(videoId: String, categories: Set<String>): String {
        val cats = CATEGORIES.filter { it in categories }.ifEmpty { DEFAULT_CATEGORIES.toList() }
        val json = cats.joinToString(",", "[", "]") { "\"$it\"" }
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        return "$API${hashPrefix(videoId)}?categories=${enc(json)}&actionTypes=${enc("[\"skip\"]")}&service=YouTube"
    }

    /**
     * The segments of [videoId] in a prefix response (a JSON array of `{videoID, segments:[{segment:[s,e], category, actionType, UUID}]}`
     * for every video sharing the prefix). Other videos' entries, other categories and non-skip actions are dropped; bad ranges too.
     */
    fun segmentsFor(videoId: String, categories: Set<String>, responseJson: String): List<Segment> {
        val root = try { MiniJson.parse(responseJson) } catch (_: Exception) { return emptyList() } as? List<*> ?: return emptyList()
        val out = ArrayList<Segment>()
        for (v in root) {
            val o = v as? Map<*, *> ?: continue
            if (o["videoID"] != videoId) continue
            for (sg in (o["segments"] as? List<*>).orEmpty()) {
                val m = sg as? Map<*, *> ?: continue
                val cat = m["category"] as? String ?: continue
                if (cat !in categories) continue
                val action = m["actionType"] as? String ?: "skip"
                if (action != "skip") continue
                val r = m["segment"] as? List<*> ?: continue
                val s = (r.getOrNull(0) as? Number)?.toDouble() ?: continue
                val e = (r.getOrNull(1) as? Number)?.toDouble() ?: continue
                if (s < 0 || e <= s || e - s > 6 * 3600) continue
                out += Segment(s, e, cat, m["UUID"] as? String ?: "$cat-$s")
            }
        }
        return out.sortedBy { it.start }
    }

    /** JS that hands [segments] for [videoId] to the page-side skipper (see [SCRIPT]). */
    fun deliver(videoId: String, segments: List<Segment>): String {
        val arr = segments.joinToString(",", "[", "]") { "{s:${it.start},e:${it.end},c:\"${it.category}\",u:\"${it.uuid.filter { ch -> ch.isLetterOrDigit() || ch == '-' || ch == '_' }}\"}" }
        return "(function(){var k=window.__mdxSB;if(k)k.set(\"$videoId\",$arr)})()"
    }

    /** Installs the skipper once per page: seeks past a segment, shows a small "Skipped … · Undo" chip, and honours Undo. */
    const val SCRIPT = """(function(){if(window.__mdxSB)return;var S={vid:'',segs:[],undone:{},last:null,toast:null,tmr:0};window.__mdxSB=S;
function cur(){try{var u=new URL(location.href);if(u.pathname==='/watch')return u.searchParams.get('v')||'';var m=u.pathname.match(/^\/(?:shorts|embed|live)\/([\w-]{11})/);return m?m[1]:''}catch(e){return ''}}
function chip(msg,undo){try{var t=S.toast;if(!t||!t.isConnected){t=document.createElement('div');t.setAttribute('style','position:fixed;left:50%;bottom:72px;transform:translateX(-50%);z-index:2147483647;background:rgba(28,28,32,.94);color:#fff;font:13px/1.2 sans-serif;padding:9px 14px;border-radius:18px;display:flex;gap:12px;align-items:center;pointer-events:auto');(document.body||document.documentElement).appendChild(t);S.toast=t}
t.textContent='';var a=document.createElement('span');a.textContent=msg;t.appendChild(a);if(undo){var b=document.createElement('b');b.textContent='Undo';b.setAttribute('style','color:#8ab4ff;cursor:pointer;padding:2px 4px');b.onclick=function(){undo();t.remove()};t.appendChild(b)}
clearTimeout(S.tmr);S.tmr=setTimeout(function(){t.remove()},4500)}catch(e){}}
S.set=function(v,s){S.vid=v;S.segs=s;S.undone={};S.last=null};
function tick(){var v=document.querySelector('video');if(!v||!S.segs.length||S.vid!==cur())return;var t=v.currentTime;
for(var i=0;i<S.segs.length;i++){var g=S.segs[i];if(S.undone[g.u])continue;if(t>=g.s&&t<g.e-0.3){S.last={from:t,u:g.u};v.currentTime=g.e;
chip('Skipped '+(g.c==='sponsor'?'sponsor':g.c)+' segment',function(){S.undone[g.u]=1;v.currentTime=Math.max(0,g.s)});break}}}
setInterval(tick,250)})()"""
}

/** A small JSON reader (objects, arrays, strings, numbers, booleans, null): enough for API replies, with no org.json so it runs in plain JVM tests. */
object MiniJson {
    fun parse(s: String): Any? { val p = P(s); val v = p.value(); p.ws(); if (p.i != s.length) error("trailing data"); return v }

    private class P(val s: String) {
        var i = 0
        /** Nesting is capped: a reply made of thousands of `[` would otherwise overflow the stack and take the app down. */
        var depth = 0
        fun <T> nested(f: () -> T): T { if (++depth > 64) error("nested too deeply"); try { return f() } finally { depth-- } }
        fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun value(): Any? {
            ws(); if (i >= s.length) error("eof")
            return when (val c = s[i]) {
                '{' -> nested { obj() }; '[' -> nested { arr() }; '"' -> str()
                't' -> lit("true", true); 'f' -> lit("false", false); 'n' -> lit("null", null)
                else -> if (c == '-' || c.isDigit()) num() else error("unexpected $c")
            }
        }
        fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, i)) error("bad literal"); i += w.length; return v }
        fun num(): Double { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; return s.substring(st, i).toDouble() }
        fun str(): String {
            i++; val b = StringBuilder()
            while (true) {
                if (i >= s.length) error("unterminated string")
                val c = s[i++]
                when (c) {
                    '"' -> return b.toString()
                    '\\' -> { when (val e = s[i++]) { 'n' -> b.append('\n'); 't' -> b.append('\t'); 'r' -> b.append('\r'); 'b' -> b.append('\b'); 'f' -> b.append('\u000c')
                        'u' -> { b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }; else -> b.append(e) } }
                    else -> b.append(c)
                }
            }
        }
        fun arr(): List<Any?> { i++; val l = ArrayList<Any?>(); ws(); if (s[i] == ']') { i++; return l }
            while (true) { l += value(); ws(); when (s[i++]) { ',' -> {}; ']' -> return l; else -> error("bad array") } } }
        fun obj(): Map<String, Any?> { i++; val m = LinkedHashMap<String, Any?>(); ws(); if (s[i] == '}') { i++; return m }
            while (true) { ws(); val k = str(); ws(); if (s[i++] != ':') error("expected :"); m[k] = value(); ws(); when (s[i++]) { ',' -> {}; '}' -> return m; else -> error("bad object") } } }
    }
}
