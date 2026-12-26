package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.ExternalLinks

/**
 * "Open in another app?" for a link the browser does not handle itself (`tel:`, `mailto:`, `upi:`, `intent:`, `market:` ...).
 * Nothing is started until the user taps Open. One question at a time, so a page cannot stack dialogs. When no app answers, the
 * link's own web fallback is loaded if it has one; otherwise the user is told so.
 */
class ExternalLinkPrompt(private val context: Context, private val kit: () -> Kit, private val toast: (String) -> Unit) {
    private var dialog: Dialog? = null

    fun ask(tab: EngineTab, link: ExternalLinks.Link) {
        if (dialog?.isShowing == true) return
        val intent = intentFor(link, context.packageName)
        if (intent == null) { noApp(tab, link); return }
        val shown = if (link.url.length > 140) link.url.take(140) + "…" else link.url
        dialog = StyledDialog.show(context, kit(), "Open in another app?", "This page wants to open ${link.what}. Mack will hand this link to the app you choose:\n\n$shown",
            positive = "Open", negative = "Stay in Mack", guardMs = 500, consent = true) {
            try { context.startActivity(intent) } catch (_: Exception) { noApp(tab, link) }
        }
    }

    private fun noApp(tab: EngineTab, link: ExternalLinks.Link) {
        val fb = link.fallback
        if (fb != null) tab.loadUrl(fb) else toast("No app on this device can open this link")
    }

    companion object {
        /**
         * The intent for [link], hardened the way browsers do it: browsable targets only, no explicit component, no selector, no
         * permission-granting flags, and never this app itself. Null when the link cannot be turned into a safe intent.
         */
        fun intentFor(link: ExternalLinks.Link, ownPackage: String): Intent? {
            val i = try {
                if (link.scheme == "intent") Intent.parseUri(link.url, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(link.url))
            } catch (_: Exception) { return null }
            val dataScheme = i.data?.scheme?.lowercase()
            if (dataScheme == "file" || dataScheme == "content" || dataScheme == "javascript") return null
            if (i.`package` == ownPackage || i.component?.packageName == ownPackage) return null
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null
            i.selector = null
            i.flags = i.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION).inv()
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return i
        }
    }
}
