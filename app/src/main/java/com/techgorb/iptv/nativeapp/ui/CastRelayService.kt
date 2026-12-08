package com.techgorb.iptv.nativeapp.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.AppLog

/**
 * Keeps the phone-side Cast relay (provider streams, downloads) alive while you use
 * other apps or lock the phone. Without it Android freezes the app in the
 * background and the TV stops. Ends itself when the Cast session ends.
 */
class CastRelayService : Service() {
    companion object {
        private const val CHANNEL_ID = "aurea_cast_relay"
        private const val NOTIFICATION_ID = 4417
        private const val EXTRA_TITLE = "title"
        private const val ACTION_STOP = "com.techgorb.iptv.nativeapp.CAST_RELAY_STOP"

        fun start(context: Context, title: String) {
            runCatching {
                context.startForegroundService(Intent(context, CastRelayService::class.java).putExtra(EXTRA_TITLE, title.take(120)))
            }.onFailure { AppLog.record(context, "CAST", "RELAY_SERVICE_START_FAILED", it.javaClass.simpleName) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, CastRelayService::class.java)) }
        }

        fun batteryUnrestricted(context: Context): Boolean = runCatching {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(true)

        private var offeredThisRun = false

        /**
         * With battery optimisation on, Android (and most phone makers' battery savers)
         * cuts the app's network soon after the screen turns off, wake lock or not, so the
         * TV runs dry and pauses. Ask once per app run, while casting through the phone.
         */
        fun offerUnrestrictedBattery(activity: android.app.Activity) {
            if (offeredThisRun || batteryUnrestricted(activity) || activity.isFinishing || activity.isDestroyed) return
            val prefs = activity.getSharedPreferences("aurea_cast_relay", Context.MODE_PRIVATE)
            if (prefs.getBoolean("battery_never_ask", false)) return
            offeredThisRun = true
            runCatching {
                android.app.AlertDialog.Builder(activity)
                    .setTitle("Keep casting with the screen off")
                    .setMessage("Your phone is sending this video to the TV. Android's battery saver can stop that when the screen turns off, and the TV pauses.\n\nAllow AUREA to run without battery restrictions?")
                    .setPositiveButton("Allow") { _, _ -> requestUnrestricted(activity) }
                    .setNegativeButton("Not now", null)
                    .setNeutralButton("Don't ask again") { _, _ -> prefs.edit().putBoolean("battery_never_ask", true).apply() }
                    .show()
            }
        }

        private fun requestUnrestricted(activity: android.app.Activity) {
            val direct = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                android.net.Uri.parse("package:${activity.packageName}"))
            val opened = runCatching { activity.startActivity(direct) }.isSuccess ||
                runCatching { activity.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.isSuccess
            AppLog.record(activity, "CAST", "BATTERY_UNRESTRICTED_REQUESTED", "opened=$opened")
        }
    }

    private var wifiLock: WifiManager.WifiLock? = null
    private var lowLatencyLock: WifiManager.WifiLock? = null
    private var screenReceiverRegistered = false
    private val screenReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Diagnostics for "the TV pauses when the screen turns off".
            AppLog.record(context, "CAST", if (intent.action == Intent.ACTION_SCREEN_OFF) "SCREEN_OFF_WHILE_CASTING" else "SCREEN_ON_WHILE_CASTING",
                "batteryUnrestricted=${batteryUnrestricted(context)} wakeLock=${wakeLock?.isHeld == true} wifiLock=${wifiLock?.isHeld == true}")
        }
    }
    private var wakeLock: PowerManager.WakeLock? = null
    private var castContext: CastContext? = null

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = Unit
        override fun onSessionStarted(session: CastSession, sessionId: String) = Unit
        override fun onSessionStartFailed(session: CastSession, error: Int) = Unit
        override fun onSessionEnding(session: CastSession) = Unit
        override fun onSessionEnded(session: CastSession, error: Int) { finishRelay("session_ended") }
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = Unit
        override fun onSessionResumeFailed(session: CastSession, error: Int) { finishRelay("resume_failed") }
        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        castContext = runCatching { CastContext.getSharedInstance(this) }.getOrNull()
        runCatching { castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            runCatching { castContext?.sessionManager?.endCurrentSession(true) }
            finishRelay("stopped_from_notification")
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "AUREA" }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Casting", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while your phone streams to the TV"; setShowBadge(false)
        })
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, CastRelayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Casting to TV")
            .setContentText("$title · keep the phone on the same Wi-Fi")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop casting", stop).build())
            .build()
        val started = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(NOTIFICATION_ID, notification)
        }
        if (started.isFailure) {
            AppLog.record(this, "CAST", "RELAY_SERVICE_FOREGROUND_FAILED", started.exceptionOrNull()?.javaClass?.simpleName.orEmpty())
            stopSelf(); return START_NOT_STICKY
        }
        acquireLocks()
        AppLog.record(this, "CAST", "RELAY_KEPT_ALIVE", "batteryUnrestricted=${batteryUnrestricted(this)}")
        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        if (wifiLock == null) runCatching {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "aurea:cast-relay").apply { setReferenceCounted(false); acquire() }
        }
        // HIGH_PERF is ignored on newer Android; LOW_LATENCY (Android 10+) is honoured
        // while the app is in front. Holding both keeps Wi-Fi out of power save wherever possible.
        if (lowLatencyLock == null && android.os.Build.VERSION.SDK_INT >= 29) runCatching {
            lowLatencyLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "aurea:cast-relay-ll").apply { setReferenceCounted(false); acquire() }
        }
        if (!screenReceiverRegistered) runCatching {
            registerReceiver(screenReceiver, android.content.IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
            })
            screenReceiverRegistered = true
        }
        if (wakeLock == null) runCatching {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aurea:cast-relay").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
    }

    private fun finishRelay(reason: String) {
        com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.stopCastRelay()
        runCatching { AureaOfflineCastServer.stop() }
        AppLog.record(this, "CAST", "RELAY_SERVICE_STOPPED", "reason=$reason")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { castContext?.sessionManager?.removeSessionManagerListener(sessionListener, CastSession::class.java) }
        runCatching { wifiLock?.release() }; wifiLock = null
        runCatching { lowLatencyLock?.release() }; lowLatencyLock = null
        if (screenReceiverRegistered) runCatching { unregisterReceiver(screenReceiver) }
        screenReceiverRegistered = false
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }; wakeLock = null
        super.onDestroy()
    }
}
