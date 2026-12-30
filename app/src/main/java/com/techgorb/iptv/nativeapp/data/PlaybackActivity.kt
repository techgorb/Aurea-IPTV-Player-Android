package com.techgorb.iptv.nativeapp.data

import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether a player screen is in front. Background work that competes with the video for
 * the processor (a big catalogue refresh) eases off while someone is watching, so the
 * picture stays smooth on TV boxes.
 */
object PlaybackActivity {
    private val open = AtomicInteger(0)
    fun enter() { open.incrementAndGet() }
    fun leave() { if (open.decrementAndGet() < 0) open.set(0) }
    val watching: Boolean get() = open.get() > 0

    /** Called between import batches: a short pause while a video plays (~0.1 s per batch). */
    suspend fun easeOff() { if (watching) kotlinx.coroutines.delay(120L) }
}
