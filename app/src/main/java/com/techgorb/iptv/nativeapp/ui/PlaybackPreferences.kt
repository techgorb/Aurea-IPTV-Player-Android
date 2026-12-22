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

    /** Clock on the picture: 0 off, 1 small, 2 medium, 3 large. */
    fun playerClock(context: Context): Int = prefs(context).getInt("player_clock", 0)
    fun setPlayerClock(context: Context, value: Int) { prefs(context).edit().putInt("player_clock", value).apply() }
    /** Time on the picture: 0 off, 1 elapsed / total, 2 time left, 3 ends at. */
    fun playerTime(context: Context): Int = prefs(context).getInt("player_time", 0)
    fun setPlayerTime(context: Context, value: Int) { prefs(context).edit().putInt("player_time", value).apply() }
    /** Size of the clock and time on the picture: 1 small, 2 medium, 3 large. */
    fun playerInfoSize(context: Context): Int = prefs(context).getInt("player_info_size", 1).coerceIn(1, 3)
    fun setPlayerInfoSize(context: Context, value: Int) { prefs(context).edit().putInt("player_info_size", value).apply() }

    val CLOCK_LABELS = listOf("Off", "Small", "Medium", "Large")
    val TIME_LABELS = listOf("Off", "Elapsed / total  (01:14:15 / 02:25:46)", "Time left  (−01:11:31)", "Ends at  (10:42 PM)")
}
