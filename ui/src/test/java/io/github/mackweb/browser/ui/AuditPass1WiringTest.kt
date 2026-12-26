package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Source-wiring checks for the first audit pass (the behaviour lives in Android classes that JVM tests cannot run). */
class AuditPass1WiringTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private fun read(n: String) = File(src + n).readText()

    @Test fun aCrashedTabIsReplacedEvenAtTheTabLimitAndStaysPrivate() {
        val l = read("BrowserTabListener.kt"); val branch = l.substring(l.indexOf("LoadError.CRASHED"), l.indexOf("override fun onCreateTab"))
        assertTrue(branch.contains("private = tab.isPrivate") && branch.contains("replacing = true"))
        assertFalse("the dead tab must be closed even when no replacement opened", branch.contains("?: return"))
        assertTrue(branch.contains("tabs.closeTab(tab)"))
        assertTrue(read("TabController.kt").contains("if (!replacing && !io.github.mackweb.browser.engine.TabLimit.allows(url, model.size))"))
    }
    @Test fun linksOpenedFromAPrivateTabStayPrivateAndItsIconsAreNotSaved() {
        val c = read("ContextMenuController.kt")
        assertTrue(c.contains("CtxAction.OPEN_LINK_TAB -> p.linkUrl?.let { tabs.openTab(it, select = false, private = tab.isPrivate)"))
        assertTrue(c.contains("split.openInSplit(it, private = tab.isPrivate)"))
        assertTrue(read("SplitPanes.kt").contains("tabs.openTab(url, select = false, private = private)"))
        assertTrue(read("BrowserTabListener.kt").contains("if (!tab.isPrivate) favicons.capture(tab.url, tab.favicon)"))
    }
    @Test fun shieldsCountsAreHandledOnTheMainThread() {
        val b = read("BrowserComponent.kt"); val i = b.indexOf("shields.onBlocked = {")
        assertTrue(b.substring(i, i + 200).contains("signals.ui.post {"))
    }
    @Test fun downloadWorkersCannotTakeTheAppDown() {
        val d = read("DownloadController.kt")
        assertTrue(d.contains("try { job.run() } catch (t: Throwable)"))
        assertTrue(d.contains("d.state == DownloadState.CANCELED.name || !part.exists()"))
        assertEquals(2, Regex("catch \\(t: Throwable\\) \\{ ?\\n? *android.util.Log.w\\(\"MdxDl\", \"save failed").findAll(d).count())
    }
    @Test fun appLinksGoThroughTheConfirmationAndOnlyForTheFrontTab() {
        assertTrue(read("BrowserTabListener.kt").contains("if (tab === current) overlays.externalLinks.ask(tab, link)"))
        val p = read("ExternalLinkPrompt.kt")
        assertTrue(p.contains("i.component = null") && p.contains("i.selector = null") && p.contains("Intent.CATEGORY_BROWSABLE"))
        assertTrue(p.contains("consent = true") && p.contains("guardMs = 500"))
        // penetration test, 27 Dec 2026: no fallback page before the user answered, only NEW_TASK survives, the site is named, a quiet period after each question
        assertTrue(p.contains("val intent = intentFor(link, context.packageName) ?: return"))
        assertTrue(p.contains("i.flags = Intent.FLAG_ACTIVITY_NEW_TASK") && p.contains("UrlPolicy.webHostOf(tab.url)"))
        assertTrue(p.contains("!throttle.mayAsk(tab.id)") && p.contains("throttle.asked(tab.id)"))
        val w = File("../engine-webview/src/main/java/io/github/mackweb/browser/engine/webview/WebViewTab.kt").readText()
        assertTrue(w.contains("ExternalLinks.mayAsk(request.isForMainFrame, request.hasGesture(), request.isRedirect)"))
        assertTrue(w.contains("UrlPolicy.rememberHttpChoice(wanted)") && w.contains("UrlPolicy.rememberHttpChoice(u)"))
        assertTrue("Try HTTP only from a tap on the main frame", w.contains("if (request.isForMainFrame && request.hasGesture() && !request.isRedirect) openDowngrade(target)"))
    }
}
