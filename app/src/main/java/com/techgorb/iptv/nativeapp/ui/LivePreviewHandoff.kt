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

    fun clear() { player = null; title = ""; pausedByGuide = false }
}
