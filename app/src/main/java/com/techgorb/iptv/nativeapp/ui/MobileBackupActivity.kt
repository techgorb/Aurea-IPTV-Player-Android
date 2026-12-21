package com.techgorb.iptv.nativeapp.ui

import androidx.appcompat.app.AlertDialog
import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.FullBackupManager
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.ScheduledBackupWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone-first encrypted full backup and merge restore through Android's Storage Access Framework. */
class MobileBackupActivity : AppCompatActivity() {
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var actions: LinearLayout
    private lateinit var scheduleSummary: TextView
    private lateinit var frequencyButton: TextView
    private lateinit var retentionButton: TextView
    private var pendingMode = FullBackupManager.Mode.PORTABLE
    private var pendingPassword: CharArray? = null

    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) {
            pendingPassword?.fill('\u0000'); pendingPassword = null
            showStatus("Backup cancelled.")
        } else {
            val password = pendingPassword
            pendingPassword = null
            exportTo(uri, pendingMode, password)
        }
    }

    private val chooseBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) inspectAndConfirmRestore(uri)
    }

    private val chooseBackupFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, flags)
                val previous = schedulePrefs().getString(ScheduledBackupWorker.KEY_FOLDER_URI, null)?.let { Uri.parse(it) }
                if (previous != null && previous != uri) {
                    runCatching { contentResolver.releasePersistableUriPermission(previous, flags) }
                }
                schedulePrefs().edit().putString(ScheduledBackupWorker.KEY_FOLDER_URI, uri.toString()).apply()
                refreshScheduleSummary()
                showStatus("Folder chosen.")
            }.onFailure { showStatus("Can’t use that folder. Pick another.") }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val root = MobileUi.vertical(this, 18)
        scroll.addView(root)
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        header.addView(MobileUi.iconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back") { finish() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@MobileBackupActivity, 6) })
        header.addView(MobileUi.text(this, "Backup & restore", 26f, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        root.addView(MobileUi.text(this,
            "Saves your sources with their logins, API keys (TMDB, OpenSubtitles, Gemini), settings, profiles, " +
                "favourites, watch history, Watch later, watched marks and parental controls. " +
                "Downloaded videos and recordings are not included.", 12.5f).apply { setTextColor(MobileUi.MUTED) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileBackupActivity, 6) })

        section(root, "BACK UP NOW")
        val now = group(root)
        now.addView(MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_lock, "Portable backup",
            "Password protected · restore on any device") { promptPortablePassword() })
        now.addView(MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_shield, "This-device backup",
            "No password · restores only on this device") { startExportPicker(FullBackupManager.Mode.DEVICE_ONLY, null) })

        section(root, "RESTORE")
        group(root).addView(MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_restart, "Restore a backup",
            "Merges with what’s already here") {
            Pickers.launch(this, chooseBackup, arrayOf("application/octet-stream", "application/zip", "application/x-zip-compressed", "*/*"))
        })

        section(root, "AUTOMATIC BACKUP")
        val auto = group(root)
        autoSwitch = android.widget.Switch(this).apply {
            MobileUi.styleSwitch(this)
        }
        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileBackupActivity, 4), MobileUi.dp(this@MobileBackupActivity, 8), 0, MobileUi.dp(this@MobileBackupActivity, 8))
            isClickable = true
            setOnClickListener { autoSwitch.isChecked = !autoSwitch.isChecked }
        }
        val switchTexts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        switchTexts.addView(MobileUi.text(this, "Automatic backups", 15f))
        scheduleSummary = MobileUi.text(this, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        switchTexts.addView(scheduleSummary)
        switchRow.addView(switchTexts, LinearLayout.LayoutParams(0, -2, 1f))
        switchRow.addView(autoSwitch)
        auto.addView(switchRow)
        autoSwitch.setOnCheckedChangeListener { _, checked ->
            if (updatingSwitch) return@setOnCheckedChangeListener
            if (checked) enableScheduledBackups() else {
                ScheduledBackupWorker.disable(this)
                showStatus("Automatic backups off. Existing files kept.")
            }
            refreshScheduleSummary()
        }
        folderRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_storage, "Folder", "Not chosen") { Pickers.launch(this, chooseBackupFolder, null) }
        auto.addView(folderRow)
        val freqRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_refresh, "How often", "…") { }
        frequencyButton = valueView(freqRow)
        freqRow.setOnClickListener { chooseBackupFrequency(freqRow) }
        auto.addView(freqRow)
        val keepRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_delete, "Keep", "…") { }
        retentionButton = valueView(keepRow)
        keepRow.setOnClickListener { chooseBackupRetention(keepRow) }
        auto.addView(keepRow)

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { visibility = View.GONE; isIndeterminate = true }
        root.addView(progress, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 4)).apply { topMargin = MobileUi.dp(this@MobileBackupActivity, 18) })
        status = MobileUi.text(this, "", 12.5f).apply { setTextColor(MobileUi.MUTED) }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileBackupActivity, 8) })
        actions = root
        refreshScheduleSummary()
    }

    private lateinit var autoSwitch: android.widget.Switch
    private lateinit var folderRow: LinearLayout
    private var updatingSwitch = false

    /**
     * The second line of a settingsRow (the value text). settingsRow leaves that line
     * out when the value is blank, so add it here if needed; reading a line that wasn't
     * there crashed this screen as soon as it opened.
     */
    private fun valueView(row: LinearLayout): TextView {
        val texts = row.getChildAt(1) as LinearLayout
        (texts.getChildAt(1) as? TextView)?.let { return it }
        return MobileUi.text(this, "", 12f).apply {
            setTextColor(MobileUi.MUTED); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(this)
        }
    }

    private fun section(root: LinearLayout, title: String) {
        root.addView(MobileUi.label(this, title), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileBackupActivity, 22); bottomMargin = MobileUi.dp(this@MobileBackupActivity, 4)
        })
    }

    private fun group(root: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = MobileUi.card(this@MobileBackupActivity, 16)
        setPadding(MobileUi.dp(this@MobileBackupActivity, 12), MobileUi.dp(this@MobileBackupActivity, 2), MobileUi.dp(this@MobileBackupActivity, 12), MobileUi.dp(this@MobileBackupActivity, 2))
        root.addView(this, LinearLayout.LayoutParams(-1, -2))
    }

    private fun schedulePrefs() = getSharedPreferences(ScheduledBackupWorker.PREFS, MODE_PRIVATE)

    private fun chooseBackupFrequency(anchor: View) {
        val values = listOf("Daily", "Weekly", "Monthly (every 30 days)")
        val keys = listOf("daily", "weekly", "monthly")
        val current = keys.indexOf(schedulePrefs().getString(ScheduledBackupWorker.KEY_FREQUENCY, "weekly")).coerceAtLeast(0)
        MobileDropdown.show(this, anchor, "Automatic backup frequency", values.mapIndexed { index, label ->
            MobileDropdown.Option(label, selected = index == current)
        }, maxWidthDp = 320) { which ->
            schedulePrefs().edit().putString(ScheduledBackupWorker.KEY_FREQUENCY, keys[which]).apply()
            refreshScheduleSummary()
        }
    }

    private fun chooseBackupRetention(anchor: View) {
        val values = listOf("Keep 3 backups", "Keep 5 backups", "Keep 10 backups", "Keep 20 backups")
        val counts = listOf(3, 5, 10, 20)
        val current = counts.indexOf(schedulePrefs().getInt(ScheduledBackupWorker.KEY_RETENTION, 5)).coerceAtLeast(0)
        MobileDropdown.show(this, anchor, "Backup retention", values.mapIndexed { index, label ->
            MobileDropdown.Option(label, selected = index == current)
        }, maxWidthDp = 320) { which ->
            schedulePrefs().edit().putInt(ScheduledBackupWorker.KEY_RETENTION, counts[which]).apply()
            refreshScheduleSummary()
        }
    }

    private fun enableScheduledBackups() {
        val prefs = schedulePrefs()
        val uri = prefs.getString(ScheduledBackupWorker.KEY_FOLDER_URI, null)?.let { Uri.parse(it) }
        if (uri == null) {
            showStatus("Choose a folder first."); refreshScheduleSummary()
            return
        }
        val hasPermission = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
        if (!hasPermission) {
            showStatus("Folder access expired. Choose it again."); refreshScheduleSummary()
            return
        }
        val frequency = prefs.getString(ScheduledBackupWorker.KEY_FREQUENCY, "weekly") ?: "weekly"
        val retention = prefs.getInt(ScheduledBackupWorker.KEY_RETENTION, 5)
        runCatching { ScheduledBackupWorker.configure(this, frequency, retention, uri) }
            .onSuccess { showStatus("Automatic backups on."); refreshScheduleSummary() }
            .onFailure { showStatus("Couldn’t turn on: ${safeError(it)}"); refreshScheduleSummary() }
    }

    private fun refreshScheduleSummary() {
        if (!::scheduleSummary.isInitialized) return
        val prefs = schedulePrefs()
        val enabled = prefs.getBoolean(ScheduledBackupWorker.KEY_ENABLED, false)
        val folder = prefs.getString(ScheduledBackupWorker.KEY_FOLDER_URI, null)
        val frequency = prefs.getString(ScheduledBackupWorker.KEY_FREQUENCY, "weekly") ?: "weekly"
        val retention = prefs.getInt(ScheduledBackupWorker.KEY_RETENTION, 5)
        val label = when (frequency) { "daily" -> "Daily"; "monthly" -> "Every 30 days"; else -> "Weekly" }
        if (::frequencyButton.isInitialized) frequencyButton.text = label
        if (::retentionButton.isInitialized) retentionButton.text = "Last $retention backups"
        if (::folderRow.isInitialized) valueView(folderRow).text = folder?.let { Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifBlank { null } ?: "Chosen" } ?: "Not chosen"
        if (::autoSwitch.isInitialized && autoSwitch.isChecked != enabled) { updatingSwitch = true; autoSwitch.isChecked = enabled; updatingSwitch = false }
        val last = prefs.getLong(ScheduledBackupWorker.KEY_LAST_SUCCESS, 0L)
        scheduleSummary.text = when {
            !enabled -> "Off"
            last > 0L -> "$label · last " + java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(last))
            else -> "$label · not run yet"
        }
    }

    private fun promptPortablePassword() {
        val password = MobileUi.input(this, "Backup password (12+ characters)", true)
        val confirm = MobileUi.input(this, "Confirm backup password", true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileBackupActivity, 20), MobileUi.dp(this@MobileBackupActivity, 6), MobileUi.dp(this@MobileBackupActivity, 20), 0)
            addView(password, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileBackupActivity, 48)))
            addView(confirm, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileBackupActivity, 48)).apply { topMargin = MobileUi.dp(this@MobileBackupActivity, 10) })
        }
        val dialog = AlertDialog.Builder(this).setTitle("Protect portable backup").setView(box)
            .setNegativeButton("Cancel", null).setPositiveButton("Choose backup location", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val first = password.text.toString()
                val second = confirm.text.toString()
                if (first.length < 12 || first != second) {
                    showStatus(if (first.length < 12) "Use at least 12 characters for the backup password." else "The passwords do not match.")
                    return@setOnClickListener
                }
                pendingPassword = first.toCharArray()
                dialog.dismiss()
                startExportPicker(FullBackupManager.Mode.PORTABLE, pendingPassword)
            }
        }
        dialog.show()
    }

    private fun startExportPicker(mode: FullBackupManager.Mode, password: CharArray?) {
        pendingMode = mode
        pendingPassword = password
        val timestamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
        val prefix = if (mode == FullBackupManager.Mode.PORTABLE) "iptv-player-portable" else "iptv-player-device"
        Pickers.launch(this, createBackup, "$prefix-$timestamp.iptvbackup")
    }

    private fun exportTo(uri: Uri, mode: FullBackupManager.Mode, password: CharArray?) {
        setBusy(true, "Creating encrypted backup…")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val output = contentResolver.openOutputStream(uri, "w") ?: error("Could not open the selected backup destination.")
                    CatalogDatabase(applicationContext).use { database ->
                        output.use { FullBackupManager.export(applicationContext, database, it, mode, password) { message -> runOnUiThread { showStatus(message) } } }
                    }
                }
            }
            password?.fill('\u0000')
            if (result.isFailure) runCatching { contentResolver.delete(uri, null, null) }
            setBusy(false, if (result.isSuccess) "Backup saved." else "Backup failed; the incomplete file was removed where the selected provider permits it. ${safeError(result.exceptionOrNull())}")
        }
    }

    private fun inspectAndConfirmRestore(uri: Uri) {
        val detected = runCatching {
            contentResolver.openInputStream(uri)?.use { FullBackupManager.inspectMode(it) } ?: error("Could not open backup file.")
        }.getOrElse {
            showStatus("Could not identify backup: ${safeError(it)}")
            return
        }
        if (detected == FullBackupManager.Mode.PORTABLE) promptRestorePassword(uri) else confirmRestore(uri, null)
    }

    private fun promptRestorePassword(uri: Uri) {
        val password = MobileUi.input(this, "Portable backup password", true)
        val dialog = AlertDialog.Builder(this).setTitle("Unlock portable backup").setView(password)
            .setNegativeButton("Cancel", null).setPositiveButton("Continue", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val chars = password.text.toString().toCharArray()
                if (chars.size < 12) {
                    showStatus("The password must be at least 12 characters.")
                    chars.fill('\u0000')
                    return@setOnClickListener
                }
                dialog.dismiss()
                confirmRestore(uri, chars)
            }
        }
        dialog.show()
    }

    private fun confirmRestore(uri: Uri, password: CharArray?) {
        AlertDialog.Builder(this)
            .setTitle("Merge backup into this app?")
            .setMessage("Your current data is kept; missing items are added. The file is checked before anything changes.")
            .setNegativeButton("Cancel") { _, _ -> password?.fill('\u0000') }
            .setPositiveButton("Restore and merge") { _, _ -> restoreFrom(uri, password) }
            .show()
    }

    private fun restoreFrom(uri: Uri, password: CharArray?) {
        setBusy(true, "Checking and merging backup…")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val input = contentResolver.openInputStream(uri) ?: error("Could not open the backup file.")
                    CatalogDatabase(applicationContext).use { database ->
                        input.use { FullBackupManager.restore(applicationContext, database, it, password) { message -> runOnUiThread { showStatus(message) } } }
                    }
                }
            }
            password?.fill('\u0000')
            setBusy(false, result.fold(
                {
                    val base = "Restored · ${it.sourcesAdded} new, ${it.sourcesMatched} matched sources. Reopen the app."
                    if (it.warnings.isEmpty()) base else base + " Warnings: " + it.warnings.joinToString("; ")
                },
                { "Restore failed; the database merge was rolled back. ${safeError(it)}" }
            ))
        }
    }

    private fun setBusy(busy: Boolean, message: String) {
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        showStatus(message)
        actions.alpha = if (busy) 0.55f else 1f
        actions.setEnabledRecursively(!busy)
    }

    private fun View.setEnabledRecursively(enabled: Boolean) {
        isEnabled = enabled
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).setEnabledRecursively(enabled)
        }
    }

    override fun onDestroy() {
        pendingPassword?.fill('\u0000')
        pendingPassword = null
        super.onDestroy()
    }

    private fun showStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun safeError(error: Throwable?): String {
        val text = error?.cause?.message ?: error?.message ?: "Unknown error"
        return text.take(220).replace(Regex("(?i)(password|token|mac|username)=\\S+"), "$1=[redacted]")
    }
}
