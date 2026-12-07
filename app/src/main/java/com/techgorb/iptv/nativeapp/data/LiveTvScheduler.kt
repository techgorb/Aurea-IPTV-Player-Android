package com.techgorb.iptv.nativeapp.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.techgorb.iptv.nativeapp.provider.IptvRequestProfiles
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Live TV extras: programme reminders and recordings.
 *
 * - Reminder: a notification 2 minutes before a programme starts.
 * - Recording: at the programme start, the live stream is saved as an MPEG-TS
 *   file in the app's "recordings" folder (included in Backup & restore) until the
 *   programme ends (+2 minutes padding). Recordings appear in Downloads > Recordings.
 *
 * Note: most accounts allow one stream at a time, so watching a different channel
 * while a recording runs can fail. Recordings stop automatically at the end time.
 */
object LiveTvScheduler {
    const val CHANNEL_REMINDERS = "aurea_reminders"
    const val CHANNEL_RECORDING = "aurea_recording"
    private const val KEY_SOURCE = "source"
    private const val KEY_CHANNEL_UID = "channel_uid"
    private const val KEY_CHANNEL_NAME = "channel_name"
    private const val KEY_TITLE = "title"
    private const val KEY_START = "start"
    private const val KEY_END = "end"

    fun recordingsDir(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "recordings").apply { mkdirs() }

    fun recordings(context: Context): List<File> =
        recordingsDir(context).listFiles()?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") }
            ?.sortedByDescending { it.lastModified() }.orEmpty()

    private fun workName(prefix: String, sourceId: Long, channelUid: String, startMs: Long) =
        "$prefix-$sourceId-${channelUid.hashCode()}-$startMs"

    fun scheduleReminder(context: Context, sourceId: Long, channel: MediaEntry, title: String, startMs: Long) {
        val delay = (startMs - 2 * 60_000L - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf(KEY_SOURCE to sourceId, KEY_CHANNEL_UID to channel.uid,
                KEY_CHANNEL_NAME to channel.name, KEY_TITLE to title, KEY_START to startMs))
            .addTag("aurea-reminder")
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(workName("reminder", sourceId, channel.uid, startMs), ExistingWorkPolicy.REPLACE, request)
    }

    fun scheduleRecording(context: Context, sourceId: Long, channel: MediaEntry, title: String, startMs: Long, endMs: Long) {
        val delay = (startMs - 30_000L - System.currentTimeMillis()).coerceAtLeast(0L)
        val request = OneTimeWorkRequestBuilder<RecordingWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(workDataOf(KEY_SOURCE to sourceId, KEY_CHANNEL_UID to channel.uid,
                KEY_CHANNEL_NAME to channel.name, KEY_TITLE to title, KEY_START to startMs, KEY_END to endMs))
            .addTag("aurea-recording")
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(workName("record", sourceId, channel.uid, startMs), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancel(context: Context, sourceId: Long, channelUid: String, startMs: Long) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(workName("reminder", sourceId, channelUid, startMs))
        wm.cancelUniqueWork(workName("record", sourceId, channelUid, startMs))
    }

    private fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_REMINDERS) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_REMINDERS, "Programme reminders", NotificationManager.IMPORTANCE_HIGH))
        if (nm.getNotificationChannel(CHANNEL_RECORDING) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_RECORDING, "Recordings", NotificationManager.IMPORTANCE_LOW))
    }

    private fun openAppIntent(context: Context, code: Int): PendingIntent {
        val intent = Intent().setClassName(context, "com.techgorb.iptv.nativeapp.ui.MobileLiveActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            ensureChannels(applicationContext)
            val title = inputData.getString(KEY_TITLE).orEmpty()
            val channel = inputData.getString(KEY_CHANNEL_NAME).orEmpty()
            val start = inputData.getLong(KEY_START, 0L)
            val minutes = ((start - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
            val n = NotificationCompat.Builder(applicationContext, CHANNEL_REMINDERS)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title.ifBlank { "Programme reminder" })
                .setContentText(if (minutes <= 0L) "Starting now on $channel" else "Starts in $minutes min on $channel")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(openAppIntent(applicationContext, start.toInt()))
                .build()
            runCatching { NotificationManagerCompat.from(applicationContext).notify(("rem$start$channel").hashCode(), n) }
            return Result.success()
        }
    }

    class RecordingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
        private val notificationId get() = ("rec" + inputData.getLong(KEY_START, 0L) + inputData.getString(KEY_CHANNEL_UID)).hashCode()

        private fun foreground(text: String): ForegroundInfo {
            ensureChannels(applicationContext)
            val n = NotificationCompat.Builder(applicationContext, CHANNEL_RECORDING)
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Recording: " + inputData.getString(KEY_TITLE).orEmpty())
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
            return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(notificationId, n)
        }

        override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
            val sourceId = inputData.getLong(KEY_SOURCE, -1L)
            val channelUid = inputData.getString(KEY_CHANNEL_UID).orEmpty()
            val channelName = inputData.getString(KEY_CHANNEL_NAME).orEmpty()
            val title = inputData.getString(KEY_TITLE).orEmpty()
            val end = inputData.getLong(KEY_END, 0L) + 2 * 60_000L
            if (System.currentTimeMillis() >= end) return@withContext Result.success()
            runCatching { setForeground(foreground("$channelName · until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(end))}")) }
            val (source, channel) = CatalogDatabase(applicationContext).use { db ->
                val s = db.source(sourceId) ?: return@withContext Result.failure()
                val c = db.mediaById(s.id, Kind.LIVE, channelUid) ?: return@withContext Result.failure()
                s to c
            }
            val safeName = (title.ifBlank { channelName }).replace(Regex("[^A-Za-z0-9 _.-]"), "_").take(60).trim()
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date(inputData.getLong(KEY_START, System.currentTimeMillis())))
            val partFile = File(recordingsDir(applicationContext), "$safeName - $channelName - $stamp.ts.part")
            val finalFile = File(partFile.parentFile, partFile.name.removeSuffix(".part"))
            val client = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
            var attempts = 0
            // Reconnect on drops until the end time; append to the same file.
            while (isActive && System.currentTimeMillis() < end && attempts < 30) {
                attempts++
                runCatching {
                    val raw = SourceMediaResolver.resolve(applicationContext, source, channel)
                    val parsed = PlaylistUrls.parse(raw)
                    val builder = Request.Builder().url(parsed.url)
                        .header("User-Agent", IptvRequestProfiles.aureaUserAgent(Build.VERSION.RELEASE))
                    parsed.headers.forEach { (k, v) -> builder.header(k, v) }
                    client.newCall(builder.build()).execute().use { response ->
                        if (!response.isSuccessful) error("HTTP ${response.code}")
                        val input = response.body?.byteStream() ?: error("empty")
                        java.io.FileOutputStream(partFile, true).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive && System.currentTimeMillis() < end) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                if (System.currentTimeMillis() < end) kotlinx.coroutines.delay(3_000L)
            }
            if (partFile.length() > 0L) { finalFile.delete(); partFile.renameTo(finalFile) } else partFile.delete()
            Result.success()
        }
    }
}
