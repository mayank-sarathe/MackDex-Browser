package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ServerSocket

/** A server may redirect a download to `ftp:` or `file:`. That has to end as a failed download, never as an uncaught ClassCastException. */
class DownloadRedirectSafetyTest {
    /** Answers every request with a 302 to [location] and records the Referer it was sent. */
    private class Redirector(val location: String) {
        val ss = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1")); val port get() = ss.localPort
        @Volatile var referer: String? = null
        init { Thread { while (true) { val s = try { ss.accept() } catch (_: Exception) { break }
            Thread { s.use { val r = it.getInputStream().bufferedReader(); r.readLine()
                while (true) { val l = r.readLine(); if (l.isNullOrEmpty()) break; if (l.startsWith("Referer:", true)) referer = l.substringAfter(':').trim() }
                it.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: $location\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) } }.start() } }.apply { isDaemon = true }.start() }
        fun close() = ss.close()
    }
    private fun tmp(suffix: String) = File.createTempFile("dlr", suffix).also { it.delete(); it.deleteOnExit() }

    @Test fun onlyWebAddressesAreOpenedOrFollowed() {
        assertEquals("https://b.example/x", HttpHops.next("https://a.example/dir/f", "https://b.example/x"))
        assertEquals("https://a.example/dir/g", HttpHops.next("https://a.example/dir/f", "g"))
        for (bad in listOf("ftp://a.example/f", "file:///etc/hosts", "jar:file:///x.jar!/y")) {
            try { HttpHops.next("https://a.example/f", bad); fail("followed $bad") } catch (_: IOException) {}
            try { HttpHops.open(bad); fail("opened $bad") } catch (_: IOException) {}
        }
    }
    @Test fun singleStreamJobFailsCleanlyOnAnFtpRedirectAndSendsTheReferer() {
        val srv = Redirector("ftp://127.0.0.1/file.bin")
        val r = HttpDownloadJob("http://127.0.0.1:${srv.port}/f.bin", tmp(".part"), "UA", { null }, { _, _ -> }, referer = "https://page.example/").run()
        srv.close()
        assertEquals(HttpDownloadJob.Outcome.FAILED, r.outcome); assertTrue(r.message, r.message.contains("ftp"))
        assertEquals("https://page.example/", srv.referer)
    }
    @Test fun segmentedJobFailsCleanlyOnAFileRedirect() {
        val srv = Redirector("file:///etc/hosts")
        val r = SegmentDownloader("http://127.0.0.1:${srv.port}/f.bin", tmp(".part"), tmp(".seg"), "UA", null, { null }, { _, _ -> }, 4).run()
        srv.close()
        assertEquals(HttpDownloadJob.Outcome.FAILED, r.outcome)
    }
}
