package com.techgorb.iptv.nativeapp.ui

import android.app.Activity

/** Phone app: no "start with the TV" settings (TV app only). */
object AutoStartSettings {
    @Suppress("UNUSED_PARAMETER")
    fun summary(activity: Activity): String = ""

    @Suppress("UNUSED_PARAMETER")
    fun show(activity: Activity, onChanged: () -> Unit = {}) = Unit
}
