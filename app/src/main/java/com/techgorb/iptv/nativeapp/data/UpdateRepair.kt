package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs once, the first time each new app version starts, so an update behaves like a
 * fresh install without wiping the user's data.
 *
 * KEPT: sources and logins, favourites, watch history, downloads, settings, profiles.
 * REPAIRED / REBUILT:
 *  - database leftovers from older versions (orphan search rows, unfinished scans);
 *  - settings whose meaning changed between versions (one-time migrations below);
 *  - background jobs re-queued with the new version's code and parameters;
 *  - every enabled source refreshed once, so catalogue data is rewritten by new code.
 *
 * FUTURE UPDATES: when a release changes what a saved value means, add one
 * line to [migrations] for that version. Everything else here runs on every update.
 */
object UpdateRepair {
    private const val PREFS = "aurea_update_repair"
    private const val KEY_VERSION = "repaired_version_code"

    /** Version-specific settings migrations: versionCode introduced -> action. */
    private val migrations: List<Pair<Long, (Context) -> Unit>> = listOf(
        // 0.10.98: Live TV source filter stores hidden (not visible) sources.
        193L to { ctx -> ctx.getSharedPreferences("native_tv_live_browse", Context.MODE_PRIVATE).edit().remove("visible_source_ids").apply() },
        // 0.10.95+: the old Stalker "full index complete" flag no longer applies.
        195L to { ctx ->
            val p = ctx.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE)
            p.edit().apply { p.all.keys.filter { it.startsWith("stalker_index_complete_") }.forEach { remove(it) } }.apply()
        },
        // 0.11.1: aspect modes changed (Best fit / Fill / Stretch / 16:9 / 4:3 / 21:9).
        196L to { ctx -> ctx.getSharedPreferences("mobile_player", Context.MODE_PRIVATE).edit().remove("aspect_ratio_index").apply() },
        // 0.11.1: new TMDB title cleaner; re-match titles cached by the old matcher.
        196L to { ctx -> ctx.getSharedPreferences("tmdb_local_metadata_cache", Context.MODE_PRIVATE).edit().clear().apply() },
        // 0.12.0: reset Live TV source/category filters once (stale Stalker genre IDs could hide every channel).
        197L to { ctx ->
            val p = ctx.getSharedPreferences("native_tv_live_browse", Context.MODE_PRIVATE)
            p.edit().apply { p.all.keys.filter { it == "hidden_source_ids" || it.startsWith("selected_categories_") }.forEach { remove(it) } }.apply()
        },
        // 0.12.0: new ✓ watched marks — seed them from existing resume history so finished episodes show ticks straight away.
        197L to { ctx ->
            com.techgorb.iptv.nativeapp.ui.WatchHistory.list(ctx).filter { it.kind != "LIVE" }.forEach {
                com.techgorb.iptv.nativeapp.ui.WatchedMarks.noteProgress(ctx, it.sourceId, it.id, it.position, it.duration)
            }
        },
        // 0.13.4: TMDB Home rows lost after switching a source off/on are rebuilt once for all enabled sources.
        209L to { ctx -> com.techgorb.iptv.nativeapp.ui.TmdbHomeRails.markStale(ctx) }
    )

    fun runIfUpdated(context: Context) {
        val app = context.applicationContext
        val current = currentVersionCode(app)
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getLong(KEY_VERSION, 0L)
        if (current <= 0L || previous == current) return
        // Mark first so a crash inside the repair can never loop on every launch.
        prefs.edit().putLong(KEY_VERSION, current).apply()
        // The downloaded update (TV: cache/update.apk, ~65 MB) is installed now: remove it.
        runCatching { java.io.File(app.cacheDir, "update.apk").delete() }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val notes = mutableListOf<String>()
            runCatching {
                migrations.filter { (introduced, _) -> previous < introduced }.forEach { (v, action) ->
                    runCatching { action(app) }.onSuccess { notes += "migration$v" }
                }
            }
            runCatching {
                CatalogDatabase(app).use { db ->
                    notes += db.repairAfterUpdate()
                    if (previous > 0L || wasUpdated(app)) {
                        // Re-queue background work with this version's code, then refresh
                        // each enabled source once so saved catalogue data is rewritten.
                        com.techgorb.iptv.nativeapp.ui.SourceSelection.enabled(app, db.sources()).forEach { source ->
                            val hours = SourceRefreshWorker.intervalHours(app, source.id)
                            if (hours > 0) runCatching { SourceRefreshWorker.schedule(app, source.id, hours) }
                            // Only when the saved list is older than a day: refreshing 250,000+
                            // titles after every update kept the TV busy for long stretches.
                            val last = SourceRefreshWorker.lastSuccessfulRefresh(app, source.id)
                            if (last == 0L || System.currentTimeMillis() - last > 24L * 60 * 60 * 1000)
                                SourceRefreshWorker.refreshOnce(app, source.id)
                        }
                        notes += "sourcesRefreshQueued"
                    }
                }
            }.onFailure { AppLog.recordError(app, "APP", "UPDATE_REPAIR_FAILED", it) }
            AppLog.refreshSecrets()
            AppLog.record(app, "APP", if (previous == 0L && !wasUpdated(app)) "FIRST_RUN" else "APP_UPDATED",
                "from=$previous to=$current ${notes.joinToString(" ")}")
        }
    }

    /** True when this install was updated in place (covers the first version with this repair). */
    private fun wasUpdated(context: Context): Boolean = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.lastUpdateTime > info.firstInstallTime + 1_000L
    }.getOrDefault(false)

    private fun currentVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)
}
