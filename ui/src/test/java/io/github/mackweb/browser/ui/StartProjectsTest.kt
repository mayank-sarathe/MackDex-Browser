package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.PageRoutes
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** "More from Dynamic Mack": the showcase on the Classic Start Page, the button on Material You, and the Projects tab they open. */
class StartProjectsTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val home = File("src/main/res/raw/home.html").readText()
    private val my = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
    private val myCss = File("src/main/assets/material-you/my-mackdex.css").readText()
    private val about = File(src + "AboutPage.kt").readText()
    private val section = home.substring(home.indexOf("<section class=\"pwrap\""), home.indexOf("</section>", home.indexOf("<section class=\"pwrap\"")))

    @Test fun showcaseSitsBelowFavoritesAndLinksOnlyToTheDevelopersPublicPages() {
        assertTrue(home.indexOf("id=\"pcard\"") > home.indexOf("id=\"fav\""))
        val links = Regex("href=\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.toList()
        assertEquals(listOf("https://github.com/mayank-sarathe/MackDex", "https://github.com/mayank-sarathe/VisionPath-Showcase"), links)
    }
    @Test fun theArtIsBundledSoNothingIsFetchedUntilAButtonIsTapped() {
        assertFalse(section.contains("<img")); assertFalse(section.contains("url(http")); assertFalse(section.contains("src="))
        assertTrue(section.contains("id=\"artMackdex\"") && section.contains("id=\"artVisionpath\""))
    }
    @Test fun theSectionSaysWhatItIsAndVisionPathIsNotOversold() {
        assertTrue(section.contains("not paid ads"))
        assertTrue(section.contains("Prototype") && section.contains("not been tested with blind or low-vision people"))
        assertTrue(about.contains("has not been tested with blind or low-vision people yet") && about.contains("not a product or a medical device"))
    }
    @Test fun everyButtonGoesSomewhereReal() {
        val pages = Regex("data-page=\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("page:about:projects", "page:about", "page:about:support"), pages)
        assertEquals(InternalPage.ABOUT to "projects", PageRoutes.parse("page:about:projects"))
        assertEquals(InternalPage.ABOUT to "support", PageRoutes.parse("page:about:support"))
        assertEquals(InternalPage.ABOUT to null, PageRoutes.parse("page:about:nonsense"))
        assertEquals(InternalPage.SETTINGS to null, PageRoutes.parse("page:settings:projects")) // an About tab is not a Settings section
        assertTrue(home.contains("querySelectorAll('#pcard [data-page]')"))
        // the tab the route names exists, and the router resolves a section by the tab's name
        assertTrue(about.contains("PROJECTS(\"Projects\")") && about.contains("Tab.PROJECTS -> projects(c)"))
        assertTrue(File(src + "InternalPageViews.kt").readText().contains("AboutPage.Tab.entries.firstOrNull { it.name.equals(section, true) }"))
    }
    @Test fun materialYouGetsOneQuietButtonBesideToDoAndASlotOnThePhoneBar() {
        assertTrue(my.contains("b.id = \"mdxProjects\"") && my.contains("send(\"page:about:projects\")"))
        assertTrue(my.contains("mdx-util-proj"))
        assertTrue(myCss.contains(".mdxProjectsCont") && myCss.contains("inset-inline-start: calc(var(--gap) + 52px)"))
        assertFalse(my.contains("artMackdex")) // no product art on this page: the button only opens the Projects tab
    }
    @Test fun oneSwitchHidesItOnBothPagesAndTheChoiceIsStoredOnByDefault() {
        assertTrue(home.contains("id=\"jtog\"") && home.contains("'projects:'+(on?'hide':'show')") && home.contains("projects(n.projects)"))
        assertTrue(my.contains("send(\"projects:\" + (this.checked ? \"show\" : \"hide\"))") && my.contains("s.projects === false"))
        assertTrue(myCss.contains("body.mdx-no-projects .mdxProjectsCont"))
        assertEquals("start_projects", PrefKeys.START_PROJECTS)
        assertTrue(File(src + "LayoutPrefs.kt").readText().contains("prefs.getBoolean(PrefKeys.START_PROJECTS, true)"))
        val controller = File(src + "NewTabController.kt").readText()
        assertTrue(controller.contains("o.put(\"projects\", layout.startProjects)"))
        assertTrue(controller.contains("message.startsWith(\"projects:\") -> layout.startProjects = message.removePrefix(\"projects:\") == \"show\""))
        assertTrue(File(src + "MyState.kt").readText().contains("newtab.optBoolean(\"projects\", true)"))
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("key == PrefKeys.START_PROJECTS"))
    }
}
