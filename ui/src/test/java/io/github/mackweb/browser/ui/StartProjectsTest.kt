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

    @Test fun showcaseSitsBelowFavoritesAndIsDrawnFromTheListNotWrittenIntoThePage() {
        assertTrue(home.indexOf("id=\"pcard\"") > home.indexOf("id=\"fav\""))
        assertTrue(section.contains("id=\"plist\"") && home.contains("projectsDraw(n.projectList)"))
        assertFalse("no project link is hard-coded in the page any more", section.contains("href="))
    }
    @Test fun listTextGoesInAsTextAndLinksAreCheckedAgainInThePage() {
        val draw = home.substring(home.indexOf("function projectsDraw"), home.indexOf("Array.prototype.forEach.call(document.querySelectorAll('#pcard [data-page]')"))
        assertFalse("never innerHTML for list content", draw.contains("innerHTML"))
        assertTrue(draw.contains("if(!PJ_OK.test(l.url)) return") && home.contains("github\\.com\\/mayank-sarathe"))
    }
    @Test fun theArtIsBundledSoNothingButTheListIsEverFetched() {
        assertFalse(section.contains("<img")); assertFalse(section.contains("url(http")); assertFalse(section.contains("src=\"http"))
        assertTrue(section.contains("<template id=\"art-mackdex\">") && section.contains("id=\"artMackdex\"") && section.contains("<template id=\"art-visionpath\">"))
        assertTrue(about.contains("\"mackdex\" -> R.drawable.proj_mackdex") && about.contains("\"visionpath\" -> R.drawable.proj_visionpath"))
    }
    @Test fun learnMoreOpensASidebarOnThePageBuiltFromTextOnly() {
        assertTrue(home.contains("<aside id=\"pside\" role=\"dialog\""))
        val side = home.substring(home.indexOf("function pside(id)"), home.indexOf("function projectsDraw"))
        assertFalse("never innerHTML for list content", side.contains("innerHTML"))
        assertTrue(side.contains("if(!PJ_OK.test(l.url)) return"))                       // links are checked here too
        assertTrue(side.contains("'Other projects'") && side.contains("e.key==='Escape'"))
        assertTrue(home.contains("document.getElementById('scrim').onclick=function(){drawer(false); pside(null)}"))
        assertTrue(":root.m #pside is a sheet from the bottom on a phone", home.contains(":root.m #pside{top:auto;left:0;right:0;bottom:0;width:100%"))
    }
    @Test fun theDeveloperStripShowsTheReadmePhotoInlined() {
        assertTrue(section.contains("<div class=\"pdev\">{{devphoto}}"))
        val hp = File(src + "HomePage.kt").readText()
        assertTrue(hp.contains("withMarks.replace(\"{{devphoto}}\"") && hp.contains("R.drawable.dev_photo") && hp.contains("data:image/webp;base64,"))
        assertTrue(File("src/main/res/drawable-nodpi/dev_photo.webp").length() in 1..20_000)
    }
    @Test fun buttonTextStaysReadableOnAPaleThemeAccent() {
        // seen on a tablet: the palette's pale accent with white text. The page now picks white or near-black by contrast.
        assertTrue(home.contains("function onAccent(c)") && home.contains("r.style.setProperty('--onacc',onAccent("))
        assertTrue(home.contains(".pbtn .pri,.pdev .pri{border:0;background:var(--acc);color:var(--onacc,#fff)}"))
    }
    @Test fun theSectionSaysWhatItIsAndWhereTheListComesFrom() {
        assertTrue(section.contains("not paid ads") && section.contains("refreshed from his GitHub page together with the filter lists"))
        assertTrue(about.contains("not paid ads") && about.contains("refreshed from his GitHub page together with the filter lists"))
    }
    @Test fun theListIsFetchedOnlyWithTheFilterListsAndNeverWhenHidden() {
        val fm = File("../shields/src/main/java/io/github/mackweb/browser/shields/FilterManager.kt").readText()
        assertTrue(fm.contains("if (autoUpdate && unmetered()) try { ProjectsManager.of(context).refresh() }"))
        val pm = File("../shields/src/main/java/io/github/mackweb/browser/shields/ProjectsManager.kt").readText()
        assertTrue(pm.contains("if (!wanted) return UpdateOutcome.SKIPPED"))
        val b = File(src + "BrowserComponent.kt").readText()
        assertTrue(b.contains("projectsManager.wanted = layoutPrefs.startProjects") && b.contains("if (key == PrefKeys.START_PROJECTS) projectsManager.wanted = layoutPrefs.startProjects"))
        assertTrue(File(src + "NewTabController.kt").readText().contains("o.put(\"projectList\", if (layout.startProjects) projectsJson() else JSONArray())"))
    }
    @Test fun everyButtonGoesSomewhereReal() {
        val pages = Regex("data-page=\"([^\"]+)\"").findAll(section).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("page:about", "page:about:support"), pages)
        assertTrue("Learn more stays on the page: it opens the project sidebar", home.contains("more.onclick=function(){ pside(p.id) }"))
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
        assertTrue(my.contains("b.id = \"mdxProjects\"") && my.contains("mdx-util-proj"))
        assertTrue(myCss.contains(".mdxProjectsCont") && myCss.contains("inset-inline-start: calc(var(--gap) + 52px)"))
    }
    @Test fun onMaterialYouTheButtonOpensASidebarFromTheLeftNotAnotherPage() {
        assertTrue(my.contains("var go = function () { projSide(!projSide.open); };"))
        assertTrue(my.contains("closeAll(null); projSide(!projSide.open);"))                       // the phone bar's Projects slot too
        assertFalse("the rocket no longer leaves the Start Page", my.contains("send(\"page:about:projects\")"))
        assertTrue(myCss.contains("#mdxProjSide { position: fixed; top: 0; bottom: 0; inset-inline-start: 0;") && myCss.contains("transform: translateX(-105%)"))
        assertTrue("a sheet above the tool bar on a phone", myCss.contains("#mdxProjSide { top: auto; bottom: var(--mdx-util-h, 56px); width: 100%;"))
        assertTrue("the drawing keeps its colours under the Dark invert filter", myCss.contains("html.mdx-inv .mdx-pj-art { filter: invert(1) hue-rotate(180deg);"))
    }
    @Test fun theMaterialYouSidebarIsBuiltFromTextAndChecksLinks() {
        val side = my.substring(my.indexOf("function projSide(on)"), my.indexOf("var PROJ_ICO"))
        assertFalse("never innerHTML for list content", side.contains("innerHTML"))
        assertTrue(side.contains("if (!PJ_OK.test(l.url)) return") && my.contains("github\\.com\\/mayank-sarathe"))
        assertTrue(side.contains("e.key === \"Escape\"") && side.contains("scrim.addEventListener(\"click\""))
        assertTrue(my.contains("PJL = s.projectList || []") && File(src + "MyState.kt").readText().contains(".put(\"projectList\", newtab.optJSONArray(\"projectList\") ?: JSONArray())"))
        // the drawings are bundled next to the page, and are the same files the app's Projects tab uses
        for (n in listOf("proj_mackdex.webp", "proj_visionpath.webp"))
            assertArrayEquals(File("src/main/res/drawable-nodpi/$n").readBytes(), File("src/main/assets/material-you/images/$n").readBytes())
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
