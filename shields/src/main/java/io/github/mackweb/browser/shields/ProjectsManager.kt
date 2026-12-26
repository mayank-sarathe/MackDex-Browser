package io.github.mackweb.browser.shields

import android.content.Context
import io.github.mackweb.browser.engine.ProjectsCatalog
import io.github.mackweb.browser.engine.ProjectsUpdater
import io.github.mackweb.browser.engine.UpdateOutcome
import java.io.File

/**
 * The "More from Dynamic Mack" list the Start Pages and About & Support show. It lives next to the filter lists because it is fetched
 * with them and under the same rules ([FilterManager] calls [refresh]): HTTPS, no cookies, unmetered network, and only while
 * "Auto-update filter lists" is on. When the user hides the showcase nothing is fetched at all. Without any download the copy that
 * ships in the app (`assets/projects.json`) is used.
 */
class ProjectsManager private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("filter_updates", Context.MODE_PRIVATE)
    private val updater = ProjectsUpdater(File(context.filesDir, "projects"), HttpsFilterHttp())
    private val bundled: String by lazy { try { context.assets.open("projects.json").bufferedReader().use { it.readText() } } catch (_: Exception) { "" } }
    @Volatile private var cache: List<ProjectsCatalog.Project>? = null
    /** Called (on the fetching thread) after a newer list was saved. */
    @Volatile var onChanged: (() -> Unit)? = null

    /** False once the user hid the showcase in Customize: then the list is not fetched. */
    var wanted: Boolean
        get() = prefs.getBoolean("projects_wanted", true)
        set(v) { prefs.edit().putBoolean("projects_wanted", v).apply() }

    fun current(): List<ProjectsCatalog.Project> = cache ?: updater.current(bundled).also { cache = it }

    /** Blocking: call off the main thread. [force] is the user's own "check now". */
    fun refresh(force: Boolean = false): UpdateOutcome {
        if (!wanted) return UpdateOutcome.SKIPPED
        val r = updater.update(force)
        if (r == UpdateOutcome.UPDATED) { cache = null; onChanged?.invoke() }
        android.util.Log.i("MdxShields", "project list: $r")
        return r
    }

    companion object {
        @Volatile private var inst: ProjectsManager? = null
        fun of(context: Context): ProjectsManager = inst ?: synchronized(this) { inst ?: ProjectsManager(context.applicationContext).also { inst = it } }
    }
}
