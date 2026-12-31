package com.techgorb.iptv.nativeapp.ui

import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Add/edit source screen for phones. M3U supports remote URLs and Android document URIs. */
class MobileSourceActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var name: EditText
    private lateinit var server: EditText
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var mac: EditText
    private lateinit var type: TextView
    private lateinit var mode: TextView
    // Source setup follows the prototype's type -> details -> real import flow.
    // The local-file choice reuses the M3U model but opens Android's document picker.
    private var selectedTypeIndex = 2
    private var selectedOptionIndex = 0
    private var selectedModeIndex = 0
    private var requestLocalM3uPicker = false
    private lateinit var status: TextView
    private lateinit var saveButton: TextView
    private lateinit var saveOnlyButton: TextView
    private lateinit var chooseFileButton: TextView
    private val fieldGroups = mutableMapOf<View, View>()
    private var editing: Source? = null
    private var busy = false
    private val types = listOf(SourceType.M3U, SourceType.XTREAM, SourceType.STALKER)

    private val filePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            // Keep AUREA's own copy: many file apps (Downloads, Drive, WhatsApp, file managers)
            // don't allow long-term access, so refreshing later used to fail.
            Toast.makeText(this, "Reading playlist file…", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val displayName = runCatching {
                    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Imported playlist"
                val copied = withContext(Dispatchers.IO) {
                    runCatching {
                        val dir = java.io.File(filesDir, "playlists").apply { mkdirs() }
                        val target = java.io.File(dir, "playlist_${System.currentTimeMillis()}.m3u")
                        contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                            ?: error("unreadable")
                        if (target.length() == 0L) { target.delete(); error("empty") }
                        target
                    }.getOrNull()
                }
                if (copied == null) {
                    Toast.makeText(this@MobileSourceActivity, "That file couldn't be read. Choose it again or use a playlist link.", Toast.LENGTH_LONG).show()
                    com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobileSourceActivity, "SOURCE", "LOCAL_PLAYLIST_COPY_FAILED")
                    return@launch
                }
                server.setText(android.net.Uri.fromFile(copied).toString())
                if (name.text.isNullOrBlank()) name.setText(displayName.substringBeforeLast('.').ifBlank { "Imported playlist" })
                Toast.makeText(this@MobileSourceActivity, "Playlist file ready (${copied.length() / 1024} KB)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        val id = intent.getLongExtra("sourceId", -1L)
        if (id > 0) editing = db.source(id)
        if (savedInstanceState != null) {
            selectedTypeIndex = savedInstanceState.getInt("source_type_index", selectedTypeIndex)
            selectedOptionIndex = savedInstanceState.getInt("source_option_index", selectedOptionIndex)
            requestLocalM3uPicker = savedInstanceState.getBoolean("request_local_m3u_picker", false)
        }
        if (editing == null && savedInstanceState?.getBoolean("source_type_chosen", false) != true) {
            buildSourceTypeScreen()
        } else {
            buildScreen()
            editing?.let(::populate)
            if (requestLocalM3uPicker) {
                requestLocalM3uPicker = false
                chooseFileButton.post { launchLocalM3uPicker() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("source_type_index", selectedTypeIndex)
        outState.putInt("source_option_index", selectedOptionIndex)
        outState.putBoolean("request_local_m3u_picker", requestLocalM3uPicker)
        outState.putBoolean("source_type_chosen", typeDetailsShown)
        super.onSaveInstanceState(outState)
    }

    private var typeDetailsShown = false

    private fun buildSourceTypeScreen() {
        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val root = MobileUi.vertical(this, 20)
        TvFocus.centredForm(root)
        scroll.addView(root)
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
        }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        TvSidePanel.wrap(this, dim = false)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        header.addView(MobileUi.iconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back") { finish() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)))
        val isFirst = runCatching { db.sources().isEmpty() }.getOrDefault(true)
        header.addView(MobileUi.text(this, if (isFirst) "Add your first source" else "Add source", 22f, true),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = MobileUi.dp(this@MobileSourceActivity, 8) })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = MobileUi.dp(this@MobileSourceActivity, 16) })

        data class SourceOption(val typeIndex: Int, val title: String, val detail: String, val badge: String, val localFile: Boolean = false)
        val options = listOfNotNull(
            // TV: let the phone send its sources instead of typing them with the remote.
            SourceOption(-1, "From your phone", "Scan a code with Aurea on your phone. It sends your sources and logins", "PHONE")
                .takeIf { TvFocus.isTv(this) },
            SourceOption(2, "Stalker Portal / MAG", "Connect with the portal address and registered MAC address", "TV"),
            SourceOption(1, "Xtream Codes", "Connect with your server URL, username and password", "XC"),
            SourceOption(0, "M3U playlist", "Use a remote playlist URL", "M3U"),
            SourceOption(0, "Local playlist file", "Choose an M3U playlist stored on this device", "FILE", true)
        )
        val choices = ArrayList<LinearLayout>()
        options.forEachIndexed { index, option ->
            val isLocalFileChoice = option.localFile
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(this@MobileSourceActivity, 13), MobileUi.dp(this@MobileSourceActivity, 13),
                    MobileUi.dp(this@MobileSourceActivity, 13), MobileUi.dp(this@MobileSourceActivity, 13))
                background = GradientDrawable().apply {
                    setColor(MobileUi.PANEL)
                    cornerRadius = MobileUi.dp(this@MobileSourceActivity, 14).toFloat()
                    setStroke(MobileUi.dp(this@MobileSourceActivity, 1), MobileUi.STROKE)
                }
                isClickable = true
                isFocusable = true
                contentDescription = option.title   // read out (and found) by its name, not its badge
                setOnClickListener {
                    if (option.typeIndex < 0) {
                        SourceTransferScreens.showReceive(this@MobileSourceActivity) { finish() }
                        return@setOnClickListener
                    }
                    // One tap opens the matching form (no separate Continue step).
                    selectedTypeIndex = option.typeIndex
                    selectedOptionIndex = index
                    requestLocalM3uPicker = isLocalFileChoice
                    typeDetailsShown = true
                    buildScreen()
                    if (requestLocalM3uPicker) {
                        requestLocalM3uPicker = false
                        chooseFileButton.post { launchLocalM3uPicker() }
                    }
                }
            }
            row.addView(MobileUi.text(this, option.badge, 11f, true).apply {
                gravity = android.view.Gravity.CENTER
                setTextColor(MobileUi.ACCENT_STRONG)
                background = GradientDrawable().apply {
                    setColor(MobileUi.PANEL_ALT)
                    cornerRadius = MobileUi.dp(this@MobileSourceActivity, 9).toFloat()
                }
            }, LinearLayout.LayoutParams(MobileUi.dp(this, 48), MobileUi.dp(this, 43)).apply {
                marginEnd = MobileUi.dp(this@MobileSourceActivity, 12)
            })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(MobileUi.text(this, option.title, 14f, true))
            copy.addView(MobileUi.text(this, option.detail, 11f).apply {
                setTextColor(MobileUi.MUTED)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 3) })
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(MobileUi.text(this, "›", 22f).apply { setTextColor(MobileUi.SUBTLE) },
                LinearLayout.LayoutParams(MobileUi.dp(this, 24), -2))
            choices.add(row)
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = MobileUi.dp(this@MobileSourceActivity, 8)
            })
        }
    }

    private fun launchLocalM3uPicker() {
        Pickers.launch(this, filePicker, arrayOf(
            "application/vnd.apple.mpegurl", "application/x-mpegURL", "audio/x-mpegurl",
            "audio/mpegurl", "text/plain", "application/octet-stream", "*/*"
        ))
    }

    private fun buildScreen() {
        typeDetailsShown = true
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val root = MobileUi.vertical(this, 20)
        TvFocus.centredForm(root)
        scroll.addView(root)
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
        }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        TvSidePanel.wrap(this, dim = false)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val backButton = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back", paddingDp = 11) {
            if (editing == null) { typeDetailsShown = false; requestLocalM3uPicker = false; buildSourceTypeScreen() }
            else finish()
        }
        header.addView(backButton, LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)))
        header.addView(MobileUi.label(this, "Connections"), LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = MobileUi.dp(this@MobileSourceActivity, 11)
        })
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        root.addView(MobileUi.text(this, if (editing == null) "Add a source" else "Edit source", 28f, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 14) })

        type = MobileUi.button(this, sourceTypeLabel()) { showSourceTypeMenu() }.apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileSourceActivity, 14), 0, MobileUi.dp(this@MobileSourceActivity, 14), 0)
        }
        addField(root, "Connection type", type)
        name = MobileUi.input(this, "e.g. My IPTV")
        addField(root, "Source name", name)
        server = MobileUi.input(this, "https://provider.example/playlist.m3u").apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
        }
        addField(root, "Playlist URL or portal address", server)
        chooseFileButton = MobileUi.button(this, "Choose local M3U file") { launchLocalM3uPicker() }
        root.addView(chooseFileButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply {
            topMargin = MobileUi.dp(this@MobileSourceActivity, 8)
        })

        username = MobileUi.input(this, "Username")
        addField(root, "Xtream username", username)
        password = MobileUi.input(this, "Password", true)
        addField(root, "Xtream password", password)
        mac = MobileUi.input(this, "00:1A:79:XX:XX:XX")
        addField(root, "Stalker MAC address (pre-filled for this device, you can change it)", mac)

        mode = MobileUi.button(this, m3uModeLabel()) { showM3uModeMenu() }.apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileSourceActivity, 14), 0, MobileUi.dp(this@MobileSourceActivity, 14), 0)
        }
        addField(root, "M3U content type", mode)


        // While saving or importing: a moving bar and the step it is on, in plain sight (a dimmed
        // button and a small grey line looked as if nothing was happening).
        busyBar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
            visibility = View.GONE
        }
        root.addView(busyBar, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 6)).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 14) })
        status = MobileUi.text(this, "", 13f).apply { setTextColor(MobileUi.MUTED) }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 10) })
        saveButton = MobileUi.primaryButton(this, if (editing == null) "Save and import library" else "Save and refresh library") { saveAndScan() }
        root.addView(saveButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 15) })
        saveOnlyButton = MobileUi.button(this, "Save without importing") { saveOnly() }
        root.addView(saveOnlyButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 8) })

        updateVisibility()
    }


    private fun sourceTypeLabel(): String = listOf("M3U playlist", "Xtream Codes", "Stalker portal").getOrElse(selectedTypeIndex) { "M3U playlist" } + "  ▾"

    private fun m3uModeLabel(): String = listOf("Auto detect", "Live TV only", "VOD only").getOrElse(selectedModeIndex) { "Auto detect" } + "  ▾"

    private fun showSourceTypeMenu() {
        val labels = listOf("M3U playlist", "Xtream Codes", "Stalker portal")
        MobileDropdown.show(this, type, "Connection type", labels.mapIndexed { i, label ->
            MobileDropdown.Option(label, selected = i == selectedTypeIndex)
        }, maxWidthDp = 320) { index ->
            selectedTypeIndex = index.coerceIn(types.indices)
            type.text = sourceTypeLabel()
            updateVisibility()
        }
    }

    private fun showM3uModeMenu() {
        val labels = listOf("Auto detect", "Live TV only", "VOD only")
        MobileDropdown.show(this, mode, "M3U content type", labels.mapIndexed { i, label ->
            MobileDropdown.Option(label, selected = i == selectedModeIndex)
        }, maxWidthDp = 320) { index ->
            selectedModeIndex = index.coerceIn(labels.indices)
            mode.text = m3uModeLabel()
        }
    }

    private fun addField(parent: LinearLayout, title: String, field: View) {
        val group = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        group.addView(MobileUi.label(this, title), LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 15) })
        group.addView(field, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileSourceActivity, 6) })
        parent.addView(group, LinearLayout.LayoutParams(-1, -2))
        fieldGroups[field] = group
    }

    private fun updateVisibility() {
        if (!::username.isInitialized) return
        val selected = types.getOrNull(selectedTypeIndex) ?: SourceType.M3U
        fun show(field: View, visible: Boolean) {
            field.visibility = if (visible) View.VISIBLE else View.GONE
            fieldGroups[field]?.visibility = if (visible) View.VISIBLE else View.GONE
        }
        show(username, selected == SourceType.XTREAM)
        show(password, selected == SourceType.XTREAM)
        show(mac, selected == SourceType.STALKER)
        if (selected == SourceType.STALKER && mac.text.isNullOrBlank())
            mac.setText(com.techgorb.iptv.nativeapp.data.MacAddress.deviceDefault(this))
        show(mode, selected == SourceType.M3U)
        chooseFileButton.visibility = if (selected == SourceType.M3U) View.VISIBLE else View.GONE
        if (selected != SourceType.M3U) server.hint = "https://provider.example"
        else server.hint = "M3U link or file"
    }

    private fun populate(source: Source) {
        name.setText(source.name)
        server.setText(source.server)
        username.setText(source.username)
        password.setText(source.password)
        mac.setText(source.mac)
        selectedTypeIndex = types.indexOf(source.type).coerceAtLeast(0)
        selectedModeIndex = when (source.m3uMode) { "live" -> 1; "vod" -> 2; else -> 0 }
        type.text = sourceTypeLabel()
        mode.text = m3uModeLabel()
        updateVisibility()
    }

    private fun buildSource(): Source? {
        val selectedType = types.getOrNull(selectedTypeIndex) ?: SourceType.M3U
        val endpoint = server.text.toString().trim()
        val isLocalM3u = selectedType == SourceType.M3U && com.techgorb.iptv.nativeapp.provider.PlaylistUrls.isLocalFile(endpoint)
        val parsedM3u = if (selectedType == SourceType.M3U && !isLocalM3u) PlaylistUrls.parse(endpoint) else null
        val parsedEndpoint = parsedM3u?.url ?: endpoint
        val embeddedXtreamCredentials = if (selectedType == SourceType.XTREAM)
            com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer.xtreamCredentials(endpoint) else "" to ""
        val xtreamUsername = username.text.toString().trim().ifBlank { embeddedXtreamCredentials.first }
        val xtreamPassword = password.text.toString().ifBlank { embeddedXtreamCredentials.second }
        val normalizedServer = when {
            isLocalM3u -> endpoint
            selectedType == SourceType.XTREAM -> com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer.normalizeXtreamServer(endpoint)
            selectedType == SourceType.M3U -> PlaylistUrls.normalizeM3uEndpoint(endpoint)
            else -> Network.normalize(endpoint)
        }
        if (parsedEndpoint.isBlank() || (!isLocalM3u && !Network.validHttp(Network.normalize(parsedEndpoint)))) {
            toast("Enter an address starting with http:// or https://")
            return null
        }
        if (selectedType == SourceType.XTREAM && (xtreamUsername.isBlank() || xtreamPassword.isBlank())) {
            toast("Enter username and password")
            return null
        }
        val normalizedMac = if (selectedType == SourceType.STALKER) MacAddress.normalize(mac.text.toString()) else null
        if (selectedType == SourceType.STALKER && normalizedMac == null) {
            toast("Enter the registered Stalker MAC address")
            return null
        }
        val modeValue = when (selectedModeIndex) { 1 -> "live"; 2 -> "vod"; else -> "auto" }
        return Source(
            id = editing?.id ?: 0L,
            name = name.text.toString().trim().ifBlank { selectedType.name },
            type = selectedType,
            server = if (isLocalM3u) endpoint else Network.normalize(normalizedServer),
            username = xtreamUsername,
            password = xtreamPassword,
            mac = normalizedMac.orEmpty(),
            m3uMode = modeValue,
            followRedirects = true,
            // Most IPTV panels serve API/media over plain HTTP and redirect HTTPS
            // portals to HTTP CDN hosts (confirmed by the reference captures).
            // Allow it like other IPTV players so playback/download never fail on scheme.
            allowInsecureHttp = !isLocalM3u
        )
    }

    /** A newly saved source must enter the browser selection even when a previous
     * explicit source filter exists. Existing user-disabled sources are not changed. */
    private suspend fun activateNewSource(sourceId: Long) {
        val savedSources = withContext(Dispatchers.IO) { db.sources() }
        SourceSelection.setEnabled(this@MobileSourceActivity, savedSources, sourceId, true)
        getSharedPreferences("native_tv_sources", MODE_PRIVATE).edit()
            .putLong("active_source_id", sourceId).apply()
    }

    private fun saveOnly() {
        if (busy) return
        val source = buildSource() ?: return
        val isNewSource = editing == null
        setBusy(true, "Saving…")
        status.text = "Saving source…"
        lifecycleScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    if (editing != null) { db.updateSource(source); source.id } else db.saveSource(source)
                }
                if (isNewSource) activateNewSource(id)
                else getSharedPreferences("native_tv_sources", MODE_PRIVATE).edit().putLong("active_source_id", id).apply()
                com.techgorb.iptv.nativeapp.data.AppLog.refreshSecrets()
                com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobileSourceActivity, "SOURCE",
                    if (isNewSource) "SOURCE_ADDED" else "SOURCE_EDITED", "type=${source.type.name} server=${source.server}")
                Toast.makeText(this@MobileSourceActivity, "Source saved", Toast.LENGTH_SHORT).show()
                finish()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                status.text = "Could not save this source. Check the entered details."
                setBusy(false)
            }
        }
    }

    private fun saveAndScan() {
        if (busy) return
        val source = buildSource() ?: return
        val originalSource = editing
        val wasEditing = originalSource != null
        setBusy(true)
        status.text = "Saving source and preparing the library…"
        lifecycleScope.launch {
            var newlyCreatedSourceId = -1L
            var importPhase = "save_source"
            try {
                val id = withContext(Dispatchers.IO) {
                    if (editing != null) {
                        db.updateSource(source)
                        source.id
                    } else {
                        db.saveSource(source).also { newlyCreatedSourceId = it }
                    }
                }
                val saved = source.copy(id = id)
                editing = saved
                com.techgorb.iptv.nativeapp.data.AppLog.refreshSecrets()
                com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobileSourceActivity, "SOURCE",
                    if (wasEditing) "SOURCE_EDITED" else "SOURCE_ADDED", "type=${saved.type.name} server=${saved.server}")
                importPhase = "usage_guard"
                val usageGuard = com.techgorb.iptv.nativeapp.usage.UsageLedger(
                    com.techgorb.iptv.nativeapp.usage.SharedPreferencesUsageStore(this@MobileSourceActivity)
                )
                if (usageGuard.backgroundOperationsPaused(id)) {
                    if (newlyCreatedSourceId > 0L) activateNewSource(id)
                    else getSharedPreferences("native_tv_sources", MODE_PRIVATE).edit()
                        .putLong("active_source_id", id).apply()
                    status.text = "Saved. Refresh paused: data limit reached."
                    Toast.makeText(this@MobileSourceActivity, "Source saved; refresh resumes after the next budget reset.", Toast.LENGTH_LONG).show()
                    setBusy(false)
                    finish()
                    return@launch
                }
                val repository = CatalogRepository(db)
                importPhase = "catalogue_scan"
                com.techgorb.iptv.nativeapp.ui.PlaybackDiagnostics.record(
                    this@MobileSourceActivity, "SOURCE_CATALOG_SCAN_STARTED", saved.type.name, "CATALOG", 0L, 0L,
                    note = "sourceId=$id phase=$importPhase"
                )
                val count = repository.scan(saved) { message ->
                    withContext(Dispatchers.Main) { status.text = message }
                }
                if (saved.type == SourceType.STALKER) {
                    importPhase = "stalker_vod_discovery"
                    // A source edit can change the authenticated portal/catalogue.
                    // Re-probe metadata while retaining the previous playable rows.
                    if (wasEditing) withContext(Dispatchers.IO) {
                        db.invalidateStalkerVodVerification(id)
                    }
                    status.text = "$count channels · loading movie & series categories…"
                    // TiviMate-style: categories only. Titles load when a category is opened.
                    repository.quickStalkerSetup(saved)
                    val detail = withContext(Dispatchers.IO) { com.techgorb.iptv.nativeapp.data.SourceCounts.summary(db, saved) }
                    status.text = "$detail."
                    Toast.makeText(this@MobileSourceActivity, detail, Toast.LENGTH_LONG).show()
                } else {
                    importPhase = "catalogue_counts"
                    val localCounts = withContext(Dispatchers.IO) {
                        Triple(db.countBrowseTitles(id,Kind.LIVE),
                            db.countBrowseTitles(id,Kind.MOVIE),
                            db.countBrowseTitles(id,Kind.SERIES))
                    }
                    val detail = "Live ${localCounts.first} · Movies ${localCounts.second} · Series ${localCounts.third}"
                    status.text = detail
                    Toast.makeText(this@MobileSourceActivity, detail, Toast.LENGTH_LONG).show()
                }
                importPhase = "activate_source"
                if (newlyCreatedSourceId > 0L) {
                    activateNewSource(id)
                } else {
                    getSharedPreferences("native_tv_sources", MODE_PRIVATE).let { prefs ->
                        prefs.edit().putLong("active_source_id", id)
                            .putLong("catalog_revision", prefs.getLong("catalog_revision", 0L) + 1L).apply()
                    }
                }
                com.techgorb.iptv.nativeapp.ui.PlaybackDiagnostics.record(
                    this@MobileSourceActivity, "SOURCE_CATALOG_SCAN_COMPLETED", saved.type.name, "CATALOG", 0L, 0L,
                    note = "sourceId=$id importedRows=$count"
                )
                setBusy(false)
                finish()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                // Saving a source and importing its catalogue are separate operations.
                // A scan failure must not erase valid connection details or make the
                // user re-enter credentials. Keep the source selected and let the user
                // retry the import from this screen or Connections. The repository
                // aborts its staged rows on scan failure, preserving prior committed data.
                if (newlyCreatedSourceId > 0L) {
                    editing = source.copy(id = newlyCreatedSourceId)
                    try {
                        activateNewSource(newlyCreatedSourceId)
                    } catch (selectionError: Exception) {
                        if (selectionError is kotlinx.coroutines.CancellationException) throw selectionError
                    }
                    saveButton.text = "Retry catalogue import"
                } else if (wasEditing && originalSource != null) {
                    // Source edits are attempted before the staged refresh so provider
                    // requests can use the new settings. If that refresh fails, restore
                    // the previous connection instead of leaving a broken endpoint saved.
                    withContext(Dispatchers.IO) {
                        runCatching { db.updateSource(originalSource) }
                    }
                    editing = originalSource
                }
                val reason = UserError.text(error, "the provider didn't answer as expected")
                com.techgorb.iptv.nativeapp.ui.PlaybackDiagnostics.record(
                    this@MobileSourceActivity, "SOURCE_CATALOG_SCAN_FAILED", source.type.name, "CATALOG", 0L, 0L,
                    error = error, note = "sourceId=${if (newlyCreatedSourceId > 0L) newlyCreatedSourceId else source.id} phase=$importPhase message=${error.message.orEmpty()}"
                )
                val failureMessage = when {
                    newlyCreatedSourceId > 0L ->
                        "Saved, but loading failed: $reason"
                    wasEditing ->
                        "Refresh failed: $reason. Library kept."
                    else ->
                        "Couldn’t connect: $reason"
                }
                status.text = failureMessage
                Toast.makeText(this@MobileSourceActivity, failureMessage, Toast.LENGTH_LONG).show()
                setBusy(false)
            }
        }
    }

    private var busyBar: android.widget.ProgressBar? = null
    private var idleSaveLabel: CharSequence? = null
    private var busyLabel = ""

    private fun setBusy(value: Boolean, label: String = "Importing library…") {
        busy = value
        saveButton.isEnabled = !value
        saveButton.alpha = if (value) 0.55f else 1f
        busyBar?.visibility = if (value) View.VISIBLE else View.GONE
        status.textSize = if (value) 15f else 13f
        status.setTextColor(if (value) android.graphics.Color.WHITE else MobileUi.MUTED)
        if (value) { if (idleSaveLabel == null) idleSaveLabel = saveButton.text; saveButton.text = label; busyLabel = label }
        else idleSaveLabel?.let { if (saveButton.text == busyLabel) saveButton.text = it; idleSaveLabel = null }
        if (::saveOnlyButton.isInitialized) {
            saveOnlyButton.isEnabled = !value
            saveOnlyButton.alpha = if (value) 0.55f else 1f
        }
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
