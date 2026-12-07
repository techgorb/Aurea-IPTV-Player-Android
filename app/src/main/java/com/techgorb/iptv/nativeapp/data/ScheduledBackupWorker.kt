package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Scheduled device-secured backups to a user-selected Storage Access Framework folder. */
class ScheduledBackupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return@withContext Result.success()
        val folderText = prefs.getString(KEY_FOLDER_URI, null) ?: return@withContext Result.failure()
        val folderUri = runCatching { Uri.parse(folderText) }.getOrNull() ?: return@withContext Result.failure()
        val folder = DocumentFile.fromTreeUri(applicationContext, folderUri)
            ?: return@withContext Result.retry()
        if (!folder.isDirectory || !folder.canWrite()) return@withContext Result.retry()
        // Isolate managed backup files so retention never touches unrelated user documents.
        val backupFolder = folder.findFile(BACKUP_SUBFOLDER)?.takeIf { it.isDirectory }
            ?: folder.createDirectory(BACKUP_SUBFOLDER)
            ?: return@withContext Result.retry()

        // Clean abandoned partials from an OS kill/power loss; never touch other files.
        backupFolder.listFiles().filter { doc ->
            val name = doc.name.orEmpty()
            name.startsWith("iptv-player-scheduled-") && name.endsWith(".partial")
        }.forEach { it.delete() }

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val finalName = "iptv-player-scheduled-$stamp.iptvbackup"
        val partialName = "$finalName.partial"
        val partial = backupFolder.createFile("application/octet-stream", partialName)
            ?: return@withContext Result.retry()
        var completed: DocumentFile? = null
        try {
            val output = applicationContext.contentResolver.openOutputStream(partial.uri, "w")
                ?: error("Selected backup folder is not writable.")
            CatalogDatabase(applicationContext).use { db ->
                output.use { FullBackupManager.export(applicationContext, db, it, FullBackupManager.Mode.DEVICE_ONLY) }
            }
            if (partial.renameTo(finalName)) {
                completed = backupFolder.findFile(finalName) ?: error("The storage provider did not confirm the completed backup file.")
            } else {
                // Some document providers do not support rename; copy the verified
                // complete archive to its final name, then remove the partial.
                completed = backupFolder.createFile("application/octet-stream", finalName)
                    ?: error("Could not publish the completed scheduled backup.")
                val input = applicationContext.contentResolver.openInputStream(partial.uri)
                    ?: error("Could not read the completed temporary backup.")
                val finalOutput = applicationContext.contentResolver.openOutputStream(completed!!.uri, "w")
                    ?: error("Could not publish the completed scheduled backup.")
                input.use { source -> finalOutput.use { target -> source.copyTo(target, 64 * 1024) } }
                partial.delete()
            }
            val keep = ScheduledBackupPolicy.retentionCount(prefs.getInt(KEY_RETENTION, 5))
            val documents = backupFolder.listFiles()
            val managedNames = documents.mapNotNull { it.name }
            val deleteNames = ScheduledBackupPolicy.filesToDelete(managedNames, keep).toSet()
            documents.filter { it.name in deleteNames }.forEach { it.delete() }
            prefs.edit().putLong(KEY_LAST_SUCCESS, System.currentTimeMillis()).putString(KEY_LAST_STATE, "success").apply()
            Result.success()
        } catch (cancel: CancellationException) {
            partial.delete(); completed?.delete(); backupFolder.findFile(finalName)?.delete()
            throw cancel
        } catch (_: Exception) {
            partial.delete(); completed?.delete(); backupFolder.findFile(finalName)?.delete()
            prefs.edit().putString(KEY_LAST_STATE, "failed").apply()
            Result.retry()
        }
    }

    companion object {
        const val PREFS = "native_tv_backup_schedule"
        const val KEY_ENABLED = "enabled"
        const val KEY_FOLDER_URI = "folder_uri"
        const val KEY_FREQUENCY = "frequency"
        const val KEY_RETENTION = "retention"
        const val KEY_LAST_SUCCESS = "last_success_ms"
        const val KEY_LAST_STATE = "last_state"
        private const val UNIQUE_NAME = "iptv_full_backup_schedule"
        private const val BACKUP_SUBFOLDER = "IPTV Player Backups"

        fun configure(context: Context, frequency: String, retention: Int, folderUri: Uri) {
            val days = ScheduledBackupPolicy.intervalDays(frequency)
            val safeRetention = ScheduledBackupPolicy.retentionCount(retention)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, true)
                .putString(KEY_FOLDER_URI, folderUri.toString())
                .putString(KEY_FREQUENCY, frequency.lowercase())
                .putInt(KEY_RETENTION, safeRetention)
                .apply()
            val request = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(days, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresStorageNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun disable(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_NAME)
        }
    }
}
