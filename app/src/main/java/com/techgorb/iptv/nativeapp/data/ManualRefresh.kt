package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * A refresh started with the Refresh button. It belongs to the app, not to the Sources screen:
 * going back to browse or play no longer cancels it (before, leaving the screen stopped the
 * refresh and threw the half-loaded copy away). The Sources screen only shows its progress.
 */
object ManualRefresh {
    fun interface Listener { fun onRefreshUpdate(sourceId: Long, step: String?, finished: Boolean) }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val listeners = CopyOnWriteArraySet<Listener>()
    /** Current step per source being refreshed. */
    val progress = ConcurrentHashMap<Long, String>()

    fun addListener(listener: Listener) { listeners.add(listener) }
    fun removeListener(listener: Listener) { listeners.remove(listener) }
    fun isRunning(sourceId: Long) = jobs[sourceId]?.isActive == true
    fun stop(sourceId: Long) { jobs[sourceId]?.cancel() }

    private fun publish(sourceId: Long, step: String?, finished: Boolean = false) {
        if (step == null) progress.remove(sourceId) else progress[sourceId] = step
        listeners.forEach { runCatching { it.onRefreshUpdate(sourceId, step, finished) } }
    }

    fun start(context: Context, source: Source) {
        if (isRunning(source.id)) return
        val app = context.applicationContext
        AccountExpiry.markStale(app, source.id)
        publish(source.id, "Connecting…  ·  Refresh again to stop")
        jobs[source.id] = scope.launch {
            val db = CatalogDatabase(app)
            try {
                val repository = CatalogRepository(db)
                val imported = repository.scan(source) { step -> withContext(Dispatchers.Main) { publish(source.id, step) } }
                if (source.type == SourceType.STALKER) {
                    withContext(Dispatchers.IO) { db.invalidateStalkerVodVerification(source.id) }
                    publish(source.id, "Refreshing movie & series categories…")
                    repository.quickStalkerSetup(source)
                }
                val prefs = app.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE)
                prefs.edit().putLong("catalog_revision", prefs.getLong("catalog_revision", 0L) + 1L).apply()
                SourceRefreshWorker.markSuccessfulRefresh(app, source.id)
                val summary = withContext(Dispatchers.IO) { runCatching { SourceCounts.summary(db, source) }.getOrDefault("") }
                publish(source.id, null, finished = true)
                Toast.makeText(app, "${source.name} refreshed · ${summary.ifBlank { "$imported items" }}", Toast.LENGTH_LONG).show()
            } catch (cancel: CancellationException) {
                publish(source.id, null, finished = true)
                throw cancel
            } catch (error: Exception) {
                AppLog.recordError(app, "sources", "refresh failed", error)
                publish(source.id, null, finished = true)
                Toast.makeText(app, "${source.name}: refresh failed. Your previous library was kept.", Toast.LENGTH_LONG).show()
            } finally {
                jobs.remove(source.id)
            }
        }
    }
}
