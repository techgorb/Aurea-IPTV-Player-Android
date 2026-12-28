package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.techgorb.iptv.nativeapp.data.AppLog
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks the project's GitHub releases for a newer APK and offers to download
 * and install it. Every release is signed with the same key, so it installs
 * over the current app and keeps all data.
 */
object AppUpdater {
    private const val REPO = "techgorb/Aurea-IPTV-Player-Android"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"
    private const val PREFS = "app_updater"
    private const val KEY_LAST_CHECK = "last_check"
    private const val KEY_SKIPPED = "skipped_version"
    private const val KEY_AUTO = "auto_check"
    private const val KEY_DOWNLOAD_ID = "download_id"
    private const val AUTO_INTERVAL_MS = 6L * 60 * 60 * 1000

    data class Release(val version: String, val tag: String, val notes: String, val apkUrl: String, val apkName: String, val pageUrl: String, val size: Long)

    fun autoCheckEnabled(context: Context) = prefs(context).getBoolean(KEY_AUTO, true)

    /** On app start: at most every 6 hours, quietly, and never for a version the user chose to skip. */
    fun checkAutomatically(activity: Activity) {
        val p = prefs(activity)
        if (!autoCheckEnabled(activity)) return
        val now = System.currentTimeMillis()
        if (now - p.getLong(KEY_LAST_CHECK, 0L) < AUTO_INTERVAL_MS) return
        p.edit().putLong(KEY_LAST_CHECK, now).apply()
        fetch(activity) { release ->
            if (release != null && isNewer(release.version, currentVersion(activity)) && p.getString(KEY_SKIPPED, "") != release.tag) {
                offer(activity, release, allowSkip = true)
            }
        }
    }

    /** Settings › Check for updates: always asks GitHub and always answers. */
    fun checkNow(activity: Activity) {
        Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show()
        prefs(activity).edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
        fetch(activity) { release ->
            when {
                release == null -> TvAlertBuilder(activity)
                    .setTitle("Couldn't check for updates")
                    .setMessage("GitHub couldn't be reached. Check your connection, or open the releases page.")
                    .setPositiveButton("Open releases page") { _, _ -> openPage(activity, RELEASES_PAGE) }
                    .setNegativeButton("Close", null).show()
                isNewer(release.version, currentVersion(activity)) -> offer(activity, release, allowSkip = false)
                else -> TvAlertBuilder(activity)
                    .setTitle("You're up to date")
                    .setMessage("Aurea IPTV Player ${currentVersion(activity)} is the latest version.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    fun currentVersion(context: Context): String = AppDisclaimer.versionName(context)

    /** "0.14.10" > "0.14.9"; a missing part counts as 0. */
    internal fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun fetch(activity: Activity, done: (Release?) -> Unit) {
        Thread {
            val release = runCatching { download() }.onFailure { AppLog.recordError(activity, "update", "check failed", it) }.getOrNull()
            activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) done(release) }
        }.apply { isDaemon = true; name = "aurea-update-check" }.start()
    }

    private fun download(): Release? {
        val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Aurea-IPTV-Player")
        }
        try {
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val version = tag.removePrefix("v").substringBefore('-')
            if (version.isBlank()) return null
            val assets = json.optJSONArray("assets")
            var apkUrl = ""; var apkName = ""; var size = 0L
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name")
                // Each release carries the phone APK (AUREA-IPTV-…) and the TV APK (AUREA-TV-…).
                if (name.endsWith(".apk", ignoreCase = true) &&
                    name.startsWith("AUREA-TV", ignoreCase = true) == com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) {
                    apkUrl = a.optString("browser_download_url"); apkName = a.optString("name"); size = a.optLong("size"); break
                }
            }
            return Release(version, tag, json.optString("body"), apkUrl, apkName.ifBlank { "Aurea-IPTV-$version.apk" },
                json.optString("html_url").ifBlank { RELEASES_PAGE }, size)
        } finally { conn.disconnect() }
    }

    private fun offer(activity: Activity, release: Release, allowSkip: Boolean) {
        val notes = release.notes.replace(Regex("(?m)^#+\\s*"), "").replace("**", "").trim().let { if (it.length > 700) it.take(700) + "…" else it }
        val sizeText = if (release.size > 0) " (${release.size / (1024 * 1024)} MB)" else ""
        val message = "Version ${release.version} is available. You have ${currentVersion(activity)}.\n" +
            "It installs over this app and keeps your sources, settings and downloads.$sizeText" +
            if (notes.isNotBlank()) "\n\nWhat's new:\n$notes" else ""
        val builder = TvAlertBuilder(activity)
            .setTitle("Update available")
            .setMessage(message)
            .setPositiveButton("Download") { _, _ ->
                if (release.apkUrl.isBlank()) openPage(activity, release.pageUrl)
                else if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) TvUpdateInstaller.start(activity, release.apkUrl, release.version)
                else startDownload(activity, release)
            }
        if (allowSkip) {
            builder.setNegativeButton("Later", null)
            builder.setNeutralButton("Skip this version") { _, _ -> prefs(activity).edit().putString(KEY_SKIPPED, release.tag).apply() }
        } else builder.setNegativeButton("Not now", null)
        val dialog = builder.show()
        // TV: start on Download, so OK updates straight away (a long "What's new" never
        // keeps the selection away from the buttons).
        if (TvFocus.isTvContextPublic(activity)) {
            val download = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
            download?.let { b -> b.isFocusable = true; b.post { b.requestFocus() } }
            // Whatever the remote was on (the long text), Up / Down / Left / Right reach the buttons.
            dialog.setOnKeyListener { d, keyCode, event ->
                val focus = (d as? android.app.Dialog)?.currentFocus
                val onButton = focus is android.widget.Button
                if (!onButton && event.action == android.view.KeyEvent.ACTION_DOWN && keyCode in intArrayOf(
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_UP,
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                        android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER)) {
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER) download?.performClick()
                    else download?.requestFocus()
                    true
                } else false
            }
        }
    }

    private fun startDownload(activity: Activity, release: Release) {
        val app = activity.applicationContext
        val dm = app.getSystemService(DownloadManager::class.java)
        val fileName = release.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val id = runCatching {
            val request = DownloadManager.Request(Uri.parse(release.apkUrl))
                .setTitle("Aurea IPTV Player ${release.version}")
                .setDescription("App update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            dm.enqueue(request)
        }.getOrElse {
            AppLog.recordError(activity, "update", "download could not start", it)
            openPage(activity, release.pageUrl)
            return
        }
        prefs(app).edit().putLong(KEY_DOWNLOAD_ID, id).apply()
        Toast.makeText(activity, "Downloading update… you'll be asked to install it when it's done.", Toast.LENGTH_LONG).show()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val done = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                if (done != id) return
                runCatching { app.unregisterReceiver(this) }
                install(app, dm, id, release)
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun install(context: Context, dm: DownloadManager, id: Long, release: Release) {
        val ok = runCatching {
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
            }
        }.getOrDefault(false)
        if (!ok) {
            Toast.makeText(context, "The update didn't download. Try again from Settings › Check for updates.", Toast.LENGTH_LONG).show()
            return
        }
        val uri = dm.getUriForDownloadedFile(id) ?: return
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            AppLog.recordError(context, "update", "installer could not open", it)
            Toast.makeText(context, "Update downloaded to Downloads. Open it there to install.", Toast.LENGTH_LONG).show()
        }
    }

    private fun openPage(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
