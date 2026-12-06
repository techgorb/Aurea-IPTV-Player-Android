package com.techgorb.iptv.nativeapp.provider

import android.content.Context
import org.videolan.libvlc.Media

/** User-selected decoder policy shared by LibVLC-first and Media3 fallback playback. */
object PlayerDecoderPreference {
    const val HARDWARE = "hardware"
    const val SOFTWARE = "software"
    const val AUTO = "auto"
    private const val PREFS = "native_tv_playback_network"
    private const val KEY = "player_decoder_preference"

    fun get(context: Context): String {
        val value = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, HARDWARE).orEmpty()
        return value.takeIf { it == HARDWARE || it == SOFTWARE || it == AUTO } ?: HARDWARE
    }

    fun set(context: Context, value: String): Boolean {
        require(value == HARDWARE || value == SOFTWARE || value == AUTO)
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, value).commit() && get(context) == value
    }

    fun media3Order(context: Context): String = when (get(context)) {
        HARDWARE -> "hardware_first"
        SOFTWARE -> "software_first"
        else -> "default"
    }

    /** Apply an explicit LibVLC policy; AUTO intentionally leaves LibVLC's own choice untouched. */
    fun applyTo(media: Media, context: Context) {
        when (get(context)) {
            HARDWARE -> media.setHWDecoderEnabled(true, true)
            SOFTWARE -> media.setHWDecoderEnabled(false, false)
            AUTO -> Unit
        }
    }
}
