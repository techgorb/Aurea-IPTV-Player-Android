package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.workDataOf
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object OfflineDownloadManager {
    private fun stopBackgroundPlaybackOf(context: Context, item: MediaEntry): Boolean {
        val app = context.applicationContext
        val check = {
            val runtime = com.techgorb.iptv.nativeapp.ui.PlayerBackgroundRuntime
            if (!runtime.isPlayerUiVisible() && runtime.matches(item.sourceId, item.kind, item.uid)) {
                com.techgorb.iptv.nativeapp.ui.PlaybackKeepAliveService.stop(app); true
            } else false
        }
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) return runCatching { check() }.getOrDefault(false)
        val latch = java.util.concurrent.CountDownLatch(1)
        var stopped = false
        android.os.Handler(main).post { stopped = runCatching { check() }.getOrDefault(false); latch.countDown() }
        latch.await(2, TimeUnit.SECONDS)
        return stopped
    }

    fun enqueue(
        context: Context, item: MediaEntry, parentSeriesId: String = "",
        parentSeriesTitle: String = "", parentSeriesArtwork: String = ""
    ) {
        runCatching { AppLog.record(context, "DOWNLOAD", "DOWNLOAD_QUEUED", "kind=${item.kind.name} title=\"${item.name.take(60)}\"") }
        require(item.kind != Kind.LIVE) { "Live channels cannot be saved as VOD downloads" }
        // Same movie/episode still playing in the background or mini player: the
        // account usually allows one stream, so stop that playback for the download.
        val stoppedSameTitle = stopBackgroundPlaybackOf(context, item)
        val input = workDataOf(
            OfflineDownloadWorker.KEY_SOURCE to item.sourceId,
            OfflineDownloadWorker.KEY_UID to item.uid,
            OfflineDownloadWorker.KEY_KIND to item.kind.name,
            OfflineDownloadWorker.KEY_TITLE to item.name,
            OfflineDownloadWorker.KEY_PARENT_ID to parentSeriesId.ifBlank { item.parentId },
            OfflineDownloadWorker.KEY_PARENT_TITLE to parentSeriesTitle,
            OfflineDownloadWorker.KEY_PARENT_ART to parentSeriesArtwork,
            OfflineDownloadWorker.KEY_CREATED_AT to System.currentTimeMillis()
        )
        val metadata = DownloadMetadata(
            sourceId = item.sourceId,
            uid = item.uid,
            kind = item.kind,
            title = item.name,
            parentSeriesId = parentSeriesId.ifBlank { item.parentId },
            parentSeriesTitle = parentSeriesTitle,
            parentSeriesArtwork = parentSeriesArtwork,
            createdAt = System.currentTimeMillis()
        )
        val metadataTag = metadataTag(item.sourceId, item.kind, item.uid)
        saveMetadata(context, metadataTag, metadata)
        // Smart scheduling (Settings > Downloads): Wi-Fi only, charging only and
        // overnight window are enforced by WorkManager constraints / start delay.
        val wifiOnly = FeaturePreferences.downloadWifiOnly(context)
        val chargingOnly = FeaturePreferences.downloadChargingOnly(context)
        val overnightDelay = if (FeaturePreferences.downloadOvernightOnly(context))
            FeaturePreferences.millisUntilOvernightWindow(context) else 0L
        val builder = OneTimeWorkRequestBuilder<OfflineDownloadWorker>()
        if (overnightDelay > 0L) builder.setInitialDelay(overnightDelay, TimeUnit.MILLISECONDS)
        val request = builder
            .setInputData(input)
            .addTag(metadataTag)
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .setRequiresCharging(chargingOnly)
                .build())
            .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
            .addTag(TAG_ALL)
            .build()
        val unique = "offline-${OfflineContentStore.keyFor(item.sourceId, item.kind, item.uid)}"
        // Wait only for WorkManager to persist the request (not for the download).
        // Call this from Dispatchers.IO so a storage/WorkManager failure cannot
        // block or crash the UI thread.
        clearPaused(context, item.sourceId, item.kind, item.uid)
        markCancelled(context, item.sourceId, item.kind, item.uid, false)
        try {
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(unique, ExistingWorkPolicy.KEEP, request)
                .result.get(15, TimeUnit.SECONDS)
            DownloadDebugLog.record(context, "DOWNLOAD_QUEUED", "sourceId=${item.sourceId} kind=${item.kind.name} title=${item.name.take(100)}")
            if (stoppedSameTitle) DownloadDebugLog.record(context, "PLAYBACK_STOPPED_FOR_DOWNLOAD", "kind=${item.kind.name}")
            else DownloadPlaybackGate.holdNewIfWatching(context)
        } catch (error: Exception) {
            DownloadDebugLog.recordFailure(context, "queue_request", error)
            throw error
        }
    }

    /** Pause by cancelling the current worker while preserving its .part file. */
    fun pause(context: Context, work: WorkInfo) {
        runCatching { AppLog.record(context, "DOWNLOAD", "DOWNLOAD_PAUSED_BY_USER") }
        val metadata = metadataFor(context, work) ?: return
        setPaused(context, metadata.sourceId, metadata.kind, metadata.uid, true)
        stopAll(context, work, metadata)
    }

    /** Resume a paused or failed item using the same stable work identity. */
    fun resume(context: Context, work: WorkInfo) {
        runCatching { AppLog.record(context, "DOWNLOAD", "DOWNLOAD_RESUMED_BY_USER") }
        val metadata = metadataFor(context, work) ?: return
        if (metadata.sourceId <= 0L || metadata.uid.isBlank() || metadata.kind == Kind.LIVE) return
        val item = MediaEntry(
            sourceId = metadata.sourceId, id = metadata.uid, kind = metadata.kind,
            categoryId = "", categoryName = "", name = metadata.title.ifBlank { "Offline media" },
            parentId = metadata.parentSeriesId, uid = metadata.uid
        )
        enqueue(context, item, metadata.parentSeriesId, metadata.parentSeriesTitle, metadata.parentSeriesArtwork)
    }

    @OptIn(UnstableApi::class)
    fun cancel(context: Context, work: WorkInfo) {
        runCatching { AppLog.record(context, "DOWNLOAD", "DOWNLOAD_CANCELLED_BY_USER") }
        val metadata = metadataFor(context, work)
        // Marked first: the running transfer checks this on every chunk and stops at once,
        // even where WorkManager's own stop reaches it late.
        metadata?.let { markCancelled(context, it.sourceId, it.kind, it.uid, true) }
        metadata?.let { setPaused(context, it.sourceId, it.kind, it.uid, false) }
        stopAll(context, work, metadata)
        metadata?.let {
            OfflineContentStore.deletePartial(context, it.sourceId, it.kind, it.uid)
            OfflineMediaCache.remove(context, OfflineContentStore.stableCacheId(it.sourceId, it.kind, it.uid))
            OfflineDownloadProgressStore.clear(context, it.sourceId, it.kind, it.uid)
            removeMetadata(context, metadataTag(it.sourceId, it.kind, it.uid))
        }
        // Anything no download refers to any more (also when this title's details were lost).
        runCatching { OfflineMediaCache.removeOrphans(context) }
    }

    /** Stop every job for this title, not only the one the row shows: a resumed download
     *  runs as a new job, so stopping the row's old (already stopped) job left the real one
     *  downloading. */
    private fun stopAll(context: Context, work: WorkInfo, metadata: DownloadMetadata?) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelWorkById(work.id).result.get(15, TimeUnit.SECONDS)
        if (metadata != null) {
            wm.cancelUniqueWork("offline-${OfflineContentStore.keyFor(metadata.sourceId, metadata.kind, metadata.uid)}").result.get(15, TimeUnit.SECONDS)
            work.tags.firstOrNull { it.startsWith(META_TAG_PREFIX) }?.let { wm.cancelAllWorkByTag(it).result.get(15, TimeUnit.SECONDS) }
        }
    }

    fun isPaused(context: Context, sourceId: Long, kind: Kind, uid: String): Boolean =
        context.getSharedPreferences(PAUSE_PREFS, Context.MODE_PRIVATE).getBoolean(pauseKey(sourceId, kind, uid), false)

    private fun setPaused(context: Context, sourceId: Long, kind: Kind, uid: String, paused: Boolean) {
        context.getSharedPreferences(PAUSE_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(pauseKey(sourceId, kind, uid), paused).commit()
    }

    /** Cancelled by the user (cleared when the title is downloaded again). */
    fun isCancelled(context: Context, sourceId: Long, kind: Kind, uid: String): Boolean =
        context.getSharedPreferences(PAUSE_PREFS, Context.MODE_PRIVATE).getBoolean("cancel:" + pauseKey(sourceId, kind, uid), false)

    private fun markCancelled(context: Context, sourceId: Long, kind: Kind, uid: String, cancelled: Boolean) {
        val prefs = context.getSharedPreferences(PAUSE_PREFS, Context.MODE_PRIVATE).edit()
        if (cancelled) prefs.putBoolean("cancel:" + pauseKey(sourceId, kind, uid), true) else prefs.remove("cancel:" + pauseKey(sourceId, kind, uid))
        prefs.commit()
    }

    private fun clearPaused(context: Context, sourceId: Long, kind: Kind, uid: String) =
        setPaused(context, sourceId, kind, uid, false)

    data class DownloadMetadata(
        val sourceId: Long,
        val uid: String,
        val kind: Kind,
        val title: String,
        val parentSeriesId: String,
        val parentSeriesTitle: String,
        val parentSeriesArtwork: String,
        val createdAt: Long
    )

    /** WorkInfo intentionally exposes progress/output/tags, not the original WorkRequest inputData. */
    fun metadataFor(context: Context, work: WorkInfo): DownloadMetadata? {
        val metadataTag = work.tags.firstOrNull { it.startsWith(META_TAG_PREFIX) } ?: return null
        val raw = context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
            .getString(metadataTag, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val kind = Kind.valueOf(json.getString("kind"))
            DownloadMetadata(
                sourceId = json.getLong("sourceId"),
                uid = json.getString("uid"),
                kind = kind,
                title = json.optString("title"),
                parentSeriesId = json.optString("parentSeriesId"),
                parentSeriesTitle = json.optString("parentSeriesTitle"),
                parentSeriesArtwork = json.optString("parentSeriesArtwork"),
                createdAt = json.optLong("createdAt", 0L)
            ).takeIf { it.sourceId > 0L && it.uid.isNotBlank() && it.kind != Kind.LIVE }
        }.getOrNull()
    }

    private fun saveMetadata(context: Context, tag: String, metadata: DownloadMetadata) {
        val json = JSONObject().apply {
            put("sourceId", metadata.sourceId)
            put("uid", metadata.uid)
            put("kind", metadata.kind.name)
            put("title", metadata.title)
            put("parentSeriesId", metadata.parentSeriesId)
            put("parentSeriesTitle", metadata.parentSeriesTitle)
            put("parentSeriesArtwork", metadata.parentSeriesArtwork)
            put("createdAt", metadata.createdAt)
        }
        val committed = context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
            .edit().putString(tag, json.toString()).commit()
        check(committed) { "Could not persist download queue metadata before starting the download" }
    }

    private fun removeMetadata(context: Context, tag: String) {
        context.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
            .edit().remove(tag).apply()
    }

    private fun metadataTag(sourceId: Long, kind: Kind, uid: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest("$sourceId:${kind.name}:$uid".toByteArray(Charsets.UTF_8))
        val digest = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return META_TAG_PREFIX + digest
    }

    private fun pauseKey(sourceId: Long, kind: Kind, uid: String) = "${sourceId}:${kind.name}:$uid"
    private const val PAUSE_PREFS = "native_tv_download_control"
    private const val META_PREFS = "native_tv_download_metadata"
    private const val META_TAG_PREFIX = "iptv_download_meta_"

    fun retry(context: Context, item: MediaEntry) {
        // Re-queueing after cancellation/failure keeps the same stable file/cache
        // identity. The worker validates byte-range responses and preserves any old
        // partial until a replacement cache has completed and been indexed.
        enqueue(context, item)
    }

    const val TAG_ALL = "iptv_offline_download"
}
