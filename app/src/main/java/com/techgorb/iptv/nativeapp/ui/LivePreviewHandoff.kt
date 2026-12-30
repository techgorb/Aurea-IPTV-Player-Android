package com.techgorb.iptv.nativeapp.ui

import androidx.media3.common.Player

/**
 * TV: the Live screen lends its playing preview to the TV guide, so the guide shows the
 * channel in a preview window (TiviMate-style) without starting a second player.
 */
object LivePreviewHandoff {
    @Volatile var player: Player? = null
    @Volatile var title: String = ""
    /** The guide paused the player when it left the screen (Home pressed): resume on return. */
    @Volatile var pausedByGuide: Boolean = false

    /** The Live list as shown when full screen opened: number keys there use these numbers. */
    @Volatile var channelOrder: List<com.techgorb.iptv.nativeapp.data.MediaEntry> = emptyList()

    fun clear() { player = null; title = ""; pausedByGuide = false }
}
