package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionFrontIndexTest {
    private fun idx(flags: String, current: Int) = SessionStore.frontIndex(flags.map { it == 'y' }, current)

    @Test fun withEveryTabSavedTheIndexIsUnchanged() { assertEquals(2, idx("yyy", 2)); assertEquals(0, idx("yyy", 0)) }
    @Test fun aStartPageTabAheadOfTheFrontTabNoLongerShiftsIt() {
        assertEquals(1, idx("ynyy", 2))   // open: A, StartPage, B(front), C -> saved: A, B, C -> B is 1 (the old count said 2 = C)
        assertEquals(0, idx("nny", 2))
    }
    @Test fun whenTheFrontTabIsNotSavedTheOneBeforeItIsChosen() {
        assertEquals(0, idx("yny", 1)); assertEquals(0, idx("nyy", 0)); assertEquals(1, idx("yyn", 2))
    }
    @Test fun nothingSavedOrNoFrontTabGivesZero() { assertEquals(0, idx("nn", 1)); assertEquals(0, idx("", 0)); assertEquals(0, idx("yy", -1)) }
}
