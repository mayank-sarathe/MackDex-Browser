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
