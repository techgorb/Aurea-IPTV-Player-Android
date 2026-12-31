package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.Color
import com.techgorb.iptv.nativeapp.R
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.IOException
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.mediarouter.app.MediaRouteButton
import androidx.lifecycle.lifecycleScope
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.OfflineContentStore
import com.techgorb.iptv.nativeapp.data.OfflineDownloadManager
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.XtreamVodExtensionPolicy
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.provider.XtreamProvider

/** Portrait OTT-style movie information page. Movies never jump directly to playback from a poster. */
class MobileVodDetailsActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var item: MediaEntry
    private lateinit var actions: LinearLayout
    private lateinit var favoriteButton: TextView
    private var movieOfflineSaved = false
    private var offlineOnlyRequested = false
    private var movieDownloadQueued = false
    private var movieDownloadBusy = false
    private lateinit var downloadButton: TextView
    private lateinit var tmdbSection: LinearLayout
    private lateinit var heroArtwork: ImageView
    private var castController: AureaCastController? = null
    private var castRouteButton: MediaRouteButton? = null
    private var pendingDetailsCast = false
    private var castingOfflineFile = false

    override fun onStart() {
        super.onStart()
        castController?.attach()
        if (castingOfflineFile && castController?.hasSession() != true) {
            AureaOfflineCastServer.stop()
            castingOfflineFile = false
        }
    }

    override fun onStop() {
        castController?.detach()
        super.onStop()
    }

    // Play / Resume and Start over follow how far the movie was watched (updated on coming back).
    private var continuing = false
    private var playChipRef: TextView? = null
    private var startOverChip: View? = null
    private fun playLabel() = when { movieOfflineSaved -> "Play offline"; continuing -> "Resume"; else -> "Play" }
    private fun refreshResumeButtons() {
        if (!::item.isInitialized) return
        val position = WatchHistory.resume(this, item.sourceId, item.uid, item.kind.name, item.id)
        continuing = position >= 5_000L
        playChipRef?.let { chip -> if (chip.text.toString() != playLabel()) { chip.text = playLabel(); chip.contentDescription = playLabel() } }
        startOverChip?.visibility = if (continuing) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        refreshResumeButtons()
        if (::item.isInitialized) {
            movieOfflineSaved = OfflineContentStore.find(this, item.sourceId, Kind.MOVIE, item.uid) != null
            if (!SourceSelection.isEnabled(this, item.sourceId) && !movieOfflineSaved) {
                Toast.makeText(this, "This source is disabled. Online details are hidden; enable it in Manage Sources or open Offline Content.", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            if (::downloadButton.isInitialized && movieOfflineSaved) {
                downloadButton.text = "Saved"
                movieDownloadQueued = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        val sourceId = intent.getLongExtra("sourceId", -1L)
        val itemId = intent.getStringExtra("itemId").orEmpty()
        offlineOnlyRequested = intent.getBooleanExtra("offlineOnly", false)
        val offline = OfflineContentStore.find(this, sourceId, Kind.MOVIE, itemId)
        movieOfflineSaved = offline != null
        if (offlineOnlyRequested && offline == null) {
            Toast.makeText(this, "This offline copy is missing or incomplete. Open Downloads → Needs attention for details.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Read on a background thread: on the main thread this froze the screen for 5 s while a
        // refresh was saving (the page now shows a moment later instead).
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val found = runCatching { db.mediaById(sourceId, Kind.MOVIE, itemId) }.getOrNull() ?: offline?.mediaEntry()
                found?.let { it to runCatching { db.favorite(it) }.getOrDefault(false) }
            }
            if (isFinishing || isDestroyed) return@launch
            if (loaded == null) { finish(); return@launch }
            item = loaded.first
            isFavorite = loaded.second
            render()
            refreshResumeButtons()
            if (!offlineOnlyRequested && !movieOfflineSaved) prefetchXtreamMovieExtension()
        }
    }

    private var isFavorite = false

    private fun prefetchXtreamMovieExtension() {
        val current = item
        lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) { runCatching { db.source(current.sourceId) }.getOrNull() } ?: return@launch
            prefetchXtreamMovieExtension(current, source)
        }
    }

    private fun prefetchXtreamMovieExtension(current: MediaEntry, source: Source) {
        val hasVerifiedXtreamApi = XtreamM3uApiCapability.providerSource(this, source) != null &&
            (source.type == SourceType.XTREAM || current.url.isBlank())
        if (!XtreamVodExtensionPolicy.shouldPrefetch(hasVerifiedXtreamApi, current.kind)) return
        lifecycleScope.launch {
            val refreshed = try {
                withContext(Dispatchers.IO) {
                    XtreamM3uApiCapability.refreshMediaExtension(this@MobileVodDetailsActivity, source, current)?.also {
                        db.putMedia(listOf(it))
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // If the detail lookup is unavailable, playback's one-shot 404 repair remains available.
                null
            } ?: return@launch
            if (!isFinishing && !isDestroyed && item.sourceId == current.sourceId && item.uid == current.uid) {
                item = refreshed
            }
        }
    }

    private fun render() {
        val meta = VodMetadata.parse(item.stalkerMeta)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hero = FrameLayout(this).apply { setBackgroundColor(MobileUi.PANEL) }
        val art = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        heroArtwork = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (art != null) load(art) { crossfade(true) }
            contentDescription = "${item.name} artwork"
        }
        val tvLayout = TvFocus.isTv(this)
        if (!tvLayout) {
            hero.addView(heroArtwork, FrameLayout.LayoutParams(-1, -1))
            hero.addView(android.view.View(this).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x22000000, 0xE60B0D10.toInt(), MobileUi.BG))
            }, FrameLayout.LayoutParams(-1, -1))
        } else hero.setBackgroundColor(Color.TRANSPARENT)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(MobileUi.dp(this@MobileVodDetailsActivity, 18), MobileUi.dp(this@MobileVodDetailsActivity, 16), MobileUi.dp(this@MobileVodDetailsActivity, 18), 0) }
        top.addView(MobileUi.iconButton(this, R.drawable.ic_ui_back, "Back", Color.WHITE, 9) { finish() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_back, Color.WHITE, 9, 0x66000000)
        }, LinearLayout.LayoutParams(MobileUi.dp(this, 40), MobileUi.dp(this, 40)))
        hero.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val tv = TvFocus.isTv(this)
        // TV: a shorter backdrop (the title and buttons are on the first screen) and TV-safe margins.
        // TV: the backdrop fills the screen behind the page (set up below); only the top bar is here.
        content.addView(hero, LinearLayout.LayoutParams(-1, if (tv) MobileUi.dp(this, 64) else MobileUi.dp(this, 330)))

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val side = if (tv) 48 else 20
            // TV: the title block sits low on the first screen, over the backdrop.
            val topPad = if (tv) (resources.displayMetrics.heightPixels * 0.2f).toInt() else MobileUi.dp(this@MobileVodDetailsActivity, 4)
            setPadding(MobileUi.dp(this@MobileVodDetailsActivity, side), topPad, MobileUi.dp(this@MobileVodDetailsActivity, side), MobileUi.dp(this@MobileVodDetailsActivity, 28))
        }
        val textWidth = (resources.displayMetrics.widthPixels * 0.55f).toInt()
        details.addView(MobileUi.text(this, item.name, if (tv) TvType.TITLE else 26f, true).apply {
            setLineSpacing(0f, 1.02f); if (tv) { maxWidth = textWidth; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        }, LinearLayout.LayoutParams(-1, -2))
        val metadata = listOfNotNull(
            meta.year.takeIf { it.isNotBlank() },
            meta.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
            meta.duration.takeIf { it.isNotBlank() },
            item.categoryName.takeIf { it.isNotBlank() }
        ).joinToString("   ·   ")
        if (metadata.isNotBlank()) details.addView(MobileUi.text(this, metadata, 13f).apply { setTextColor(MobileUi.ACCENT) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 9) })
        if (meta.description.isNotBlank()) details.addView(MobileUi.text(this, meta.description, 14.5f).apply {
            setTextColor(if (tv) 0xFFD5DDE4.toInt() else MobileUi.MUTED); setLineSpacing(MobileUi.dp(this@MobileVodDetailsActivity, 3).toFloat(), 1f)
            if (tv) { maxWidth = textWidth; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 17) })
        if (meta.genres.isNotBlank() && !tv) details.addView(MobileUi.text(this, "Genres  ·  ${meta.genres}", 12.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 13) })

        // Part of the page itself (no boxed card); rails inside run to the screen edges.
        tmdbSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        details.addView(tmdbSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 18) })
        renderTmdbStatus()

        // One compact row: Play · Start over · Download · Cast · Open with
        actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val cursor = WatchHistory.resume(this, item.sourceId, item.uid, item.kind.name, item.id)
        continuing = cursor >= 5_000L
        // TV: buttons as pills in one row (Play filled), not stretched across the screen.
        fun chipParams() = if (tv) LinearLayout.LayoutParams(-2, MobileUi.dp(this, 46)).apply { marginEnd = MobileUi.dp(this@MobileVodDetailsActivity, 10) }
            else LinearLayout.LayoutParams(0, -2, 1f)
        val playChip = MobileUi.actionChip(this, R.drawable.ic_ui_play, playLabel(), MobileUi.ACCENT_STRONG) {
            launchPlayback(forceResume = continuing)
        }
        playChipRef = playChip
        actions.addView(playChip, chipParams())
        // TV: the page opens on Play / Resume.
        if (tv) playChip.postDelayed({ if (!isFinishing) playChip.requestFocus() }, 150)
        // Always made, shown only once the movie has been part-watched (so it can appear when
        // you come back from the player without rebuilding the page).
        startOverChip = MobileUi.actionChip(this, R.drawable.ic_ui_restart, "Start over") {
            launchPlayback(startFromBeginning = true) }.apply { visibility = if (continuing) View.VISIBLE else View.GONE }
        actions.addView(startOverChip, chipParams())
        fun laterLabel() = if (WatchLater.contains(this, item)) "On list" else "Watch later"
        val laterChip = MobileUi.actionChip(this, R.drawable.ic_ui_add, laterLabel()) { }
        laterChip.setOnClickListener {
            val added = WatchLater.toggle(this, item)
            laterChip.text = laterLabel()
            Toast.makeText(this, if (added) "Added to Watch later" else "Removed from Watch later", Toast.LENGTH_SHORT).show()
        }
        actions.addView(laterChip, chipParams())
        val routeButton = MediaRouteButton(this).apply {
            contentDescription = "Choose a TV or display"
            setBackgroundColor(Color.TRANSPARENT)
            alpha = 0f
        }
        castRouteButton = routeButton
        castController = AureaCastController(this, routeButton, object : AureaCastController.Listener {
            override fun onCastSessionConnected(restored: Boolean) {
                if (pendingDetailsCast) startDetailsCastLoad()
            }
            override fun onCastSessionEnded(lastPositionMs: Long) {
                pendingDetailsCast = false
                if (castingOfflineFile) AureaOfflineCastServer.stop()
                castingOfflineFile = false
            }
            override fun onCastError(message: String) {
                Toast.makeText(this@MobileVodDetailsActivity, message, Toast.LENGTH_LONG).show()
            }
        })
        favoriteButton = TextView(this).apply {
            text = if (isFavorite) "♥\uFE0E" else "♡"
            textSize = 19f; gravity = Gravity.CENTER
            setTextColor(if (isFavorite) MobileUi.ACCENT else Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()); setStroke(MobileUi.dp(this@MobileVodDetailsActivity, 1), 0x88707B85.toInt()) }
            elevation = MobileUi.dp(this@MobileVodDetailsActivity, 5).toFloat()
            contentDescription = if (isFavorite) "Remove from favourites" else "Add to favourites"
            setOnClickListener { button ->
                val target = item
                lifecycleScope.launch {
                    val saved = withContext(Dispatchers.IO) { db.toggleFavorite(target) }
                    isFavorite = saved
                    (button as TextView).text = if (saved) "♥\uFE0E" else "♡"
                    button.setTextColor(if (saved) MobileUi.ACCENT else Color.WHITE)
                    button.contentDescription = if (saved) "Remove from favourites" else "Add to favourites"
                    Toast.makeText(this@MobileVodDetailsActivity, if (saved) "Added to favourites" else "Removed from favourites", Toast.LENGTH_SHORT).show()
                }
            }
        }
        hero.addView(favoriteButton, FrameLayout.LayoutParams(MobileUi.dp(this, 36), MobileUi.dp(this, 36), Gravity.TOP or Gravity.END).apply {
            topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 16); marginEnd = MobileUi.dp(this@MobileVodDetailsActivity, 18)
        })
        // ✓ Watched: counts as seen and teaches recommendations what you like.
        val watchedButton = TextView(this).apply {
            textSize = 17f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()); setStroke(MobileUi.dp(this@MobileVodDetailsActivity, 1), 0x88707B85.toInt()) }
            elevation = MobileUi.dp(this@MobileVodDetailsActivity, 5).toFloat()
        }
        fun showWatched(watched: Boolean) {
            watchedButton.text = "✓"
            watchedButton.setTextColor(if (watched) MobileUi.ACCENT else 0x99FFFFFF.toInt())
            watchedButton.contentDescription = if (watched) "Watched. Select to mark as not watched" else "Mark as watched"
        }
        showWatched(WatchedTitles.isWatched(this, item))
        watchedButton.setOnClickListener {
            val watched = !WatchedTitles.isWatched(this, item)
            WatchedTitles.set(this, item, watched)
            showWatched(watched)
            Toast.makeText(this, if (watched) "Marked as watched" else "Marked as not watched", Toast.LENGTH_SHORT).show()
        }
        hero.addView(watchedButton, FrameLayout.LayoutParams(MobileUi.dp(this, 36), MobileUi.dp(this, 36), Gravity.TOP or Gravity.END).apply {
            topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 16); marginEnd = MobileUi.dp(this@MobileVodDetailsActivity, 64)
        })
        downloadButton = MobileUi.actionChip(this, R.drawable.ic_ui_download, when { movieOfflineSaved -> "Saved"; movieDownloadQueued -> "Queued"; else -> "Download" }) {
            if (!movieDownloadBusy) {
                movieDownloadBusy = true
                downloadButton.isEnabled = false
                downloadButton.text = "…"
                lifecycleScope.launch {
                    try {
                        // All file/database/WorkManager operations run off the UI thread.
                        val current = withContext(Dispatchers.IO) {
                            OfflineContentStore.find(this@MobileVodDetailsActivity, item.sourceId, Kind.MOVIE, item.uid)
                        }
                        if (current != null) {
                            withContext(Dispatchers.IO) { OfflineContentStore.remove(this@MobileVodDetailsActivity, current) }
                            movieOfflineSaved = false
                            movieDownloadQueued = false
                            if (!isFinishing && !isDestroyed) {
                                downloadButton.text = "Download"
                                Toast.makeText(this@MobileVodDetailsActivity, "Removed from offline content", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            withContext(Dispatchers.IO) { OfflineDownloadManager.enqueue(this@MobileVodDetailsActivity, item) }
                            movieDownloadQueued = true
                            if (!isFinishing && !isDestroyed) {
                                downloadButton.text = "Queued"
                                // Just a short note; progress, pause and cancel are in Downloads.
                                Toast.makeText(this@MobileVodDetailsActivity, "Downloading… (see Downloads)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (!isFinishing && !isDestroyed) {
                            downloadButton.text = if (movieOfflineSaved) "Saved" else "Download"
                            Toast.makeText(this@MobileVodDetailsActivity, "Could not start the download. Check storage and try again.", Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        movieDownloadBusy = false
                        if (!isFinishing && !isDestroyed) downloadButton.isEnabled = true
                    }
                }
            }
        }
        actions.addView(downloadButton, chipParams())
        if (!tv) actions.addView(MobileUi.actionChip(this, R.drawable.ic_ui_cast, "Cast") {   // the TV is the screen
            pendingDetailsCast = true
            if (castController?.hasSession() == true) startDetailsCastLoad() else routeButton.performClick()
        }, chipParams())
        actions.addView(MobileUi.actionChip(this, R.drawable.ic_ui_open, "Open with") {
            ExternalMediaHandoff.offer(this@MobileVodDetailsActivity, db, item)
        }, chipParams())
        actions.addView(routeButton, LinearLayout.LayoutParams(MobileUi.dp(this, 1), MobileUi.dp(this, 1)))
        // Actions directly under the title, before the description.
        details.addView(actions, if (metadata.isNotBlank()) 2 else 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 14) })
        content.addView(details)
        scroll.addView(content)
        if (tv) {
            // One large Play / Resume; everything else is a small round icon, named under the row
            // when selected. Favourite and Watched join the same row.
            hero.removeView(favoriteButton); hero.removeView(watchedButton)
            actions.addView(favoriteButton, actions.indexOfChild(routeButton))
            actions.addView(watchedButton, actions.indexOfChild(routeButton))
            val caption = TvDetailsLayout.caption(this)
            for (i in 0 until actions.childCount) {
                val v = actions.getChildAt(i) as? TextView ?: continue
                if (v === playChip) TvDetailsLayout.play(v) else TvDetailsLayout.icon(v, caption)
            }
            details.addView(caption, details.indexOfChild(actions) + 1)
            root.addView(TvDetailsLayout.stage(this, heroArtwork, scroll), LinearLayout.LayoutParams(-1, 0, 1f))
        } else root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Movies")
        root.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        MobileIme.pinBottomNavigation(this, root, bottomNavigation)
        loadTmdbMetadata(meta.year)
    }

    private fun startDetailsCastLoad() {
        if (!pendingDetailsCast || isFinishing || isDestroyed) return
        val controller = castController ?: return
        if (!controller.hasSession()) return
        pendingDetailsCast = false
        lifecycleScope.launch {
            var localStarted = false
            try {
                var castRelayUrl: String? = null
                val prepared = withContext(Dispatchers.IO) {
                    val saved = OfflineContentStore.find(this@MobileVodDetailsActivity, item.sourceId, Kind.MOVIE, item.uid)
                    if (saved != null) {
                        val localUrl = AureaOfflineCastServer.start(this@MobileVodDetailsActivity, saved)
                        val payload = AureaCastPayloadFactory.localFile(localUrl, saved.mimeType, saved.extension)
                        Triple(payload, localUrl, saved.mimeType)
                    } else {
                        val source = db.source(item.sourceId) ?: throw IOException("The IPTV source is no longer available")
                        val effectiveXtream = XtreamM3uApiCapability.providerSource(this@MobileVodDetailsActivity, source)
                        val payload: org.json.JSONObject
                        val defaultUrl: String?
                        if (effectiveXtream != null && source.type == SourceType.M3U && item.url.isBlank()) {
                            // API-only catalogue rows use TV-side Xtream login. Real M3U
                            // rows retain their signed playlist URL and header contract.
                            val url = XtreamProvider(effectiveXtream).playbackUrl(item)
                            castRelayUrl = url
                            payload = AureaCastPayloadFactory.fromSource(effectiveXtream, item, url)
                            defaultUrl = AureaCastPayloadFactory.publicDefaultReceiverUrl(payload)
                        } else {
                            val resolved = when (source.type) {
                                SourceType.XTREAM -> item.url.ifBlank { XtreamProvider(source).playbackUrl(item) }
                                SourceType.STALKER -> SourceMediaResolver.resolve(this@MobileVodDetailsActivity, source, item)
                                SourceType.M3U -> item.url
                            }
                            castRelayUrl = resolved
                            payload = AureaCastPayloadFactory.fromSource(source, item, resolved)
                            defaultUrl = AureaCastPayloadFactory.publicDefaultReceiverUrl(payload)
                        }
                        Triple(payload, defaultUrl, payload.optString("contentType"))
                    }
                }
                localStarted = prepared.first.optString("type") == "local-file"
                val position = WatchHistory.resume(this@MobileVodDetailsActivity, item.sourceId, item.uid, item.kind.name, item.id)
                controller.load(item.name, false, prepared.third, position, prepared.first, prepared.second,
                    relayRawUrl = castRelayUrl,
                    relaySourceId = item.sourceId, relayKind = item.kind.name, relayUid = item.uid) { success, reason ->
                    if (success) {
                        castingOfflineFile = localStarted
                        Toast.makeText(this@MobileVodDetailsActivity, "Playing on TV", Toast.LENGTH_SHORT).show()
                        // Open the player: it sees the TV already playing this title and shows the
                        // casting remote (play/pause, seek, volume, subtitles and sync) without
                        // starting anything on the phone.
                        if (!isFinishing && !isDestroyed) launchPlayback()
                    } else {
                        pendingDetailsCast = false
                        if (localStarted) AureaOfflineCastServer.stop()
                        castingOfflineFile = false
                        Toast.makeText(this@MobileVodDetailsActivity, reason ?: "Could not start casting", Toast.LENGTH_LONG).show()
                        controller.endSession(true)
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                if (localStarted) AureaOfflineCastServer.stop()
                throw cancel
            } catch (failure: Exception) {
                if (localStarted) AureaOfflineCastServer.stop()
                Toast.makeText(this@MobileVodDetailsActivity,
                    UserError.text(failure, "This VOD could not be prepared for casting"), Toast.LENGTH_LONG).show()
                controller.endSession(true)
            }
        }
    }

    private fun renderTmdbStatus(message: String = "") {
        if (!::tmdbSection.isInitialized) return
        tmdbSection.removeAllViews()
        tmdbSection.addView(MobileUi.text(this, "MORE DETAILS · TMDB", 10.5f, true).apply { setTextColor(MobileUi.ACCENT) })
        val detail = when {
            !TmdbSettings.enabled(this) || TmdbSettings.apiKey(this).isBlank() -> "Add a TMDB key in Settings for artwork and cast."
            message.isNotBlank() -> message
            else -> "Loading title details…"
        }
        tmdbSection.addView(MobileUi.text(this, detail, 12.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 6) })
    }

    private fun loadTmdbMetadata(yearHint: String) {
        if (!TmdbSettings.enabled(this) || TmdbSettings.apiKey(this).isBlank()) {
            if (::tmdbSection.isInitialized) {
                tmdbSection.removeAllViews()
                tmdbSection.addView(TmdbFixMatch.offHint(this))
            }
            return
        }
        renderTmdbStatus()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { TmdbClient.lookup(this@MobileVodDetailsActivity, item) }
            }
            if (isFinishing || isDestroyed) return@launch
            val metadata = result.getOrNull()
            tmdbSection.removeAllViews()
            tmdbSection.addView(MobileUi.text(this@MobileVodDetailsActivity, "MORE DETAILS · TMDB", 10.5f, true).apply { setTextColor(MobileUi.ACCENT) })
            if (metadata == null) {
                val reason = result.exceptionOrNull()?.message?.takeIf { it.contains("API key", true) }
                    ?: (com.techgorb.iptv.nativeapp.data.TmdbClient.lastError ?: "No TMDB match.")
                tmdbSection.addView(MobileUi.text(this@MobileVodDetailsActivity, reason, 12.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileVodDetailsActivity, 6) })
                tmdbSection.addView(TmdbFixMatch.link(this@MobileVodDetailsActivity, item) { loadTmdbMetadata(yearHint) })
                return@launch
            }
            // TMDB backdrops are wide; provider artwork is usually a portrait poster.
            if (metadata.backdropUrl.isNotBlank()) heroArtwork.load(metadata.backdropUrl) { crossfade(true) }
            TmdbExtrasView.renderFull(this@MobileVodDetailsActivity, tmdbSection, metadata, item, "MORE DETAILS · TMDB", bleedDp = 20) { loadTmdbMetadata(yearHint) }
        }
    }

    private fun launchPlayback(startFromBeginning: Boolean = false, forceResume: Boolean = false) {
        startActivity(Intent(this, MobilePlayerActivity::class.java)
            .putExtra("sourceId", item.sourceId)
            .putExtra("itemId", item.uid)
            .putExtra("kind", item.kind.name)
            .putExtra("offlineOnly", movieOfflineSaved || offlineOnlyRequested)
            .putExtra("startFromBeginning", startFromBeginning)
            .putExtra("forceResume", forceResume))
    }
}
