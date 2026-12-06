package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.security.MessageDigest

/** Durable progress mirror for the Downloads screen. WorkManager remains the job authority. */
data class OfflineDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val percent: Int,
    val format: String,
    val engine: String,
    val stage: String,
    val updatedAtMs: Long,
    val speedBytesPerSecond: Long = 0L,
    val etaSeconds: Long = -1L,
    val etag: String = "",
    val lastModified: String = "",
    val resumeNotice: String = ""
) {
    // Compatibility aliases keep call sites expressive without duplicating persisted fields.
    val bytes: Long get() = downloadedBytes
    val updatedAt: Long get() = updatedAtMs
}

object OfflineDownloadProgressStore {
    private const val PREFS = "native_tv_download_progress"

    fun update(
        context: Context,
        sourceId: Long,
        kind: Kind,
        uid: String,
        downloadedBytes: Long,
        totalBytes: Long,
        format: String,
        engine: String = "unknown",
        stage: String = "",
        synchronous: Boolean = false,
        clearTotal: Boolean = false,
        speedBytesPerSecond: Long? = null,
        etaSeconds: Long? = null,
        etag: String? = null,
        lastModified: String? = null
    ) {
        if (sourceId <= 0L || uid.isBlank() || kind == Kind.LIVE) return
        val key = key(sourceId, kind, uid)
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bytes = downloadedBytes.coerceAtLeast(0L)
        // A provider may omit Content-Length on the actual transfer even though the
        // preceding stream probe returned it. Do not erase a known total with -1/0;
        // otherwise the Downloads screen flips back to an indeterminate bar mid-file.
        val suppliedTotal = totalBytes.coerceAtLeast(0L)
        val total = if (clearTotal) 0L else suppliedTotal.takeIf { it > 0L }
            ?: preferences.getLong("$key.total", 0L).coerceAtLeast(0L)
        val percent = if (total > 0L) ((bytes.coerceAtMost(total) * 100L) / total).toInt().coerceIn(0, 100) else -1
        val selectedFormat = format.take(32).ifBlank { preferences.getString("$key.format", "").orEmpty() }
        val editor = preferences.edit()
            .putLong("$key.bytes", bytes)
            .putLong("$key.total", total)
            .putInt("$key.percent", percent)
            .putString("$key.format", selectedFormat)
            .putString("$key.engine", engine.take(32))
            .putString("$key.stage", stage.take(48))
            .putLong("$key.speed", (speedBytesPerSecond ?: preferences.getLong("$key.speed", 0L)).coerceAtLeast(0L))
            .putLong("$key.eta", etaSeconds ?: preferences.getLong("$key.eta", -1L))
            .putString("$key.etag", etag?.take(512) ?: preferences.getString("$key.etag", "").orEmpty())
            .putString("$key.lastModified", lastModified?.take(128) ?: preferences.getString("$key.lastModified", "").orEmpty())
            .putLong("$key.updated", System.currentTimeMillis())
        if (synchronous) editor.commit() else editor.apply()
    }

    fun read(context: Context, sourceId: Long, kind: Kind, uid: String): OfflineDownloadProgress? {
        if (sourceId <= 0L || uid.isBlank() || kind == Kind.LIVE) return null
        val key = key(sourceId, kind, uid)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val updated = prefs.getLong("$key.updated", 0L)
        if (updated <= 0L) return null
        return OfflineDownloadProgress(
            downloadedBytes = prefs.getLong("$key.bytes", 0L).coerceAtLeast(0L),
            totalBytes = prefs.getLong("$key.total", 0L).coerceAtLeast(0L),
            percent = prefs.getInt("$key.percent", -1).coerceIn(-1, 100),
            format = prefs.getString("$key.format", "").orEmpty(),
            engine = prefs.getString("$key.engine", "").orEmpty(),
            stage = prefs.getString("$key.stage", "").orEmpty(),
            updatedAtMs = updated,
            speedBytesPerSecond = prefs.getLong("$key.speed", 0L).coerceAtLeast(0L),
            etaSeconds = prefs.getLong("$key.eta", -1L),
            etag = prefs.getString("$key.etag", "").orEmpty(),
            lastModified = prefs.getString("$key.lastModified", "").orEmpty(),
            resumeNotice = prefs.getString("$key.resumeNotice", "").orEmpty()
        )
    }

    /** Backward-friendly alias for older call sites. */
    fun get(context: Context, sourceId: Long, kind: Kind, uid: String): OfflineDownloadProgress? =
        read(context, sourceId, kind, uid)

    fun clear(context: Context, sourceId: Long, kind: Kind, uid: String) {
        if (sourceId <= 0L || uid.isBlank() || kind == Kind.LIVE) return
        val key = key(sourceId, kind, uid)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("$key.bytes").remove("$key.total").remove("$key.percent")
            .remove("$key.format").remove("$key.engine").remove("$key.stage")
            .remove("$key.speed").remove("$key.eta").remove("$key.etag")
            .remove("$key.lastModified").remove("$key.resumeNotice").remove("$key.updated")
            .commit()
    }

    /** Keeps an explanatory message visible while a provider forces a full-file response. */
    fun setResumeNotice(context: Context, sourceId: Long, kind: Kind, uid: String, message: String) {
        if (sourceId <= 0L || uid.isBlank() || kind == Kind.LIVE) return
        val key = key(sourceId, kind, uid)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$key.resumeNotice", message.take(320))
            .putLong("$key.updated", System.currentTimeMillis())
            .apply()
    }

    private fun key(sourceId: Long, kind: Kind, uid: String): String {
        val input = "$sourceId:${kind.name}:$uid".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(input).take(16)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
