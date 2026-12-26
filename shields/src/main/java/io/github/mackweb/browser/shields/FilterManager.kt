package io.github.mackweb.browser.shields

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.mackweb.browser.engine.FilterLists
import io.github.mackweb.browser.engine.ListTier
import io.github.mackweb.browser.engine.UpdateOutcome
import io.github.mackweb.browser.engine.UpdatePolicy
import io.github.mackweb.browser.engine.UpdateResult

/**
 * Keeps the downloaded filter lists fresh and tells the running engine to rebuild when one changed.
 * Auto-update is on by default and can be switched off in Settings; only lists the current modes need are fetched (the aggressive
 * Maximum list only when somebody has chosen Maximum). Automatic runs happen on unmetered networks only.
 */
class FilterManager private constructor(private val context: Context, val files: FilterFiles) {
    private val prefs = context.getSharedPreferences("filter_updates", Context.MODE_PRIVATE)

    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) { prefs.edit().putBoolean("auto", v).apply(); if (v) schedule(context) else cancel(context) }

    /** Maximum's aggressive list is only fetched while some site (or the default) uses Maximum. */
    private fun wanted() = FilterLists.forTier(if (AdblockEngine.current?.get()?.maximumWanted == true) ListTier.MAXIMUM else ListTier.ENHANCED)

    val lastCheck: Long get() = prefs.getLong("last_check", 0)
    val lastUpdated: Long get() = prefs.getLong("last_updated", 0)
    val lastSummary: String get() = prefs.getString("last_summary", "") ?: ""

    private fun unmetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val n = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(n) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Fetches whatever is due (nothing when auto-update is off or the network is metered). Blocking: call off the main thread. */
    fun runIfDue(): List<UpdateResult> {
        // The small "More from Dynamic Mack" list rides along, under exactly the same conditions as the filter lists.
        if (autoUpdate && unmetered()) try { ProjectsManager.of(context).refresh() } catch (_: Throwable) {}
        val due = UpdatePolicy.dueLists(autoUpdate, unmetered(), wanted()) { files.updater.due(it) }
        return if (due.isEmpty()) emptyList() else run(due, force = false)
    }

    /** "Check for filter updates now": every wanted list, conditional GET, on any network (the user asked). Blocking. */
    fun checkNow(): List<UpdateResult> { try { ProjectsManager.of(context).refresh(force = true) } catch (_: Throwable) {}; return run(wanted(), force = true) }

    private fun run(lists: List<io.github.mackweb.browser.engine.FilterList>, force: Boolean): List<UpdateResult> {
        val t0 = System.currentTimeMillis()
        val results = files.updater.updateAll(lists, force)
        val changed = results.count { it.outcome == UpdateOutcome.UPDATED }
        val now = System.currentTimeMillis()
        val failed = results.filter { it.outcome == UpdateOutcome.FAILED || it.outcome == UpdateOutcome.REJECTED }
        val summary = buildString {
            append(if (changed > 0) "$changed updated" else "up to date")
            if (failed.isNotEmpty()) append(", ${failed.size} failed (kept the previous copy)")
        }
        prefs.edit().putLong("last_check", now).putString("last_summary", summary).also { if (changed > 0) it.putLong("last_updated", now) }.apply()
        android.util.Log.i("MdxShields", "filter update: $summary in ${now - t0} ms; " + results.joinToString { "${it.list.id}=${it.outcome}${if (it.detail.isNotEmpty()) "(${it.detail})" else ""}" })
        if (changed > 0) AdblockEngine.current?.get()?.reload()
        return results
    }

    companion object {
        private const val JOB_ID = 0x4d44
        @Volatile private var inst: FilterManager? = null
        fun of(context: Context): FilterManager = inst ?: synchronized(this) { inst ?: FilterManager(context.applicationContext, FilterFiles.of(context)).also { inst = it } }

        /** Every ~6 hours on an unmetered network, so quick-fixes (10 h) is refreshed about twice a day. No wake locks, not persisted across reboot. */
        fun schedule(context: Context) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!of(context).autoUpdate) { js.cancel(JOB_ID); return }
            if (js.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, FilterUpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(6 * 3600_000L)
                .setRequiresDeviceIdle(false).setRequiresCharging(false).build()
            js.schedule(job)
        }

        fun cancel(context: Context) { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }
    }
}

/** Runs [FilterManager.runIfDue] in the background; declared in the manifest of the app. */
class FilterUpdateJob : JobService() {
    @Volatile private var thread: Thread? = null
    override fun onStartJob(params: JobParameters): Boolean {
        thread = Thread({
            try { FilterManager.of(this).runIfDue() } catch (_: Throwable) {}
            jobFinished(params, false)
        }, "mdx-filter-update").apply { priority = Thread.MIN_PRIORITY; start() }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { thread?.interrupt(); return true }
}
