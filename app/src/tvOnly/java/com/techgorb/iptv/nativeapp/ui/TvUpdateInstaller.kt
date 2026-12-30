package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.techgorb.iptv.nativeapp.data.AppLog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * In-app update for the TV app. TV boxes often have no browser, no download notifications
 * and installers that can't open DownloadManager files, so the APK is downloaded here (with
 * progress on screen) and handed straight to Android's package installer.
 */
object TvUpdateInstaller {
    private const val ACTION_STATUS = "com.techgorb.iptv.nativeapp.TV_UPDATE_STATUS"

    /**
     * After the user is sent to a system settings page (install permission, display over
     * other apps), the update carries on by itself when they come back: no need to find
     * Check for updates again.
     */
    private fun resumeAfterSettings(activity: Activity, url: String, version: String) {
        val app = activity.application
        app.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                app.unregisterActivityLifecycleCallbacks(this)
                a.window.decorView.postDelayed({ if (!a.isFinishing && !a.isDestroyed) start(a, url, version) }, 400)
            }
            override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    fun start(activity: Activity, url: String, version: String) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            TvAlertBuilder(activity)
                .setTitle("Allow updates")
                .setMessage("To install updates, allow Aurea IPTV to install apps. On the next screen, switch it on, then press Back: the update carries on.")
                .setPositiveButton("Open settings") { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    runCatching { activity.startActivity(intent); resumeAfterSettings(activity, url, version) }.onFailure {
                        Toast.makeText(activity, "Open Settings › Apps › Aurea IPTV › Install unknown apps on your TV.", Toast.LENGTH_LONG).show()
                    }
                }
                .setNegativeButton("Not now", null)
                .show()
            return
        }
        // Android closes an app while it updates itself. Opening it again afterwards needs
        // "Display over other apps"; offer it once, the update works either way.
        if (!com.techgorb.iptv.nativeapp.data.AutoStart.canOpenFromBackground(activity) &&
            !com.techgorb.iptv.nativeapp.data.AutoStart.askedOverlayForUpdate(activity) &&
            com.techgorb.iptv.nativeapp.data.AutoStart.permissionIntent(activity) != null) {
            com.techgorb.iptv.nativeapp.data.AutoStart.setAskedOverlayForUpdate(activity)
            TvAlertBuilder(activity)
                .setTitle("Reopen after updating?")
                .setMessage("The TV closes Aurea while it installs the update. To have Aurea open again by itself when the update is in, allow \"Display over other apps\" on the next screen, then press Back: the update carries on.")
                .setPositiveButton("Allow") { _, _ ->
                    val intent = com.techgorb.iptv.nativeapp.data.AutoStart.permissionIntent(activity)
                    if (intent == null || runCatching { activity.startActivity(intent) }.isFailure) start(activity, url, version)
                    else resumeAfterSettings(activity, url, version)
                }
                .setNegativeButton("Update now") { _, _ -> start(activity, url, version) }
                .show()
            return
        }
        var cancelled = false
        val progress = TvAlertBuilder(activity)
            .setTitle("Updating to $version")
            .setMessage("Downloading… 0%")
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> cancelled = true }
            .create()
        progress.show()
        // The OK that chose Update must never land on Cancel (it used to be selected at once, so
        // one more press, or a long one, stopped the update). Nothing is selected at first; an
        // arrow or Back selects Cancel, then OK cancels.
        val cancel = progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)
        cancel?.isFocusable = false
        cancel?.isFocusableInTouchMode = false
        progress.window?.decorView?.post { progress.currentFocus?.clearFocus() }
        progress.setOnKeyListener { _, keyCode, event ->
            if (cancel == null || cancel.isFocused) return@setOnKeyListener false
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                android.view.KeyEvent.KEYCODE_BACK -> {
                    if (event.action == android.view.KeyEvent.ACTION_UP) { cancel.isFocusable = true; cancel.requestFocus() }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> true
                else -> false
            }
        }
        val app = activity.applicationContext
        val target = File(app.cacheDir, "update.apk")
        thread(name = "aurea-tv-update") {
            val result = runCatching {
                val client = okhttp3.OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
                client.newCall(okhttp3.Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code}")
                    val body = response.body ?: error("empty download")
                    val total = body.contentLength()
                    var done = 0L
                    var lastPercent = -1
                    target.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (cancelled) error("cancelled")
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                val percent = if (total > 0) (done * 100 / total).toInt() else -1
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    activity.runOnUiThread {
                                        progress.setMessage(if (percent >= 0) "Downloading… $percent%" else "Downloading… ${done / (1024 * 1024)} MB")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            activity.runOnUiThread {
                runCatching { progress.dismiss() }
                result.onSuccess { install(activity, target) }.onFailure {
                    target.delete()
                    if (it.message != "cancelled") {
                        AppLog.recordError(app, "update", "TV update download failed", it)
                        Toast.makeText(activity, "The update didn't download. Check the connection and try again.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun install(activity: Activity, apk: File) {
        val app = activity.applicationContext
        runCatching {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("aurea", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                                @Suppress("DEPRECATION")
                                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(confirm) }
                            }
                            PackageInstaller.STATUS_SUCCESS -> { runCatching { context.unregisterReceiver(this) }; apk.delete() }
                            else -> {
                                runCatching { context.unregisterReceiver(this) }
                                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                                AppLog.record(context, "update", "TV update not installed: ${message ?: "unknown"}")
                                Toast.makeText(context, "The update wasn't installed.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
                ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val status = PendingIntent.getBroadcast(app, sessionId, Intent(ACTION_STATUS).setPackage(app.packageName), flags)
                com.techgorb.iptv.nativeapp.data.AutoStart.markReopenAfterUpdate(app)
                val reopens = com.techgorb.iptv.nativeapp.data.AutoStart.canOpenFromBackground(app)
                Toast.makeText(activity, if (reopens) "Installing the update. Aurea closes for a moment and opens again by itself."
                    else "Installing the update. Aurea closes for a moment: open it again from the TV home screen.", Toast.LENGTH_LONG).show()
                session.commit(status.intentSender)
            }
        }.onFailure {
            AppLog.recordError(app, "update", "TV update could not install", it)
            Toast.makeText(activity, "The update couldn't be installed.", Toast.LENGTH_LONG).show()
        }
    }
}
