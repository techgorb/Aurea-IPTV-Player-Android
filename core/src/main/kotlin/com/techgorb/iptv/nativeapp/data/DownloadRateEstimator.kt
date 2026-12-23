package com.techgorb.iptv.nativeapp.data

/** Smooths transfer rate from monotonic byte/time samples and estimates remaining time. */
class DownloadRateEstimator(
    private val smoothing: Double = 0.30,
    private val staleAfterMs: Long = 5_000L
) {
    data class Snapshot(val bytesPerSecond: Long, val etaSeconds: Long)

    private var previousBytes = -1L
    private var previousAtMs = 0L
    private var lastProgressAtMs = 0L
    private var smoothedBytesPerSecond = 0.0

    @Synchronized
    fun reset(bytes: Long = 0L, nowMs: Long = 0L) {
        previousBytes = bytes.coerceAtLeast(0L)
        previousAtMs = nowMs.coerceAtLeast(0L)
        lastProgressAtMs = nowMs.coerceAtLeast(0L)
        smoothedBytesPerSecond = 0.0
    }

    @Synchronized
    fun sample(downloadedBytes: Long, totalBytes: Long, nowMs: Long): Snapshot {
        val bytes = downloadedBytes.coerceAtLeast(0L)
        val now = nowMs.coerceAtLeast(0L)
        if (previousBytes < 0L || previousAtMs <= 0L || bytes < previousBytes || now <= previousAtMs) {
            previousBytes = bytes
            previousAtMs = now
            lastProgressAtMs = now
            smoothedBytesPerSecond = 0.0
            return Snapshot(0L, -1L)
        }
        val delta = bytes - previousBytes
        val elapsed = now - previousAtMs
        if (delta > 0L && elapsed > 0L) {
            val instantaneous = delta.toDouble() * 1_000.0 / elapsed.toDouble()
            if (instantaneous.isFinite() && instantaneous > 0.0) {
                smoothedBytesPerSecond = if (smoothedBytesPerSecond <= 0.0) instantaneous
                    else smoothing.coerceIn(0.05, 0.95) * instantaneous + (1.0 - smoothing.coerceIn(0.05, 0.95)) * smoothedBytesPerSecond
                lastProgressAtMs = now
            }
        }
        // Advance the time baseline even when bytes are unchanged so a later sample
        // cannot turn a long pause into an artificially enormous speed spike.
        previousBytes = bytes
        previousAtMs = now
        val speed = if (lastProgressAtMs > 0L && now - lastProgressAtMs <= staleAfterMs)
            smoothedBytesPerSecond.toLong().coerceAtLeast(0L) else 0L
        val remaining = (totalBytes.coerceAtLeast(0L) - bytes).coerceAtLeast(0L)
        val eta = if (totalBytes > 0L && speed > 0L)
            ((remaining.toDouble() / speed.toDouble()).toLong()).coerceAtLeast(0L) else -1L
        return Snapshot(speed, eta)
    }
}
