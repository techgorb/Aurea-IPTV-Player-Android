package com.techgorb.iptv.desktop.player

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import java.io.File

/**
 * The part of VLC's public interface (LibVLC 3, LGPL) that Aurea uses. VLC's own files are bundled
 * unchanged next to the app and can be replaced.
 */
@Suppress("FunctionName")
internal interface LibVlc : Library {
    fun libvlc_new(count: Int, options: Array<String>): Pointer?
    fun libvlc_get_version(): String
    fun libvlc_media_new_location(vlc: Pointer, address: String): Pointer?
    fun libvlc_media_add_option(media: Pointer, option: String)
    fun libvlc_media_release(media: Pointer)
    fun libvlc_media_player_new_from_media(media: Pointer): Pointer?
    fun libvlc_media_player_release(player: Pointer)
    fun libvlc_media_player_play(player: Pointer): Int
    fun libvlc_media_player_set_pause(player: Pointer, pause: Int)
    fun libvlc_media_player_stop(player: Pointer)
    fun libvlc_media_player_get_time(player: Pointer): Long
    fun libvlc_media_player_get_position(player: Pointer): Float
    fun libvlc_media_player_set_position(player: Pointer, position: Float)
    fun libvlc_media_player_set_time(player: Pointer, ms: Long)
    fun libvlc_media_player_get_length(player: Pointer): Long
    fun libvlc_media_player_is_seekable(player: Pointer): Int
    fun libvlc_media_player_set_rate(player: Pointer, rate: Float): Int
    fun libvlc_media_player_event_manager(player: Pointer): Pointer
    fun libvlc_event_attach(events: Pointer, type: Int, callback: EventCallback, data: Pointer?): Int
    fun libvlc_event_detach(events: Pointer, type: Int, callback: EventCallback, data: Pointer?)
    fun libvlc_media_player_get_media(player: Pointer): Pointer?
    fun libvlc_media_tracks_get(media: Pointer, tracks: com.sun.jna.ptr.PointerByReference): Int
    fun libvlc_media_tracks_release(tracks: Pointer, count: Int)
    fun libvlc_video_set_callbacks(player: Pointer, lock: LockCallback, unlock: UnlockCallback, display: DisplayCallback?, data: Pointer?)
    fun libvlc_video_set_format_callbacks(player: Pointer, setup: FormatCallback, cleanup: CleanupCallback?)
    fun libvlc_audio_set_volume(player: Pointer, percent: Int): Int
    fun libvlc_audio_set_mute(player: Pointer, mute: Int)
    fun libvlc_audio_get_track(player: Pointer): Int
    fun libvlc_audio_set_track(player: Pointer, id: Int): Int
    fun libvlc_audio_get_track_description(player: Pointer): Pointer?
    fun libvlc_audio_set_delay(player: Pointer, micros: Long): Int
    fun libvlc_video_get_spu(player: Pointer): Int
    fun libvlc_video_set_spu(player: Pointer, id: Int): Int
    fun libvlc_video_get_spu_description(player: Pointer): Pointer?
    fun libvlc_video_set_spu_delay(player: Pointer, micros: Long): Int
    fun libvlc_track_description_list_release(list: Pointer)
    fun libvlc_media_player_next_frame(player: Pointer)
    fun libvlc_media_player_get_full_chapter_descriptions(player: Pointer, title: Int, chapters: com.sun.jna.ptr.PointerByReference): Int
    fun libvlc_chapter_descriptions_release(chapters: Pointer, count: Int)
    fun libvlc_media_get_codec_description(type: Int, codec: Int): String?
    fun libvlc_video_set_deinterlace(player: Pointer, mode: String?)
    fun libvlc_audio_set_channel(player: Pointer, channel: Int): Int
    fun libvlc_audio_output_device_enum(player: Pointer): Pointer?
    fun libvlc_audio_output_device_list_release(list: Pointer)
    fun libvlc_audio_output_device_set(player: Pointer, module: String?, device: String)
    fun libvlc_audio_equalizer_get_preset_count(): Int
    fun libvlc_audio_equalizer_get_preset_name(preset: Int): String?
    fun libvlc_audio_equalizer_new(): Pointer?
    fun libvlc_audio_equalizer_new_from_preset(preset: Int): Pointer?
    fun libvlc_audio_equalizer_release(equalizer: Pointer)
    fun libvlc_audio_equalizer_get_preamp(equalizer: Pointer): Float
    fun libvlc_audio_equalizer_set_preamp(equalizer: Pointer, value: Float): Int
    fun libvlc_audio_equalizer_get_amp_at_index(equalizer: Pointer, band: Int): Float
    fun libvlc_audio_equalizer_set_amp_at_index(equalizer: Pointer, value: Float, band: Int): Int
    fun libvlc_media_player_set_equalizer(player: Pointer, equalizer: Pointer?): Int
    fun libvlc_media_player_add_slave(player: Pointer, type: Int, address: String, select: Boolean): Int

    fun interface EventCallback : Callback { fun call(event: Pointer, data: Pointer?) }
    fun interface LockCallback : Callback { fun call(data: Pointer?, planes: Pointer): Pointer? }
    fun interface UnlockCallback : Callback { fun call(data: Pointer?, picture: Pointer?, planes: Pointer) }
    fun interface DisplayCallback : Callback { fun call(data: Pointer?, picture: Pointer?) }
    fun interface FormatCallback : Callback { fun call(data: Pointer?, chroma: Pointer, width: Pointer, height: Pointer, pitches: Pointer, lines: Pointer): Int }
    fun interface CleanupCallback : Callback { fun call(data: Pointer?) }

    companion object {
        const val OPENING = 0x102
        const val BUFFERING = 0x103
        const val PLAYING = 0x104
        const val PAUSED = 0x105
        const val ENDED = 0x109
        const val FAILED = 0x10A
        const val TIME = 0x10B
        const val SEEKABLE = 0x10D
        const val LENGTH = 0x111
        const val TRACK_ADDED = 0x114
        const val TRACK_REMOVED = 0x115
        const val TRACK_SELECTED = 0x116
        val EVENTS = intArrayOf(OPENING, BUFFERING, PLAYING, PAUSED, ENDED, FAILED, TIME, SEEKABLE, LENGTH, TRACK_ADDED, TRACK_REMOVED, TRACK_SELECTED)

        /** The bundled copy; a PC used for development can have VLC installed instead. */
        val folder: File? = listOfNotNull(System.getProperty("compose.application.resources.dir"), System.getProperty("aurea.vlc"))
            .map { File(it, "vlc") }.firstOrNull { File(it, "libvlc.dll").isFile }

        /** LibVLC 3 has no function for how subtitles look; the player's own settings, read when the picture starts, do it. */
        private val core by lazy { runCatching {
            if (com.sun.jna.Platform.isWindows()) { folder?.let { NativeLibrary.addSearchPath("libvlccore", it.path) }; NativeLibrary.getInstance("libvlccore") } else NativeLibrary.getInstance("vlccore")
        }.getOrNull() }
        fun setting(player: Pointer, name: String, value: Long) {
            val whole = 0x30
            core?.run {
                getFunction("var_Create").invokeInt(arrayOf(player, name, whole))
                getFunction("var_SetChecked").invokeInt(arrayOf(player, name, whole, value))
            }
        }

        fun load(): LibVlc {
            val names = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")
            folder?.let { NativeLibrary.addSearchPath("libvlc", it.path); return Native.load("libvlc", LibVlc::class.java, names) }
            return Native.load("vlc", LibVlc::class.java, names)
        }
    }
}
