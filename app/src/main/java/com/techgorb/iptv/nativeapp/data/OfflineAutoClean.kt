package com.techgorb.iptv.nativeapp.data

import android.content.Context
import com.techgorb.iptv.nativeapp.ui.WatchHistory
import com.techgorb.iptv.nativeapp.ui.WatchedMarks

/**
 * Optional "delete downloads after watching": removes offline copies that were
 * finished more than 12 hours ago (so the ending/credits can still be rewatched),
 * never the one that is playing now.
 */
object OfflineAutoClean {
    private const val GRACE_MS = 12 * 60 * 60 * 1000L

    fun sweep(context: Context): Int {
        val app = context.applicationContext
        if (!FeaturePreferences.deleteWatchedDownloads(app)) return 0
        val watched = WatchedMarks.all(app)
        if (watched.isEmpty()) return 0
        val history = WatchHistory.list(app).associateBy { "${it.sourceId}:${it.id}" }
        val playingUid = runCatching { com.techgorb.iptv.nativeapp.ui.PlayerBackgroundRuntime.snapshot()?.item?.uid }.getOrNull()
        val now = System.currentTimeMillis()
        var removed = 0
        OfflineContentStore.records(app).forEach { r ->
            val key = "${r.sourceId}:${r.uid}"
            if (key !in watched || r.uid == playingUid) return@forEach
            val last = history[key]?.watchedAt ?: 0L
            if (last > now - GRACE_MS) return@forEach
            if (runCatching { OfflineContentStore.remove(app, r) }.isSuccess) removed++
        }
        if (removed > 0) AppLog.record(app, "DOWNLOADS", "AUTO_CLEAN", "Removed $removed watched download(s)")
        return removed
    }
}
