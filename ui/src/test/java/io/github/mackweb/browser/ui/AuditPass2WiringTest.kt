package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Source-wiring checks for the second audit pass. */
class AuditPass2WiringTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private fun read(n: String) = File(src + n).readText()

    @Test fun downloadsFollowTheNetwork() {
        val d = read("DownloadController.kt")
        assertTrue(d.contains("registerDefaultNetworkCallback(netWatch)"))
        assertTrue("an old controller must let go of its callback", d.contains("DownloadHub.controller === this@DownloadController") && d.contains("unregisterNetworkCallback(this)"))
        assertTrue(d.contains("DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, wifi)"))
        assertTrue("a dropped connection is a wait, not a failure", d.contains("HttpDownloadJob.Outcome.FAILED -> if (!isOnline()) { heldByNetwork += id"))
        // whatever the user stops by hand must not be restarted by the network coming back
        listOf("fun pause(id: Long) { heldByNetwork.remove(id)", "heldByNetwork.remove(id); waiting.remove(id)\n        if (lv?.job != null) lv.job?.cancel()").forEach { assertTrue(it, d.contains(it)) }
        assertEquals(2, Regex("heldByNetwork.remove\\(id\\); waiting.remove\\(id\\); live\\[id\\]\\?.job\\?.cancel\\(\\)").findAll(d).count())
    }
    @Test fun closingOrOpeningATabSavesTheSessionAtOnce() {
        val c = read("TabController.kt")
        val close = c.substring(c.indexOf("fun closeTab(tab: EngineTab)"), c.indexOf("private fun remember(tab: EngineTab)"))
        assertTrue("a closed tab came back after the process was killed", close.contains("signals.sessionChanged()"))
        val open = c.substring(c.indexOf("fun openTab(url: String?"), c.indexOf("fun closeTab(tab: EngineTab)"))
        assertTrue(open.contains("signals.sessionChanged()"))
    }
    // ---- found by the flow test of 27 Dec 2026 in the 2.0.5 download and confirmation code ----
    @Test fun aQueuedDownloadAlsoObeysWifiOnly() {
        val d = read("DownloadController.kt"); val next = d.substring(d.indexOf("private fun startNext()"), d.indexOf("private fun onJobEnd"))
        assertTrue(next.contains("DownloadNetworkRules.mustHold(dlPrefs.wifiOnly, online, onWifi())") && next.contains("heldByNetwork += next"))
        assertTrue("queued downloads are held when the network changes", d.contains("waiting.toList().forEach { id -> waiting.remove(id); heldByNetwork += id"))
    }
    @Test fun aPauseByTheUserAlwaysWins() {
        val d = read("DownloadController.kt")
        assertTrue(d.contains("fun pause(id: Long) { heldByNetwork.remove(id); waiting.remove(id); live[id]?.resumeWanted = false"))
        val all = d.substring(d.indexOf("fun pauseAll()"), d.indexOf("fun pauseAll()") + 260)
        assertTrue(all.contains("heldByNetwork.clear()") && all.contains("it.resumeWanted = false"))
        // a pause that lands while the connection is stalled ends as Paused, not Failed (which the network watcher would have restarted)
        val e = "../engine/src/main/java/io/github/mackweb/browser/engine/"
        assertTrue(File(e + "HttpDownloadJob.kt").readText().contains("return Result(stop ?: Outcome.FAILED"))
        assertTrue(File(e + "SegmentDownloader.kt").readText().contains("HttpDownloadJob.Result(stop ?: HttpDownloadJob.Outcome.FAILED"))
    }
    @Test fun theRowSaysWhyADownloadIsWaiting() {
        assertTrue(read("SidebarPanels.kt").contains("d.error?.takeIf { it.startsWith(\"Waiting for\") } ?: \"Paused\""))
        assertTrue(read("DownloadController.kt").contains("error = if (id in heldByNetwork) it.error else null"))
    }
    @Test fun clearAllHistorySaysHowMuchItReallyClears() {
        val s = read("SidebarPanels.kt")
        assertTrue("the count is the whole history, not the search result", s.contains("store.history().size.let { n -> \"All \$n visited"))
        assertTrue(s.contains("not only the ones this search shows"))
    }
    @Test fun deletingARunningDownloadLetsTheQueueMoveOn() {
        assertTrue(read("DownloadController.kt").contains("val lv = live[id] ?: run { startNext(); signals.renderPanel(); return }"))
    }
    @Test fun destructiveActionsAskFirst() {
        val s = read("SidebarPanels.kt")
        assertTrue(s.contains("\"Clear all history?\"") && s.contains("\"Delete this download?\""))
        assertFalse("a finished download must not be deleted without asking", s.contains("downloads.share(d.id) }; add(\"Delete\""))
    }
    @Test fun aPrivateTabIsRefusedWhenProfilesCannotBeKeptApart() {
        assertTrue(read("TabController.kt").contains("if (private && !profiles.isGuest && !engine.supportsProfiles)"))
    }
}
