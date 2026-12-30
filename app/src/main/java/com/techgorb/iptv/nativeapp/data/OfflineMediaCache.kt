package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheKeyFactory
import java.io.FileInputStream
import java.io.FileOutputStream
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import java.security.MessageDigest

/**
 * Persistent, non-evicting Media3 cache used only for completed/partial offline media.
 * It is deliberately separate from ordinary app cache so Android cache cleanup cannot
 * silently delete a user's offline library. Cache keys are hashed so signed stream URLs,
 * query tokens and credentials are never written in clear text to the cache index.
 */
@UnstableApi
object OfflineMediaCache {
    private const val CACHE_DIRECTORY = "media3_offline_media"
    @Volatile private var instance: SimpleCache? = null

    @Synchronized
    fun get(context: Context): SimpleCache {
        instance?.let { return it }
        val app = context.applicationContext
        val directory = File(app.filesDir, CACHE_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Could not create the private segmented-download cache")
        }
        return SimpleCache(directory, NoOpCacheEvictor(), StandaloneDatabaseProvider(app)).also {
            instance = it
        }
    }

    fun namespace(cacheId: String): String = "iptv-offline:$cacheId:"

    fun cacheKeyFactory(cacheId: String): CacheKeyFactory = CacheKeyFactory { dataSpec: DataSpec ->
        val identity = dataSpec.key?.takeIf { it.isNotBlank() } ?: dataSpec.uri.toString()
        namespace(cacheId) + sha256(identity)
    }

    /**
     * Deletes download data that no saved download points to (left by downloads that were
     * cancelled or removed: 1.26 GB on one TV with an empty Downloads screen). Skipped while
     * any download is queued or running, so a download in progress is never touched.
     */
    @Synchronized
    fun removeOrphans(context: Context): Long {
        val app = context.applicationContext
        if (!File(app.filesDir, CACHE_DIRECTORY).exists()) return 0L
        val works = runCatching {
            androidx.work.WorkManager.getInstance(app).getWorkInfosByTag(OfflineDownloadManager.TAG_ALL).get()
        }.getOrNull() ?: return 0L
        if (works.any { !it.state.isFinished }) return 0L
        // Kept: saved downloads, and failed ones still listed (their bytes let a retry resume).
        val listed = works.filter { it.state != androidx.work.WorkInfo.State.CANCELLED }
            .mapNotNull { runCatching { OfflineDownloadManager.metadataFor(app, it) }.getOrNull() }
            .map { OfflineContentStore.stableCacheId(it.sourceId, it.kind, it.uid) }
        val kept = (OfflineContentStore.indexedRecords(app).map { it.cacheId } + listed).filter { it.isNotBlank() }
            .map { namespace(it) }
        val cache = get(app)
        var freed = 0L
        cache.keys.filter { key -> key.startsWith("iptv-offline:") && kept.none { key.startsWith(it) } }.forEach { key ->
            freed += runCatching { cache.getCachedSpans(key).sumOf { it.length } }.getOrDefault(0L)
            runCatching { cache.removeResource(key) }
        }
        return freed
    }

    @Synchronized
    fun remove(context: Context, cacheId: String) {
        if (cacheId.isBlank()) return
        val cache = get(context)
        val prefix = namespace(cacheId)
        cache.keys.filter { it.startsWith(prefix) }.forEach { key -> cache.removeResource(key) }
    }

    /**
     * Seeds a completed-prefix .part file into the same cache key used by
     * ProgressiveDownloader. This bridges the file and Media3 engines when a CDN
     * refuses an HTTP Range request. The caller must supply a stable HTTP validator;
     * without one, a changed source could be appended to stale bytes.
     */
    fun seedProgressivePartial(
        context: Context,
        cacheId: String,
        partialFile: File
    ): Long {
        require(cacheId.isNotBlank()) { "Missing offline cache identity" }
        if (!partialFile.isFile || partialFile.length() <= 0L) return 0L
        val length = partialFile.length()
        val cache = get(context)
        val key = progressiveCacheKey(cacheId)
        val cachedLength = cache.getCachedLength(key, 0L, length)
        if (cachedLength >= length) return length
        // Never overwrite an existing cache namespace. A prior Media3 attempt is
        // already the authoritative resume state and may contain non-contiguous spans.
        if (cache.keys.any { it.startsWith(namespace(cacheId)) }) return 0L

        val hole = cache.startReadWrite(key, 0L, length)
        if (hole.isCached) return cache.getCachedLength(key, 0L, length).coerceAtLeast(0L)
        var cacheFile: File? = null
        try {
            val destination = cache.startFile(key, 0L, length)
            cacheFile = destination
            FileInputStream(partialFile).use { input ->
                FileOutputStream(destination).use { output ->
                    input.copyTo(output, 256 * 1024)
                    output.fd.sync()
                }
            }
            check(destination.length() == length) { "The saved partial file could not be copied completely into the offline cache" }
            cache.commitFile(destination, length)
            return length
        } catch (error: Exception) {
            cacheFile?.let { runCatching { it.delete() } }
            throw error
        } finally {
            cache.releaseHoleSpan(hole)
        }
    }

    fun progressiveCacheKey(cacheId: String): String = namespace(cacheId) + sha256(cacheId)

    /** Strict byte count used by library integrity checks; failures must remain distinguishable from zero bytes. */
    fun cachedBytesStrict(context: Context, cacheId: String): Long {
        if (cacheId.isBlank()) return 0L
        val cache = get(context)
        val prefix = namespace(cacheId)
        return cache.keys.asSequence().filter { it.startsWith(prefix) }
            .sumOf { key -> cache.getCachedSpans(key).sumOf { span -> span.length.coerceAtLeast(0L) } }
    }

    /** Best-effort count for progress/UI; strict callers should use cachedBytesStrict. */
    fun cachedBytes(context: Context, cacheId: String): Long =
        runCatching { cachedBytesStrict(context, cacheId) }.getOrDefault(0L)

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
