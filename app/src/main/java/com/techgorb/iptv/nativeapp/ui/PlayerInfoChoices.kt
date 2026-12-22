package com.techgorb.iptv.nativeapp.ui

import android.content.Context

/** Player options rows for the clock and the playing time on the picture (both players). */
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

    /**
     * Rows: clock size, time format and time size. Picking a row cycles it to the next choice and
     * re-opens the list ([reopen]) so the new value shows; [changed] updates the picture.
     */
    fun items(context: Context, reopen: () -> Unit, changed: () -> Unit): List<PlayerActionSheet.Item> {
        val clock = PlaybackPreferences.playerClock(context)
        val time = PlaybackPreferences.playerTime(context)
        val size = PlaybackPreferences.playerInfoSize(context)
        return listOf(
            PlayerActionSheet.Item("Clock (top corner)", PlaybackPreferences.CLOCK_LABELS[clock], selected = clock > 0, action = {
                PlaybackPreferences.setPlayerClock(context, (clock + 1) % 4); changed(); reopen()
            }),
            PlayerActionSheet.Item("Time (bottom corner)", PlaybackPreferences.TIME_LABELS[time], selected = time > 0, action = {
                PlaybackPreferences.setPlayerTime(context, (time + 1) % 4); changed(); reopen()
            }),
            PlayerActionSheet.Item("Time size", SIZE_LABELS[size - 1], action = {
                PlaybackPreferences.setPlayerInfoSize(context, size % 3 + 1); changed(); reopen()
            })
        )
    }
}
