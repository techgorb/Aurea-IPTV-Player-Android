package com.techgorb.iptv.nativeapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * "Follow" a series: every ~12 hours the app checks the provider for episodes that
 * were not there when you followed it (or at the last check) and come after the latest one
 * known, notifies you and, when "Auto-download new episodes" is on, queues them as offline
 * downloads. Older episodes a provider adds later are recorded quietly ([trulyNew]).
 * Marking a series as watched follows it automatically ([Item.auto]); what is new
 * stays listed on Home ("New episodes") until the series is opened.
 */
object FollowedSeries {
    private const val PREFS = "aurea_followed_series"
    private const val KEY = "items"
    private const val WORK = "aurea-followed-series-check"
    private const val WORK_NOW = "aurea-followed-series-check-now"
    private const val LAST_CHECK = "last_check"
    private const val RECHECK_MS = 6 * 60 * 60 * 1000L
    const val CHANNEL = "aurea_new_episodes"

    data class Item(
        val sourceId: Long, val seriesId: String, val seriesUid: String, val name: String,
        val artwork: String, val categoryId: String, val knownEpisodeUids: Set<String>, val followedAt: Long,
        /** Followed because the series was marked as watched (not with the Follow button). */
        val auto: Boolean = false,
        /** Episodes found since the series was last opened. */
        val newEpisodeUids: Set<String> = emptySet(),
        /** Season number when the new episodes start a new season, else 0. */
        val newSeason: Int = 0,
        val newAt: Long = 0L
    )

    @Synchronized fun list(context: Context): List<Item> = runCatching {
        val arr = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val known = o.optJSONArray("known") ?: JSONArray()
            val fresh = o.optJSONArray("new") ?: JSONArray()
            Item(o.getLong("sourceId"), o.getString("seriesId"), o.optString("seriesUid", o.getString("seriesId")),
                o.optString("name"), o.optString("artwork"), o.optString("categoryId"),
                (0 until known.length()).map { known.getString(it) }.toSet(), o.optLong("followedAt"),
                o.optBoolean("auto"), (0 until fresh.length()).map { fresh.getString(it) }.toSet(),
                o.optInt("newSeason"), o.optLong("newAt"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun write(context: Context, items: List<Item>) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().put("sourceId", it.sourceId).put("seriesId", it.seriesId).put("seriesUid", it.seriesUid)
                .put("name", it.name).put("artwork", it.artwork).put("categoryId", it.categoryId)
                .put("known", JSONArray(it.knownEpisodeUids.toList().takeLast(3000))).put("followedAt", it.followedAt)
                .put("auto", it.auto).put("new", JSONArray(it.newEpisodeUids.toList().takeLast(500)))
                .put("newSeason", it.newSeason).put("newAt", it.newAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun isFollowed(context: Context, sourceId: Long, seriesUid: String) =
        list(context).any { it.sourceId == sourceId && it.seriesUid == seriesUid }

    fun follow(context: Context, series: MediaEntry, currentEpisodeUids: Collection<String>) {
        val rest = list(context).filterNot { it.sourceId == series.sourceId && it.seriesUid == series.uid }
        write(context, rest + Item(series.sourceId, series.id, series.uid, series.name, series.artwork,
            series.categoryId, currentEpisodeUids.toSet(), System.currentTimeMillis()))
        schedule(context)
    }

    /**
     * Marked as watched: follow quietly so a new season or episode shows on Home. An existing
     * follow is kept as it is. With no episode list yet, the next check records the current
     * episodes as the baseline (nothing is reported as new for that first check).
     */
    fun followWatched(context: Context, series: MediaEntry, currentEpisodeUids: Collection<String> = emptyList()) {
        if (isFollowed(context, series.sourceId, series.uid)) return
        write(context, list(context) + Item(series.sourceId, series.id, series.uid, series.name, series.artwork,
            series.categoryId, currentEpisodeUids.toSet(), System.currentTimeMillis(), auto = true))
        schedule(context)
        if (currentEpisodeUids.isEmpty()) checkSoon(context, force = true)
    }

    /** Unmarked as watched: stop only a follow that marking created. */
    fun unfollowWatched(context: Context, sourceId: Long, seriesUid: String) {
        write(context, list(context).filterNot { it.sourceId == sourceId && it.seriesUid == seriesUid && it.auto })
    }

    fun unfollow(context: Context, sourceId: Long, seriesUid: String) {
        write(context, list(context).filterNot { it.sourceId == sourceId && it.seriesUid == seriesUid })
    }

    /** Followed series with episodes that are new since the series was last opened, newest first. */
    fun updates(context: Context): List<Item> =
        list(context).filter { it.newEpisodeUids.isNotEmpty() }.sortedByDescending { it.newAt }

    /** The series was opened: what was new has been seen. */
    fun acknowledge(context: Context, sourceId: Long, seriesUid: String) {
        val items = list(context)
        if (items.none { it.sourceId == sourceId && it.seriesUid == seriesUid && it.newEpisodeUids.isNotEmpty() }) return
        write(context, items.map {
            if (it.sourceId == sourceId && it.seriesUid == seriesUid) it.copy(newEpisodeUids = emptySet(), newSeason = 0, newAt = 0L) else it
        })
    }

    /** Check now (network permitting) unless a check ran in the last few hours. */
    fun checkSoon(context: Context, force: Boolean = false) {
        if (list(context).isEmpty()) return
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(LAST_CHECK, 0L)
        if (!force && System.currentTimeMillis() - last < RECHECK_MS) return
        runCatching {
            val request = OneTimeWorkRequestBuilder<CheckWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NOW, if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
        }
    }

    private fun recordCheck(context: Context, item: Item, known: Set<String>, fresh: List<MediaEntry>, newSeason: Int) {
        write(context, list(context).map {
            if (it.sourceId != item.sourceId || it.seriesUid != item.seriesUid) it
            else if (fresh.isEmpty()) it.copy(knownEpisodeUids = known)
            else it.copy(knownEpisodeUids = known, newEpisodeUids = it.newEpisodeUids + fresh.map { e -> e.uid },
                newSeason = maxOf(it.newSeason, newSeason), newAt = System.currentTimeMillis())
        })
    }

    fun schedule(context: Context) {
        runCatching {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (list(context).isEmpty()) { wm.cancelUniqueWork(WORK); return }
            val request = PeriodicWorkRequestBuilder<CheckWorker>(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(30, TimeUnit.MINUTES)
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    private fun notifyNew(context: Context, item: Item, count: Int, queued: Boolean, newSeason: Int = 0) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "New episodes", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
        val pi = PendingIntent.getActivity(context, item.seriesUid.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val what = if (newSeason > 0) "Season $newSeason is here" else if (count == 1) "1 new episode" else "$count new episodes"
        val text = if (queued) "$what - downloading for offline viewing" else "$what to watch"
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(item.name)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(("follow" + item.seriesUid).hashCode(), n) }
    }

    /** Fetch every episode of a series (all seasons for portals). */
    suspend fun allEpisodes(db: CatalogDatabase, source: Source, series: MediaEntry): List<MediaEntry> =
        episodesWithSeasons(db, source, series).map { it.first }

    /** Every episode with its season number (Int.MAX_VALUE when the provider gives none). */
    private suspend fun episodesWithSeasons(db: CatalogDatabase, source: Source, series: MediaEntry): List<Pair<MediaEntry, Int>> {
        val repo = CatalogRepository(db)
        val seasons = repo.seriesSeasons(source, series)
        val out = ArrayList<Pair<MediaEntry, Int>>()
        for (season in seasons) {
            // Portals list seasons; playlists and Xtream give one list with season info per episode.
            val portalSeason = if (season.id == "__all__") null
                else com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder.seasonNumber(season.title, season.id, season.number)
            repo.seriesEpisodePages(source, series, season) { }.forEach { e ->
                out += e to (portalSeason ?: com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder
                    .episodeSeasonNumber(e.name, e.subtitle, e.stalkerMeta, e.categoryId))
            }
        }
        return out.distinctBy { it.first.uid }
    }

    /**
     * Of the episodes not seen before, only those that come after the latest one already known
     * count as new. Providers often add older seasons later (Season 3 first, Seasons 1-2 a few
     * days on); those fill in quietly: no notification, no download, not on Home.
     * Episodes without season/episode numbers count as new only while nothing known has
     * numbers either, and then not as a large batch (the provider renumbered its catalogue).
     */
    private fun trulyNew(withSeasons: List<Pair<MediaEntry, Int>>, known: Set<String>, unseen: List<MediaEntry>): List<MediaEntry> {
        if (unseen.isEmpty()) return unseen
        val order = com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder
        val season = withSeasons.associate { it.first.uid to it.second }
        fun position(e: MediaEntry): Pair<Int, Int>? {
            val s = season[e.uid]?.takeIf { it != Int.MAX_VALUE } ?: return null
            val n = order.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).takeIf { it != Int.MAX_VALUE } ?: 0
            return s to n
        }
        val latestKnown = withSeasons.map { it.first }.filter { it.uid in known }.mapNotNull(::position)
            .maxWithOrNull(compareBy<Pair<Int, Int>>({ it.first }, { it.second }))
            // Nothing known has numbers: can't tell older from newer. A big batch at once is the
            // provider renumbering or back-filling its catalogue, not new episodes.
            ?: return if (unseen.size > maxOf(20, known.size / 2)) emptyList() else unseen
        return unseen.filter { e ->
            val p = position(e) ?: return@filter false   // no numbers: don't guess, don't download
            order.isAfter(latestKnown.first, latestKnown.second, p.first, p.second)
        }
    }

    class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val items = list(applicationContext)
            applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(LAST_CHECK, System.currentTimeMillis()).apply()
            if (items.isEmpty()) return Result.success()
            runCatching {
                CatalogDatabase(applicationContext).use { db ->
                    for (item in items) {
                        runCatching {
                            val source = db.source(item.sourceId) ?: return@runCatching
                            val series = db.mediaById(source.id, Kind.SERIES, item.seriesId)
                                ?: MediaEntry(source.id, item.seriesId, Kind.SERIES, item.categoryId, "Series", item.name, uid = item.seriesUid)
                            val withSeasons = episodesWithSeasons(db, source, series)
                            val episodes = withSeasons.map { it.first }
                            if (episodes.isEmpty()) return@runCatching
                            val baseline = item.knownEpisodeUids.isEmpty()
                            val unseen = if (baseline) emptyList() else episodes.filter { it.uid !in item.knownEpisodeUids }
                            val fresh = trulyNew(withSeasons, item.knownEpisodeUids, unseen)
                            if (unseen.size != fresh.size) AppLog.record(applicationContext, "FOLLOW", "OLDER_EPISODES_ADDED",
                                "added=${unseen.size - fresh.size} new=${fresh.size}")
                            // A new season: the new episodes go past the highest season already known.
                            val knownSeason = withSeasons.filter { it.first.uid in item.knownEpisodeUids }
                                .map { it.second }.filter { it != Int.MAX_VALUE }.maxOrNull() ?: 0
                            val freshSeason = withSeasons.filter { (e, _) -> fresh.any { it.uid == e.uid } }
                                .map { it.second }.filter { it != Int.MAX_VALUE }.maxOrNull() ?: 0
                            val newSeason = if (knownSeason > 0 && freshSeason > knownSeason) freshSeason else 0
                            if (fresh.isNotEmpty()) {
                                val autoDownload = FeaturePreferences.followedAutoDownload(applicationContext)
                                if (autoDownload) fresh.take(10).forEach { ep ->
                                    if (OfflineContentStore.find(applicationContext, ep.sourceId, ep.kind, ep.uid) == null)
                                        runCatching { OfflineDownloadManager.enqueue(applicationContext, ep, series.uid, series.name, series.artwork) }
                                }
                                notifyNew(applicationContext, item, fresh.size, autoDownload, newSeason)
                            }
                            recordCheck(applicationContext, item, item.knownEpisodeUids + episodes.map { it.uid }, fresh, newSeason)
                        }
                    }
                }
            }
            return Result.success()
        }
    }
}
