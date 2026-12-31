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

    private const val SOFTWARE_VIDEO_KEY = "software_video_channels"

    /** A live channel whose picture froze on the hardware decoder (seen with interlaced SD
     * channels sent as separate fields and no keyframes): VLC decodes it in software from now on. */
    fun markSoftwareVideo(context: Context, sourceId: Long, uid: String) {
        if (sourceId < 0 || uid.isBlank()) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.getStringSet(SOFTWARE_VIDEO_KEY, emptySet()).orEmpty().toMutableList()
        val key = "$sourceId:$uid"
        keys.remove(key); keys.add(key)
        prefs.edit().putStringSet(SOFTWARE_VIDEO_KEY, keys.takeLast(200).toSet()).apply()
    }

    fun needsSoftwareVideo(context: Context, sourceId: Long, uid: String): Boolean =
        sourceId >= 0 && uid.isNotBlank() && context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(SOFTWARE_VIDEO_KEY, emptySet()).orEmpty().contains("$sourceId:$uid")

    /** As [applyTo], but a channel marked by [markSoftwareVideo] always decodes in software. */
    fun applyTo(media: Media, context: Context, sourceId: Long, uid: String): Boolean {
        if (needsSoftwareVideo(context, sourceId, uid)) {
            media.setHWDecoderEnabled(false, false)
            return true
        }
        applyTo(media, context)
        return false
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
