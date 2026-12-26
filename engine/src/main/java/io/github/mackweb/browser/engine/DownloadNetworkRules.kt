package io.github.mackweb.browser.engine

/** When a download has to wait for the network, as plain rules (unit-tested; the Android callback only feeds them). */
object DownloadNetworkRules {
    /** A running download must stop and wait: there is no network, or "Wi-Fi only" is on and the network is metered. */
    fun mustHold(wifiOnly: Boolean, online: Boolean, unmetered: Boolean): Boolean = !online || (wifiOnly && !unmetered)
    /** What the row says while it waits. */
    fun reason(wifiOnly: Boolean, online: Boolean): String = if (online && wifiOnly) "Waiting for Wi-Fi" else "Waiting for network"
}
