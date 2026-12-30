package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import com.techgorb.iptv.nativeapp.provider.ProviderFailurePolicy
import com.techgorb.iptv.nativeapp.usage.SharedPreferencesUsageStore
import com.techgorb.iptv.nativeapp.usage.UsageLedger
import java.util.concurrent.TimeUnit

/** Each playlist has at most one OS-managed, network-constrained refresh job.
 * No continuously running service, wake lock, or heavyweight UI process.
 */
class SourceRefreshWorker(context:Context,parameters:WorkerParameters):CoroutineWorker(context,parameters) {
    override suspend fun doWork():Result {
        val id=inputData.getLong(SOURCE_ID,-1L)
        if(id<0L)return Result.failure()
        return try {
            CatalogDatabase(applicationContext).use { db ->
                val source=db.source(id) ?: return Result.success() // deleted playlist
                // Refreshed in the last 30 minutes (by hand, or a run Android restarted): skip,
                // so a big library is never imported over and over in a row.
                if (System.currentTimeMillis()-lastSuccessfulRefresh(applicationContext,id) < 30L*60*1000) return Result.success()
                if (UsageLedger(SharedPreferencesUsageStore(applicationContext)).backgroundOperationsPaused(id)) {
                    // Budget reached: skip optional catalogue refresh. Never stop a foreground stream.
                    return Result.success()
                }
                val catalog=CatalogRepository(db)
                // A big library takes longer than the ~10 minutes Android gives a background job;
                // it was cut off and started again on every launch. Run it as a quiet foreground job.
                runCatching { setForeground(foregroundInfo()) }
                    .onFailure { AppLog.record(applicationContext,"SOURCE","REFRESH_FOREGROUND_UNAVAILABLE",it.javaClass.simpleName) }
                catalog.scan(source) { /* Never leak credentials into worker logs. */ }
                if(source.type==SourceType.STALKER) {
                    db.invalidateStalkerVodVerification(source.id)
                    catalog.quickStalkerSetup(source)
                }
                val prefs=applicationContext.getSharedPreferences("native_tv_sources",Context.MODE_PRIVATE)
                prefs.edit().putLong("catalog_revision",prefs.getLong("catalog_revision",0)+1L).apply()
                markSuccessfulRefresh(applicationContext, id)
            }
            Result.success()
        } catch (cancel:CancellationException) {
            throw cancel
        } catch (e:Exception) {
            if(ProviderFailurePolicy.isPermanent(e))Result.failure()
            else Result.retry() // transient failures retain existing titles
        }
    }
    private fun foregroundInfo():androidx.work.ForegroundInfo {
        val nm=applicationContext.getSystemService(android.app.NotificationManager::class.java)
        if(android.os.Build.VERSION.SDK_INT>=26 && nm.getNotificationChannel(CHANNEL)==null)
            nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL,"Library refresh",android.app.NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val notification=androidx.core.app.NotificationCompat.Builder(applicationContext,CHANNEL)
            .setSmallIcon(com.techgorb.iptv.nativeapp.R.mipmap.ic_launcher)
            .setContentTitle("Updating your library")
            .setOngoing(true).setSilent(true)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MIN).build()
        return if(android.os.Build.VERSION.SDK_INT>=29)
            androidx.work.ForegroundInfo(NOTIFICATION_ID,notification,android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else androidx.work.ForegroundInfo(NOTIFICATION_ID,notification)
    }

    companion object {
        private const val CHANNEL="library_refresh"
        private const val NOTIFICATION_ID=4711
        private const val SOURCE_ID="source_id"
        private fun unique(sourceId:Long)="playlist_refresh_$sourceId"
        fun intervalHours(context:Context,sourceId:Long):Int =
            context.getSharedPreferences("native_tv_refresh",Context.MODE_PRIVATE).getInt("hours_$sourceId",0)

        fun lastSuccessfulRefresh(context:Context,sourceId:Long):Long =
            context.getSharedPreferences("native_tv_refresh",Context.MODE_PRIVATE).getLong("last_success_$sourceId",0L)

        fun markSuccessfulRefresh(context:Context,sourceId:Long) {
            context.getSharedPreferences("native_tv_refresh",Context.MODE_PRIVATE).edit()
                .putLong("last_success_$sourceId",System.currentTimeMillis()).apply()
        }

        fun schedule(context:Context,sourceId:Long,hours:Int) {
            val prefs=context.getSharedPreferences("native_tv_refresh",Context.MODE_PRIVATE)
            require(hours in listOf(0,6,12,24))
            prefs.edit().putInt("hours_$sourceId",hours).apply()
            val manager=WorkManager.getInstance(context.applicationContext)
            if(hours<=0) {manager.cancelUniqueWork(unique(sourceId));return}
            val constraints=Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true).build()
            val request=PeriodicWorkRequestBuilder<SourceRefreshWorker>(hours.toLong(),TimeUnit.HOURS)
                .setInputData(Data.Builder().putLong(SOURCE_ID,sourceId).build())
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,5L,TimeUnit.HOURS).build()
            manager.enqueueUniquePeriodicWork(unique(sourceId),ExistingPeriodicWorkPolicy.UPDATE,request)
        }
        /** One immediate refresh (used once after an app update). */
        fun refreshOnce(context:Context,sourceId:Long) {
            val request=androidx.work.OneTimeWorkRequestBuilder<SourceRefreshWorker>()
                .setInputData(Data.Builder().putLong(SOURCE_ID,sourceId).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30L,TimeUnit.SECONDS).build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork("post_update_refresh_$sourceId",androidx.work.ExistingWorkPolicy.KEEP,request)
        }

        /** Source switched off: stop auto refresh but keep its saved data, schedule and last-refresh time. */
        fun pause(context:Context,sourceId:Long) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(unique(sourceId))
        }

        /**
         * Source switched back on: everything saved shows immediately. Only refresh
         * (quietly, in the background) if it was last refreshed longer ago than its
         * auto-refresh interval, or more than a day ago when auto refresh is off.
         */
        fun resume(context:Context,sourceId:Long) {
            val hours=intervalHours(context,sourceId)
            if(hours>0) runCatching {schedule(context,sourceId,hours)}
            val last=lastSuccessfulRefresh(context,sourceId)
            val maxAge=TimeUnit.HOURS.toMillis(if(hours>0) hours.toLong() else 24L)
            if(last<=0L || System.currentTimeMillis()-last>maxAge) refreshOnce(context,sourceId)
        }

        fun remove(context:Context,sourceId:Long) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(unique(sourceId))
            context.getSharedPreferences("native_tv_refresh",Context.MODE_PRIVATE).edit()
                .remove("hours_$sourceId").remove("last_success_$sourceId").apply()
        }
    }
}
