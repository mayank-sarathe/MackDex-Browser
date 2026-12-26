package io.github.mackweb.browser.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The "More from Dynamic Mack" cards (MackDex, VisionPath) under Favorites on the Classic Start Page. */
class StartProjectsTest {
    private val src = "src/main/java/io/github/mackweb/browser/ui/"
    private val home = File("src/main/res/raw/home.html").readText()
    private val section = home.substring(home.indexOf("<section class=\"pwrap\""), home.indexOf("</section>", home.indexOf("<section class=\"pwrap\"")))

    @Test fun cardsSitBelowFavoritesAndLinkOnlyToTheDevelopersPublicPages() {
        assertTrue(home.indexOf("id=\"pcard\"") > home.indexOf("id=\"fav\""))
        val links = Regex("href=\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.toList()
        assertEquals(listOf("https://github.com/mayank-sarathe/MackDex", "https://github.com/mayank-sarathe/VisionPath-Showcase"), links)
    }
    @Test fun theArtIsBundledSoNothingIsFetchedUntilACardIsTapped() {
        assertFalse(section.contains("<img")); assertFalse(section.contains("url(http")); assertFalse(section.contains("src="))
        assertEquals(2, Regex("<svg class=\"art\"").findAll(section).count())
    }
    @Test fun theCardSaysWhatItIsAndVisionPathIsNotOversold() {
        assertTrue(section.contains("Not ads")); assertTrue(section.contains("Prototype")); assertTrue(section.contains("In development"))
    }
    @Test fun customizeCanHideItAndTheChoiceIsStoredOnByDefault() {
        assertTrue(home.contains("id=\"jtog\"") && home.contains("'projects:'+(on?'hide':'show')") && home.contains("projects(n.projects)"))
        assertEquals("start_projects", PrefKeys.START_PROJECTS)
        assertTrue(File(src + "LayoutPrefs.kt").readText().contains("prefs.getBoolean(PrefKeys.START_PROJECTS, true)"))
        val controller = File(src + "NewTabController.kt").readText()
        assertTrue(controller.contains("o.put(\"projects\", layout.startProjects)"))
        assertTrue(controller.contains("message.startsWith(\"projects:\") -> layout.startProjects = message.removePrefix(\"projects:\") == \"show\""))
        assertTrue(File(src + "BrowserComponent.kt").readText().contains("key == PrefKeys.START_PROJECTS"))
    }
}
