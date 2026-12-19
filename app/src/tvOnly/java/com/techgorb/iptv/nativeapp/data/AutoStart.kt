package com.techgorb.iptv.nativeapp.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * TiviMate-style "start with the TV": open the app when the TV or box finishes
 * starting up, and optionally when it wakes from standby.
 *
 * Android 10+ only lets an app open itself from the background when it may
 * "Display over other apps", so both switches need that permission. Waking from
 * standby leaves no broadcast an idle app can receive, so that switch keeps a
 * small foreground service with a quiet notification while it's on.
 */
object AutoStart {
    private const val PREFS = "aurea_autostart"
    const val OPEN_HOME = "home"
    const val OPEN_LIVE = "live"
    const val OPEN_LIVE_FULL = "live_full"
    const val EXTRA_OPEN = "aurea_autostart_open"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun onBoot(c: Context) = prefs(c).getBoolean("on_boot", false)
    fun onWake(c: Context) = prefs(c).getBoolean("on_wake", false)
    fun openOn(c: Context): String = prefs(c).getString("open_on", OPEN_LIVE_FULL) ?: OPEN_LIVE_FULL
    fun setOnBoot(c: Context, v: Boolean) { prefs(c).edit().putBoolean("on_boot", v).apply() }
    fun setOnWake(c: Context, v: Boolean) { prefs(c).edit().putBoolean("on_wake", v).apply(); syncWakeService(c) }
    fun setOpenOn(c: Context, v: String) { prefs(c).edit().putString("open_on", v).apply() }
    fun openOnLabel(c: Context) = when (openOn(c)) {
        OPEN_HOME -> "Home"
        OPEN_LIVE -> "Live TV, last channel"
        else -> "Last channel, full screen"
    }

    /** TVs, Android TV boxes, Fire TV and Google TV. Phones and tablets never show these settings. */
    /** The TV app (module :tv) is always in TV mode; the phone app never is. */
    @Suppress("UNUSED_PARAMETER")
    fun isTv(c: Context): Boolean = com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP

    fun canOpenFromBackground(c: Context): Boolean = Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(c)

    /** The system screen for "Display over other apps", or null where the TV doesn't offer one. */
    fun permissionIntent(c: Context): Intent? {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${c.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent.takeIf { it.resolveActivity(c.packageManager) != null }
    }

    fun launch(c: Context, reason: String) {
        val app = c.applicationContext
        if (!canOpenFromBackground(app)) {
            AppLog.record(app, "APP", "AUTOSTART_SKIPPED", "reason=$reason permission=missing")
            return
        }
        val intent = Intent(app, com.techgorb.iptv.nativeapp.ui.MobileHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            .putExtra(EXTRA_OPEN, openOn(app))
        runCatching { app.startActivity(intent) }
            .onSuccess { AppLog.record(app, "APP", "AUTOSTART", "reason=$reason open=${openOn(app)}") }
            .onFailure { AppLog.recordError(app, "APP", "AUTOSTART_FAILED", it, "reason=$reason") }
    }

    /** An in-app update is being installed: open the app again once the new version is in. */
    fun markReopenAfterUpdate(c: Context) { prefs(c).edit().putLong("reopen_after_update", System.currentTimeMillis()).apply() }
    fun askedOverlayForUpdate(c: Context) = prefs(c).getBoolean("asked_overlay_update", false)
    fun setAskedOverlayForUpdate(c: Context) { prefs(c).edit().putBoolean("asked_overlay_update", true).apply() }

    private fun reopenAfterUpdate(c: Context) {
        val app = c.applicationContext
        val at = prefs(app).getLong("reopen_after_update", 0L)
        if (at <= 0L) return
        prefs(app).edit().remove("reopen_after_update").apply()
        if (System.currentTimeMillis() - at > 30 * 60_000L) return
        if (!canOpenFromBackground(app)) { AppLog.record(app, "APP", "REOPEN_AFTER_UPDATE_SKIPPED", "permission=missing"); return }
        val intent = Intent(app, com.techgorb.iptv.nativeapp.ui.MobileHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        runCatching { app.startActivity(intent) }
            .onSuccess { AppLog.record(app, "APP", "REOPENED_AFTER_UPDATE", "") }
            .onFailure { AppLog.recordError(app, "APP", "REOPEN_AFTER_UPDATE_FAILED", it, "") }
    }

    fun syncWakeService(c: Context) {
        val app = c.applicationContext
        if (!isTv(app)) return   // phone app: the service isn't declared
        val intent = Intent(app, WakeWatchService::class.java)
        if (onWake(app) && isTv(app)) runCatching { ContextCompat.startForegroundService(app, intent) }
        else runCatching { app.stopService(intent) }
    }

    /** Device finished starting (some boxes send their own "quick boot" action). */
    class BootReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            if (action != Intent.ACTION_BOOT_COMPLETED && action != "android.intent.action.QUICKBOOT_POWERON" &&
                action != "com.htc.intent.action.QUICKBOOT_POWERON" && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            if (!isTv(context)) return
            syncWakeService(context)
            if (action == Intent.ACTION_MY_PACKAGE_REPLACED) reopenAfterUpdate(context)
            else if (onBoot(context)) launch(context, "boot")
        }
    }

    /** Listens for the screen coming back on while "Open when the TV wakes up" is on. */
    class WakeWatchService : Service() {
        private val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (!onWake(context)) { stopSelf(); return }
                // Already on screen: nothing to do.
                if (com.techgorb.iptv.nativeapp.ui.AppVisibility.inForeground) return
                launch(context, "wake")
            }
        }
        private var registered = false

        override fun onBind(intent: Intent?): IBinder? = null

        override fun onCreate() {
            super.onCreate()
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(NotificationChannel("aurea_autostart", "Open when the TV wakes up", NotificationManager.IMPORTANCE_MIN))
            val notification: Notification = NotificationCompat.Builder(this, "aurea_autostart")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Aurea opens when the TV wakes up")
                .setContentText("Turn this off in Settings › Start-up.")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 34) startForeground(7101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(7101, notification)
            ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_DREAMING_STOPPED)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }

        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            if (!onWake(this)) { stopSelf(); return START_NOT_STICKY }
            return START_STICKY
        }

        override fun onDestroy() {
            if (registered) runCatching { unregisterReceiver(receiver) }
            super.onDestroy()
        }
    }
}
