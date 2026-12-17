package com.techgorb.iptv.nativeapp.data

import android.content.Context

/**
 * Phone app: "start with the TV" exists only in the TV app (app/src/tvOnly). The phone APK
 * carries no boot receiver, wake service or overlay code, only what the shared screens read.
 */
object AutoStart {
    const val OPEN_HOME = "home"
    const val OPEN_LIVE = "live"
    const val OPEN_LIVE_FULL = "live_full"
    const val EXTRA_OPEN = "aurea_autostart_open"

    @Suppress("UNUSED_PARAMETER")
    fun isTv(c: Context): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    fun syncWakeService(c: Context) = Unit
}
