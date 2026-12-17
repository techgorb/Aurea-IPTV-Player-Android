package com.techgorb.iptv.nativeapp.ui

import android.app.Activity

/**
 * Phone app: updates go through DownloadManager and the system installer (AppUpdater); the
 * in-app package installer is compiled into the TV app only (app/src/tvOnly).
 */
object TvUpdateInstaller {
    @Suppress("UNUSED_PARAMETER")
    fun start(activity: Activity, url: String, version: String) = Unit
}
