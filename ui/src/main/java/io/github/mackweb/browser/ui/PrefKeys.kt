package io.github.mackweb.browser.ui

/** Names of the values the browser keeps in its "browser" preferences file. */
internal object PrefKeys {
    const val DESKTOP = "desktop_mode"
    const val ZOOM = "zoom"
    const val SESSION = "session_urls"
    const val INDEX = "session_index"
    const val GROUPS = "session_groups"
    const val ONBOARDED = "onboarded_v1"
    const val LAST_MACKDEX_LAUNCH_MS = "last_mackdex_launch_ms"
    const val TGROUPS = "tab_groups"
    const val TGROUP_OF = "session_tab_group"
    const val PINNED = "session_pinned"
    const val MUTED = "session_muted"
    const val MODE = "layout_mode"
    const val STYLE = "layout_style"
    const val VTABS = "vertical_tabs"
    const val VTAB_COLLAPSED = "vertical_tabs_collapsed"
    const val BOOKMARKS_BAR = "bookmarks_bar"
    const val ADDRESS_BAR = "address_bar_position"
    const val DOCK_CLEARANCE = "dock_clearance"
    const val FULLSCREEN = "system_bars_hidden"
    /** The optional Material You Start Page. Off (Classic) unless the user turns it on. */
    const val MATERIAL_YOU_START = "material_you_start"
    /** Start Page privacy + Turbo Downloads hero (both Start Pages). On by default. */
    const val START_HERO = "start_hero"
    const val START_PROJECTS = "start_projects"
    const val FAVICON_SERVICE = "favicon_service"
    const val MAX_TABS = io.github.mackweb.browser.engine.TabLimit.MAX_TABS
    const val DATA_SAVER = "data_saver"
    const val DL_THREADS = "dl_threads"
    const val DL_MAX_CONCURRENT = "dl_max_concurrent"
    const val DL_WIFI_ONLY = "dl_wifi_only"
    const val DL_NOTIF_ASKED = "dl_notif_asked"
    const val DL_ASK_WHERE = "dl_ask_where"
    const val DL_TARGET = "dl_target"
    const val DL_TARGET_PREFIX = "dl_target_"
    /** Name of the page bridge the Meetings home page talks through. */
    const val HOME_BRIDGE = "mackdexHome"
}
