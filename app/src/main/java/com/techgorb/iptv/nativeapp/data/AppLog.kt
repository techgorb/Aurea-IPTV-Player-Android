package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The one app-wide activity log (Settings > App log). Covers sources (add, edit,
 * refresh), playback (start, engine, errors, recovery) and downloads (start, resume,
 * reconnect, finish). It stays on the device and is cleared only by the user.
 *
 * Privacy: before anything is written, full URLs are reduced to their host, and
 * usernames, passwords, tokens, MAC addresses, serials/device IDs, e-mail addresses,
 * cookies/authorization values and the credentials of every saved source are removed.
 */
object AppLog {
    private const val DIRECTORY = "diagnostics"
    private const val FILE = "app.log"
    private const val MAX_BYTES = 768L * 1024L
    private val stamp = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    @Volatile private var secrets: List<String> = emptyList()
    @Volatile private var secretsLoadedAt = 0L
    @Volatile private var legacyRemoved = false

    private fun file(context: Context) = File(File(context.applicationContext.filesDir, DIRECTORY), FILE)

    // Log lines are written on one background thread: never file work on the main thread.
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "aurea-app-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }

    fun record(context: Context, area: String, event: String, details: String = "") {
        val app = context.applicationContext
        val time = stamp.get()?.format(Date()) ?: ""
        runCatching { writer.execute { write(app, time, area, event, details) } }
    }

    @Synchronized
    private fun write(app: Context, time: String, area: String, event: String, details: String) {
        runCatching {
            removeLegacyLogs(app)
            val f = file(app)
            f.parentFile?.mkdirs()
            if (f.exists() && f.length() > MAX_BYTES) {
                val tail = f.readLines(Charsets.UTF_8).takeLast(2_500)
                f.writeText(tail.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
            }
            val line = LogCleaner.line(time, area, event, details, includeTitles(app)) { sourceSecrets(app) }
            f.appendText(line + "\n", Charsets.UTF_8)
        }
    }

    fun recordError(context: Context, area: String, event: String, error: Throwable, details: String = "") {
        val chain = LogCleaner.errorChain(error)
        record(context, area, event, (if (details.isBlank()) "" else "$details  ") + "error=$chain")
    }

    fun read(context: Context): String = runCatching {
        val f = file(context)
        if (!f.isFile || f.length() == 0L) "" else f.readText(Charsets.UTF_8).takeLast(MAX_BYTES.toInt())
    }.getOrDefault("")

    @Synchronized
    fun clear(context: Context) { runCatching { file(context).delete() } }

    /** Older builds kept separate download/playback logs; they are retired. */
    private fun removeLegacyLogs(app: Context) {
        if (legacyRemoved) return
        legacyRemoved = true
        runCatching { File(File(app.filesDir, DIRECTORY), "download-debug.log").delete() }
        runCatching { File(app.filesDir, "playback-diagnostics.log").delete() }
    }

    private fun sourceSecrets(context: Context): List<String> {
        val now = System.currentTimeMillis()
        if (now - secretsLoadedAt < 5 * 60_000L) return secrets
        secretsLoadedAt = now
        secrets = runCatching {
            CatalogDatabase(context).use { db -> LogCleaner.secretsOf(db.sources()) }
        }.getOrDefault(secrets)
        return secrets
    }

    /** Called when a source is saved, so new credentials are redacted immediately. */
    fun refreshSecrets() { secretsLoadedAt = 0L }

    /** What you watch stays out of the log unless you turn titles on for troubleshooting. */
    fun includeTitles(context: Context): Boolean =
        context.applicationContext.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE).getBoolean("include_titles", false)
    fun setIncludeTitles(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE).edit().putBoolean("include_titles", on).apply()
    }
}
