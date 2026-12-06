package com.techgorb.iptv.nativeapp.ui

/** Whether any of the app's screens is on screen (kept by LockGateApplication). */
object AppVisibility {
    @Volatile var inForeground: Boolean = false
}
