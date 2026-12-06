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
    }

    private var wifiLock: WifiManager.WifiLock? = null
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
        AppLog.record(this, "CAST", "RELAY_KEPT_ALIVE")
        return START_NOT_STICKY
    }

    private fun acquireLocks() {
        if (wifiLock == null) runCatching {
            @Suppress("DEPRECATION")
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "aurea:cast-relay").apply { setReferenceCounted(false); acquire() }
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
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }; wakeLock = null
        super.onDestroy()
    }
}
