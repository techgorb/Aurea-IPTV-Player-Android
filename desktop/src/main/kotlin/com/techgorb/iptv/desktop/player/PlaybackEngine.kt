package com.techgorb.iptv.desktop.player

import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class Track(val id: Int, val name: String)
data class Chapter(val name: String, val at: Long)

/** How it should sound and look; stays the same from title to title. */
data class Effects(
    /** First the overall strength, then ten bands from deep to high, in dB; null = off. */
    val equalizer: List<Float>? = null,
    /** 1 normal, 2 left and right swapped, 3 only the left, 4 only the right. */
    val stereo: Int = 1,
    /** The chosen loudspeakers or headphones, or empty for the ones Windows uses. */
    val device: String = "",
    /** Takes away the stripes of TV pictures: null = when needed. */
    val deinterlace: Boolean? = null,
    /** These count from the next opening. */
    val subtitleSize: Int = 100, val subtitleColour: Int = 0xFFFFFF, val subtitleBox: Boolean = false,
)
data class Preset(val name: String, val values: List<Float>)
data class SoundDevice(val id: String, val name: String)

enum class Phase { IDLE, OPENING, BUFFERING, PLAYING, PAUSED, ENDED, FAILED }

/** What is playing right now. [session] tells one opened address from the next. */
data class Playback(
    val session: Int = 0, val phase: Phase = Phase.IDLE, val position: Long = 0, val length: Long = 0, val seekable: Boolean = false,
    val audio: List<Track> = emptyList(), val audioId: Int = -1, val subtitles: List<Track> = emptyList(), val subtitleId: Int = -1,
    /** It has shown a picture or made a sound. */
    val started: Boolean = false,
    /** The provider's answer when it refused, such as 403. */
    val refused: Int = 0,
    val chapters: List<Chapter> = emptyList(),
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
    /** Pauses and goes on by one picture. */
    fun nextFrame() = Unit
    fun setEffects(effects: Effects) = Unit
    /** These answer on another thread. */
    fun presets(then: (List<Preset>) -> Unit) = Unit
    fun soundDevices(then: (List<SoundDevice>) -> Unit) = Unit
    /** Name and value of what the file or channel is made of. */
    fun details(then: (List<Pair<String, String>>) -> Unit) = Unit
    fun stop()
    fun close()
}
