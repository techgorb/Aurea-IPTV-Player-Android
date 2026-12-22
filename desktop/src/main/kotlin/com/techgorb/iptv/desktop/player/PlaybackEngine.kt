package com.techgorb.iptv.desktop.player

import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class Track(val id: Int, val name: String)

enum class Phase { IDLE, OPENING, BUFFERING, PLAYING, PAUSED, ENDED, FAILED }

/** What is playing right now. [session] tells one opened address from the next. */
data class Playback(
    val session: Int = 0, val phase: Phase = Phase.IDLE, val position: Long = 0, val length: Long = 0, val seekable: Boolean = false,
    val audio: List<Track> = emptyList(), val audioId: Int = -1, val subtitles: List<Track> = emptyList(), val subtitleId: Int = -1,
    /** It has shown a picture or made a sound. */
    val started: Boolean = false,
    /** The provider's answer when it refused, such as 403. */
    val refused: Int = 0,
)

data class OpenRequest(val link: PlayLinks.Link, val live: Boolean, val startAt: Long = 0, val rate: Float = 1f, val hardware: Boolean = true)

/** Plays one address at a time. Every call returns at once; the answers come through [playback]. */
interface PlaybackEngine {
    val playback: StateFlow<Playback>
    val frames: VideoFrames
    val isHdr: Boolean get() = false
    /** Gets VLC ready before the first title is chosen. */
    fun prepare() = Unit
    /** Returns the new session's number. */
    fun open(request: OpenRequest): Int
    fun pause(on: Boolean)
    fun seek(position: Long)
    fun setRate(rate: Float)
    /** 100 is normal, up to 200. */
    fun setVolume(percent: Int, muted: Boolean)
    fun selectAudio(id: Int)
    /** -1 switches subtitles off. */
    fun selectSubtitle(id: Int)
    fun addSubtitle(file: File)
    fun setDelays(audioMs: Long, subtitleMs: Long)
    fun stop()
    fun close()
}
