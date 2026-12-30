package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import com.techgorb.iptv.nativeapp.R
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceHealth
import com.techgorb.iptv.nativeapp.data.CatalogRepository
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.SourceRefreshWorker
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone-first source list and credential viewer. Secrets are masked until explicitly revealed. */
class MobileSourceManagerActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var list: LinearLayout
    private val revealed = mutableSetOf<Long>()
    private fun d(value: Int) = MobileUi.dp(this, value)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        val scanTvCode = QrScanner.register(this) { text -> SourceTransferScreens.onScanned(this, text) }
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
        }
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val page = MobileUi.vertical(this, 16)
        scroll.addView(page)
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        TvSidePanel.wrap(this, dim = true)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)

        page.addView(MobileUi.text(this, "Settings", 26f, true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(14) })

        // ---- Sources: add on top, every source below as one compact row ----
        val sourcesHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        sourcesHeader.addView(MobileUi.label(this, "Sources"), LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(sourcesHeader)
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_add, "Add source", "M3U playlist · Xtream · Stalker portal") {
            startActivity(Intent(this, MobileSourceActivity::class.java))
        })
        // Typing a portal and MAC with a remote is slow: the phone sends them instead.
        if (TvFocus.isTv(this))
            page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_cast, "Receive from phone", "Scan a code with your phone · same Wi-Fi") {
                SourceTransferScreens.showReceive(this) { render() }
            })
        else
            page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_cast, "Send sources to TV", "Scan the code on the TV · same Wi-Fi") {
                SourceTransferScreens.startSend(this, scanTvCode)
            })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(list, LinearLayout.LayoutParams(-1, -2))

        // ---- Backup: its own heading, right under the sources it protects ----
        page.addView(MobileUi.label(this, "Backup & restore"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(22); bottomMargin = d(2) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_storage, "Back up or restore", "Sources, logins, API keys, settings, favourites, history") {
            startActivity(Intent(this, MobileBackupActivity::class.java))
        })

        // ---- Everything else: one tap opens the page directly ----
        page.addView(MobileUi.label(this, "App"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(22); bottomMargin = d(2) })
        fun open(category: String) = startActivity(Intent(this, MobileSettingsActivity::class.java).putExtra("category", category))
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_play, "Playback", "Background play, skip intro, decoder") { open("playback") })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_download, "Downloads & data", "Smart downloads, low data mode, storage") { open("downloads") })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_subtitles, "Subtitles", "OpenSubtitles, appearance, auto subtitles") { open("subtitles") })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_image, "Movie info (TMDB)", "Ratings, trailers, artwork") { open("library") })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_shield, "Privacy & profiles", "Profiles, app lock, hidden content") { open("privacy") })
        // TVs and boxes only: open by itself when the TV turns on or wakes up.
        if (com.techgorb.iptv.nativeapp.data.AutoStart.isTv(this))
            page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_play, "Start with the TV", AutoStartSettings.summary(this)) { AutoStartSettings.show(this) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_log, "App log", "Sources, playback and downloads · no passwords") { AppLogViewer.show(this) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_refresh, "Check for updates", "You have " + AppUpdater.currentVersion(this) + " · new versions come from GitHub") { AppUpdater.checkNow(this) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_info, "About & disclaimer", "Version · media player only, no content included") { AppDisclaimer.show(this) })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Rebuilt after every change; the selection stays on the row you were on (TV). */
    private fun render() = TvFocus.rebuildKeepingPlace(list, null) { renderRows() }

    private fun renderRows() {
        list.removeAllViews()
        val sources = runCatching { db.sources() }.getOrDefault(emptyList())
        if (sources.isEmpty()) {
            list.addView(MobileUi.text(this, "No sources yet. Select Add source to start.", 13f).apply {
                setTextColor(MobileUi.MUTED); setPadding(d(44), d(4), 0, d(8)) })
            return
        }
        sources.forEach { source -> list.addView(sourceRow(source), LinearLayout.LayoutParams(-1, -2)) }
    }

    /** Name · [enable switch] [refresh] [edit] [delete] [more]. */
    private fun sourceRow(source: Source): View {
        val enabled = SourceSelection.isEnabled(this, source.id)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(d(4), d(4), 0, d(4))
        }
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(MobileUi.text(this, source.name, 15f, true).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (enabled) MobileUi.TEXT else MobileUi.SUBTLE)
        })
        val sub = when {
            source.credentialRecoveryNeeded -> "Login needs re-entering"
            else -> source.type.name.lowercase().replaceFirstChar { it.uppercase() }
        }
        val subView = MobileUi.text(this, sub, 11.5f).apply {
            setTextColor(if (source.credentialRecoveryNeeded) MobileUi.DANGER else MobileUi.MUTED) }
        names.addView(subView)
        // Small second line: "5,120 live · 41,872 movies · 3,105 series".
        val countsView = MobileUi.text(this, "", 10.5f).apply { setTextColor(MobileUi.SUBTLE); maxLines = 1; visibility = View.GONE }
        names.addView(countsView)
        if (!source.credentialRecoveryNeeded) lifecycleScope.launch {
            // Stalker totals arrive from a background check: keep the line up to date
            // (every few seconds, for a few minutes) while it still says "counting…".
            var tries = 0
            while (true) {
                val counts = withContext(Dispatchers.IO) { com.techgorb.iptv.nativeapp.data.SourceCounts.summary(db, source) }
                if (counts.isNotBlank()) { countsView.text = counts; countsView.visibility = View.VISIBLE }
                if (!counts.contains(com.techgorb.iptv.nativeapp.data.SourceCounts.COUNTING) || ++tries > 60) break
                kotlinx.coroutines.delay(5000)
                if (tries > 1 && !countsView.isAttachedToWindow) break // list was redrawn
            }
        }
        // Third line: subscription end date, for every source whose provider reports one.
        val expiryView = MobileUi.text(this, "", 10.5f).apply { maxLines = 1; visibility = View.GONE }
        names.addView(expiryView)
        // Refreshing: a small spinner and the step it is on, under the source (no pop-up).
        val refreshLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; visibility = View.GONE
        }
        refreshLine.addView(android.widget.ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
        }, LinearLayout.LayoutParams(d(14), d(14)).apply { marginEnd = d(6) })
        val refreshText = MobileUi.text(this, "", 10.5f).apply { setTextColor(MobileUi.ACCENT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        refreshLine.addView(refreshText, LinearLayout.LayoutParams(0, -2, 1f))
        names.addView(refreshLine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(3) })
        refreshLines[source.id] = refreshLine to refreshText
        refreshProgress[source.id]?.let { refreshText.text = it; refreshLine.visibility = View.VISIBLE }
        fun showExpiry(at: Long, asked: Boolean) {
            val (text, color) = expiryLabel(at, asked)
            if (text.isBlank()) { expiryView.visibility = View.GONE; return }
            expiryView.text = text; expiryView.setTextColor(color); expiryView.visibility = View.VISIBLE
        }
        val app = applicationContext
        showExpiry(com.techgorb.iptv.nativeapp.data.AccountExpiry.expiresAt(app, source.id),
            com.techgorb.iptv.nativeapp.data.AccountExpiry.checkedAt(app, source.id) > 0)
        if (!source.credentialRecoveryNeeded) lifecycleScope.launch {
            val at = withContext(Dispatchers.IO) { com.techgorb.iptv.nativeapp.data.AccountExpiry.refreshIfDue(app, source) }
            showExpiry(at, com.techgorb.iptv.nativeapp.data.AccountExpiry.checkedAt(app, source.id) > 0)
        }
        row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(android.widget.Switch(this).apply {
            isChecked = enabled
            contentDescription = "Enable ${source.name}"
            MobileUi.styleSwitch(this)
            setOnCheckedChangeListener { _, on ->
                SourceSelection.setEnabled(this@MobileSourceManagerActivity, db.sources(), source.id, on)
                if (on) SourceRefreshWorker.resume(this@MobileSourceManagerActivity, source.id)
                else SourceRefreshWorker.pause(this@MobileSourceManagerActivity, source.id)
                render()
            }
        })
        val size = LinearLayout.LayoutParams(d(40), d(40))
        row.addView(MobileUi.iconButton(this, R.drawable.ic_ui_refresh, "Refresh ${source.name}") { refreshSourceNow(source) }, size)
        row.addView(MobileUi.iconButton(this, R.drawable.ic_ui_edit, "Edit ${source.name}") {
            startActivity(Intent(this, MobileSourceActivity::class.java).putExtra("sourceId", source.id)) }, LinearLayout.LayoutParams(size))
        row.addView(MobileUi.iconButton(this, R.drawable.ic_ui_delete, "Delete ${source.name}", MobileUi.DANGER) { confirmDelete(source) },
            LinearLayout.LayoutParams(size))
        row.addView(MobileUi.iconButton(this, R.drawable.ic_ui_more, "More for ${source.name}") { anchor -> sourceMore(source, anchor) },
            LinearLayout.LayoutParams(d(32), d(40)))
        return row
    }

    /** "Expires 12 Jan 2027 · 37 days left", amber in the last week, red once expired. */
    private fun expiryLabel(at: Long, asked: Boolean): Pair<String, Int> {
        if (at <= 0L) return (if (asked) "Expiry: not reported by provider" else "") to MobileUi.SUBTLE
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(at))
        val ms = at - System.currentTimeMillis()
        val days = ms / 86_400_000L
        return when {
            ms < 0 -> "Expired $date" to MobileUi.DANGER
            days == 0L -> "Expires today · $date" to MobileUi.DANGER
            days <= 7 -> "Expires $date · ${days} day${if (days == 1L) "" else "s"} left" to MobileUi.WARM
            else -> "Expires $date · $days days left" to MobileUi.SUBTLE
        }
    }

    private fun sourceMore(source: Source, anchor: View) {
        val hours = SourceRefreshWorker.intervalHours(this, source.id)
        val interval = when (hours) { 6 -> "every 6 h"; 12 -> "every 12 h"; 24 -> "daily"; else -> "manual" }
        MobileDropdown.show(this, anchor, source.name, listOf(
            MobileDropdown.Option("Auto refresh · $interval", ""),
            MobileDropdown.Option("Check source", "Login, expiry, connections, counts"),
            MobileDropdown.Option("Show login details", ""),
            MobileDropdown.Option("Playback connection", ""),
            MobileDropdown.Option("Download connection", "")
        ), maxWidthDp = 280, maxHeightDp = 320) { index ->
            when (index) {
                0 -> chooseRefreshInterval(source)
                1 -> testSource(source)
                2 -> showLoginDetails(source)
                3 -> configurePlaybackNetwork(source)
                4 -> configureDownloadNetwork(source)
            }
        }
    }

    private fun showLoginDetails(source: Source) {
        val lines = buildList {
            add("Address: ${source.server}")
            when (source.type) {
                SourceType.XTREAM -> { add("Username: ${source.username}"); add("Password: ${source.password}") }
                SourceType.STALKER -> add("MAC: ${source.mac}")
                SourceType.M3U -> Unit
            }
        }
        TvAlertBuilder(this).setTitle(source.name).setMessage(lines.joinToString("\n")).setPositiveButton("Close", null).show()
    }

    private fun chooseRefreshInterval(source: Source) {
        val current = SourceRefreshWorker.intervalHours(this, source.id)
        val values = intArrayOf(0, 6, 12, 24)
        val labels = arrayOf("Off · manual refresh only", "Every 6 hours", "Every 12 hours", "Every 24 hours")
        TvAlertBuilder(this)
            .setTitle("Automatic refresh · ${source.name}")
            .setSingleChoiceItems(labels, values.indexOf(current).coerceAtLeast(0)) { dialog, which ->
                val hours = values[which]
                try {
                    SourceRefreshWorker.schedule(this, source.id, hours)
                    runCatching { dialog.dismiss() }
                    Toast.makeText(this,
                        if (hours == 0) "Automatic refresh disabled" else "Refreshes every $hours h",
                        Toast.LENGTH_LONG).show()
                    render()
                } catch (error: Exception) {
                    com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@MobileSourceManagerActivity, "sources", "refresh schedule not saved", error)
                    Toast.makeText(this, "Could not update the refresh schedule", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Each source row's refresh line (spinner + step), and the refreshes running. */
    private val refreshLines = HashMap<Long, Pair<View, android.widget.TextView>>()
    private val refreshProgress = HashMap<Long, String>()
    private val refreshJobs = HashMap<Long, kotlinx.coroutines.Job>()

    private fun showRefreshStep(sourceId: Long, step: String?) {
        if (step == null) refreshProgress.remove(sourceId) else refreshProgress[sourceId] = step
        val (line, text) = refreshLines[sourceId] ?: return
        if (step == null) line.visibility = View.GONE else { text.text = step; line.visibility = View.VISIBLE }
    }

    private fun refreshSourceNow(source: Source) {
        // Refresh again while it runs: stops it (the previous library stays).
        refreshJobs[source.id]?.takeIf { it.isActive }?.let { job ->
            job.cancel(); showRefreshStep(source.id, null)
            Toast.makeText(this, "Refresh stopped", Toast.LENGTH_SHORT).show()
            return
        }
        if (!SourceSelection.isEnabled(this, source.id)) {
            Toast.makeText(this, "Enable this source before refreshing it", Toast.LENGTH_LONG).show()
            return
        }
        // Ask the provider for the expiry date again too (e.g. after renewing).
        com.techgorb.iptv.nativeapp.data.AccountExpiry.markStale(this, source.id)
        showRefreshStep(source.id, "Connecting…  ·  Refresh again to stop")
        refreshJobs[source.id] = lifecycleScope.launch {
            try {
                val repository = CatalogRepository(db)
                val imported = repository.scan(source) { progress ->
                    withContext(Dispatchers.Main) { showRefreshStep(source.id, progress) }
                }
                if (source.type == SourceType.STALKER) {
                    withContext(Dispatchers.IO) { db.invalidateStalkerVodVerification(source.id) }
                    showRefreshStep(source.id, "Refreshing movie & series categories…")
                    repository.quickStalkerSetup(source)
                }
                val prefs = getSharedPreferences("native_tv_sources", MODE_PRIVATE)
                prefs.edit().putLong("catalog_revision", prefs.getLong("catalog_revision", 0L) + 1L).apply()
                SourceRefreshWorker.markSuccessfulRefresh(this@MobileSourceManagerActivity, source.id)
                showRefreshStep(source.id, null)
                val summary = withContext(Dispatchers.IO) { com.techgorb.iptv.nativeapp.data.SourceCounts.summary(db, source) }
                Toast.makeText(this@MobileSourceManagerActivity, "Refreshed · ${summary.ifBlank { "$imported items" }}", Toast.LENGTH_LONG).show()
                render()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                showRefreshStep(source.id, null)
                throw cancel
            } catch (error: Exception) {
                com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@MobileSourceManagerActivity, "sources", "refresh failed", error)
                showRefreshStep(source.id, null)
                Toast.makeText(this@MobileSourceManagerActivity,
                    "Refresh failed. Your previous library was retained.", Toast.LENGTH_LONG).show()
                render()
            }
        }
    }

    private fun configurePlaybackNetwork(source: Source) {
        val prefs = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
        val key = "user_agent_${source.id}"
        val current = prefs.getString(key, "").orEmpty()
        val options = arrayOf(
            "Use AUREA default player user agent",
            "Use VLC-compatible user agent",
            "Custom player user agent",
            "Toggle HTTP/HTTPS redirects when source HTTP is approved (advanced)"
        )
        TvAlertBuilder(this)
            .setTitle("Playback connection · ${source.name}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> prefs.edit().remove(key).apply()
                    1 -> prefs.edit().putString(key, "VLC/3.0.20 LibVLC/3.0.20").apply()
                    2 -> {
                        val field = MobileUi.input(this, "Player user agent").apply {
                            setText(current)
                            inputType = android.text.InputType.TYPE_CLASS_TEXT
                        }
                        TvAlertBuilder(this)
                            .setTitle("Custom player user agent")
                            .setView(field)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val agent = field.text.toString().trim()
                                if (agent.length in 1..150 && !agent.contains('\r') && !agent.contains('\n')) {
                                    prefs.edit().putString(key, agent).apply()
                                    Toast.makeText(this, "Playback profile saved", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, "Enter 1–150 characters on a single line", Toast.LENGTH_LONG).show()
                                }
                            }.show()
                    }
                    3 -> {
                        val setting = "allow_cross_protocol_${source.id}"
                        val enabled = !prefs.getBoolean(setting, com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.CROSS_PROTOCOL_DEFAULT)
                        prefs.edit().putBoolean(setting, enabled).apply()
                        Toast.makeText(this, if (enabled) "Preference saved; source HTTP approval is still required" else "Cross-protocol preference disabled", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun configureDownloadNetwork(source: Source) {
        val prefs = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
        val key = "download_user_agent_${source.id}"
        val current = prefs.getString(key, "").orEmpty()
        val options = arrayOf(
            "AUREA media profile (default)",
            "Match player user agent",
            "Custom download user agent"
        )
        TvAlertBuilder(this)
            .setTitle("Download connection")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> prefs.edit().remove(key).apply()
                    1 -> prefs.edit().putString(key, "@MATCH_PLAYER").apply()
                    2 -> {
                        val field = MobileUi.input(this, "Download user agent").apply {
                            setText(current.takeUnless { it == "@MATCH_PLAYER" }.orEmpty())
                            inputType = android.text.InputType.TYPE_CLASS_TEXT
                        }
                        TvAlertBuilder(this)
                            .setTitle("Custom download user agent")
                            .setView(field)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                val agent = field.text.toString().trim()
                                if (agent.length in 1..150 && !agent.contains('\r') && !agent.contains('\n')) {
                                    prefs.edit().putString(key, agent).apply()
                                    Toast.makeText(this, "Download profile saved", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, "Enter 1-150 characters on a single line", Toast.LENGTH_LONG).show()
                                }
                            }.show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** "Check this source": login, expiry, connections, counts and guide in one answer. */
    private fun testSource(source: Source) {
        val dialog = TvAlertBuilder(this)
            .setTitle("Checking ${source.name}…")
            .setMessage("Contacting the provider…")
            .setNegativeButton("Close", null)
            .show()
        lifecycleScope.launch {
            val report = SourceHealth.fullCheck(this@MobileSourceManagerActivity, db, source)
            if (!dialog.isShowing) return@launch
            dialog.setTitle(if (report.ok) "${source.name} · working" else "${source.name} · problem")
            dialog.setMessage(report.lines.joinToString("\n\n"))
        }
    }

    private fun confirmDelete(source: Source) {
        TvAlertBuilder(this)
            .setTitle("Delete ${source.name}?")
            .setMessage("Removes it and its channels, favourites and guide from this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    try {
                        SourceSelection.forget(this@MobileSourceManagerActivity, db.sources(), source.id)
                        withContext(Dispatchers.IO) { db.removeSource(source.id) }
                        StalkerProvider.forget(source.id)
                        if (com.techgorb.iptv.nativeapp.provider.PlaylistUrls.isLocalFile(source.server)) {
                            runCatching { contentResolver.releasePersistableUriPermission(android.net.Uri.parse(source.server), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                            // Remove AUREA's private copy of an imported playlist file.
                            runCatching { android.net.Uri.parse(source.server).path?.let { p -> java.io.File(p).takeIf { it.path.startsWith(filesDir.path) }?.delete() } }
                        }
                        getSharedPreferences("native_tv_epg", MODE_PRIVATE).edit().remove("xmltv_${source.id}").apply()
                        getSharedPreferences("native_tv_parental", MODE_PRIVATE).edit().remove("locked_${source.id}").apply()
                        SourceRefreshWorker.remove(this@MobileSourceManagerActivity, source.id)
                        WatchHistory.removeSource(this@MobileSourceManagerActivity, source.id)
                        WatchLater.clearSource(this@MobileSourceManagerActivity, source.id)
                        val prefs = getSharedPreferences("native_tv_sources", MODE_PRIVATE)
                        if (prefs.getLong("active_source_id", -1L) == source.id) {
                            val replacement = SourceSelection.enabled(this@MobileSourceManagerActivity, db.sources()).firstOrNull()
                            if (replacement != null) prefs.edit().putLong("active_source_id", replacement.id).apply()
                            else prefs.edit().remove("active_source_id").apply()
                        }
                        revealed.remove(source.id)
                        com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobileSourceManagerActivity, "SOURCE", "SOURCE_DELETED", "type=${source.type.name}")
                        Toast.makeText(this@MobileSourceManagerActivity, "Source deleted", Toast.LENGTH_SHORT).show()
                        render()
                    } catch (error: Exception) {
                        com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@MobileSourceManagerActivity, "sources", "delete failed", error)
                        Toast.makeText(this@MobileSourceManagerActivity, "Could not delete this source", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }
}
