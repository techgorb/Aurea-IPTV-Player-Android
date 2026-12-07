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
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * "Follow" a series: every ~12 hours the app checks the provider for episodes that
 * were not there when you followed it (or at the last check), notifies you and,
 * when "Auto-download new episodes" is on, queues them as offline downloads.
 */
object FollowedSeries {
    private const val PREFS = "aurea_followed_series"
    private const val KEY = "items"
    private const val WORK = "aurea-followed-series-check"
    const val CHANNEL = "aurea_new_episodes"

    data class Item(
        val sourceId: Long, val seriesId: String, val seriesUid: String, val name: String,
        val artwork: String, val categoryId: String, val knownEpisodeUids: Set<String>, val followedAt: Long
    )

    @Synchronized fun list(context: Context): List<Item> = runCatching {
        val arr = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val known = o.optJSONArray("known") ?: JSONArray()
            Item(o.getLong("sourceId"), o.getString("seriesId"), o.optString("seriesUid", o.getString("seriesId")),
                o.optString("name"), o.optString("artwork"), o.optString("categoryId"),
                (0 until known.length()).map { known.getString(it) }.toSet(), o.optLong("followedAt"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun write(context: Context, items: List<Item>) {
        val arr = JSONArray()
        items.forEach { it ->
            arr.put(JSONObject().put("sourceId", it.sourceId).put("seriesId", it.seriesId).put("seriesUid", it.seriesUid)
                .put("name", it.name).put("artwork", it.artwork).put("categoryId", it.categoryId)
                .put("known", JSONArray(it.knownEpisodeUids.toList().takeLast(3000))).put("followedAt", it.followedAt))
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

    fun unfollow(context: Context, sourceId: Long, seriesUid: String) {
        write(context, list(context).filterNot { it.sourceId == sourceId && it.seriesUid == seriesUid })
    }

    private fun updateKnown(context: Context, item: Item, known: Set<String>) {
        write(context, list(context).map { if (it.sourceId == item.sourceId && it.seriesUid == item.seriesUid) it.copy(knownEpisodeUids = known) else it })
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

    private fun notifyNew(context: Context, item: Item, count: Int, queued: Boolean) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "New episodes", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
        val pi = PendingIntent.getActivity(context, item.seriesUid.hashCode(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = if (queued) "$count new episode(s) - downloading for offline viewing" else "$count new episode(s) available"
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
    suspend fun allEpisodes(db: CatalogDatabase, source: Source, series: MediaEntry): List<MediaEntry> {
        val repo = CatalogRepository(db)
        val seasons = repo.seriesSeasons(source, series)
        val out = ArrayList<MediaEntry>()
        for (season in seasons) out += repo.seriesEpisodePages(source, series, season) { }
        return out.distinctBy { it.uid }
    }

    class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val items = list(applicationContext)
            if (items.isEmpty()) return Result.success()
            runCatching {
                CatalogDatabase(applicationContext).use { db ->
                    for (item in items) {
                        runCatching {
                            val source = db.source(item.sourceId) ?: return@runCatching
                            val series = db.mediaById(source.id, Kind.SERIES, item.seriesId)
                                ?: MediaEntry(source.id, item.seriesId, Kind.SERIES, item.categoryId, "Series", item.name, uid = item.seriesUid)
                            val episodes = allEpisodes(db, source, series)
                            if (episodes.isEmpty()) return@runCatching
                            val fresh = episodes.filter { it.uid !in item.knownEpisodeUids }
                            if (fresh.isNotEmpty() && item.knownEpisodeUids.isNotEmpty()) {
                                val autoDownload = FeaturePreferences.followedAutoDownload(applicationContext)
                                if (autoDownload) fresh.take(10).forEach { ep ->
                                    if (OfflineContentStore.find(applicationContext, ep.sourceId, ep.kind, ep.uid) == null)
                                        runCatching { OfflineDownloadManager.enqueue(applicationContext, ep, series.uid, series.name, series.artwork) }
                                }
                                notifyNew(applicationContext, item, fresh.size, autoDownload)
                            }
                            updateKnown(applicationContext, item, item.knownEpisodeUids + episodes.map { it.uid })
                        }
                    }
                }
            }
            return Result.success()
        }
    }
}
