package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.content.Context
import android.widget.LinearLayout
import android.widget.TextView

/** Clock and playing time on the picture: player options rows and Settings rows (both players). */
object PlayerInfoChoices {
    private val SIZE_LABELS = listOf("Small", "Medium", "Large")

    fun summary(context: Context): String {
        val clock = PlaybackPreferences.playerClock(context)
        val time = PlaybackPreferences.playerTime(context)
        val parts = ArrayList<String>()
        if (clock > 0) parts += "Clock " + PlaybackPreferences.CLOCK_LABELS[clock].lowercase()
        if (time > 0) parts += PlaybackPreferences.TIME_LABELS[time].substringBefore("  (")
        return parts.joinToString(" · ").ifBlank { "Off" }
    }

    private class Setting(val title: String, val labels: List<String>, val get: (Context) -> Int, val set: (Context, Int) -> Unit, val first: Int = 0)

    private val settings = listOf(
        Setting("Clock", PlaybackPreferences.CLOCK_LABELS, { PlaybackPreferences.playerClock(it) }, { c, v -> PlaybackPreferences.setPlayerClock(c, v) }),
        Setting("Clock position", PlaybackPreferences.CORNER_LABELS, { PlaybackPreferences.playerClockCorner(it) }, { c, v -> PlaybackPreferences.setPlayerClockCorner(c, v) }),
        Setting("Playing time", PlaybackPreferences.TIME_LABELS, { PlaybackPreferences.playerTime(it) }, { c, v -> PlaybackPreferences.setPlayerTime(c, v) }),
        Setting("Playing time size", SIZE_LABELS, { PlaybackPreferences.playerInfoSize(it) - 1 }, { c, v -> PlaybackPreferences.setPlayerInfoSize(c, v + 1) }),
        Setting("Playing time position", PlaybackPreferences.CORNER_LABELS, { PlaybackPreferences.playerTimeCorner(it) }, { c, v -> PlaybackPreferences.setPlayerTimeCorner(c, v) })
    )

    /**
     * Player options rows. Picking a row moves it to the next choice and re-opens the list
     * ([reopen]) so the new value shows; [changed] updates the picture straight away.
     */
    fun items(context: Context, reopen: () -> Unit, changed: () -> Unit): List<PlayerActionSheet.Item> = settings.map { s ->
        val now = s.get(context)
        PlayerActionSheet.Item(s.title, s.labels[now.coerceIn(s.labels.indices)], action = {
            s.set(context, (now + 1) % s.labels.size); changed(); reopen()
        })
    }

    /** Settings › Playback: one row per choice, each opening a list. */
    fun addSettingsRows(activity: Activity, page: LinearLayout) {
        settings.forEach { s ->
            lateinit var row: LinearLayout
            row = MobileUi.settingsRow(activity, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_timer, s.title,
                s.labels[s.get(activity).coerceIn(s.labels.indices)]) {
                TvAlertBuilder(activity).setTitle(s.title)
                    .setSingleChoiceItems(s.labels.toTypedArray(), s.get(activity)) { dialog, which ->
                        s.set(activity, which)
                        valueOf(row)?.text = s.labels[which]
                        dialog.dismiss()
                    }
                    .setNegativeButton("Back", null)
                    .show()
            }
            page.addView(row)
        }
    }

    /** The value line of a [MobileUi.settingsRow] (second text in its middle column). */
    private fun valueOf(row: LinearLayout): TextView? =
        (row.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView
}
