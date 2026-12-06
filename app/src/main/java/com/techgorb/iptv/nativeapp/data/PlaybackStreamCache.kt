package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.DataSpec
import java.io.File
import java.security.MessageDigest

/** Small bounded disk cache for recently read streaming bytes. It is separate from
 * completed offline downloads and never claims that an uncached segment is offline.
 */
@UnstableApi
object PlaybackStreamCache {
    private const val MAX_BYTES = 384L * 1024L * 1024L
    @Volatile private var instance: SimpleCache? = null

    /** Stable non-secret identity for a VOD item across provider redirect refreshes. */
    fun key(sourceId: Long, itemUid: String): String = "iptv-stream:${sha256("$sourceId:$itemUid")}"

    /** Cache index keys are hashed; signed URLs and Xtream credentials never persist in clear text. */
    fun cacheKeyFactory(): CacheKeyFactory = CacheKeyFactory { dataSpec: DataSpec ->
        val identity = dataSpec.key?.takeIf { it.isNotBlank() } ?: dataSpec.uri.toString()
        "iptv-stream:${sha256(identity)}"
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Synchronized
    fun get(context: Context): SimpleCache {
        instance?.let { return it }
        val app = context.applicationContext
        val directory = File(app.cacheDir, "playback_stream_cache").apply { mkdirs() }
        return SimpleCache(directory, LeastRecentlyUsedCacheEvictor(MAX_BYTES), StandaloneDatabaseProvider(app))
            .also { instance = it }
    }
}
