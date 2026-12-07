package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.techgorb.iptv.nativeapp.usage.SharedPreferencesUsageStore
import com.techgorb.iptv.nativeapp.usage.UsageLedger
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** Finishes the lightweight Provider-compatible Stalker category warm-up.
 * It deliberately does NOT crawl every page of every VOD category in the
 * background: global provider search and on-demand category/episode paging
 * are the primary retrieval paths, and a 150K+ full crawl competes with them.
 */
class StalkerCatalogIndexWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val sourceId=inputData.getLong(SOURCE_ID,-1L)
        if(sourceId<=0L)return Result.failure()
        return try {
            val ledger=UsageLedger(SharedPreferencesUsageStore(applicationContext))
            if(ledger.backgroundOperationsPaused(sourceId))return Result.success()
            CatalogDatabase(applicationContext).use {db ->
                val source=db.source(sourceId) ?: return Result.success()
                if(source.type!=SourceType.STALKER)return Result.success()
                val repository=CatalogRepository(db)
                val progress=repository.prepareStalkerVod(source) { }
                val state=applicationContext.getSharedPreferences("native_tv_sources",Context.MODE_PRIVATE)
                state.edit()
                    .putBoolean("stalker_category_warmup_complete_$sourceId",progress.isDiscoveryComplete)
                    .putLong("catalog_revision",state.getLong("catalog_revision",0L)+1L)
                    .apply()
                if(progress.retryableFailures>0) return Result.retry()
            }
            Result.success()
        } catch(cancel:CancellationException){throw cancel}
          catch(error:Exception) {
            if(com.techgorb.iptv.nativeapp.provider.ProviderFailurePolicy.isPermanent(error)) Result.failure()
            else Result.retry()
        }
    }

    companion object {
        private const val SOURCE_ID="source_id"
        private fun uniqueName(sourceId:Long)="stalker_category_warmup_$sourceId"
        private fun request(sourceId:Long)=OneTimeWorkRequestBuilder<StalkerCatalogIndexWorker>()
            .setInputData(Data.Builder().putLong(SOURCE_ID,sourceId).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,15,TimeUnit.SECONDS)
            .build()
        /** [restart]: an explicit setup/refresh replaces a run that is waiting out a
         * retry back-off (which can last hours); finished categories are kept. */
        fun schedule(context:Context,sourceId:Long,restart:Boolean=false) {
            if(sourceId<=0L)return
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                uniqueName(sourceId),if(restart)ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,request(sourceId))
        }
        fun cancel(context:Context,sourceId:Long) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(sourceId))
        }
    }
}
