package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * "Pause downloads while watching" (Settings > Downloads).
 *
 * Most IPTV accounts allow one stream at a time, so a running download makes live
 * TV or a movie fail to start. When online playback begins, queued/running
 * downloads are stopped with their partial bytes kept; a few seconds after the
 * last player closes they are re-queued and continue where they left off.
 * Downloads the user paused manually are never auto-resumed.
 */
object DownloadPlaybackGate {
    private const val PREFS = "aurea_download_gate"
    private const val KEY_IDS = "auto_paused_work_ids"
    private const val RESUME_DELAY_MS = 6_000L

    private val owners = LinkedHashSet<String>()
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "aurea-download-gate").apply { isDaemon = true } }
    private var resumeToken = 0

    @Synchronized
    fun acquire(context: Context, owner: String) {
        val app = context.applicationContext
        resumeToken++
        val wasEmpty = owners.isEmpty()
        owners += owner
        if (wasEmpty && FeaturePreferences.pauseDownloadsWhileWatching(app)) io.execute { pauseActive(app) }
    }

    @Synchronized
    fun release(context: Context, owner: String, delayMs: Long = RESUME_DELAY_MS) {
        val app = context.applicationContext
        if (!owners.remove(owner) || owners.isNotEmpty()) return
        val token = ++resumeToken
        // Debounce: moving from the Live screen to the full-screen player must not
        // restart downloads in between.
        main.postDelayed({
            synchronized(this) { if (token != resumeToken || owners.isNotEmpty()) return@postDelayed }
            io.execute { resumeAutoPaused(app) }
        }, delayMs)
    }

    /**
     * A download queued while something is already playing: hold it until playback
     * stops (acquire() only pauses what exists when watching begins).
     */
    fun holdNewIfWatching(context: Context) {
        val app = context.applicationContext
        synchronized(this) { if (owners.isEmpty()) return }
        if (!FeaturePreferences.pauseDownloadsWhileWatching(app)) return
        io.execute {
            synchronized(this) { if (owners.isEmpty()) return@execute }
            pauseActive(app)
        }
    }

    /** Resume leftovers after a crash/kill while watching (called on app start). */
    fun recover(context: Context) {
        val app = context.applicationContext
        synchronized(this) { if (owners.isNotEmpty()) return }
        io.execute { resumeAutoPaused(app) }
    }

    fun isWatching(): Boolean = synchronized(this) { owners.isNotEmpty() }

    private fun pauseActive(context: Context) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            val infos = wm.getWorkInfosByTag(OfflineDownloadManager.TAG_ALL).get(10, TimeUnit.SECONDS)
            val active = infos.filter { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
            if (active.isEmpty()) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ids = prefs.getStringSet(KEY_IDS, emptySet()).orEmpty().toMutableSet()
            active.forEach { ids += it.id.toString() }
            prefs.edit().putStringSet(KEY_IDS, ids).commit()
            active.forEach { runCatching { wm.cancelWorkById(it.id).result.get(10, TimeUnit.SECONDS) } }
            DownloadDebugLog.record(context, "AUTO_PAUSED_FOR_PLAYBACK", "count=${active.size}")
        }.onFailure { DownloadDebugLog.recordFailure(context, "auto_pause_for_playback", it) }
    }

    private fun resumeAutoPaused(context: Context) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ids = prefs.getStringSet(KEY_IDS, emptySet()).orEmpty()
            if (ids.isEmpty()) return
            prefs.edit().remove(KEY_IDS).commit()
            val wm = WorkManager.getInstance(context)
            var resumed = 0
            ids.forEach { raw ->
                val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return@forEach
                val info = runCatching { wm.getWorkInfoById(id).get(10, TimeUnit.SECONDS) }.getOrNull() ?: return@forEach
                if (info.state != WorkInfo.State.CANCELLED) return@forEach
                val meta = OfflineDownloadManager.metadataFor(context, info) ?: return@forEach
                if (OfflineDownloadManager.isPaused(context, meta.sourceId, meta.kind, meta.uid)) return@forEach
                runCatching { OfflineDownloadManager.resume(context, info); resumed++ }
            }
            DownloadDebugLog.record(context, "AUTO_RESUMED_AFTER_PLAYBACK", "count=$resumed")
        }.onFailure { DownloadDebugLog.recordFailure(context, "auto_resume_after_playback", it) }
    }
}
