package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.io.File

/** Start-up housekeeping: removes caches the app no longer uses and writes the size of
 *  each cache / data folder to the app log, once a day, so "the cache is GBs" can be traced. */
object StorageReport {
    fun runInBackground(context: Context) {
        val app = context.applicationContext
        Thread({ runCatching { run(app) } }, "aurea-storage").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun run(app: Context) {
        // The film byte cache (up to 384 MB) is no longer used since 0.27.2.
        File(app.cacheDir, "playback_stream_cache").takeIf { it.exists() }?.deleteRecursively()
        // Leftover restore folders from an interrupted backup restore.
        app.cacheDir.listFiles()?.filter { it.name.startsWith("iptv-backup-restore-") &&
            System.currentTimeMillis() - it.lastModified() > 60L * 60 * 1000 }?.forEach { it.deleteRecursively() }
        val prefs = app.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("storage_report_at", 0L) < 24L * 60 * 60 * 1000) return
        prefs.edit().putLong("storage_report_at", System.currentTimeMillis()).apply()
        fun mb(f: File?): Long = (f?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L) / (1024 * 1024)
        fun top(dir: File?): String = dir?.listFiles()?.map { it.name to mb(it) }?.filter { it.second > 0 }
            ?.sortedByDescending { it.second }?.take(6)?.joinToString(" ") { "${it.first}=${it.second}MB" }.orEmpty()
        AppLog.record(app, "APP", "STORAGE_REPORT",
            "cacheMB=${mb(app.cacheDir)} [${top(app.cacheDir)}] externalCacheMB=${mb(app.externalCacheDir)} [${top(app.externalCacheDir)}] " +
                "codeCacheMB=${mb(app.codeCacheDir)} databasesMB=${mb(app.getDatabasePath("x").parentFile)} filesMB=${mb(app.filesDir)} [${top(app.filesDir)}]")
    }
}
