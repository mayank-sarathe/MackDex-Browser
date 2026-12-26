package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class DownloadResilienceTest {
    @Test fun aWeakEtagIsNeverSentAsIfRange() {
        assertNull(HttpHops.ifRange("W/\"abc\"")); assertNull(HttpHops.ifRange(" w/\"abc\"")); assertNull(HttpHops.ifRange(null))
        assertEquals("\"abc\"", HttpHops.ifRange("\"abc\""))
        assertEquals("Wed, 21 Oct 2026 07:28:00 GMT", HttpHops.ifRange("Wed, 21 Oct 2026 07:28:00 GMT"))   // a Last-Modified date is allowed
    }
    @Test fun aWeakEtagIsComparedByHandSoAChangedFileIsStillNoticed() {
        assertTrue(HttpHops.changed("W/\"v1\"", "W/\"v2\""))
        assertFalse(HttpHops.changed("W/\"v1\"", "W/\"v1\""))
        assertFalse(HttpHops.changed("W/\"v1\"", null))          // the answer carries no ETag: nothing to compare
        assertFalse(HttpHops.changed("\"strong\"", "\"other\"")) // strong validators are checked by the server through If-Range
        assertFalse(HttpHops.changed(null, "\"x\""))
    }
    @Test fun downloadsWaitForTheNetworkInsteadOfFailing() {
        assertTrue(DownloadNetworkRules.mustHold(wifiOnly = false, online = false, unmetered = false))
        assertTrue(DownloadNetworkRules.mustHold(wifiOnly = true, online = true, unmetered = false))    // Wi-Fi only, now on mobile data
        assertFalse(DownloadNetworkRules.mustHold(wifiOnly = true, online = true, unmetered = true))
        assertFalse(DownloadNetworkRules.mustHold(wifiOnly = false, online = true, unmetered = false))  // mobile data is fine when the switch is off
        assertEquals("Waiting for Wi-Fi", DownloadNetworkRules.reason(wifiOnly = true, online = true))
        assertEquals("Waiting for network", DownloadNetworkRules.reason(wifiOnly = true, online = false))
        assertEquals("Waiting for network", DownloadNetworkRules.reason(wifiOnly = false, online = false))
    }
}
