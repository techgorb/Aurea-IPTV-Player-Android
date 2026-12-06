package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AlertDialog

/**
 * The app is a player only: it ships with no channels, playlists or provider
 * accounts. Shown once on first launch and kept under Settings › About.
 */
object AppDisclaimer {
    const val TITLE = "Media player only"
    const val TEXT =
        "Aurea IPTV Player is a media player. It does not include, host, sell or link to any " +
        "channels, playlists, streams or IPTV services, and it is not affiliated with any IPTV provider.\n\n" +
        "You add your own sources (M3U playlist, Xtream or Stalker portal). You are responsible for " +
        "making sure you have the legal right to watch, download and cast the content you use with it.\n\n" +
        "Movie information and artwork come from TMDB and subtitles from OpenSubtitles, using your own " +
        "API keys. This product uses the TMDB API but is not endorsed or certified by TMDB."

    private const val PREFS = "app_disclaimer"
    private const val KEY = "acknowledged_v1"

    fun versionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** First launch only. */
    fun showOnce(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY, false)) return
        AlertDialog.Builder(activity)
            .setTitle(TITLE)
            .setMessage(TEXT)
            .setCancelable(false)
            .setPositiveButton("I understand") { _, _ -> prefs.edit().putBoolean(KEY, true).apply() }
            .show()
    }

    fun show(activity: Activity) {
        AlertDialog.Builder(activity)
            .setTitle("About Aurea IPTV Player " + versionName(activity))
            .setMessage(TEXT + "\n\nOpen source: github.com/techgorb/Aurea-IPTV-Player-Android\n" +
                "Video playback uses LibVLC (LGPL-2.1) and AndroidX Media3.")
            .setPositiveButton("OK", null)
            .show()
    }
}
