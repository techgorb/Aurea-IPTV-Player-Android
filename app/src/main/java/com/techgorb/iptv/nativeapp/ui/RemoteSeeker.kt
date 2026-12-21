package com.techgorb.iptv.nativeapp.ui

import android.os.Handler
import android.os.Looper

/**
 * Remote seeking (TV): each press of Left / Right / ⏪ ⏩ moves 10 s; holding the button moves
 * faster and faster (30 s, then 1 min, then 2 min steps). While the button is held only the
 * target moves on screen; the player seeks once, when the button is let go (or after a short
 * pause), so holding never makes the stream stutter or rebuffer on every step.
 */
class RemoteSeeker(
    private val position: () -> Long,
    private val duration: () -> Long,
    private val seekTo: (Long) -> Unit,
    private val preview: (deltaMs: Long, targetMs: Long, durationMs: Long) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var target: Long? = null
    private var startedFrom = 0L
    private val commit = Runnable { commitNow() }

    /** One key press (repeatCount > 0 while the button is held). Returns false when it can't seek. */
    fun step(forward: Boolean, repeatCount: Int): Boolean {
        val total = duration()
        if (total <= 0L) return false
        val base = target ?: position().also { startedFrom = it }
        val stepMs = when {
            repeatCount < 4 -> 10_000L
            repeatCount < 12 -> 30_000L
            repeatCount < 24 -> 60_000L
            else -> 120_000L
        }
        val next = (base + if (forward) stepMs else -stepMs).coerceIn(0L, maxOf(0L, total - 1_000L))
        target = next
        preview(next - startedFrom, next, total)
        mainHandler.removeCallbacks(commit)
        // A single press seeks quickly; while held, wait until the button is let go.
        mainHandler.postDelayed(commit, if (repeatCount == 0) 450L else 700L)
        return true
    }

    /** The button was let go: seek now. */
    fun release() {
        if (target != null) { mainHandler.removeCallbacks(commit); commitNow() }
    }

    val active: Boolean get() = target != null

    private fun commitNow() {
        val t = target ?: return
        target = null
        seekTo(t)
    }

    fun cancel() { mainHandler.removeCallbacks(commit); target = null }
}
