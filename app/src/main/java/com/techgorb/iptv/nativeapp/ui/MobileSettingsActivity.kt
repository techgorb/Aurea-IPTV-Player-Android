package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import android.widget.Switch
import android.widget.CompoundButton
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.OpenSubtitlesClient
import com.techgorb.iptv.nativeapp.data.FeaturePreferences
import com.techgorb.iptv.nativeapp.data.ProfileStore
import com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference
import android.text.InputType
import android.widget.Toast
import android.widget.SeekBar
import android.widget.TextView
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.lifecycle.lifecycleScope
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AlertDialog

/** Phone-first settings using the same design primitives as setup, library and playback. */
@OptIn(UnstableApi::class)
class MobileSettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { setBackgroundColor(MobileUi.BG); isFillViewport = true }
        val pageStack = MobileUi.vertical(this, 0)
        val homePage = MobileUi.vertical(this, if (TvFocus.isTvContextPublic(this)) 32 else 18)   // TV: away from the screen edges
        pageStack.addView(homePage, LinearLayout.LayoutParams(-1, -2))
        scroll.addView(pageStack)
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        shell.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Settings")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        TvSidePanel.wrap(this, dim = false)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)

        val pageHosts = ArrayList<LinearLayout>()
        // TV: the settings list row that opened the page, selected again on the way back.
        var openedFrom: android.view.View? = null
        val tv = TvFocus.isTvContextPublic(this)
        fun showHome() {
            pageHosts.forEach { it.visibility = android.view.View.GONE }
            homePage.visibility = android.view.View.VISIBLE
            val back = openedFrom
            if (tv && back != null) { back.requestFocus(); scroll.post { val r = android.graphics.Rect(); back.getDrawingRect(r); back.requestRectangleOnScreen(r, true) } }
            else scroll.scrollTo(0, 0)
        }
        // Back from a settings page returns to the settings list (one step), not out of Settings.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!intent.hasExtra("category") && homePage.visibility != android.view.View.VISIBLE) { showHome(); return }
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
        fun createCategoryPage(title: String, description: String): Pair<LinearLayout, LinearLayout> {
            val host = MobileUi.vertical(this, if (TvFocus.isTvContextPublic(this)) 32 else 16).apply { visibility = android.view.View.GONE }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            header.addView(MobileUi.iconButton(this, R.drawable.ic_ui_back, "Back") {
                if (intent.hasExtra("category")) finish() else showHome()
            }, LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)))
            header.addView(MobileUi.text(this, title, 21f, true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = MobileUi.dp(this@MobileSettingsActivity, 10) })
            host.addView(header)
            if (description.isNotBlank()) host.addView(MobileUi.text(this, description, 12.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = MobileUi.dp(this@MobileSettingsActivity, 4)
                bottomMargin = MobileUi.dp(this@MobileSettingsActivity, 8)
            })
            val content = MobileUi.vertical(this, 12)
            host.addView(content, LinearLayout.LayoutParams(-1, -2))
            pageStack.addView(host, LinearLayout.LayoutParams(-1, -2))
            pageHosts.add(host)
            return host to content
        }
        val reopenFocus = intent.getIntExtra("reopenFocus", -1).also { intent.removeExtra("reopenFocus") }
        var reopenFocusLeft = reopenFocus
        fun openCategory(host: LinearLayout) {
            homePage.visibility = android.view.View.GONE
            pageHosts.forEach { it.visibility = if (it === host) android.view.View.VISIBLE else android.view.View.GONE }
            // TV: the selection goes into the page (its first option, or the one it was on
            // before a redraw), never left on the hidden list where it jumped about.
            if (tv) {
                (window.decorView.findFocus() ?: currentFocus)?.let { if (it !== host) host.requestFocus() }
                scroll.post {
                    val items = host.getFocusables(android.view.View.FOCUS_DOWN)
                    val wanted = reopenFocusLeft.also { reopenFocusLeft = -1 }
                    val target = if (wanted >= 0) items.getOrNull(wanted.coerceAtMost(items.size - 1)) else items.getOrNull(1) ?: items.firstOrNull()
                    if (target != null) {
                        target.requestFocus()
                        if (wanted < 0) scroll.scrollTo(0, 0)
                    }
                }
            } else scroll.smoothScrollTo(0, 0)
        }
        fun addCategoryRow(icon: String, title: String, summary: String, host: LinearLayout) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                // TV: room inside the row so the selection outline never sits on the icon or text.
                val side = if (TvFocus.isTvContextPublic(this@MobileSettingsActivity)) MobileUi.dp(this@MobileSettingsActivity, 16) else 0
                val v = MobileUi.dp(this@MobileSettingsActivity, if (side > 0) 16 else 12)
                setPadding(side, v, side, v)
                isClickable = true
                isFocusable = true
                foreground = MobileUi.touchForeground(this@MobileSettingsActivity)
                setOnClickListener { openedFrom = this; openCategory(host) }
            }
            val glyph = MobileUi.text(this, icon, 19f, true).apply {
                gravity = android.view.Gravity.CENTER
                setTextColor(MobileUi.ACCENT_STRONG)
                background = GradientDrawable().apply {
                    setColor(MobileUi.ACCENT_SOFT)
                    cornerRadius = MobileUi.dp(this@MobileSettingsActivity, 11).toFloat()
                }
            }
            row.addView(glyph, LinearLayout.LayoutParams(MobileUi.dp(this, 40), MobileUi.dp(this, 40)).apply {
                marginEnd = MobileUi.dp(this@MobileSettingsActivity, 13)
            })
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(MobileUi.text(this, title, 14f, true).apply { setTextColor(MobileUi.TEXT) })
            labels.addView(MobileUi.text(this, summary, 11f).apply {
                setTextColor(MobileUi.MUTED)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 3) })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(MobileUi.text(this, "›", 21f).apply {
                setTextColor(MobileUi.SUBTLE)
                gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(MobileUi.dp(this, 28), -1))
            homePage.addView(row, LinearLayout.LayoutParams(-1, -2))
            homePage.addView(View(this).apply { setBackgroundColor(MobileUi.STROKE) },
                LinearLayout.LayoutParams(-1, MobileUi.dp(this, 1)))
        }

        homePage.addView(MobileUi.text(this, "Make it yours", 10f, true).apply {
            setTextColor(MobileUi.ACCENT)
            letterSpacing = 0.16f
        })
        homePage.addView(MobileUi.text(this, "Settings", 26f, true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 5) })
        homePage.addView(MobileUi.text(this, "Manage connections, playback, library, downloads and privacy.", 12f).apply {
            setTextColor(MobileUi.MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 5)
            bottomMargin = MobileUi.dp(this@MobileSettingsActivity, 18)
        })

        val storage = createCategoryPage("Downloads & data", "")
        val library = createCategoryPage("Movie info (TMDB)", "")
        val subtitles = createCategoryPage("Subtitles", "")
        val playback = createCategoryPage("Playback", "")
        val privacy = createCategoryPage("Privacy & profiles", "")

        addCategoryRow("⇩", "Downloads & storage", "Offline queue · data limits · storage", storage.first)
        addCategoryRow("▧", "Library & artwork", "Metadata lookups · TMDB key", library.first)
        addCategoryRow("CC", "Subtitles", "Auto subtitles · language · look · OpenSubtitles", subtitles.first)
        addCategoryRow("▶\uFE0E", "Playback", if (TvFocus.isTvContextPublic(this)) "Series · channels · player · decoder" else "Background play · automatic playback", playback.first)
        addCategoryRow("◈", "Security & privacy", "App lock · hidden content", privacy.first)

        storage.first.tag = "downloads"; library.first.tag = "library"; subtitles.first.tag = "subtitles"
        playback.first.tag = "playback"; privacy.first.tag = "privacy"
        // Opened from the Settings hub: jump straight into the requested page. After a change
        // that redraws Settings (a key saved or removed), back to the page and place it was on.
        val reopen = intent.getStringExtra("reopenCategory")
        intent.removeExtra("reopenCategory")
        val reopenScroll = intent.getIntExtra("reopenScroll", 0)
        intent.removeExtra("reopenScroll")
        if (reopenScroll > 0) scroll.post { scroll.scrollTo(0, reopenScroll) }
        when (intent.getStringExtra("category") ?: reopen) {
            "downloads" -> openCategory(storage.first)
            "library" -> openCategory(library.first)
            "subtitles" -> openCategory(subtitles.first)
            "playback" -> openCategory(playback.first)
            "privacy" -> openCategory(privacy.first)
        }

        var page: LinearLayout = storage.second
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_download, "Downloads", "Queue, progress, recordings") { startActivity(Intent(this, DownloadsActivity::class.java)) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_tune, "Data usage limits") { startActivity(Intent(this, MobileUsageActivity::class.java)) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_storage, "Storage used", "Downloads · TV guide · artwork · catalogue") { showStorageUsage() })

        section(page, "LOW DATA MODE")
        addFeatureSwitch(page, "Low data mode",
            "Saves mobile data: plays video at about 480p with a smaller buffer, loads smaller posters, " +
                "and pauses background portal look-ups that fill TMDB home rows and recommendations. " +
                "Searches you start still run.",
            { FeaturePreferences.lowDataMode(it) }, { c, v -> FeaturePreferences.setLowDataMode(c, v) })
        // TV: phone-only choices (mobile data, charging, picture-in-picture) are not offered.
        val tvUi = TvFocus.isTvContextPublic(this)
        if (!tvUi) addFeatureSwitch(page, "Only on mobile data",
            "When on, low data mode switches itself off on Wi-Fi.",
            { FeaturePreferences.lowDataOnlyOnMobile(it) }, { c, v -> FeaturePreferences.setLowDataOnlyOnMobile(c, v) })

        section(page, "SMART DOWNLOADS")
        addFeatureSwitch(page, "Delete downloads after watching",
            "Finished downloads are removed 12 hours after you watch them.",
            { FeaturePreferences.deleteWatchedDownloads(it) }, { c, v -> FeaturePreferences.setDeleteWatchedDownloads(c, v) })
        addFeatureSwitch(page, "Pause downloads while watching",
            "Pause downloads while watching (most accounts allow one stream).",
            { FeaturePreferences.pauseDownloadsWhileWatching(it) }, { c, v -> FeaturePreferences.setPauseDownloadsWhileWatching(c, v) })
        if (!tvUi) addFeatureSwitch(page, "Download on Wi-Fi only",
            "New downloads wait for an unmetered network.",
            { FeaturePreferences.downloadWifiOnly(it) }, { c, v -> FeaturePreferences.setDownloadWifiOnly(c, v) })
        if (!tvUi) addFeatureSwitch(page, "Download only while charging",
            "New downloads wait until the phone is plugged in.",
            { FeaturePreferences.downloadChargingOnly(it) }, { c, v -> FeaturePreferences.setDownloadChargingOnly(c, v) })
        addFeatureSwitch(page, "Download only in a time slot",
            "New downloads wait for the time slot below.",
            { FeaturePreferences.downloadOvernightOnly(it) }, { c, v -> FeaturePreferences.setDownloadOvernightOnly(c, v) })
        val slotRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_download, "Time slot", FeaturePreferences.downloadWindowLabel(this)) { }
        slotRow.setOnClickListener { pickDownloadWindow(slotRow) }
        page.addView(slotRow)
        addFeatureSwitch(page, "Auto-download new episodes of followed series",
            "Checks followed series every 12 h.",
            { FeaturePreferences.followedAutoDownload(it) }, { c, v -> FeaturePreferences.setFollowedAutoDownload(c, v) })

        page = privacy.second
        val profilesRow = MobileUi.settingsRow(this, R.drawable.ic_ui_person, profilesLabel()) { showProfiles() }
        profilesButton = (profilesRow.getChildAt(1) as LinearLayout).getChildAt(0) as android.widget.TextView
        page.addView(profilesRow)
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_lock, "App lock & parental PIN") { startActivity(Intent(this, MobileSecurityActivity::class.java)) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_shield, "Hidden content") { startActivity(Intent(this, HiddenContentActivity::class.java)) })

        page = library.second
        section(page,"METADATA & ARTWORK")
        page.addView(MobileUi.text(this,
            "Artwork, synopsis and cast. Looked up only when you open a title.",
            12.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2))
        var suppressTmdbToggleCallback = false
        val tmdbToggle = Switch(this).apply {
            text = "Enable TMDB metadata lookups"
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(MobileUi.TEXT)
            background = MobileUi.card(this@MobileSettingsActivity, 12)
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 13), 0, MobileUi.dp(this@MobileSettingsActivity, 10), 0)
            MobileUi.styleSwitch(this)
            isChecked = TmdbSettings.enabled(this@MobileSettingsActivity)
            setOnCheckedChangeListener { button, checked ->
                if (suppressTmdbToggleCallback) return@setOnCheckedChangeListener
                if (checked && TmdbSettings.apiKey(this@MobileSettingsActivity).isBlank()) {
                    suppressTmdbToggleCallback = true
                    button.isChecked = false
                    suppressTmdbToggleCallback = false
                    Toast.makeText(this@MobileSettingsActivity, "Save a TMDB API key before enabling lookups", Toast.LENGTH_LONG).show()
                    return@setOnCheckedChangeListener
                }
                button.isEnabled = false
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        TmdbSettings.setEnabled(this@MobileSettingsActivity, checked)
                    }
                    button.isEnabled = true
                    if (!saved) {
                        suppressTmdbToggleCallback = true
                        button.isChecked = TmdbSettings.enabled(this@MobileSettingsActivity)
                        suppressTmdbToggleCallback = false
                        Toast.makeText(this@MobileSettingsActivity, "TMDB setting could not be saved", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        page.addView(tmdbToggle, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 56)).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 7) })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_edit, "TMDB API key",
            if (TmdbSettings.apiKey(this).isBlank()) "Not set" else "Saved") { showTmdbKeyDialog() })
        val contentLanguageRow = MobileUi.settingsRow(this, R.drawable.ic_ui_edit, "Preferred content languages", languagesLabel()) { showLanguagesDialog() }
        languagesRow = contentLanguageRow
        page.addView(contentLanguageRow)
        section(page, "AI HELP · GOOGLE GEMINI")
        addFeatureSwitch(page, "AI search",
            "Understands any search (\u201cthat movie where a man is stuck on Mars\u201d), powers \u201cWhat should I watch?\u201d and fixes messy titles TMDB can\u2019t match. Only your search words or a catalogue title are sent \u2014 never logins, addresses or history.",
            { com.techgorb.iptv.nativeapp.data.GeminiAi.enabled(it) }, { c, v ->
                if (v && com.techgorb.iptv.nativeapp.data.GeminiAi.apiKey(c).isBlank()) Toast.makeText(c, "Add your Gemini API key first", Toast.LENGTH_LONG).show()
                com.techgorb.iptv.nativeapp.data.GeminiAi.setEnabled(c, v)
            })
        page.addView(MobileUi.settingsRow(this, R.drawable.ic_ui_edit, "Gemini API key",
            if (com.techgorb.iptv.nativeapp.data.GeminiAi.apiKey(this).isBlank()) "Not set · free key from Google AI Studio"
            else "Saved" + com.techgorb.iptv.nativeapp.data.GeminiAi.modelName(this).let { if (it.isBlank()) "" else " · $it" }) { showGeminiKeyDialog() })
        page.addView(MobileUi.text(this,
            "This product uses the TMDB API but is not endorsed or certified by TMDB.",
            10.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 8) })

        page = subtitles.second
        section(page, "AUTOMATIC")
        addFeatureSwitch(page, "Auto subtitles",
            "Turns on the stream’s own subtitles; if it has none, downloads one (needs OpenSubtitles key).",
            { FeaturePreferences.autoSubtitles(it) }, { c, v -> FeaturePreferences.setAutoSubtitles(c, v) })
        val subtitleLanguages = listOf("" to "Device language", "en" to "English", "hi" to "Hindi", "es" to "Spanish", "fr" to "French",
            "ar" to "Arabic", "pt" to "Portuguese", "de" to "German", "it" to "Italian", "ta" to "Tamil", "te" to "Telugu",
            "ur" to "Urdu", "bn" to "Bengali", "pa" to "Punjabi", "tr" to "Turkish", "ru" to "Russian", "zh" to "Chinese")
        fun languageLabel() = subtitleLanguages.firstOrNull { it.first == PlaybackPreferences.subtitleLanguage(this) }?.second
            ?: PlaybackPreferences.subtitleLanguage(this)
        val languageRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_subtitles, "Subtitle language", languageLabel()) { }
        languageRow.setOnClickListener {
            val current = subtitleLanguages.indexOfFirst { it.first == PlaybackPreferences.subtitleLanguage(this) }.coerceAtLeast(0)
            MobileChoiceDialog.show(this, "Subtitle language", "", subtitleLanguages.map { it.second }, current) { index ->
                PlaybackPreferences.setSubtitleLanguage(this, subtitleLanguages[index].first)
                ((languageRow.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.text = languageLabel()
            }
        }
        page.addView(languageRow)
        section(page, "LOOK")
        val appearanceCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MobileUi.card(this@MobileSettingsActivity, 14)
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 14), MobileUi.dp(this@MobileSettingsActivity, 12),
                MobileUi.dp(this@MobileSettingsActivity, 14), MobileUi.dp(this@MobileSettingsActivity, 12))
        }
        var subtitleAppearance = SubtitleAppearanceSettings.load(this)
        val appearancePreview = MobileUi.text(this, "Subtitle preview", subtitleAppearance.fontSizeSp, true).apply {
            gravity = android.view.Gravity.CENTER
            setTextColor(Color.WHITE)
            maxLines = 2
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 8), MobileUi.dp(this@MobileSettingsActivity, 5),
                MobileUi.dp(this@MobileSettingsActivity, 8), MobileUi.dp(this@MobileSettingsActivity, 5))
            setShadowLayer(2.5f, 0f, 1.5f, Color.BLACK)
        }
        fun refreshSubtitleAppearancePreview() {
            appearancePreview.textSize = subtitleAppearance.fontSizeSp
            appearancePreview.setTextColor(subtitleAppearance.textColor)
            appearancePreview.background = GradientDrawable().apply {
                setColor(subtitleAppearance.backgroundArgb)
                cornerRadius = MobileUi.dp(this@MobileSettingsActivity, 5).toFloat()
            }
        }
        fun saveSubtitleAppearance(next: SubtitleAppearance) {
            if (SubtitleAppearanceSettings.save(this@MobileSettingsActivity, next)) {
                subtitleAppearance = next
                refreshSubtitleAppearancePreview()
            } else {
                Toast.makeText(this@MobileSettingsActivity, "Subtitle appearance could not be saved", Toast.LENGTH_LONG).show()
            }
        }
        appearanceCard.addView(MobileUi.text(this, "PREVIEW", 10.5f, true).apply { setTextColor(MobileUi.MUTED) })
        appearanceCard.addView(appearancePreview, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 76)).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 7)
            bottomMargin = MobileUi.dp(this@MobileSettingsActivity, 12)
        })
        appearanceCard.addView(MobileUi.text(this, "Font size", 13f, true).apply { setTextColor(MobileUi.TEXT) })
        val fontSizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            // Room under the buttons: the bottom of the selected one (and its outline) was cut off.
            setPadding(0, 0, 0, MobileUi.dp(this@MobileSettingsActivity, 4))
            clipToPadding = false; clipChildren = false
        }
        val fontSizeLabels = listOf("Small", "Default", "Large", "XL")
        val fontSizeButtons = ArrayList<TextView>()
        fun refreshFontSizeButtons() {
            fontSizeButtons.forEachIndexed { index, button ->
                val selected = SubtitleAppearanceSettings.fontSizesSp[index] == subtitleAppearance.fontSizeSp
                button.setTextColor(if (selected) Color.BLACK else MobileUi.TEXT)
                button.background = GradientDrawable().apply {
                    setColor(if (selected) MobileUi.ACCENT else MobileUi.PANEL_ALT)
                    cornerRadius = MobileUi.dp(this@MobileSettingsActivity, 9).toFloat()
                }
            }
        }
        SubtitleAppearanceSettings.fontSizesSp.forEachIndexed { index, size ->
            val button = MobileUi.button(this, fontSizeLabels[index]) {
                saveSubtitleAppearance(subtitleAppearance.copy(fontSizeSp = size))
                refreshFontSizeButtons()
            }.apply {
                textSize = 11f
                minHeight = MobileUi.dp(this@MobileSettingsActivity, 40)
                contentDescription = "Subtitle font size ${fontSizeLabels[index]}"
            }
            fontSizeButtons += button
            fontSizeRow.addView(button, LinearLayout.LayoutParams(0, MobileUi.dp(this, 42), 1f).apply {
                marginEnd = if (index == 3) 0 else MobileUi.dp(this@MobileSettingsActivity, 6)
                topMargin = MobileUi.dp(this@MobileSettingsActivity, 5)
            })
        }
        appearanceCard.addView(fontSizeRow)
        appearanceCard.addView(MobileUi.text(this, "Text colour", 13f, true).apply {
            setTextColor(MobileUi.TEXT)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 12) })
        // Colours are dropdowns (a small swatch and the colour's name) so they fit any
        // screen width; a row of circles was cut off on narrow phones.
        val textColorDropdown = colorDropdown(SubtitleAppearanceSettings.textColors, "Subtitle text colour",
            { subtitleAppearance.textColor }) { color -> saveSubtitleAppearance(subtitleAppearance.copy(textColor = color)) }
        fun refreshTextColorButtons() = textColorDropdown.refresh()
        appearanceCard.addView(textColorDropdown.view, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 6)
        })
        appearanceCard.addView(MobileUi.text(this, "Background colour", 13f, true).apply {
            setTextColor(MobileUi.TEXT)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 12) })
        val backgroundColorDropdown = colorDropdown(SubtitleAppearanceSettings.backgroundColors, "Subtitle background",
            { subtitleAppearance.backgroundColor }) { color -> saveSubtitleAppearance(subtitleAppearance.copy(backgroundColor = color)) }
        fun refreshColorButtons() = backgroundColorDropdown.refresh()
        appearanceCard.addView(backgroundColorDropdown.view, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 6)
        })
        val opacityHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val opacityLabel = MobileUi.text(this, "Background opacity", 13f, true).apply { setTextColor(MobileUi.TEXT) }
        val opacityValue = MobileUi.text(this, "${subtitleAppearance.backgroundOpacityPercent}%", 12f, true).apply {
            setTextColor(MobileUi.ACCENT)
            gravity = android.view.Gravity.END
        }
        opacityHeading.addView(opacityLabel, LinearLayout.LayoutParams(0, -2, 1f))
        opacityHeading.addView(opacityValue, LinearLayout.LayoutParams(MobileUi.dp(this, 54), -2))
        appearanceCard.addView(opacityHeading, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 14)
        })
        val opacitySeek = SeekBar(this).apply {
            max = 100
            progress = subtitleAppearance.backgroundOpacityPercent
            progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
            thumbTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    subtitleAppearance = subtitleAppearance.copy(backgroundOpacityPercent = progress.coerceIn(0, 100))
                    opacityValue.text = when (progress) {
                        0 -> "0% · off"
                        100 -> "100%"
                        else -> "$progress%"
                    }
                    refreshSubtitleAppearancePreview()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    saveSubtitleAppearance(subtitleAppearance)
                }
            })
        }
        appearanceCard.addView(opacitySeek, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)))
        appearanceCard.addView(MobileUi.text(this, "0% = transparent · 100% = solid background", 10.5f).apply {
            setTextColor(MobileUi.MUTED)
        })
        appearanceCard.addView(MobileUi.button(this, "Reset to default") {
            val defaults = SubtitleAppearance()
            saveSubtitleAppearance(defaults)
            opacitySeek.progress = defaults.backgroundOpacityPercent
            opacityValue.text = "0% · off"
            refreshFontSizeButtons()
            refreshTextColorButtons()
            refreshColorButtons()
        }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 10)
        })
        page.addView(appearanceCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 8)
            bottomMargin = MobileUi.dp(this@MobileSettingsActivity, 12)
        })
        refreshSubtitleAppearancePreview()
        refreshFontSizeButtons()
        refreshTextColorButtons()
        refreshColorButtons()

        section(page, "OPENSUBTITLES")
        addFeatureSwitch(page, "Use OpenSubtitles", "Search and download subtitles online.",
            { OpenSubtitlesClient.enabled(it) }, { c, v ->
                if (!OpenSubtitlesClient.setEnabled(c, v)) Toast.makeText(c, "Add an API key first", Toast.LENGTH_SHORT).show()
            })
        val keyRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_lock, "API key",
            if (OpenSubtitlesClient.hasApiKey(this)) "Saved" else "Not set · free at opensubtitles.com") { }
        keyRow.setOnClickListener { showOpenSubtitlesKeyDialog(keyRow) }
        page.addView(keyRow)
        val accountRow = MobileUi.settingsRow(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_shield, "Account (optional)",
            if (OpenSubtitlesClient.hasAccountCredentials(this)) "Signed in" else "Not set · more daily downloads") { }
        accountRow.setOnClickListener { showOpenSubtitlesAccountDialog(accountRow) }
        page.addView(accountRow)

        page = playback.second
        if (!TvFocus.isTvContextPublic(this)) {   // TV: background play is off and not offered
            section(page,"BACKGROUND PLAY")
            addBackgroundSwitch(page, "Live TV", Kind.LIVE)
            addBackgroundSwitch(page, "Movies", Kind.MOVIE)
            addBackgroundSwitch(page, "Series", Kind.SERIES)
        }
        section(page, "CLOCK & TIME ON THE PICTURE")
        PlayerInfoChoices.addSettingsRows(this, page)
        section(page, "SERIES PLAYBACK")
        val autoNextCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = MobileUi.card(this@MobileSettingsActivity, 12)
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 13), MobileUi.dp(this@MobileSettingsActivity, 8),
                MobileUi.dp(this@MobileSettingsActivity, 10), MobileUi.dp(this@MobileSettingsActivity, 8))
        }
        val autoNextText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        autoNextText.addView(MobileUi.text(this, "Auto-play next episode", 14f, true))
        autoNextText.addView(MobileUi.text(this,
            "Next episode, then next season.", 11f).apply {
            setTextColor(MobileUi.MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 3) })
        autoNextCard.addView(autoNextText, LinearLayout.LayoutParams(0, -2, 1f))
        val autoNextSwitch = Switch(this).apply {
            isChecked = PlaybackPreferences.autoNextEpisode(this@MobileSettingsActivity)
            MobileUi.styleSwitch(this)
            isFocusable = false   // TV: the whole row is one stop; OK on it flips the switch
        }
        autoNextSwitch.setOnCheckedChangeListener { _, checked ->
            PlaybackPreferences.setAutoNextEpisode(this@MobileSettingsActivity, checked)
        }
        autoNextCard.addView(autoNextSwitch)
        autoNextCard.setOnClickListener { autoNextSwitch.isChecked = !autoNextSwitch.isChecked }
        page.addView(autoNextCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileSettingsActivity, 7)
        })
        section(page, "CHANNEL MANAGEMENT")
        addFeatureSwitch(page, "Tidy channel names",
            "Hide country prefixes such as \"UK:\", \"|EN|\" or \"[US]\" and decorative symbols in Live TV and the guide. Quality tags like HD stay.",
            { com.techgorb.iptv.nativeapp.data.ChannelCustomizations.tidyNames(it) }, { c, v -> com.techgorb.iptv.nativeapp.data.ChannelCustomizations.setTidyNames(c, v) })
        val channelsRow = MobileUi.settingsRow(this, R.drawable.ic_ui_tune, "Renamed & numbered channels",
            com.techgorb.iptv.nativeapp.data.ChannelCustomizations.summary(this)) { }
        channelsRow.setOnClickListener {
            TvAlertBuilder(this)
                .setTitle("Channel management")
                .setMessage("In Live TV, touch and hold a channel to rename it or give it a channel number. Numbered channels come first. Touch and hold a category in the category list to move it to the top.\n\nNow: ${com.techgorb.iptv.nativeapp.data.ChannelCustomizations.summary(this)}")
                .setPositiveButton("OK", null)
                .setNeutralButton("Reset all") { _, _ ->
                    TvAlertBuilder(this)
                        .setTitle("Reset channel management?")
                        .setMessage("Channel names, numbers and category order go back to the provider's.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Reset") { _, _ ->
                            com.techgorb.iptv.nativeapp.data.ChannelCustomizations.resetAll(this)
                            reopenHere()
                        }.show()
                }.show()
        }
        page.addView(channelsRow)
        section(page, "PLAYER")
        if (!tvUi) addFeatureSwitch(page, "Picture-in-picture",
            "Keep watching in a small window when you press Home.",
            { com.techgorb.iptv.nativeapp.data.FeaturePreferences.pictureInPicture(it) }, { c, v -> com.techgorb.iptv.nativeapp.data.FeaturePreferences.setPictureInPicture(c, v) })
        if (tvUi) addFeatureSwitch(page, "Match frame rate",
            "Films play at the TV's matching refresh rate for smooth motion. The screen may go dark for a moment when a film starts.",
            { FeaturePreferences.matchFrameRate(it) }, { c, v -> FeaturePreferences.setMatchFrameRate(c, v) })
        addFeatureSwitch(page, "Skip intro button",
            "Skip once; later episodes offer Skip intro.",
            { FeaturePreferences.skipIntro(it) }, { c, v -> FeaturePreferences.setSkipIntro(c, v) })
        section(page,"VIDEO DECODER")
        val decoderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 13), MobileUi.dp(this@MobileSettingsActivity, 12), MobileUi.dp(this@MobileSettingsActivity, 13), MobileUi.dp(this@MobileSettingsActivity, 12))
            background = MobileUi.card(this@MobileSettingsActivity, 14)
        }
        decoderCard.addView(MobileUi.text(this, "Video decoder preference", 14f, true))
        val decoderSummary = MobileUi.text(this, "Hardware is recommended.", 11.5f).apply {
            setTextColor(MobileUi.MUTED)
        }
        decoderCard.addView(decoderSummary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 4) })
        val decoderButton = MobileUi.button(this, "Hardware · default") { }
        fun updateDecoderLabel() {
            val mode = PlayerDecoderPreference.get(this)
            decoderButton.text = when (mode) {
                PlayerDecoderPreference.SOFTWARE -> "Software"
                PlayerDecoderPreference.AUTO -> "Auto"
                else -> "Hardware · default"
            }
            decoderSummary.text = when (mode) {
                PlayerDecoderPreference.SOFTWARE -> "Software decoding works the processor harder; use it only if a stream won't play."
                PlayerDecoderPreference.AUTO -> "The device selects the decoder automatically."
                else -> "Hardware decoding is the default for supported formats."
            }
        }
        decoderButton.setOnClickListener {
            val values = listOf("Hardware", "Software", "Auto")
            val modes = listOf(PlayerDecoderPreference.HARDWARE, PlayerDecoderPreference.SOFTWARE, PlayerDecoderPreference.AUTO)
            val selected = modes.indexOf(PlayerDecoderPreference.get(this)).coerceAtLeast(0)
            MobileChoiceDialog.show(this, "Video decoder", "Choose decoder selection", values, selected) { which ->
                val chosen = modes.getOrNull(which) ?: PlayerDecoderPreference.HARDWARE
                if (PlayerDecoderPreference.set(this, chosen)) {
                    updateDecoderLabel()
                    Toast.makeText(this, "Decoder preference saved", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this, "Could not save decoder preference", Toast.LENGTH_LONG).show()
            }
        }
        decoderCard.addView(decoderButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 9) })
        updateDecoderLabel()
        page.addView(decoderCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 8) })
    }
    private var profilesButton: android.widget.TextView? = null
    private fun profilesLabel() = "Profiles · ${ProfileStore.active(this).name}" + if (ProfileStore.isKids(this)) " (Kids)" else ""

    /** Switch / add / remove viewer profiles. Leaving a Kids profile needs the parental PIN. */
    private fun showProfiles() {
        val profiles = ProfileStore.list(this)
        val activeId = ProfileStore.activeId(this)
        val labels = profiles.map { (if (it.id == activeId) "✓  " else "     ") + it.name + if (it.kids) "  · Kids" else "" }.toMutableList()
        val canAdd = profiles.size < ProfileStore.MAX_PROFILES
        if (canAdd) labels += "+  Add profile"
        if (profiles.size > 1) labels += "–  Remove a profile"
        val startIndex = labels.size
        if (profiles.size > 1) labels += "When the app starts: " + ProfileStore.startLabel(this)
        TvAlertBuilder(this).setTitle("Profiles")
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    profiles.size > 1 && which == startIndex -> ProfileStartup.chooseStartMode(this) { showProfiles() }
                    which < profiles.size -> switchProfile(profiles[which])
                    canAdd && which == profiles.size -> if (ProfileStore.isKids(this) && ParentalControls.configured(this))
                        ParentalControls.askPin(this, "Add profile") { addProfile() } else addProfile()
                    else -> removeProfile()
                }
            }
            .setNegativeButton("Close", null).show()
    }

    private fun switchProfile(target: ProfileStore.Profile) {
        val apply = {
            ProfileStore.setActive(this, target.id)
            profilesButton?.text = profilesLabel()
            Toast.makeText(this, "Switched to ${target.name}", Toast.LENGTH_SHORT).show()
        }
        if (ProfileStore.isKids(this) && !target.kids && ParentalControls.configured(this))
            ParentalControls.askPin(this, "Leave Kids profile") { apply() } else apply()
    }

    private fun addProfile() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileSettingsActivity, 20), 0, MobileUi.dp(this@MobileSettingsActivity, 20), 0) }
        val name = MobileUi.input(this, "Profile name")
        val kids = android.widget.CheckBox(this).apply { text = "Kids profile (always hides adult 18+ content)"; setTextColor(MobileUi.TEXT) }
        box.addView(name); box.addView(kids)
        TvAlertBuilder(this).setTitle("New profile").setView(box)
            .setPositiveButton("Add") { _, _ ->
                val p = ProfileStore.add(this, name.text.toString(), kids.isChecked)
                if (p == null) Toast.makeText(this, "You can have up to ${ProfileStore.MAX_PROFILES} profiles", Toast.LENGTH_SHORT).show()
                else if (p.kids && !ParentalControls.configured(this)) {
                    ParentalControls.askNewPin(this, "Set a parental PIN") { switchProfile(p) }
                } else { switchProfile(p) }
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun removeProfile() {
        val removable = ProfileStore.list(this).filter { it.id != 0 }
        TvAlertBuilder(this).setTitle("Remove profile")
            .setItems(removable.map { it.name }.toTypedArray()) { _, which ->
                val doRemove = { ProfileStore.remove(this, removable[which].id); profilesButton?.text = profilesLabel() }
                if (ParentalControls.configured(this)) ParentalControls.askPin(this, "Remove profile") { doRemove() } else doRemove()
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** What AUREA keeps on the phone, with a clear option for the parts that rebuild themselves. */
    private fun showStorageUsage() {
        val loading = TvAlertBuilder(this).setTitle("Storage used").setMessage("Measuring…").setNegativeButton("Close", null).show()
        lifecycleScope.launch {
            data class Usage(val downloads: Long, val artwork: Long, val catalogue: Long, val guidePrograms: Long, val cache: Long)
            val u = withContext(Dispatchers.IO) {
                fun size(f: java.io.File): Long = if (!f.exists()) 0L else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                val art = cacheDir.resolve("artwork_cache")
                Usage(
                    runCatching { com.techgorb.iptv.nativeapp.data.OfflineStorageBudget.totalOfflineBytes(this@MobileSettingsActivity) }.getOrDefault(0L),
                    size(art),
                    getDatabasePath("iptv_native.db").let { db -> size(db) + size(java.io.File(db.path + "-wal")) },
                    runCatching { com.techgorb.iptv.nativeapp.data.CatalogDatabase(this@MobileSettingsActivity).epgProgramTotal() }.getOrDefault(0L),
                    (size(cacheDir) - size(art)).coerceAtLeast(0L)
                )
            }
            if (isFinishing) return@launch
            fun mb(b: Long) = if (b >= 1024L * 1024L * 1024L) "%.1f GB".format(b / 1073741824.0) else "%.0f MB".format(b / 1048576.0)
            runCatching { loading.dismiss() }
            val rows = listOf(
                "Downloads · ${mb(u.downloads)}",
                "Artwork cache · ${mb(u.artwork)}  — select to clear",
                "TV guide · ${"%,d".format(u.guidePrograms)} programmes  — select to clear",
                "Other temporary files · ${mb(u.cache)}  — select to clear",
                "Catalogue & guide database · ${mb(u.catalogue)}"
            )
            TvAlertBuilder(this@MobileSettingsActivity).setTitle("Storage used")
                .setItems(rows.toTypedArray()) { _, which ->
                    when (which) {
                        0 -> startActivity(Intent(this@MobileSettingsActivity, DownloadsActivity::class.java))
                        1, 2, 3 -> TvAlertBuilder(this@MobileSettingsActivity)
                            .setTitle(listOf("", "Clear artwork cache?", "Clear TV guide?", "Clear temporary files?")[which])
                            .setMessage(listOf("", "Posters and logos download again when needed.",
                                "The guide downloads again on the next refresh.", "Safe to remove; nothing you saved is affected.")[which])
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Clear") { _, _ ->
                                lifecycleScope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            when (which) {
                                                1 -> this@MobileSettingsActivity.imageLoader.diskCache?.clear()
                                                2 -> com.techgorb.iptv.nativeapp.data.CatalogDatabase(this@MobileSettingsActivity).clearAllEpg()
                                                else -> cacheDir.listFiles()?.filter { it.name != "artwork_cache" }?.forEach { it.deleteRecursively() }
                                            }
                                        }
                                    }
                                    Toast.makeText(this@MobileSettingsActivity, "Cleared", Toast.LENGTH_SHORT).show()
                                    showStorageUsage()
                                }
                            }.show()
                        else -> {}
                    }
                }
                .setNegativeButton("Close", null).show()
        }
    }

    /** Two clock pickers: when downloads may start, and when the slot ends. */
    private fun pickDownloadWindow(row: LinearLayout) {
        val start = FeaturePreferences.downloadWindowStart(this)
        val end = FeaturePreferences.downloadWindowEnd(this)
        val is24 = android.text.format.DateFormat.is24HourFormat(this)
        android.app.TimePickerDialog(this, { _, h1, m1 ->
            android.app.TimePickerDialog(this, { _, h2, m2 ->
                FeaturePreferences.setDownloadWindow(this, h1 * 60 + m1, h2 * 60 + m2)
                ((row.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.text = FeaturePreferences.downloadWindowLabel(this)
                Toast.makeText(this, "Downloads: ${FeaturePreferences.downloadWindowLabel(this)}", Toast.LENGTH_SHORT).show()
            }, end / 60, end % 60, is24).apply { setTitle("Slot ends at") }.show()
        }, start / 60, start % 60, is24).apply { setTitle("Downloads may start at") }.show()
    }

    private fun setRowValue(row: LinearLayout, value: String) {
        ((row.getChildAt(1) as? LinearLayout)?.getChildAt(1) as? TextView)?.text = value
    }

    private fun dialogBox(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = MobileUi.dp(this@MobileSettingsActivity, 20)
        setPadding(p, MobileUi.dp(this@MobileSettingsActivity, 8), p, 0)
        views.forEach { addView(it, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileSettingsActivity, 48)).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 6) }) }
    }

    private fun showOpenSubtitlesKeyDialog(row: LinearLayout) {
        val input = MobileUi.input(this, "OpenSubtitles API key", secret = true).apply { setText(OpenSubtitlesClient.apiKey(this@MobileSettingsActivity)) }
        TvAlertBuilder(this)
            .setTitle("OpenSubtitles API key")
            .setView(dialogBox(MobileUi.withShowButton(this, input)))
            .setPositiveButton("Save") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isBlank()) return@setPositiveButton
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { OpenSubtitlesClient.saveAndEnableApiKey(this@MobileSettingsActivity, key) }
                    setRowValue(row, if (ok) "Saved" else "Couldn’t save")
                    Toast.makeText(this@MobileSettingsActivity, if (ok) "Key saved · OpenSubtitles on" else "Couldn’t save the key", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Remove") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        OpenSubtitlesClient.setEnabled(this@MobileSettingsActivity, false)
                        OpenSubtitlesClient.saveApiKey(this@MobileSettingsActivity, "")
                    }
                    setRowValue(row, "Not set · free at opensubtitles.com")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showOpenSubtitlesAccountDialog(row: LinearLayout) {
        val user = MobileUi.input(this, "Username").apply { setText(OpenSubtitlesClient.accountUsername(this@MobileSettingsActivity)); setSingleLine(true) }
        val pass = MobileUi.input(this, if (OpenSubtitlesClient.hasAccountCredentials(this)) "Password saved · type to replace" else "Password", secret = true).apply { setSingleLine(true) }
        TvAlertBuilder(this)
            .setTitle("OpenSubtitles account")
            .setView(dialogBox(user, pass))
            .setPositiveButton("Save & test") { _, _ ->
                val u = user.text.toString().trim(); val p = pass.text.toString()
                if (u.isBlank() || p.isBlank()) { Toast.makeText(this, "Enter username and password", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) { OpenSubtitlesClient.saveAccountCredentials(this@MobileSettingsActivity, u, p) }
                    if (!saved) { setRowValue(row, "Couldn’t save"); return@launch }
                    val result = withContext(Dispatchers.IO) { runCatching { OpenSubtitlesClient.testLogin(this@MobileSettingsActivity) } }
                    setRowValue(row, result.getOrNull()?.let { "Signed in" } ?: "Saved · login failed")
                    Toast.makeText(this@MobileSettingsActivity, result.getOrNull() ?: (result.exceptionOrNull()?.message ?: "Login failed"), Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Remove") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { OpenSubtitlesClient.clearAccountCredentials(this@MobileSettingsActivity) }
                    setRowValue(row, "Not set · more daily downloads")
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addFeatureSwitch(parent: LinearLayout, title: String, description: String,
                                 get: (android.content.Context) -> Boolean, set: (android.content.Context, Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = MobileUi.card(this@MobileSettingsActivity, 12)
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 13), MobileUi.dp(this@MobileSettingsActivity, 8),
                MobileUi.dp(this@MobileSettingsActivity, 10), MobileUi.dp(this@MobileSettingsActivity, 8))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(MobileUi.text(this, title, 14f, true))
        texts.addView(MobileUi.text(this, description, 11f).apply { setTextColor(MobileUi.MUTED) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 3) })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply {
            isChecked = get(this@MobileSettingsActivity)
            MobileUi.styleSwitch(this)
            isFocusable = false   // TV: the whole row is one stop; OK on it flips the switch
        }
        toggle.setOnCheckedChangeListener { _, checked -> set(this@MobileSettingsActivity, checked) }
        row.addView(toggle)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 7) })
    }

    private fun addBackgroundSwitch(parent: LinearLayout, title: String, kind: Kind) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            background = MobileUi.card(this@MobileSettingsActivity, 12)
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 14), MobileUi.dp(this@MobileSettingsActivity, 8), MobileUi.dp(this@MobileSettingsActivity, 10), MobileUi.dp(this@MobileSettingsActivity, 8))
        }
        val label = MobileUi.text(this, title, 14.5f, true)
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        val toggle = Switch(this).apply {
            isChecked = BackgroundPlaybackPreferences.enabled(this@MobileSettingsActivity, kind)
            MobileUi.styleSwitch(this)
            isFocusable = false   // TV: the whole row is one stop; OK on it flips the switch
        }
        toggle.setOnCheckedChangeListener { _: CompoundButton, checked: Boolean ->
            BackgroundPlaybackPreferences.setEnabled(this, kind, checked)
            if (!checked) PlaybackKeepAliveService.stopForKind(this, kind)
        }
        row.addView(toggle)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        parent.addView(row, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 54)).apply { topMargin = MobileUi.dp(this@MobileSettingsActivity, 7) })
    }



    /** Redraws Settings (after a key was saved or removed) on the same page, at the same place. */
    private fun reopenHere() {
        val content = findViewById<android.view.ViewGroup>(android.R.id.content)
        fun find(v: android.view.View): Pair<String?, Int>? {
            if (v is ScrollView) {
                val host = (v.getChildAt(0) as? android.view.ViewGroup)?.let { inner ->
                    (0 until inner.childCount).map { inner.getChildAt(it) }.firstOrNull { it.visibility == android.view.View.VISIBLE && it.tag is String }
                }
                return (host?.tag as? String) to v.scrollY
            }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        find(content)?.let { (page, y) ->
            page?.let { intent.putExtra("reopenCategory", it) }
            intent.putExtra("reopenScroll", y)
        }
        // TV: which option of the page was selected, to select it again.
        val focused = currentFocus
        var host: android.view.View? = focused
        while (host != null && host.tag !is String) host = host.parent as? android.view.View
        val index = (host as? android.view.ViewGroup)?.getFocusables(android.view.View.FOCUS_DOWN)?.indexOf(focused) ?: -1
        if (index >= 0) intent.putExtra("reopenFocus", index)
        recreate()
    }

    private fun showGeminiKeyDialog() {
        val ai = com.techgorb.iptv.nativeapp.data.GeminiAi
        val field = MobileUi.input(this, "Gemini API key", secret = true).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(ai.apiKey(this@MobileSettingsActivity))
        }
        TvAlertBuilder(this)
            .setTitle("Gemini API key")
            .setMessage("Paste only the API key from Google AI Studio (aistudio.google.com → Get API key). The project name and number aren't needed. The key stays encrypted on this device.")
            .setView(dialogBox(MobileUi.withShowButton(this, field)))
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Remove key", null)
            .setPositiveButton("Save & test", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val key = field.text.toString().trim()
                        if (key.isBlank()) { field.error = "Paste your key"; return@setOnClickListener }
                        field.isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        lifecycleScope.launch {
                            val saved = withContext(Dispatchers.IO) { ai.saveApiKey(this@MobileSettingsActivity, key) }
                            val check = if (saved) withContext(Dispatchers.IO) { ai.testKey(this@MobileSettingsActivity) } else "Could not save the key"
                            field.isEnabled = true
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            Toast.makeText(this@MobileSettingsActivity,
                                if (check == null) "Gemini key works · AI search is on" else "Saved, but: $check", Toast.LENGTH_LONG).show()
                            if (saved) { dialog.dismiss(); reopenHere() }
                        }
                    }
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) { ai.saveApiKey(this@MobileSettingsActivity, "") }
                            Toast.makeText(this@MobileSettingsActivity, "Gemini key removed · AI search off", Toast.LENGTH_SHORT).show()
                            dialog.dismiss(); reopenHere()
                        }
                    }
                }
            }.show()
    }

    private var languagesRow: LinearLayout? = null

    private fun languagesLabel(): String =
        com.techgorb.iptv.nativeapp.data.ContentLanguages.selected(this).joinToString(", ") { it.name }
            .ifBlank { "None · pick some for “Top rated” rows on Home" }

    /** Languages you watch in: a "Top rated" movie row on Home for each (needs TMDB). */
    private fun showLanguagesDialog() {
        val all = com.techgorb.iptv.nativeapp.data.ContentLanguages.ALL
        val chosen = com.techgorb.iptv.nativeapp.data.ContentLanguages.selected(this).map { it.code }.toSet()
        val checked = BooleanArray(all.size) { all[it].code in chosen }
        // Each language's row also takes in films dubbed into it (shown for Hindi, where it matters most).
        val names = all.map { if (it.code == "hi") "Hindi + Hindi dubbed" else it.name }.toTypedArray()
        TvAlertBuilder(this)
            .setTitle("Preferred content languages")
            .setMultiChoiceItems(names, checked) { _, i, on -> checked[i] = on }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val before = languagesLabel()
                com.techgorb.iptv.nativeapp.data.ContentLanguages.setSelected(this, all.filterIndexed { i, _ -> checked[i] }.map { it.code })
                TmdbHomeRails.markStale(this)
                val after = languagesLabel()
                languagesRow?.let { row -> updateRowValue(row, before, after) }
                Toast.makeText(this, if (TmdbSettings.enabled(this)) "Home rows will update shortly" else "Saved. Turn on TMDB for the Top rated rows", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun updateRowValue(group: android.view.ViewGroup, old: String, new: String) {
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c is TextView && c.text.toString() == old) { c.text = new; return }
            if (c is android.view.ViewGroup) updateRowValue(c, old, new)
        }
    }

    private fun showTmdbKeyDialog() {
        val field = MobileUi.input(this, "TMDB v3 API key", secret = true).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(TmdbSettings.apiKey(this@MobileSettingsActivity))
        }
        TvAlertBuilder(this)
            .setTitle("TMDB API key")
            .setMessage("Paste the API key from your TMDB account settings.")
            .setView(dialogBox(MobileUi.withShowButton(this, field)))
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Remove key", null)
            .setPositiveButton("Save", null)
            .create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val key = field.text.toString().trim()
                        field.error = null
                        field.isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                        lifecycleScope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                val keySaved = TmdbSettings.saveApiKey(this@MobileSettingsActivity, key)
                                keySaved && TmdbSettings.setEnabled(this@MobileSettingsActivity, key.isNotBlank())
                            }
                            val check = if (saved && key.isNotBlank()) withContext(Dispatchers.IO) {
                                com.techgorb.iptv.nativeapp.data.TmdbClient.testKey(this@MobileSettingsActivity)
                            } else null
                            field.isEnabled = true
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                            if (saved) {
                                Toast.makeText(this@MobileSettingsActivity, when {
                                    key.isBlank() -> "TMDB key removed"
                                    check == null -> "TMDB key works · TMDB is on"
                                    else -> "Saved, but: $check"
                                }, Toast.LENGTH_LONG).show()
                                dialog.dismiss()
                                reopenHere()
                            } else {
                                field.error = "Could not save the key. Check Android secure storage and try again."
                                Toast.makeText(this@MobileSettingsActivity, "TMDB API key could not be saved", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
                        lifecycleScope.launch {
                            val removed = withContext(Dispatchers.IO) {
                                TmdbSettings.setEnabled(this@MobileSettingsActivity, false) &&
                                    TmdbSettings.saveApiKey(this@MobileSettingsActivity, "")
                            }
                            if (removed) {
                                Toast.makeText(this@MobileSettingsActivity, "TMDB key removed and lookups disabled", Toast.LENGTH_SHORT).show()
                                dialog.dismiss()
                                reopenHere()
                            } else {
                                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                                Toast.makeText(this@MobileSettingsActivity, "TMDB key could not be removed", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }.show()
    }
    private class ColorDropdown(val view: View, val refresh: () -> Unit)

    /** A row showing the chosen colour (swatch + name); tapping opens the full list. */
    private fun colorDropdown(options: List<Pair<String, Int>>, what: String, current: () -> Int, onPick: (Int) -> Unit): ColorDropdown {
        fun swatch(color: Int, size: Int) = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(MobileUi.dp(this@MobileSettingsActivity, 1), MobileUi.SUBTLE)
            }
        } to LinearLayout.LayoutParams(MobileUi.dp(this, size), MobileUi.dp(this, size))
        val dot = View(this)
        val name = MobileUi.text(this, "", 13.5f).apply { setTextColor(MobileUi.TEXT) }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileSettingsActivity, 12), 0, MobileUi.dp(this@MobileSettingsActivity, 10), 0)
            background = GradientDrawable().apply {
                setColor(MobileUi.PANEL_ALT)
                cornerRadius = MobileUi.dp(this@MobileSettingsActivity, 10).toFloat()
            }
            isClickable = true
            isFocusable = true
        }
        row.addView(dot, LinearLayout.LayoutParams(MobileUi.dp(this, 18), MobileUi.dp(this, 18)))
        row.addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = MobileUi.dp(this@MobileSettingsActivity, 11) })
        row.addView(MobileUi.text(this, "▾", 15f).apply { setTextColor(MobileUi.MUTED) })
        fun refresh() {
            val chosen = options.firstOrNull { it.second == current() } ?: options.first()
            dot.background = swatch(chosen.second, 18).first.background
            name.text = chosen.first
            row.contentDescription = "$what: ${chosen.first}. Select to change"
        }
        row.setOnClickListener {
            val popup = android.widget.ListPopupWindow(this)
            popup.anchorView = row
            popup.isModal = true
            popup.setBackgroundDrawable(GradientDrawable().apply {
                setColor(MobileUi.PANEL)
                cornerRadius = MobileUi.dp(this@MobileSettingsActivity, 12).toFloat()
                setStroke(MobileUi.dp(this@MobileSettingsActivity, 1), MobileUi.STROKE)
            })
            popup.setAdapter(object : android.widget.BaseAdapter() {
                override fun getCount() = options.size
                override fun getItem(position: Int) = options[position]
                override fun getItemId(position: Int) = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup?): View {
                    val (label, color) = options[position]
                    val selected = color == current()
                    return LinearLayout(this@MobileSettingsActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        minimumHeight = MobileUi.dp(this@MobileSettingsActivity, 46)
                        setPadding(MobileUi.dp(this@MobileSettingsActivity, 14), 0, MobileUi.dp(this@MobileSettingsActivity, 14), 0)
                        val (sw, lp) = swatch(color, 20)
                        addView(sw, lp)
                        addView(MobileUi.text(this@MobileSettingsActivity, label, 14f, selected).apply {
                            setTextColor(if (selected) MobileUi.ACCENT else MobileUi.TEXT)
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = MobileUi.dp(this@MobileSettingsActivity, 12) })
                        if (selected) addView(MobileUi.text(this@MobileSettingsActivity, "✓", 15f, true).apply { setTextColor(MobileUi.ACCENT) })
                    }
                }
            })
            popup.setOnItemClickListener { _, _, position, _ ->
                onPick(options[position].second)
                refresh()
                popup.dismiss()
            }
            popup.show()
        }
        refresh()
        return ColorDropdown(row) { refresh() }
    }

    private fun section(parent:LinearLayout,title:String){parent.addView(MobileUi.label(this,title),LinearLayout.LayoutParams(-1,-2).apply{topMargin=MobileUi.dp(this@MobileSettingsActivity,22);bottomMargin=MobileUi.dp(this@MobileSettingsActivity,8)})}
}
