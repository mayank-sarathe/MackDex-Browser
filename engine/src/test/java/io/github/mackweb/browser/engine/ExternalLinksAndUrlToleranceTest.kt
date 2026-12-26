package io.github.mackweb.browser.engine

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ExternalLinksAndUrlToleranceTest {
    @After fun reset() = UrlPolicy.forgetHttpChoices()

    @Test fun appLinksAreRecognisedWithPlainWords() {
        assertEquals("a phone call", ExternalLinks.parse("tel:+911234567890")!!.what)
        assertEquals("an email", ExternalLinks.parse("mailto:a@b.example?subject=Hi")!!.what)
        assertEquals("a UPI payment app", ExternalLinks.parse("upi://pay?pa=shop@bank&am=10")!!.what)
        assertEquals("the app store", ExternalLinks.parse("market://details?id=com.example")!!.what)
        assertEquals("another app", ExternalLinks.parse("zoommtg://zoom.us/join?confno=1")!!.what)
    }
    @Test fun webAddressesAndDangerousSchemesAreNeverHandedToAnotherApp() {
        for (u in listOf("https://example.com", "http://example.com", "javascript:alert(1)", "file:///sdcard/x", "content://media/1", "data:text/html,x",
            "blob:https://example.com/1", "about:blank", "mack://settings", "mackdex://settings", "mdxhttp:x", "not a link", "")) assertNull(u, ExternalLinks.parse(u))
    }
    @Test fun intentLinksGiveTheirWebFallbackAndCannotWrapALocalFile() {
        val l = ExternalLinks.parse("intent://pay/#Intent;scheme=upi;package=com.bank.app;S.browser_fallback_url=https%3A%2F%2Fbank.example%2Fget;end")!!
        assertEquals("intent", l.scheme); assertEquals("a UPI payment app", l.what); assertEquals("https://bank.example/get", l.fallback)
        assertNull(ExternalLinks.parse("intent://x/#Intent;scheme=zxing;S.browser_fallback_url=javascript%3Aalert(1);end")!!.fallback)   // only an http(s) fallback counts
        assertNull(ExternalLinks.parse("intent:///sdcard/secret#Intent;scheme=file;end"))
        assertNull(ExternalLinks.parse("intent:///x#Intent;scheme=content;end"))
        assertNull(ExternalLinks.parse("intent://no-intent-part"))
    }
    @Test fun onlyTheMainFrameAfterATapOrARedirectMayAsk() {
        assertTrue(ExternalLinks.mayAsk(mainFrame = true, gesture = true, redirect = false))
        assertTrue(ExternalLinks.mayAsk(mainFrame = true, gesture = false, redirect = true))
        assertFalse(ExternalLinks.mayAsk(mainFrame = true, gesture = false, redirect = false))   // a timer or script on its own
        assertFalse(ExternalLinks.mayAsk(mainFrame = false, gesture = true, redirect = false))   // an ad frame
    }
    @Test fun addressesThatJavaNetUriRejectsAreStillWebAddresses() {
        for (u in listOf("https://example.com/a|b", "https://example.com/?q={x}", "https://example.com/^caret", "https://example.com/100%", "https://example.com/a b"))
            assertTrue(u, UrlPolicy.isNavigable(u))
        assertEquals("https://example.com/a|b", UrlPolicy.upgradeToHttps("http://example.com/a|b"))
        assertEquals("example.com", UrlPolicy.webHostOf("https://user@example.com:8443/x"))
        assertEquals("[::1]", UrlPolicy.webHostOf("http://[::1]:8080/"))
        assertFalse(UrlPolicy.isNavigable("intent://x")); assertFalse(UrlPolicy.isNavigable("file:///x")); assertFalse(UrlPolicy.isNavigable("example.com"))
    }
    @Test fun aSiteOpenedOverHttpByChoiceStaysOnHttpForThisRunOnly() {
        assertEquals("https://router.example/a", UrlPolicy.upgradeToHttps("http://router.example/a"))
        UrlPolicy.rememberHttpChoice("http://router.example/login")
        assertEquals("http://router.example/a", UrlPolicy.upgradeToHttps("http://router.example/a"))
        assertEquals("http://ROUTER.example/b", UrlPolicy.upgradeToHttps("http://ROUTER.example/b"))
        assertEquals("https://other.example/", UrlPolicy.upgradeToHttps("http://other.example/"))   // the choice is per host
        UrlPolicy.rememberHttpChoice("https://secure.example/")                                       // an https address is not an http choice
        assertEquals("https://secure.example/x", UrlPolicy.upgradeToHttps("http://secure.example/x"))
        UrlPolicy.forgetHttpChoices()
        assertEquals("https://router.example/a", UrlPolicy.upgradeToHttps("http://router.example/a"))
    }
}
