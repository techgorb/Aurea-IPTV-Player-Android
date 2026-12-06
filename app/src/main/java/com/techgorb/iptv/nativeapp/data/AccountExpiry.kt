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

    fun schedule(context: Context) {
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork("aurea_account_expiry",
            ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<Worker>(1, TimeUnit.DAYS).build())
    }

    class Worker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val ctx = applicationContext
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            TvDatabase(ctx).use { db ->
                for (source in db.sources()) {
                    // Refresh the date quietly where the provider reports it.
                    runCatching {
                        val fresh = when (source.type) {
                            SourceType.XTREAM -> com.techgorb.iptv.nativeapp.provider.XtreamProvider(source).account().expiresAt
                            SourceType.STALKER -> com.techgorb.iptv.nativeapp.provider.StalkerProvider.shared(source).accountExpiry()
                            SourceType.M3U -> com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion.asXtreamSource(source)
                                ?.let { com.techgorb.iptv.nativeapp.provider.XtreamProvider(it).account().expiresAt } ?: 0L
                        }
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
