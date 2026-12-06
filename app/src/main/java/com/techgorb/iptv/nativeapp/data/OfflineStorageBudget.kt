package com.techgorb.iptv.nativeapp.data

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import java.io.File
import java.io.IOException

/**
 * Protects device storage from an unbounded queue of offline downloads.
 *
 * Offline media is kept in app-private files/cache storage. We therefore enforce both
 * an aggregate library ceiling and a free-space reserve on the containing volume.
 * The per-item limit remains separately enforced by the individual transfer engines.
 */
object OfflineStorageBudget {
    const val MAX_TOTAL_OFFLINE_BYTES: Long = 80L * 1024L * 1024L * 1024L
    const val MIN_FREE_SPACE_BYTES: Long = 1024L * 1024L * 1024L

    /** Preflight check before any large media response is transferred. */
    @JvmOverloads
    @Throws(IOException::class)
    fun checkBeforeStart(context: Context, expectedAdditionalBytes: Long = 0L) {
        val root = OfflineContentStore.downloadsDirectory(context.applicationContext)
        if (!root.exists() && !root.mkdirs()) throw IOException("Could not prepare private offline storage")
        if (!root.isDirectory || !root.canWrite()) throw IOException("Private offline storage is not writable")
        val expected = expectedAdditionalBytes.coerceAtLeast(0L)
        val current = totalOfflineBytes(context)
        val totalLimit = effectiveTotalLimit(root)
        if (current > totalLimit || expected > totalLimit - current) {
            throw IOException("Offline library storage limit reached. Remove downloaded items before starting another download.")
        }
        val usable = root.usableSpace
        if (usable < MIN_FREE_SPACE_BYTES || expected > usable - MIN_FREE_SPACE_BYTES) {
            throw IOException("Not enough free device storage. Keep at least 1 GB free before downloading media.")
        }
    }

    /** Called from transfer progress callbacks; the current transfer's written bytes are already on disk/cache. */
    @Throws(IOException::class)
    fun checkDuringTransfer(context: Context) {
        val root = OfflineContentStore.downloadsDirectory(context.applicationContext)
        val current = totalOfflineBytes(context)
        if (current > effectiveTotalLimit(root)) {
            throw IOException("Offline library storage limit reached. The partial download has been retained where possible.")
        }
        if (root.usableSpace < MIN_FREE_SPACE_BYTES) {
            throw IOException("Device storage is running low. The download was stopped to preserve 1 GB of free space.")
        }
    }

    @OptIn(UnstableApi::class)
    fun totalOfflineBytes(context: Context): Long {
        val app = context.applicationContext
        val filesBytes = OfflineContentStore.downloadsDirectory(app).walkTopDown()
            .filter { it.isFile }
            .fold(0L) { total, file -> safeAdd(total, file.length().coerceAtLeast(0L)) }
        // Fail closed if Media3's cache index cannot be read: treating an unreadable
        // cache as zero would make the aggregate quota protection ineffective.
        val cacheBytes = try {
            OfflineMediaCache.get(app).cacheSpace.coerceAtLeast(0L)
        } catch (error: Exception) {
            throw IOException("Could not verify offline cache storage. The download was stopped to protect device storage.", error)
        }
        return safeAdd(filesBytes, cacheBytes)
    }

    private fun effectiveTotalLimit(root: File): Long =
        minOf(MAX_TOTAL_OFFLINE_BYTES, (root.totalSpace - MIN_FREE_SPACE_BYTES).coerceAtLeast(0L))

    private fun safeAdd(a: Long, b: Long): Long =
        if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b
}
