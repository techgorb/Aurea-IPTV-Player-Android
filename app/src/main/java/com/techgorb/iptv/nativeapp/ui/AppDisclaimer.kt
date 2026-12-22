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
    const val TEXT = com.techgorb.iptv.core.AppInfo.DISCLAIMER

    private const val PREFS = "app_disclaimer"
    private const val KEY = "acknowledged_v1"

    fun versionName(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** First launch only. */
    fun showOnce(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY, false)) return
        TvAlertBuilder(activity)
            .setTitle(TITLE)
            .setMessage(TEXT)
            .setCancelable(false)
            .setPositiveButton("I understand") { _, _ -> prefs.edit().putBoolean(KEY, true).apply() }
            .show()
    }

    fun show(activity: Activity) {
        TvAlertBuilder(activity)
            .setTitle("About Aurea IPTV Player " + versionName(activity))
            .setMessage(TEXT + "\n\nOpen source: github.com/techgorb/Aurea-IPTV-Player-Android\n" +
                "Video playback uses LibVLC (LGPL-2.1) and AndroidX Media3.")
            .setPositiveButton("OK", null)
            .show()
    }
}
