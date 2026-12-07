package com.techgorb.iptv.nativeapp.ui

import android.content.Context

/** Viewer playback choices (auto-next episode, preferred subtitle language). No credentials or stream URLs. */
object PlaybackPreferences {
    // Store name kept from earlier versions so existing choices survive the update.
    private const val STORE = "native_tv_display"
    private fun prefs(context: Context) = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    fun autoNextEpisode(context: Context): Boolean = prefs(context).getBoolean("auto_next_episode", false)
    fun setAutoNextEpisode(context: Context, value: Boolean) { prefs(context).edit().putBoolean("auto_next_episode", value).apply() }
    /** Language code, or empty for automatic selection. */
    fun subtitleLanguage(context: Context): String = prefs(context).getString("preferred_subtitle", "").orEmpty()
    fun setSubtitleLanguage(context: Context, value: String) { prefs(context).edit().putString("preferred_subtitle", value).apply() }
}
