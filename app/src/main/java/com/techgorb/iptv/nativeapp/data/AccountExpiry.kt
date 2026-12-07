package com.techgorb.iptv.nativeapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Subscription expiry: remembered from "Check source" and from each refresh, checked
 * once a day, and announced 7, 3 and 1 day(s) before the end (one notice per stage).
 */
object AccountExpiry {
    private const val PREFS = "aurea_account_expiry"
    private const val CHANNEL = "aurea_account"

    fun remember(context: Context, sourceId: Long, expiresAt: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("exp_$sourceId", expiresAt).apply()
    }

    fun expiresAt(context: Context, sourceId: Long): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("exp_$sourceId", 0L)

    /** When the provider was last asked (whether or not it gave a date). */
    fun checkedAt(context: Context, sourceId: Long): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("checked_$sourceId", 0L)

    /** Makes the next [refreshIfDue] ask the provider again (after a manual refresh or an edit). */
    fun markStale(context: Context, sourceId: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("checked_$sourceId").apply()
    }

    /** The end date the provider reports now, or 0 if it doesn't report one. */
    suspend fun fetch(source: Source): Long = when (source.type) {
        SourceType.XTREAM -> com.techgorb.iptv.nativeapp.provider.XtreamProvider(source).account().expiresAt
        SourceType.STALKER -> com.techgorb.iptv.nativeapp.provider.StalkerProvider.shared(source).accountExpiry()
        SourceType.M3U -> com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion.asXtreamSource(source)
            ?.let { com.techgorb.iptv.nativeapp.provider.XtreamProvider(it).account().expiresAt } ?: 0L
    }

    /**
     * For the Sources list: asks the provider at most every 6 hours (one small
     * request) and returns the remembered date. Never throws; 0 = unknown.
     */
    suspend fun refreshIfDue(context: Context, source: Source): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("checked_${source.id}", 0L) >= 6L * 60 * 60 * 1000) {
            val fresh = runCatching { kotlinx.coroutines.withTimeoutOrNull(15_000L) { fetch(source) } }.getOrNull()
            if (fresh != null) {
                // A portal that refuses an expired account may not answer at all (0), so
                // keep a date we already know rather than forgetting it.
                val edit = prefs.edit().putLong("checked_${source.id}", System.currentTimeMillis())
                if (fresh > 0) edit.putLong("exp_${source.id}", fresh)
                edit.apply()
            }
        }
        return expiresAt(context, source.id)
    }

    fun schedule(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork("aurea_account_expiry",
            ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<Worker>(1, TimeUnit.DAYS).build())
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val ctx = applicationContext
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            CatalogDatabase(ctx).use { db ->
                for (source in db.sources()) {
                    // Refresh the date quietly where the provider reports it.
                    runCatching {
                        val fresh = fetch(source)
                        if (fresh > 0) remember(ctx, source.id, fresh)
                    }
                    val at = expiresAt(ctx, source.id).takeIf { it > 0 } ?: continue
                    val days = ((at - System.currentTimeMillis()) / 86_400_000L).toInt()
                    val stage = when { days < 0 -> continue; days <= 1 -> 1; days <= 3 -> 3; days <= 7 -> 7; else -> continue }
                    val key = "notified_${source.id}_${at}_$stage"
                    if (prefs.getBoolean(key, false)) continue
                    prefs.edit().putBoolean(key, true).apply()
                    notify(ctx, source, days)
                    AppLog.record(ctx, "SOURCE", "EXPIRY_WARNING", "type=${source.type.name} daysLeft=$days")
                }
            }
            return Result.success()
        }
    }

    private fun notify(context: Context, source: Source, days: Int) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Subscription reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val text = when (days) { 0 -> "ends today"; 1 -> "ends tomorrow"; else -> "ends in $days days" }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${source.name}: subscription $text")
            .setContentText("Renew with your provider to keep watching.")
            .setAutoCancel(true).build()
        runCatching { manager.notify(("exp" + source.id).hashCode(), n) }
    }
}
