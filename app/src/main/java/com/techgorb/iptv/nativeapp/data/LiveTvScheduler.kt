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

    private const val PLANNED_PREFS = "aurea_recordings_planned"
    private const val PLANNED_KEY = "planned"

    /** A recording that is set (or running): shown as a red dot in the guide. */
    data class Planned(val sourceId: Long, val channelUid: String, val startMs: Long, val endMs: Long)

    /** Recordings that are set or running and not over yet (a small list, read from settings: no work queries). */
    fun planned(context: Context): List<Planned> {
        val now = System.currentTimeMillis()
        return context.getSharedPreferences(PLANNED_PREFS, Context.MODE_PRIVATE).getStringSet(PLANNED_KEY, emptySet()).orEmpty()
            .mapNotNull { line ->
                val parts = line.split('|')
                if (parts.size < 4) return@mapNotNull null
                Planned(parts[0].toLongOrNull() ?: return@mapNotNull null, parts.subList(3, parts.size).joinToString("|"),
                    parts[1].toLongOrNull() ?: return@mapNotNull null, parts[2].toLongOrNull() ?: return@mapNotNull null)
            }.filter { it.endMs > now }
    }

    private fun setPlanned(context: Context, sourceId: Long, channelUid: String, startMs: Long, endMs: Long, add: Boolean) {
        val prefs = context.getSharedPreferences(PLANNED_PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val kept = prefs.getStringSet(PLANNED_KEY, emptySet()).orEmpty().filter { line ->
            val p = line.split('|')
            val end = p.getOrNull(2)?.toLongOrNull() ?: 0L
            end > now && !(p.getOrNull(0) == sourceId.toString() && p.getOrNull(1) == startMs.toString() &&
                p.subList(minOf(3, p.size), p.size).joinToString("|") == channelUid)
        }.toMutableSet()
        if (add) kept += "$sourceId|$startMs|$endMs|$channelUid"
        prefs.edit().putStringSet(PLANNED_KEY, kept).apply()
    }

    fun scheduleRecording(context: Context, sourceId: Long, channel: MediaEntry, title: String, startMs: Long, endMs: Long) {
        setPlanned(context, sourceId, channel.uid, startMs, endMs, true)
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
        // Cancel from the guide: the programme's start (or a recording started earlier that covers it).
        planned(context).filter { it.sourceId == sourceId && it.channelUid == channelUid && it.startMs <= startMs + 60_000L && it.endMs > startMs }
            .forEach {
                wm.cancelUniqueWork(workName("record", sourceId, channelUid, it.startMs))
                setPlanned(context, sourceId, channelUid, it.startMs, it.endMs, false)
            }
        setPlanned(context, sourceId, channelUid, startMs, Long.MAX_VALUE, false)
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
            val plannedStart = inputData.getLong(KEY_START, 0L)
            if (System.currentTimeMillis() >= end) {
                setPlanned(applicationContext, sourceId, channelUid, plannedStart, end, false)
                return@withContext Result.success()
            }
            runCatching { setForeground(foreground("$channelName · until ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(end))}")) }
            val (source, channel) = CatalogDatabase(applicationContext).use { db ->
                val s = db.source(sourceId) ?: return@withContext Result.failure()
                val c = db.mediaById(s.id, Kind.LIVE, channelUid) ?: return@withContext Result.failure()
                s to c
            }
            val safeName = (title.ifBlank { channelName }).replace(Regex("[^A-Za-z0-9 _.-]"), "_").take(60).trim()
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HHmm", java.util.Locale.US).format(java.util.Date(inputData.getLong(KEY_START, System.currentTimeMillis())))
            val partFile = File(recordingsDir(applicationContext), "$safeName - $channelName - $stamp.ts.part")
            var fragmentedMp4 = false
            val client = OkHttpClient.Builder().followRedirects(true).followSslRedirects(true)
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
            var attempts = 0
            var lastError = ""
            // Reconnect on drops until the end time; append to the same file.
            while (isActive && System.currentTimeMillis() < end && attempts < 30) {
                attempts++
                runCatching {
                    val raw = SourceMediaResolver.resolve(applicationContext, source, channel)
                    val parsed = PlaylistUrls.parse(raw)
                    val headers = LinkedHashMap<String, String>()
                    headers["User-Agent"] = IptvRequestProfiles.aureaUserAgent(Build.VERSION.RELEASE)
                    parsed.headers.forEach { (k, v) -> headers[k] = v }
                    client.newCall(request(parsed.url, headers)).execute().use { response ->
                        if (!response.isSuccessful) error("HTTP ${response.code}")
                        val body = response.body ?: error("empty")
                        val head = response.peekBody(16).string()
                        if (head.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
                            // HLS: follow the playlist and append its video pieces in order.
                            val text = body.string()
                            if (recordHls(client, headers, response.request.url, text, partFile, end)) fragmentedMp4 = true
                        } else {
                            val input = body.byteStream()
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
                }.onFailure { lastError = it.javaClass.simpleName + (it.message?.let { m -> ": " + m.take(80) } ?: "") }
                if (lastError.startsWith("IllegalStateException: encrypted")) break
                if (System.currentTimeMillis() < end) kotlinx.coroutines.delay(3_000L)
            }
            val finalFile = File(partFile.parentFile, partFile.name.removeSuffix(".part").let {
                if (fragmentedMp4) it.removeSuffix(".ts") + ".mp4" else it })
            if (partFile.length() > 0L) { finalFile.delete(); partFile.renameTo(finalFile) } else partFile.delete()
            setPlanned(applicationContext, sourceId, channelUid, plannedStart, end, false)
            AppLog.record(applicationContext, "Recording", if (finalFile.isFile) "RECORDING_SAVED" else "RECORDING_EMPTY",
                "attempts=$attempts bytes=${finalFile.takeIf { it.isFile }?.length() ?: 0} format=${if (fragmentedMp4) "mp4" else "ts"}" +
                    (if (lastError.isNotBlank()) " lastError=$lastError" else ""))
            Result.success()
        }

        private fun request(url: String, headers: Map<String, String>): Request =
            Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()

        /**
         * Records an HLS stream: re-reads the playlist every few seconds and appends each new
         * piece once. Picks the best quality when the playlist lists several. Returns true when
         * the pieces are fragmented MP4 (saved as .mp4) rather than MPEG-TS.
         */
        private suspend fun recordHls(client: OkHttpClient, headers: Map<String, String>, firstUrl: okhttp3.HttpUrl,
                                      firstText: String, partFile: File, end: Long): Boolean {
            var url = firstUrl
            var text = firstText
            val seen = LinkedHashSet<String>()
            var mapDone = false
            var mp4 = false
            var quiet = 0
            java.io.FileOutputStream(partFile, true).use { out ->
                fun append(target: okhttp3.HttpUrl) {
                    client.newCall(request(target.toString(), headers)).execute().use { r ->
                        if (!r.isSuccessful) error("HTTP ${r.code}")
                        r.body?.byteStream()?.copyTo(out, 64 * 1024)
                    }
                }
                while (!isStopped && System.currentTimeMillis() < end) {
                    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
                        // A list of qualities: take the highest.
                        var best: String? = null; var bestRate = -1L
                        lines.forEachIndexed { i, line ->
                            if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
                            val rate = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                            val next = lines.getOrNull(i + 1)?.takeIf { !it.startsWith("#") } ?: return@forEachIndexed
                            if (rate > bestRate) { bestRate = rate; best = next }
                        }
                        url = url.resolve(best ?: error("no variant")) ?: error("bad variant")
                        text = client.newCall(request(url.toString(), headers)).execute().use { it.body?.string().orEmpty() }
                        continue
                    }
                    lines.firstOrNull { it.startsWith("#EXT-X-KEY") && !it.contains("METHOD=NONE") }?.let { error("encrypted stream") }
                    if (!mapDone) lines.firstOrNull { it.startsWith("#EXT-X-MAP") }?.let { line ->
                        val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                        if (uri != null) { url.resolve(uri)?.let { append(it) }; mp4 = true }
                        mapDone = true
                    }
                    var added = 0
                    for (line in lines) {
                        if (line.startsWith("#") || isStopped || System.currentTimeMillis() >= end) continue
                        val segment = url.resolve(line) ?: continue
                        val key = segment.encodedPath + "?" + (segment.encodedQuery ?: "")
                        if (!seen.add(key)) continue
                        if (seen.size > 600) seen.remove(seen.first())
                        append(segment); added++
                    }
                    if (lines.any { it.startsWith("#EXT-X-ENDLIST") }) break
                    quiet = if (added == 0) quiet + 1 else 0
                    if (quiet > 20) error("playlist stopped updating")
                    val target = lines.firstOrNull { it.startsWith("#EXT-X-TARGETDURATION") }
                        ?.substringAfter(':')?.trim()?.toDoubleOrNull() ?: 6.0
                    kotlinx.coroutines.delay((target * 500).toLong().coerceIn(1_000L, 6_000L))
                    text = client.newCall(request(url.toString(), headers)).execute().use { r ->
                        if (!r.isSuccessful) error("HTTP ${r.code}")
                        r.body?.string().orEmpty()
                    }
                }
            }
            return mp4
        }
    }
}
