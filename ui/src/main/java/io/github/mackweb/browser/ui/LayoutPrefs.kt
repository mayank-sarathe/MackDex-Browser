package io.github.mackweb.browser.ui

import android.content.SharedPreferences
import androidx.core.content.edit

/** The layout choices the user makes in Settings (chrome mode, layout style, vertical tabs). Each setter saves at once. */
class LayoutPrefs(private val prefs: SharedPreferences) {
    /** Called after any setter, so every view of these choices (Settings, the New Tab Customize drawer) can redraw from the one store. */
    var onChange: () -> Unit = {}

    init { if (prefs.contains(PrefKeys.MODE)) prefs.edit { remove(PrefKeys.MODE) } } // the removed Interface (Automatic/Touch/Desktop) choice: a stale value from an older install is dropped, never read

    var styleChoice: LayoutStyle = LayoutStyle.parse(prefs.getString(PrefKeys.STYLE, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.STYLE, v.name) }; onChange() }
    var verticalTabs: Boolean = prefs.getBoolean(PrefKeys.VTABS, false)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.VTABS, v) } }
    var bookmarksBar: io.github.mackweb.browser.engine.BookmarksBarMode = io.github.mackweb.browser.engine.BookmarksBarMode.entries.firstOrNull { it.name == prefs.getString(PrefKeys.BOOKMARKS_BAR, null) } ?: io.github.mackweb.browser.engine.BookmarksBarMode.ALWAYS
        set(v) { field = v; prefs.edit { putString(PrefKeys.BOOKMARKS_BAR, v.name) }; onChange() }
    /** Where the phone (Touch) layout puts the address bar. Desktop chrome ignores it. */
    var addressBar: io.github.mackweb.browser.engine.AddressBarPosition = io.github.mackweb.browser.engine.AddressBarPosition.parse(prefs.getString(PrefKeys.ADDRESS_BAR, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.ADDRESS_BAR, v.name) }; onChange() }
    /** Phone chrome: lift the bottom bar above the MackDex dock. */
    var dockClearance: io.github.mackweb.browser.engine.DockClearance = io.github.mackweb.browser.engine.DockClearance.parse(prefs.getString(PrefKeys.DOCK_CLEARANCE, null))
        set(v) { field = v; prefs.edit { putString(PrefKeys.DOCK_CLEARANCE, v.name) }; onChange() }
    /** Hide Android's own navigation and status bars (swipe from the edge to bring them back for a moment). Off by default. */
    var hideSystemBars: Boolean = prefs.getBoolean(PrefKeys.FULLSCREEN, false)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.FULLSCREEN, v) }; onChange() }
    /** Show the privacy + Turbo Downloads hero on both Start Pages (Customize > Hero). On by default. */
    var startHero: Boolean = prefs.getBoolean(PrefKeys.START_HERO, true)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.START_HERO, v) } }
    /** Show the "More from Dynamic Mack" project cards (MackDex, VisionPath) under Favorites on the Classic Start Page. On by default; Customize hides it. */
    var startProjects: Boolean = prefs.getBoolean(PrefKeys.START_PROJECTS, true)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.START_PROJECTS, v) } }
    /** Optional "Material You" Start Page layout (clock, greeting, shortcuts, Google apps). The classic layout is the default. */
    var materialYou: Boolean = prefs.getBoolean(PrefKeys.MATERIAL_YOU_START, false)
        set(v) { if (field == v) return; field = v; prefs.edit { putBoolean(PrefKeys.MATERIAL_YOU_START, v) }; onStartPageChange() }
    /** Called when [materialYou] really changed, so every open Start Page can load the other layout. */
    var onStartPageChange: () -> Unit = {}
    var vtabCollapsed: Boolean = prefs.getBoolean(PrefKeys.VTAB_COLLAPSED, false)
        set(v) { field = v; prefs.edit { putBoolean(PrefKeys.VTAB_COLLAPSED, v) } }
}
