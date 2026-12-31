package com.techgorb.iptv.nativeapp.ui

import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.OfflineContentStore
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.OpenSubtitlesClient
import com.techgorb.iptv.nativeapp.data.AutoSubtitles
import com.techgorb.iptv.nativeapp.data.SubtitleFileImporter
import com.techgorb.iptv.nativeapp.data.SubtitleMemory
import com.techgorb.iptv.nativeapp.provider.LocalStreamProxy
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.ChannelCustomizations
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.provider.IptvRequestProfiles
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

/**
 * Internal LibVLC playback surface. AUREA uses it first for ordinary online
 * streams and offline files. When it cannot open a stream, the owning phone
 * player automatically retries through Media3 without asking the viewer.
 * It also remains available as a last compatibility route for Media3 failures.
 *
 * The URL and headers are received only through an explicit internal Activity
 * intent. They are never written to logs, history or saved preferences.
 */
class VlcFallbackActivity : AppCompatActivity(), TvRemoteKeys {
    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var playerRoot: FrameLayout
    private lateinit var videoHost: FrameLayout
    private var vodInfoPanel: LinearLayout? = null
    private var orientationLocked = false
    private var fullscreenOverride = false
    private var windowedOverride = false
    private lateinit var controls: LinearLayout
    private lateinit var playerChrome: UnifiedPlayerChrome
    private lateinit var playerActionSheet: PlayerActionSheet
    private var castController: AureaCastController? = null
    private var castOwnsPlayback = false
    private var castLoadPending = false
    private var castPreviousLocalPlaying = false
    private var currentRawUrl = ""
    private var activityStarted = false
    private lateinit var playButton: TextView
    private lateinit var speedButton: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var elapsedLabel: TextView
    private lateinit var durationLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var titleLabel: TextView
    private lateinit var aspectButton: TextView
    private lateinit var audioButton: TextView
    private lateinit var subtitleButton: TextView
    private lateinit var moreButton: TextView
    private lateinit var gestureSurface: View
    private lateinit var gestureHint: TextView
    private var isLive = false
    private var switchingLiveChannel = false
    private var gestureMode = 0 // 0 tap, 1 seek/channel, 2 brightness, 3 volume
    private var gestureDownX = 0f
    private var gestureDownY = 0f
    private var gestureStartPosition = 0L
    private var gestureSeekTarget = 0L
    private var gestureStartVolume = 0
    private var gestureStartBrightness = 0.5f
    private var aspectModeIndex = 0
    private val aspectModes = listOf("Best fit", "Fill screen", "Stretch", "16:9", "4:3", "21:9")
    private val db by lazy { CatalogDatabase(this) }
    private val gestureHintHide = Runnable { if (::gestureHint.isInitialized) gestureHint.visibility = View.GONE }
    private val subtitleFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                try {
                    val contentKey = "${sourceId}_${itemUid}"
                    val imported = withContext(Dispatchers.IO) {
                        val result = SubtitleFileImporter.importUri(this@VlcFallbackActivity, uri, contentKey)
                        SubtitleMemory.save(this@VlcFallbackActivity, sourceId, itemUid, result.file, 0L, "local")
                        result
                    }
                    activateDownloadedSubtitle(imported.file)
                    Toast.makeText(this@VlcFallbackActivity, "Subtitle added: ${imported.displayName}", Toast.LENGTH_LONG).show()
                } catch (failure: Exception) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    Toast.makeText(this@VlcFallbackActivity, UserError.text(failure, "Could not import subtitle"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private var controlsVisible = true
    private var seeking = false
    private var resumeWhenForeground = false
    private var startPositionMs = 0L
    private var lastKnownPositionMs = 0L
    private var sourceId = -1L
    private var sourceType = "M3U"
    private var kindName = Kind.MOVIE.name
    private var itemUid = ""
    private var itemLegacyId = ""
    private var title = "Now playing"
    private var categoryId = ""
    private var parentId = ""
    private var lastHistoryWriteAt = 0L
    private var isPrimaryAttempt = false
    private var primaryPlaybackStarted = false
    private var primaryFallbackIssued = false
    private var alternateUrls: List<String> = emptyList()
    private var alternateUrlIndex = 0
    private var requestedTracksApplied = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideControls = Runnable { setControlsVisible(false) }
    private val primaryStartupTimeout = Runnable {
        if (isPrimaryAttempt && !primaryPlaybackStarted && !isFinishing && !isDestroyed) {
            PlaybackDiagnostics.record(
                this, "PRIMARY_VLC_STARTUP_TIMEOUT", sourceType, kindName,
                safeTime(), 0L, 1, null, "automatic=true next_engine=media3"
            )
            returnToMedia3("startup_timeout")
        }
    }
    private var frameRateChecked = false

    /** TV: once the film's frame rate is known, switch the screen to a matching refresh rate. */
    private fun matchFrameRate(player: MediaPlayer, attempt: Int) {
        if (isLive || !TvFocus.isTv(this) || !com.techgorb.iptv.nativeapp.data.FeaturePreferences.matchFrameRate(this)) return
        if (isFinishing || isDestroyed || mediaPlayer !== player) return
        val track = runCatching { player.currentVideoTrack }.getOrNull()
        val fps = if (track != null && track.frameRateDen > 0) track.frameRateNum.toFloat() / track.frameRateDen else 0f
        if (fps <= 0f) {
            if (attempt < 6) mainHandler.postDelayed({ matchFrameRate(player, attempt + 1) }, 500L)
            return
        }
        val note = runCatching { FrameRateMatch.apply(this, fps) }.getOrNull() ?: return
        com.techgorb.iptv.nativeapp.data.AppLog.record(this, "PLAYBACK", "FRAME_RATE_MATCH",
            "fps=${"%.3f".format(fps)} size=${track?.width}x${track?.height} display=$note")
    }

    private var lastDisplayedFrames = -1
    private var lastLostFrames = 0
    private var lastFrameNoteAt = 0L

    /** Every 15 s: if VLC dropped more than 3% of frames, note it with what else was busy. */
    private val frameStatsTask = object : Runnable {
        override fun run() {
            val player = mediaPlayer ?: return
            if (isFinishing || isDestroyed) return
            runCatching {
                val stats = player.media?.stats
                if (stats != null && player.isPlaying) {
                    val shown = stats.displayedPictures
                    val lost = stats.lostPictures
                    if (lastDisplayedFrames >= 0) {
                        val dShown = shown - lastDisplayedFrames
                        val dLost = lost - lastLostFrames
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (dLost > 0 && dLost * 100 > (dShown + dLost) * 3 && now - lastFrameNoteAt > 60_000L) {
                            lastFrameNoteAt = now
                            @Suppress("DEPRECATION")
                            val hz = runCatching { (if (android.os.Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay)?.mode?.refreshRate }.getOrNull()
                            val track = runCatching { player.currentVideoTrack }.getOrNull()
                            val fps = if (track != null && track.frameRateDen > 0) track.frameRateNum.toFloat() / track.frameRateDen else 0f
                            com.techgorb.iptv.nativeapp.data.AppLog.record(this@VlcFallbackActivity, "PLAYBACK", "VLC_FRAMES_DROPPED",
                                "shown=$dShown dropped=$dLost fps=${"%.3f".format(fps)} size=${track?.width}x${track?.height} displayHz=$hz " +
                                    "inputKbps=${(stats.inputBitrate * 8000f).toInt()} decoder=${PlayerDecoderPreference.get(this@VlcFallbackActivity)} " +
                                    "libraryRefreshing=${com.techgorb.iptv.nativeapp.data.CatalogRefreshQueue.lock.isLocked}")
                        }
                    }
                    lastDisplayedFrames = shown
                    lastLostFrames = lost
                }
            }
            mainHandler.postDelayed(this, FRAME_STATS_EVERY_MS)
        }
    }

    private var stuckShown = -1
    private var stuckAudio = -1
    private var stuckChecks = 0

    /** Live: the picture stops while sound plays (an interlaced SD channel sent as separate
     * fields with no keyframes froze VLC's hardware decoder, and Media3's). Reopen it once in
     * software and remember that for the channel. */
    private val stuckPictureTask = object : Runnable {
        override fun run() {
            val player = mediaPlayer ?: return
            if (isFinishing || isDestroyed || !isLive) return
            if (PlayerDecoderPreference.needsSoftwareVideo(this@VlcFallbackActivity, sourceId, itemUid)) return
            val stats = runCatching { player.media?.stats }.getOrNull()
            val hasVideo = runCatching { player.videoTracksCount > 0 }.getOrDefault(false)
            if (stats != null && player.isPlaying && hasVideo) {
                val shown = stats.displayedPictures
                val audio = stats.decodedAudio
                stuckChecks = if (stuckShown >= 0 && audio > stuckAudio && shown - stuckShown < 2) stuckChecks + 1 else 0
                stuckShown = shown
                stuckAudio = audio
                if (stuckChecks >= 4) {
                    val vlc = libVlc ?: return
                    com.techgorb.iptv.nativeapp.data.AppLog.record(this@VlcFallbackActivity, "PLAYBACK", "VLC_PICTURE_STUCK",
                        "shown=$shown decodedVideo=${stats.decodedVideo} decodedAudio=$audio title=\"${title.take(60)}\" next=software")
                    PlayerDecoderPreference.markSoftwareVideo(this@VlcFallbackActivity, sourceId, itemUid)
                    runCatching {
                        val media = createVlcMedia(vlc, currentRawUrl)
                        player.setMedia(media)
                        media.release()
                        player.play()
                    }
                    return
                }
            } else stuckChecks = 0
            mainHandler.postDelayed(this, 2_000L)
        }
    }

    private fun startStuckPictureWatch() {
        mainHandler.removeCallbacks(stuckPictureTask)
        stuckShown = -1; stuckAudio = -1; stuckChecks = 0
        if (isLive) mainHandler.postDelayed(stuckPictureTask, 2_000L)
    }

    private val timelineTask = object : Runnable {
        override fun run() {
            updateTimeline()
            if (!isFinishing && !isDestroyed) mainHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val rawUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        currentRawUrl = rawUrl
        isPrimaryAttempt = intent.getBooleanExtra(EXTRA_PRIMARY_ATTEMPT, false)
        alternateUrls = intent.getStringArrayListExtra(EXTRA_ALTERNATE_URLS)
            ?.map { it.trim() }?.filter { it.isNotBlank() }?.distinct().orEmpty()
        if (alternateUrls.isEmpty() && rawUrl.isNotBlank()) alternateUrls = listOf(rawUrl)
        alternateUrlIndex = 0
        if (rawUrl.isBlank()) {
            if (isPrimaryAttempt) returnToMedia3("empty_url") else {
                Toast.makeText(this, "This stream couldn't be opened.", Toast.LENGTH_LONG).show()
                finish()
            }
            return
        }
        sourceId = intent.getLongExtra(EXTRA_SOURCE_ID, -1L)
        sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE).orEmpty().ifBlank { "M3U" }
        kindName = intent.getStringExtra(EXTRA_KIND).orEmpty().ifBlank { Kind.MOVIE.name }
        itemUid = intent.getStringExtra(EXTRA_ITEM_UID).orEmpty()
        itemLegacyId = intent.getStringExtra(EXTRA_ITEM_ID).orEmpty()
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Now playing" }
        categoryId = intent.getStringExtra(EXTRA_CATEGORY_ID).orEmpty()
        parentId = intent.getStringExtra(EXTRA_PARENT_ID).orEmpty()
        isLive = kindName == Kind.LIVE.name
        requestedOrientation = if (isLive) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
        enterImmersiveMode()
        // Every title starts in Best fit (the whole picture, its own shape). Another size chosen
        // with the size button lasts for this playback only.
        aspectModeIndex = 0
        startPositionMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L).coerceAtLeast(0L)
        lastKnownPositionMs = startPositionMs

        val request = PlaylistUrls.parse(rawUrl)
        val streamUri = Uri.parse(request.url)
        val scheme = streamUri.scheme.orEmpty().lowercase()
        val allowInsecureHttp = intent.getBooleanExtra(EXTRA_ALLOW_HTTP, false)
        if (scheme == "http" && !allowInsecureHttp) {
            if (isPrimaryAttempt) returnToMedia3("http_not_allowed")
            else showFatal("This source needs a secure connection. Check its connection settings.")
            return
        }
        if (scheme !in setOf("http", "https", "rtsp", "rtsps", "file", "content")) {
            if (isPrimaryAttempt) returnToMedia3("unsupported_scheme")
            else showFatal("This stream type isn't supported on this device.")
            return
        }

        buildPlayerUi()
        initializeVlc(request.url, request.headers)
    }

    private fun buildPlayerUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        playerRoot = root
        videoHost = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(videoHost, FrameLayout.LayoutParams(-1, -1, Gravity.TOP))
        if (!isLive) {
            vodInfoPanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(28))
                setBackgroundColor(MobileUi.BG)
                addView(TextView(this@VlcFallbackActivity).apply {
                    text = title; textSize = 19f; setTextColor(Color.WHITE); maxLines = 2
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                }, LinearLayout.LayoutParams(-1, -2))
                addView(TextView(this@VlcFallbackActivity).apply {
                    text = "NOW PLAYING  ·  VIDEO"; textSize = 10f; setTextColor(MobileUi.MUTED); letterSpacing = 0.12f
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                addView(TextView(this@VlcFallbackActivity).apply {
                    text = if (TvFocus.isTvContextPublic(this@VlcFallbackActivity)) "" else "Rotate your phone for full-screen playback. Use the lock button to keep the current orientation."
                    textSize = 12f; setTextColor(MobileUi.MUTED)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            root.addView(vodInfoPanel, FrameLayout.LayoutParams(-1, -1, Gravity.TOP))
        }
        videoLayout = VLCVideoLayout(this).apply {
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        videoHost.addView(videoLayout, FrameLayout.LayoutParams(-1, -1))

        // This Activity-owned surface receives touch input independently of the
        // LibVLC SurfaceView. The shared chrome is non-clickable except for its
        // own buttons, so gestures remain available across VLC surface recreation.
        gestureSurface = View(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Video gesture area"
            setBackgroundColor(Color.TRANSPARENT)
        }
        videoHost.addView(gestureSurface, FrameLayout.LayoutParams(-1, -1))

        playerChrome = UnifiedPlayerChrome(
            this, videoHost, title, isLive,
            UnifiedPlayerChrome.Callbacks(
                onClose = { closePlayer() },
                onPlayPause = { togglePlayback() },
                onSeekBackward = { seekBy(-10_000L) },
                onSeekForward = { seekBy(10_000L) },
                onPreviousChannel = { switchLiveChannel(-1) },
                onNextChannel = { switchLiveChannel(1) },
                onAudio = { showAudioTracks(it) },
                onSubtitles = { showSubtitleTracks() },
                onSpeed = { showPlaybackSpeeds() },
                onAspectRatio = { setAspectRatio((aspectModeIndex + 1) % aspectModes.size) },
                onMore = { showAdvancedControls() },
                onToggleRotationLock = { toggleRotationLock() },
                onToggleFullscreen = { toggleFullscreen() },
                onPreviousEpisode = { stepEpisode(-1) },
                onNextEpisode = { stepEpisode(1) },
                onEpisodes = { if (isLive) showChannelList() else if (TvFocus.isTv(this) && kindName == Kind.SERIES.name && parentId.isNotBlank()) openEpisodeRail() else showEpisodeList() }
            )
        )
        playerChrome.setEpisodeMode(!isLive && kindName == Kind.SERIES.name && parentId.isNotBlank())
        playerChrome.setChannelListMode(isLive)
        if (isLive) mainHandler.post(liveInfoTask)
        castController = AureaCastController(this, playerChrome.castButton, object : AureaCastController.Listener {
            override fun onCastSessionConnected(restored: Boolean) {
                if (restored && castController?.isPlayingTitle(title) == true) {
                    castOwnsPlayback = true; showCastPanel()
                    castLoadPending = false
                    castPreviousLocalPlaying = false
                    lastKnownPositionMs = castController?.positionMs() ?: lastKnownPositionMs
                    mediaPlayer?.let { local -> TEARDOWN.execute { runCatching { local.stop() } } }
                    updatePlayButton()
                    Toast.makeText(this@VlcFallbackActivity, "Connected to TV", Toast.LENGTH_SHORT).show()
                } else {
                    startCastHandoff()
                }
            }
            override fun onCastSessionEnded(lastPositionMs: Long) {
                castLoadPending = false
                val wasCasting = castOwnsPlayback
                if (!wasCasting) { castOwnsPlayback = false; hideCastPanel(); return }
                if (lastPositionMs > 0L) lastKnownPositionMs = lastPositionMs
                // Wait for an automatic reconnect before touching the phone player
                // (a second provider connection drops the TV on one-connection accounts).
                castEndGraceToken++
                val token = castEndGraceToken
                setStatus("TV connection lost · reconnecting…")
                mainHandler.postDelayed({
                    if (token != castEndGraceToken || isFinishing || isDestroyed) return@postDelayed
                    if (castController?.hasSession() == true) {
                        setStatus("")
                        if (castController?.isConnected() == true) showCastPanel()
                        else { castOwnsPlayback = false; startCastHandoff() }
                        return@postDelayed
                    }
                    castOwnsPlayback = false; hideCastPanel()
                    AureaOfflineCastServer.stop()
                    awaitingPhoneResumeAfterCast = true
                    setStatus("Casting ended · tap ▶\uFE0E to continue on this device")
                    updatePlayButton(); showControls()
                }, 8_000L)
            }
            override fun onCastError(message: String) {
                Toast.makeText(this@VlcFallbackActivity, message, Toast.LENGTH_LONG).show()
            }
            override fun onCastItemFinished() { castAutoNextEpisode() }
        })
        controls = playerChrome.overlay
        titleLabel = playerChrome.titleView
        seekBar = playerChrome.seekBar
        elapsedLabel = playerChrome.elapsedView
        durationLabel = playerChrome.durationView
        playButton = playerChrome.playPauseButton
        speedButton = playerChrome.speedButton
        aspectButton = playerChrome.aspectButton
        audioButton = playerChrome.audioButton
        subtitleButton = playerChrome.subtitlesButton
        moreButton = playerChrome.moreButton
        playerChrome.setSpeed(intent.getFloatExtra(EXTRA_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f))
        playerChrome.setAspectLabel(aspectModes[aspectModeIndex])

        // TV: Left / Right on the progress bar seek (10 s a press, faster while held).
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (!TvFocus.isTv(this) || isLive || castOwnsPlayback ||
                (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT)) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) remoteSeek(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, event) else remoteSeeker.release()
            true
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val length = mediaPlayer?.getLength()?.coerceAtLeast(0L) ?: 0L
                    if (length > 0L) elapsedLabel.text = formatTime(length * progress / 1000L)
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {
                seeking = true
                showControls()
            }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (castOwnsPlayback) {
                    val length = castController?.durationMs() ?: 0L
                    if (!isLive && length > 0L) {
                        val target = length * (bar?.progress ?: 0) / 1000L
                        castController?.seekTo(target)
                        lastKnownPositionMs = target
                    }
                } else {
                    val player = mediaPlayer
                    val length = player?.getLength()?.coerceAtLeast(0L) ?: 0L
                    if (!isLive && player != null && length > 0L) {
                        val target = length * (bar?.progress ?: 0) / 1000L
                        player.setTime(target)
                        lastKnownPositionMs = target
                    }
                }
                seeking = false
                updateTimeline()
                scheduleHide()
            }
        })

        statusLabel = TextView(this).apply {
            text = "Connecting…"
            textSize = 13f
            setTextColor(MobileUi.TEXT)
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = roundedBackground(0xCC141920.toInt(), dp(12))
        }
        videoHost.addView(statusLabel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        gestureHint = TextView(this).apply {
            textSize = 12f
            setTextColor(MobileUi.TEXT)
            gravity = Gravity.CENTER
            setPadding(dp(15), dp(9), dp(15), dp(9))
            background = roundedBackground(0xEE141920.toInt(), dp(12))
            visibility = View.GONE
            isClickable = false
        }
        videoHost.addView(gestureHint, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(88)
        })
        playerActionSheet = PlayerActionSheet(this, root) {
            ViewCompat.setOnApplyWindowInsetsListener(playerRoot, null)
            scheduleHide()
        }
        // TVs have no touch screen: no gesture detectors there, only remote keys.
        if (!TvFocus.isTv(this)) configureGestureControls(gestureSurface)
        setContentView(root)
        applyResponsivePlayerLayout()
        updatePlayButton()
    }

    private fun initializeVlc(url: String, headers: Map<String, String>) {
        try {
            val networkCachingMs = networkCachingMs()
            val appearance = SubtitleAppearanceSettings.load(this)
            val options = arrayListOf(
                "--network-caching=$networkCachingMs",
                "--file-caching=1500",
                "--no-http-forward-cookies",
                "--no-video-title-show",
                "--freetype-rel-fontsize=${vlcRelativeSubtitleSize(appearance.fontSizeSp)}",
                "--freetype-color=${appearance.textColor and 0x00FFFFFF}",
                "--freetype-opacity=255",
                "--freetype-background-color=${appearance.backgroundColor and 0x00FFFFFF}",
                "--freetype-background-opacity=${(appearance.backgroundOpacityPercent * 255f / 100f).toInt().coerceIn(0, 255)}",
                "--freetype-shadow-color=0",
                "--freetype-shadow-opacity=160"
            )
            val vlc = LibVLC(this, options)
            libVlc = vlc
            val player = MediaPlayer(vlc)
            mediaPlayer = player
            applySubtitleScale(player)
            player.attachViews(videoLayout, null, true, false)
            player.setEventListener(object : MediaPlayer.EventListener {
                override fun onEvent(event: MediaPlayer.Event) {
                    mainHandler.post {
                        when (event.type) {
                            MediaPlayer.Event.Opening -> setStatus("Connecting…")
                            MediaPlayer.Event.Buffering -> {
                                if (!player.isPlaying()) setStatus("Buffering…")
                            }
                            MediaPlayer.Event.Playing -> {
                                requestCarAudioFocus()
                                applySubtitleScale(player)
                                if (!requestedTracksApplied) {
                                    requestedTracksApplied = true
                                    mainHandler.postDelayed({ restoreRequestedTracks(player) }, 550L)
                                }
                                primaryPlaybackStarted = true
                                mainHandler.removeCallbacks(primaryStartupTimeout)
                                if (!frameRateChecked) { frameRateChecked = true; matchFrameRate(player, 0) }
                                mainHandler.removeCallbacks(frameStatsTask)
        mainHandler.removeCallbacks(stuckPictureTask)
                                mainHandler.postDelayed(frameStatsTask, FRAME_STATS_EVERY_MS)
                                startStuckPictureWatch()
                                setStatus("")
                                updatePlayButton()
                                if (startPositionMs > 0L) {
                                    val resumeAt = startPositionMs
                                    startPositionMs = 0L
                                    mainHandler.postDelayed({
                                        if (!isFinishing && mediaPlayer === player && resumeAt > 0L) {
                                            runCatching { player.setTime(resumeAt) }
                                            lastKnownPositionMs = resumeAt
                                        }
                                    }, 250L)
                                }
                                scheduleHide()
                            }
                            MediaPlayer.Event.Paused -> {
                                updatePlayButton()
                                // TV full screen: the slim Paused bar is enough; the controls stay away.
                                if (!(TvFocus.isTv(this@VlcFallbackActivity) && !controlsVisible)) showControls()
                            }
                            MediaPlayer.Event.Stopped -> updatePlayButton()
                            MediaPlayer.Event.EndReached -> {
                                updatePlayButton()
                                saveHistory()
                                showControls()
                                maybeAutoPlayNextEpisode(player)
                            }
                            MediaPlayer.Event.EncounteredError -> {
                                PlaybackDiagnostics.record(
                                    this@VlcFallbackActivity, "VLC_PLAYBACK_ERROR", sourceType, kindName,
                                    safeTime(player), 0L, 1, null, "engine=libvlc mediaError=true alternateIndex=$alternateUrlIndex"
                                )
                                if (tryNextAlternate(player)) return@post
                                if (isPrimaryAttempt) {
                                    returnToMedia3("libvlc_media_error")
                                } else {
                                    setStatus("This stream couldn't be played. Try another title or check that the provider is available.")
                                    updatePlayButton()
                                    showControls()
                                }
                            }
                        }
                    }
                }
            })

            val preferredAgent = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
                .getString("user_agent_$sourceId", "").orEmpty().trim()
            val playlistAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty().trim()
            val agent = validHeader(playlistAgent).ifBlank {
                validHeader(preferredAgent).ifBlank { IptvRequestProfiles.aureaUserAgent(android.os.Build.VERSION.RELEASE) }
            }
            val playUri = vlcPlaybackUri(url, headers, agent)
            com.techgorb.iptv.nativeapp.data.AppLog.record(this, "PLAYBACK", "PLAYER_STARTED",
                "engine=VLC kind=$kindName live=$isLive relay=${playUri.host == "127.0.0.1"} title=\"${title.take(60)}\" caching=${networkCachingMs}ms")
            val media = Media(vlc, playUri)
            // The user's global Hardware (default), Software or Auto choice is
            // applied to both the first LibVLC media and every alternate URL.
            if (PlayerDecoderPreference.applyTo(media, this, sourceId, itemUid)) logSoftwareVideo()
            media.addOption(":network-caching=$networkCachingMs")
            media.addOption(":file-caching=1500")
            media.addOption(":no-http-forward-cookies")
            if (isLive) media.addOption(":http-reconnect")
        if (com.techgorb.iptv.nativeapp.data.FeaturePreferences.lowDataActive(this)) {
            media.addOption(":adaptive-maxheight=${com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_HEIGHT}")
            media.addOption(":adaptive-maxwidth=${com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_WIDTH}")
        }
            applySubtitleAppearance(media, appearance)
            media.addOption(":http-user-agent=$agent")
            // LibVLC follows redirects internally and does not expose AUREA's
            // per-hop cross-origin header filter. Only the User-Agent is sent;
            // Referer, Origin, Cookie and Authorization stay on the header-aware
            // Media3 path so they can be limited to the original origin.
            val subtitlePath = intent.getStringExtra(EXTRA_SUBTITLE_PATH).orEmpty()
            if (subtitlePath.isNotBlank()) {
                val file = File(subtitlePath)
                if (file.isFile) media.addOption(":sub-file=${file.absolutePath}")
            }

            player.setMedia(media)
            media.release()
            // Already casting: this title goes to the TV, not to the phone as well
            // (a second provider connection drops the TV on one-connection accounts).
            if (castController?.hasSession() == true && !castOwnsPlayback) {
                com.techgorb.iptv.nativeapp.data.AppLog.record(this, "CAST", "SENT_TO_TV_INSTEAD_OF_PHONE", "kind=${kindName.lowercase()}")
                setStatus("Sending to TV…")
                startCastHandoff()
                return
            }
            PlaybackDiagnostics.record(
                this, if (isPrimaryAttempt) "PRIMARY_VLC_STARTED" else "VLC_FALLBACK_STARTED",
                sourceType, kindName, startPositionMs, 0L, 1, null,
                "engine=libvlc version=3.7.7 decoderPreference=${PlayerDecoderPreference.get(this)} surface=surface_view networkCachingMs=$networkCachingMs primary=$isPrimaryAttempt"
            )
            player.play()
            schedulePrimaryStartupTimeout()
            val speed = intent.getFloatExtra(EXTRA_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f)
            if (speed != 1.0f) player.setRate(speed)
            if (::speedButton.isInitialized) speedButton.text = if (speed == 1.0f) "1×" else "${speed}×"
            mainHandler.removeCallbacks(timelineTask)
            mainHandler.post(timelineTask)
        } catch (failure: Throwable) {
            PlaybackDiagnostics.record(
                this, "VLC_FALLBACK_INIT_FAILED", sourceType, kindName, safeTime(), 0L, 1, null,
                "engine=libvlc failure=${failure.javaClass.simpleName}"
            )
            if (isPrimaryAttempt) returnToMedia3("libvlc_initialization_failed")
            else {
                setStatus("This stream couldn't be played. Try another title or check that the provider is available.")
                showControls()
            }
        }
    }

    /** Auto-next for the LibVLC-first path, including cross-season transitions. */
    /** Auto next episode while casting: countdown on the phone, next episode goes to the TV. */
    private fun castAutoNextEpisode() {
        if (!castOwnsPlayback || isLive || kindName != Kind.SERIES.name || parentId.isBlank() ||
            !PlaybackPreferences.autoNextEpisode(this)) return
        val endedUid = itemUid
        if (!AutoNextEpisodeGuard.claim(sourceId, endedUid)) return
        lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
            val current = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.SERIES, endedUid) } ?: return@launch
            val next = runCatching { AutoNextEpisodeResolver.findNext(db, source, current) }.getOrNull() ?: return@launch
            runCatching { WatchedMarks.set(this@VlcFallbackActivity, sourceId, endedUid, true) }
            val accepted = kotlinx.coroutines.CompletableDeferred<Boolean>()
            NextEpisodeCountdown.show(this@VlcFallbackActivity, next.name) { accepted.complete(true) }
            kotlinx.coroutines.withTimeoutOrNull(60_000L) { accepted.await() } ?: return@launch
            if (isFinishing || isDestroyed || itemUid != endedUid || castController?.hasSession() != true) return@launch
            com.techgorb.iptv.nativeapp.data.AppLog.record(this@VlcFallbackActivity, "CAST", "AUTO_NEXT_EPISODE")
            castEpisode(source, next, 0L)
        }
    }

    /** Sends [next] to the TV in place of the episode being cast. */
    private suspend fun castEpisode(source: Source, next: MediaEntry, resumeMs: Long) {
            val nextUrl = runCatching { withContext(Dispatchers.IO) { SourceMediaResolver.resolve(this@VlcFallbackActivity, source, next) } }.getOrDefault("")
            if (nextUrl.isBlank() && source.type != SourceType.M3U) {
                Toast.makeText(this@VlcFallbackActivity, "Couldn't load this episode", Toast.LENGTH_SHORT).show(); return
            }
            itemUid = next.uid
            itemLegacyId = next.id
            title = next.name
            categoryId = next.categoryId
            parentId = next.parentId
            currentRawUrl = nextUrl
            alternateUrls = if (nextUrl.isBlank()) emptyList() else listOf(nextUrl)
            alternateUrlIndex = 0
            intent.putExtra(EXTRA_URL, nextUrl).putStringArrayListExtra(EXTRA_ALTERNATE_URLS, ArrayList(alternateUrls))
            intent.putExtra(EXTRA_ITEM_UID, next.uid).putExtra(EXTRA_ITEM_ID, next.id)
                .putExtra(EXTRA_TITLE, next.name).putExtra(EXTRA_CATEGORY_ID, next.categoryId)
                .putExtra(EXTRA_PARENT_ID, next.parentId)
            startPositionMs = resumeMs
            lastKnownPositionMs = resumeMs
            titleLabel.text = next.name
            castOwnsPlayback = false
            startCastHandoff()
    }

    /** Plays [next] in this player in place of the current episode ([expectedUid]). */
    private suspend fun switchEpisodeLocally(source: Source, next: MediaEntry, endedPlayer: MediaPlayer, resumeMs: Long, expectedUid: String) {
        val endedUid = expectedUid
        val rawUrl = withContext(Dispatchers.IO) {
            SourceMediaResolver.resolve(this@VlcFallbackActivity, source, next)
        }
        require(rawUrl.isNotBlank()) { "Provider returned no URL for this episode" }
        val streamUrl = PlaylistUrls.parse(rawUrl).url
        require(!streamUrl.startsWith("http://", true) || source.allowInsecureHttp) {
            "This episode returned HTTP but this source does not allow unencrypted connections"
        }
        if (isFinishing || isDestroyed || mediaPlayer !== endedPlayer || itemUid != endedUid) return
        val vlc = libVlc ?: return
        val speed = runCatching { endedPlayer.getRate() }.getOrDefault(1.0f).coerceIn(0.5f, 2.0f)
        saveHistory()
        val savedSubtitlePath = withContext(Dispatchers.IO) {
            SubtitleMemory.get(this@VlcFallbackActivity, source.id, next.uid)
                ?.file?.takeIf { it.isFile }?.absolutePath.orEmpty()
        }
        itemUid = next.uid
        itemLegacyId = next.id
        currentRawUrl = rawUrl
        // Every later reload (subtitle switch, retry) reads this list: without
        // resetting it the next episode's title played the previous episode.
        alternateUrls = listOf(rawUrl)
        alternateUrlIndex = 0
        intent.putStringArrayListExtra(EXTRA_ALTERNATE_URLS, arrayListOf(rawUrl))
        title = next.name
        categoryId = next.categoryId
        parentId = next.parentId
        intent.putExtra(EXTRA_ITEM_UID, next.uid)
            .putExtra(EXTRA_ITEM_ID, next.id)
            .putExtra(EXTRA_TITLE, next.name)
            .putExtra(EXTRA_CATEGORY_ID, next.categoryId)
            .putExtra(EXTRA_PARENT_ID, next.parentId)
            .putExtra(EXTRA_URL, rawUrl)
            .putExtra(EXTRA_SUBTITLE_PATH, savedSubtitlePath)
            .putExtra(EXTRA_AUDIO_TRACK_LABEL, "")
            .putExtra(EXTRA_AUDIO_TRACK_LANGUAGE, "")
            .putExtra(EXTRA_VIDEO_TRACK_LABEL, "")
            .putExtra(EXTRA_VIDEO_TRACK_LANGUAGE, "")
            .putExtra(EXTRA_SUBTITLE_TRACK_LABEL, "")
            .putExtra(EXTRA_SUBTITLE_TRACK_LANGUAGE, "")
            .putExtra(EXTRA_SUBTITLE_TRACK_STATE_KNOWN, false)
            .putExtra(EXTRA_SUBTITLE_TRACK_ENABLED, true)
            .putExtra(EXTRA_PLAYBACK_SPEED, speed)
        startPositionMs = resumeMs
        lastKnownPositionMs = resumeMs
        requestedTracksApplied = false
        titleLabel.text = next.name
        setStatus("Loading episode…")
        val media = createVlcMedia(vlc, streamUrl)
        endedPlayer.setMedia(media)
        media.release()
        endedPlayer.play()
        mainHandler.postDelayed({
            if (!isFinishing && mediaPlayer === endedPlayer) runCatching { endedPlayer.setRate(speed) }
        }, 450L)
        updatePlayButton()
        AutoNextEpisodeGuard.activate(source.id, next.uid)
    }

    /**
     * On-screen previous / next episode and the episode list: plays [target]
     * here, or on the TV while casting, resuming where it was left.
     */
    private fun playEpisode(target: MediaEntry) {
        val player = mediaPlayer
        lifecycleScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
                if (target.uid == itemUid) return@launch
                saveHistory()
                val resume = WatchHistory.resume(this@VlcFallbackActivity, source.id, target.uid, Kind.SERIES.name, target.id)
                Toast.makeText(this@VlcFallbackActivity, target.name, Toast.LENGTH_SHORT).show()
                if (castOwnsPlayback) castEpisode(source, target, resume)
                else if (player != null) switchEpisodeLocally(source, target, player, resume, itemUid)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@VlcFallbackActivity, "player", "episode not loaded", failure)
                setStatus("Couldn't load this episode")
                showControls()
            }
        }
    }

    private var episodeLookupRunning = false

    /** Previous (-1) or next (+1) episode from the on-screen buttons. */
    private fun stepEpisode(direction: Int) {
        if (isLive || kindName != Kind.SERIES.name || parentId.isBlank() || episodeLookupRunning) return
        episodeLookupRunning = true
        val fromUid = itemUid
        lifecycleScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
                val current = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.SERIES, fromUid) } ?: return@launch
                val target = if (direction > 0) AutoNextEpisodeResolver.findNext(db, source, current)
                    else EpisodeNavigator.previous(db, source, current)
                if (itemUid != fromUid || isFinishing || isDestroyed) return@launch
                if (target == null) {
                    Toast.makeText(this@VlcFallbackActivity,
                        if (direction > 0) "No next episode found" else "This is the first episode", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                playEpisode(target)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(this@VlcFallbackActivity, "Couldn't find the episode", Toast.LENGTH_SHORT).show()
            } finally {
                episodeLookupRunning = false
            }
        }
    }

    /** Season and episode list inside the player. */
    /** Live: the channels of this category (with numbers); choosing one tunes it here. */
    private fun showChannelList() {
        if (!isLive || sourceId <= 0L) return
        val source = db.source(sourceId) ?: return
        LiveChannelPanel.show(this, playerActionSheet, { t, d -> showPlayerSheet(t, d) }, db, source, itemUid, categoryId.takeIf { it.isNotBlank() }) { channel, chosenCategory ->
            categoryId = chosenCategory.orEmpty()   // zapping follows the category chosen here
            switchLiveChannel(0, channel)
        }
    }

    /** TV: is the selection on the row of buttons under the timeline? */
    private fun focusOnControlRow(): Boolean {
        if (!::playerChrome.isInitialized) return false
        var v: android.view.ViewParent? = currentFocus?.parent
        while (v != null) { if (v === playerChrome.actionsRow) return true; v = v.parent }
        return false
    }
    private var episodeRailMade = false
    private val episodeRail by lazy { episodeRailMade = true; EpisodeRail(this, playerChrome) }

    /** TV, series: the row of episodes under the buttons (Down, or the Episodes button). */
    private fun openEpisodeRail() {
        val fromUid = itemUid
        lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
            val current = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.SERIES, fromUid) } ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            if (!controlsVisible) showControls()
            episodeRail.show(db, source, current) { target -> setControlsVisible(false); playEpisode(target) }
        }
    }

    private fun showEpisodeList(seasonOverride: EpisodeNavigator.SeasonRef? = null, pageOverride: Int? = null) {
        if (kindName != Kind.SERIES.name || parentId.isBlank()) return
        showPlayerSheet("Episodes", "Loading…")
        val fromUid = itemUid
        lifecycleScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
                val current = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.SERIES, fromUid) } ?: return@launch
                val seasons = EpisodeNavigator.seasons(db, source, current)
                val season = seasonOverride ?: EpisodeNavigator.seasonOf(current, seasons) ?: seasons.firstOrNull()
                val episodes = if (season == null) emptyList() else EpisodeNavigator.episodes(db, source, current, season)
                if (isFinishing || isDestroyed || !playerActionSheet.isShowing) return@launch
                showPlayerSheet("Episodes", season?.label ?: "No episode list from the provider")
                val items = mutableListOf<PlayerActionSheet.Item>()
                if (seasons.size > 1) items += PlayerActionSheet.Item("Change season", "${seasons.size} seasons") {
                    showPlayerSheet("Choose a season")
                    playerActionSheet.addItems(seasons.map { ref ->
                        PlayerActionSheet.Item(ref.label, selected = ref.number == season?.number) { showEpisodeList(ref) }
                    })
                }
                // Long seasons (daily shows): 100 at a time, opening on the playing episode's block.
                val start = (pageOverride ?: EpisodeNavigator.pageStart(episodes, itemUid)).coerceIn(0, maxOf(0, episodes.size - 1))
                val page = episodes.subList(minOf(start, episodes.size), minOf(start + EpisodeNavigator.PAGE, episodes.size))
                if (episodes.size > EpisodeNavigator.PAGE) items += PlayerActionSheet.Item("Choose episodes",
                    "Showing ${page.firstOrNull()?.episode ?: 0}–${page.lastOrNull()?.episode ?: 0} of ${episodes.size}") {
                    showPlayerSheet("Choose episodes")
                    playerActionSheet.addItems((episodes.indices step EpisodeNavigator.PAGE).map { from ->
                        val to = minOf(from + EpisodeNavigator.PAGE, episodes.size) - 1
                        PlayerActionSheet.Item("Episodes ${episodes[from].episode}–${episodes[to].episode}", selected = from == start) { showEpisodeList(season, from) }
                    })
                }
                val watchedKeys = runCatching { WatchedMarks.all(this@VlcFallbackActivity) }.getOrDefault(emptySet())
                items += page.map { ep ->
                    val watched = "${source.id}:${ep.entry.uid}" in watchedKeys
                    PlayerActionSheet.Item(ep.entry.name, listOfNotNull("Episode ${ep.episode}", "Watched".takeIf { watched }).joinToString(" · "),
                        selected = ep.entry.uid == itemUid) {
                        playerActionSheet.dismiss()
                        playEpisode(ep.entry)
                    }
                }
                if (items.isEmpty()) items += PlayerActionSheet.Item("No episodes found", "The provider returned no episode list") { }
                playerActionSheet.addItems(items)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!isFinishing && !isDestroyed) showPlayerSheet("Episodes", "Couldn't load the episode list")
            }
        }
    }

    /** [immediate]: the remote's Next button, so no countdown and no auto-next setting needed. */
    private fun maybeAutoPlayNextEpisode(endedPlayer: MediaPlayer, immediate: Boolean = false) {
        if (isLive || kindName != Kind.SERIES.name || parentId.isBlank() ||
            (!immediate && !PlaybackPreferences.autoNextEpisode(this))) return
        val endedUid = itemUid
        if (!immediate && !AutoNextEpisodeGuard.claim(sourceId, endedUid)) return
        lifecycleScope.launch {
            try {
                val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
                val current = withContext(Dispatchers.IO) {
                    db.mediaById(sourceId, Kind.SERIES, endedUid)
                } ?: return@launch
                val next = AutoNextEpisodeResolver.findNext(db, source, current) ?: return@launch
                saveHistory()
                if (immediate) Toast.makeText(this@VlcFallbackActivity, "Next: ${next.name}", Toast.LENGTH_SHORT).show()
                else {
                    val accepted = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    NextEpisodeCountdown.show(this@VlcFallbackActivity, next.name) { accepted.complete(true) }
                    kotlinx.coroutines.withTimeoutOrNull(60_000L) { accepted.await() } ?: return@launch
                }
                if (isFinishing || isDestroyed || mediaPlayer !== endedPlayer || itemUid != endedUid) return@launch
                switchEpisodeLocally(source, next, endedPlayer, 0L, endedUid)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                PlaybackDiagnostics.record(
                    this@VlcFallbackActivity, "VLC_AUTO_NEXT_EPISODE_FAILED", sourceType, kindName,
                    safeTime(endedPlayer), 0L, 1, failure,
                    "parent=${parentId.take(48)}"
                )
                setStatus("Couldn't load the next episode")
                showControls()
            }
        }
    }

    private fun logSoftwareVideo() {
        com.techgorb.iptv.nativeapp.data.AppLog.record(this, "PLAYBACK", "VLC_SOFTWARE_VIDEO",
            "reason=picture_stuck_on_hardware title=\"${title.take(60)}\"")
    }

    private fun createVlcMedia(vlc: LibVLC, rawUrl: String): Media {
        val request = PlaylistUrls.parse(rawUrl)
        val preferredAgent = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
            .getString("user_agent_$sourceId", "").orEmpty().trim()
        val playlistAgent = request.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value.orEmpty().trim()
        val agent = validHeader(playlistAgent).ifBlank {
            validHeader(preferredAgent).ifBlank { IptvRequestProfiles.aureaUserAgent(android.os.Build.VERSION.RELEASE) }
        }
        val media = Media(vlc, vlcPlaybackUri(request.url, request.headers, agent))
        if (PlayerDecoderPreference.applyTo(media, this, sourceId, itemUid)) logSoftwareVideo()
        media.addOption(":network-caching=${networkCachingMs()}")
        media.addOption(":file-caching=1500")
        media.addOption(":no-http-forward-cookies")
        if (isLive) media.addOption(":http-reconnect")
        if (com.techgorb.iptv.nativeapp.data.FeaturePreferences.lowDataActive(this)) {
            media.addOption(":adaptive-maxheight=${com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_HEIGHT}")
            media.addOption(":adaptive-maxwidth=${com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_WIDTH}")
        }
        applySubtitleAppearance(media, SubtitleAppearanceSettings.load(this))
        media.addOption(":http-user-agent=$agent")
        // Origin, Cookie and Authorization are not forwarded by this backend.
        val subtitlePath = intent.getStringExtra(EXTRA_SUBTITLE_PATH).orEmpty()
        if (subtitlePath.isNotBlank()) {
            val file = File(subtitlePath)
            if (file.isFile) media.addOption(":sub-file=${file.absolutePath}")
        }
        return media
    }

    /**
     * Route progressive provider media through the loopback relay so every LibVLC
     * request (including seeks) re-follows the provider redirect with fresh tokens,
     * exactly like the reference player. Manifests and local files stay direct.
     */
    private fun vlcPlaybackUri(url: String, headers: Map<String, String>, agent: String): Uri {
        if (!LocalStreamProxy.shouldProxy(url)) return Uri.parse(url)
        LocalStreamProxy.attach(this)
        return runCatching {
            val relayHeaders = LinkedHashMap<String, String>()
            headers.forEach { (k, v) -> if (!k.equals("User-Agent", true)) relayHeaders[k] = v }
            relayHeaders["User-Agent"] = agent
            val proxied = LocalStreamProxy.register(url, relayHeaders)
            activeProxyUrls += proxied
            Uri.parse(proxied)
        }.getOrElse { Uri.parse(url) }
    }

    private val activeProxyUrls = mutableListOf<String>()

    /** IPTV CDNs are bursty: a few seconds of cache prevents most stalls. */
    private fun networkCachingMs(): Int = if (isLive) 1_500 else 1_500

    private fun applySubtitleAppearance(media: Media, appearance: SubtitleAppearance) {
        media.addOption(":freetype-rel-fontsize=${vlcRelativeSubtitleSize(appearance.fontSizeSp)}")
        media.addOption(":freetype-color=${appearance.textColor and 0x00FFFFFF}")
        media.addOption(":freetype-opacity=255")
        media.addOption(":freetype-background-color=${appearance.backgroundColor and 0x00FFFFFF}")
        media.addOption(":freetype-background-opacity=${(appearance.backgroundOpacityPercent * 255f / 100f).toInt().coerceIn(0, 255)}")
        media.addOption(":freetype-shadow-color=0")
        media.addOption(":freetype-shadow-opacity=160")
    }

    /** LibVLC's relative subtitle scale is inverse to perceived font size. */
    private fun vlcRelativeSubtitleSize(fontSizeSp: Float): Int = when {
        fontSizeSp >= 25f -> 6
        fontSizeSp >= 21f -> 12
        fontSizeSp <= 16.5f -> 18
        else -> 16
    }

    private fun applySubtitleScale(player: MediaPlayer?) {
        // Subtitle font sizing is set through the documented LibVLC Freetype
        // options on each Media object. Keep this no-op hook so existing call sites
        // remain stable if the packaged LibVLC exposes a runtime SPU scaling API.
        if (player == null) return
    }

    private fun restoreRequestedTracks(player: MediaPlayer) {
        if (isFinishing || isDestroyed || mediaPlayer !== player) return
        val hasDownloadedSubtitleFile = intent.getStringExtra(EXTRA_SUBTITLE_PATH).orEmpty().let { path ->
            path.isNotBlank() && File(path).isFile
        }
        val seriesChoice = if (kindName == Kind.SERIES.name) SeriesTrackMemory.get(this, sourceId, parentId) else null
        val audioLabel = intent.getStringExtra(EXTRA_AUDIO_TRACK_LABEL).orEmpty().trim().ifBlank { seriesChoice?.audio.orEmpty() }
        val audioLanguage = intent.getStringExtra(EXTRA_AUDIO_TRACK_LANGUAGE).orEmpty().trim()
        val videoLabel = intent.getStringExtra(EXTRA_VIDEO_TRACK_LABEL).orEmpty().trim()
        val videoLanguage = intent.getStringExtra(EXTRA_VIDEO_TRACK_LANGUAGE).orEmpty().trim()
        val intentSubtitleKnown = intent.getBooleanExtra(EXTRA_SUBTITLE_TRACK_STATE_KNOWN, false)
        val useSeriesSubtitle = !intentSubtitleKnown && seriesChoice != null && (seriesChoice.subtitleOff || seriesChoice.subtitle.isNotBlank())
        val subtitleLabel = if (useSeriesSubtitle) seriesChoice!!.subtitle else intent.getStringExtra(EXTRA_SUBTITLE_TRACK_LABEL).orEmpty().trim()
        val subtitleLanguage = if (useSeriesSubtitle) "" else intent.getStringExtra(EXTRA_SUBTITLE_TRACK_LANGUAGE).orEmpty().trim()
        val subtitleKnown = intentSubtitleKnown || useSeriesSubtitle
        val subtitleEnabled = if (useSeriesSubtitle) !seriesChoice!!.subtitleOff else intent.getBooleanExtra(EXTRA_SUBTITLE_TRACK_ENABLED, true)
        var audioRestored = false
        var videoRestored = false
        var subtitleRestored = false
        if (audioLabel.isNotBlank()) {
            val tracks = runCatching { player.getAudioTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            val target = findVlcTrack(tracks, audioLabel, audioLanguage)
            if (target != null) audioRestored = runCatching { player.setAudioTrack(target.id) }.getOrDefault(false)
        }
        if (videoLabel.isNotBlank()) {
            val tracks = runCatching { player.getVideoTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            val target = findVlcTrack(tracks, videoLabel, videoLanguage)
            if (target != null) videoRestored = runCatching { player.setVideoTrack(target.id) }.getOrDefault(false)
        }
        if (!hasDownloadedSubtitleFile && subtitleKnown) {
            if (!subtitleEnabled) {
                subtitleRestored = runCatching { player.setSpuTrack(-1) }.getOrDefault(false)
            } else if (subtitleLabel.isNotBlank()) {
                val tracks = runCatching { player.getSpuTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
                val target = findVlcTrack(tracks, subtitleLabel, subtitleLanguage)
                if (target != null) subtitleRestored = runCatching { player.setSpuTrack(target.id) }.getOrDefault(false)
            }
        }
        if (hasDownloadedSubtitleFile && sourceId > 0L && itemUid.isNotBlank()) {
            val saved = runCatching { SubtitleMemory.get(this, sourceId, itemUid) }.getOrNull()
            saved?.let { runCatching { player.setSpuDelay(it.offsetMs * 1_000L) } }
        }
        PlaybackDiagnostics.record(
            this, "VLC_TRACK_HANDOFF_RESTORED", sourceType, kindName, safeTime(player), 0L, 1, null,
            "audio=${if (audioRestored) "matched" else "default"} video=${if (videoRestored) "matched" else "default"} subtitle=${if (hasDownloadedSubtitleFile) "downloaded_file" else if (subtitleRestored) "matched" else if (subtitleKnown && !subtitleEnabled) "off" else "default"}"
        )
    }

    private fun findVlcTrack(
        tracks: List<MediaPlayer.TrackDescription>,
        requestedLabel: String,
        requestedLanguage: String
    ): MediaPlayer.TrackDescription? {
        fun normalized(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        val label = normalized(requestedLabel)
        val language = normalized(requestedLanguage)
        if (label.isBlank() && language.isBlank()) return null
        return tracks.firstOrNull { track ->
            val candidate = normalized(track.name.orEmpty())
            candidate.isNotBlank() && (
                (label.isNotBlank() && (candidate == label || candidate.contains(label) || label.contains(candidate))) ||
                    (language.isNotBlank() && (candidate == language || candidate.contains(" $language ") || candidate.startsWith("$language ")))
                )
        }
    }

    private fun tryNextAlternate(player: MediaPlayer): Boolean {
        if (alternateUrlIndex + 1 >= alternateUrls.size || isFinishing || isDestroyed) return false
        val nextIndex = alternateUrlIndex + 1
        val rawUrl = alternateUrls.getOrNull(nextIndex)?.takeIf { it.isNotBlank() } ?: return false
        val vlc = libVlc ?: return false
        return runCatching {
            alternateUrlIndex = nextIndex
            currentRawUrl = rawUrl
            primaryPlaybackStarted = false
            setStatus("Trying another stream format…")
            val media = createVlcMedia(vlc, rawUrl)
            player.setMedia(media)
            media.release()
            player.play()
            schedulePrimaryStartupTimeout()
            PlaybackDiagnostics.record(
                this, "VLC_ALTERNATE_FORMAT_STARTED", sourceType, kindName,
                safeTime(player), 0L, nextIndex + 1, null, "automatic=true candidateIndex=$nextIndex"
            )
            true
        }.getOrElse {
            PlaybackDiagnostics.record(
                this, "VLC_ALTERNATE_FORMAT_FAILED", sourceType, kindName,
                safeTime(player), 0L, nextIndex + 1, null, "failure=${it.javaClass.simpleName}"
            )
            false
        }
    }

    private fun schedulePrimaryStartupTimeout() {
        if (!isPrimaryAttempt || primaryPlaybackStarted || isFinishing || isDestroyed) return
        mainHandler.removeCallbacks(primaryStartupTimeout)
        mainHandler.postDelayed(primaryStartupTimeout, 35_000L)
    }

    private fun returnToMedia3(reason: String) {
        if (!isPrimaryAttempt || primaryFallbackIssued || isFinishing || isDestroyed) return
        primaryFallbackIssued = true
        mainHandler.removeCallbacks(primaryStartupTimeout)
        // Preserve the incoming resume point when LibVLC fails before reporting
        // a valid timeline; never overwrite the user's saved position with zero.
        val position = safeTime().takeIf { it > 0L }
            ?: lastKnownPositionMs.takeIf { it > 0L }
            ?: startPositionMs.coerceAtLeast(0L)
        saveHistory(position)
        PlaybackDiagnostics.record(
            this, "PRIMARY_VLC_FALLBACK_TO_MEDIA3", sourceType, kindName,
            position, 0L, 1, null, "automatic=true reason=$reason"
        )
        val result = android.content.Intent()
            .putExtra(EXTRA_RESULT_POSITION_MS, position)
            .putExtra(EXTRA_RESULT_ITEM_UID, itemUid)
            .putExtra(EXTRA_RESULT_ITEM_ID, itemLegacyId)
            .putExtra(EXTRA_RESULT_TITLE, title)
            .putExtra(EXTRA_RESULT_CATEGORY_ID, categoryId)
            .putExtra(EXTRA_RESULT_PARENT_ID, parentId)
        val active = mediaPlayer
        if (active != null) {
            val speed = runCatching { active.getRate() }.getOrDefault(1.0f).coerceIn(0.5f, 2.0f)
            result.putExtra(EXTRA_RESULT_PLAYBACK_SPEED, speed)
            val audioTracks = runCatching { active.getAudioTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            val selectedAudioId = runCatching { active.getAudioTrack() }.getOrDefault(-1)
            audioTracks.firstOrNull { it.id == selectedAudioId }?.name?.take(120)?.let {
                result.putExtra(EXTRA_RESULT_AUDIO_TRACK_LABEL, it)
            }
            val videoTracks = runCatching { active.getVideoTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            val selectedVideoId = runCatching { active.getVideoTrack() }.getOrDefault(-1)
            videoTracks.firstOrNull { it.id == selectedVideoId }?.name?.take(120)?.let {
                result.putExtra(EXTRA_RESULT_VIDEO_TRACK_LABEL, it)
            }
            val subtitleTracks = runCatching { active.getSpuTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            if (subtitleTracks.isNotEmpty()) {
                val selectedSubtitleId = runCatching { active.getSpuTrack() }.getOrDefault(-1)
                result.putExtra(EXTRA_RESULT_SUBTITLE_TRACK_STATE_KNOWN, true)
                result.putExtra(EXTRA_RESULT_SUBTITLE_TRACK_ENABLED, selectedSubtitleId != -1)
                subtitleTracks.firstOrNull { it.id == selectedSubtitleId }?.name?.take(120)?.let {
                    result.putExtra(EXTRA_RESULT_SUBTITLE_TRACK_LABEL, it)
                }
            }
        }
        setResult(RESULT_RETRY_WITH_MEDIA3, result)
        // Free the provider connection before Media3 opens its own one; many
        // accounts allow a single concurrent stream.
        releaseProxyUrls()
        if (active != null) TEARDOWN.execute { runCatching { active.stop() } }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun releaseProxyUrls() {
        activeProxyUrls.forEach { runCatching { LocalStreamProxy.release(it) } }
        activeProxyUrls.clear()
    }

    private fun closePlayer() {
        if (isPrimaryAttempt) {
            saveHistory()
            setResult(RESULT_USER_CLOSED)
        }
        finish()
        overridePendingTransition(0, 0)
    }

    private fun startCastHandoff() {
        val controller = castController ?: return
        if (castLoadPending || castOwnsPlayback || isFinishing) return
        if (sourceId <= 0L || itemUid.isBlank()) {
            Toast.makeText(this, "This item is not linked to a saved provider source.", Toast.LENGTH_LONG).show()
            controller.endSession(true)
            return
        }
        castLoadPending = true
        castPreviousLocalPlaying = mediaPlayer?.isPlaying() == true
        val position = safeTime().takeIf { it > 0L } ?: lastKnownPositionMs
        runCatching { mediaPlayer?.pause() }
        updatePlayButton()
        var localStopped = false
        lifecycleScope.launch {
            var localStarted = false
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val kind = Kind.valueOf(kindName)
                    // A downloaded item must remain castable even when its original
                    // provider or catalogue entry has since been removed/expired.
                    val offline = if (kind == Kind.LIVE) null else OfflineContentStore.find(this@VlcFallbackActivity, sourceId, kind, itemUid)
                    if (offline != null && (currentRawUrl.startsWith("file:", true) || intent.getBooleanExtra("offlineOnly", false))) {
                        val localUrl = AureaOfflineCastServer.start(this@VlcFallbackActivity, offline)
                        Triple(AureaCastPayloadFactory.localFile(localUrl, offline.mimeType, offline.extension), localUrl, offline.mimeType)
                    } else {
                        AureaOfflineCastServer.stop()
                        val source = db.source(sourceId) ?: error("The IPTV source is no longer available")
                        val item = db.mediaById(sourceId, kind, itemUid)
                            ?: db.mediaById(sourceId, kind, itemLegacyId)
                            ?: error("The current item is no longer indexed")
                        val companion = XtreamM3uApiCapability.providerSource(this@VlcFallbackActivity, source)
                        val payload = if (source.type == SourceType.M3U && item.url.isBlank() && companion != null) {
                            AureaCastPayloadFactory.fromSource(companion, item, XtreamProvider(companion).playbackUrl(item))
                        } else {
                            AureaCastPayloadFactory.fromSource(source, item, if (source.type == SourceType.M3U) item.url else currentRawUrl)
                        }
                        Triple(payload, AureaCastPayloadFactory.publicDefaultReceiverUrl(payload), payload.optString("contentType"))
                    }
                }
                localStarted = prepared.first.optString("type") == "local-file"
                lastKnownPositionMs = position
                // Stop the phone's provider/file request before the receiver performs
                // its own provider login or opens the private-file LAN bridge.
                // A downloaded subtitle in use (or on the previous episode) goes to the TV too.
                castSubtitleWanted = !isLive && (castSubtitleWanted || intent.getStringExtra(EXTRA_SUBTITLE_PATH).orEmpty().isNotBlank())
                controller.subtitle = if (castSubtitleWanted) withContext(Dispatchers.IO) { runCatching { buildCastSubtitle() }.getOrNull() } else null
                localStopped = mediaPlayer?.let { active -> runCatching { active.stop() }.isSuccess } == true
                controller.load(title, isLive, prepared.third, position, prepared.first, prepared.second,
                    relayRawUrl = if (localStarted) null else currentRawUrl,
                    relaySourceId = sourceId, relayKind = kindName, relayUid = itemUid) { success, reason ->
                    castLoadPending = false
                    if (success) {
                        castOwnsPlayback = true; showCastPanel()
                        awaitingPhoneResumeAfterCast = false; castEndGraceToken++
                        lastKnownPositionMs = position
                        resumeWhenForeground = false
                        setStatus("")
                        Toast.makeText(this@VlcFallbackActivity, "Playing on TV", Toast.LENGTH_SHORT).show()
                        updateTimeline()
                    } else {
                        castOwnsPlayback = false; hideCastPanel()
                        if (localStarted) AureaOfflineCastServer.stop()
                        Toast.makeText(this@VlcFallbackActivity, reason ?: "Could not start casting", Toast.LENGTH_LONG).show()
                        controller.endSession(true)
                        if (localStopped) restoreLocalAfterCast(position)
                        else if (castPreviousLocalPlaying && !isFinishing) runCatching { mediaPlayer?.play() }
                        updatePlayButton()
                    }
                }
            } catch (failure: Exception) {
                castLoadPending = false
                if (localStarted) AureaOfflineCastServer.stop()
                if (localStopped) restoreLocalAfterCast(position)
                else if (castPreviousLocalPlaying && !isFinishing) runCatching { mediaPlayer?.play() }
                Toast.makeText(this@VlcFallbackActivity, UserError.text(failure, "Could not prepare this item for casting"), Toast.LENGTH_LONG).show()
                controller.endSession(true)
                updatePlayButton()
            }
        }
    }

    private var castPanel: CastRemotePanel? = null

    /** Phone remote over the video area while the TV plays (YouTube-style). */
    private fun showCastPanel() {
        if (!::videoHost.isInitialized) return
        val panel = castPanel ?: CastRemotePanel(this, { castController }, { isLive },
            onSubtitles = { castPanel?.let { showSubtitleTracks() } },
            onSync = { showSubtitleSync() },
            onStep = { direction -> if (isLive) switchLiveChannel(direction) else stepEpisode(direction) },
            canStep = { isLive || (kindName == Kind.SERIES.name && parentId.isNotBlank()) }) {
            castController?.endSession(true)
        }.also { castPanel = it }
        if (panel.parent == null) videoHost.addView(panel, FrameLayout.LayoutParams(-1, -1))
        panel.show()
    }

    private fun hideCastPanel() { castPanel?.hide() }

    /** The viewer wants the downloaded subtitle shown on the TV (see MobilePlayerActivity). */
    private var castSubtitleWanted = false
    private val castSubtitleSender = Runnable { sendSubtitleToCast() }

    private fun buildCastSubtitle(): AureaCastController.CastSubtitle? {
        if (sourceId <= 0L || itemUid.isBlank()) return null
        val saved = SubtitleMemory.get(this, sourceId, itemUid) ?: return null
        val cues = com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser.parse(saved.file, saved.offsetMs)
        if (cues.isEmpty()) return null
        val vtt = com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser.toWebVtt(cues).toByteArray(Charsets.UTF_8)
        return AureaCastController.CastSubtitle(
            com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.registerCastSubtitle(vtt), saved.language)
    }

    private fun sendSubtitleToCast() {
        mainHandler.removeCallbacks(castSubtitleSender)
        val controller = castController ?: return
        if (!castOwnsPlayback) return
        val uidAtStart = itemUid
        lifecycleScope.launch {
            val sub = withContext(Dispatchers.IO) { runCatching { buildCastSubtitle() }.getOrNull() }
            if (isFinishing || isDestroyed || !castOwnsPlayback || itemUid != uidAtStart) return@launch
            if (sub == null) {
                Toast.makeText(this@VlcFallbackActivity, "No readable subtitle saved for this title.", Toast.LENGTH_LONG).show()
                return@launch
            }
            castSubtitleWanted = true
            controller.applySubtitle(sub) { ok ->
                if (!isFinishing && !isDestroyed) Toast.makeText(this@VlcFallbackActivity,
                    if (ok) "Subtitles on the TV" else "The TV couldn't load the subtitles", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Subtitle menu while the TV plays: the phone's stream tracks aren't available. */
    private fun showCastSubtitleMenu() {
        val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
        showPlayerSheet("Subtitles on the TV", "Downloaded or phone subtitles")
        val items = mutableListOf<PlayerActionSheet.Item>()
        items += PlayerActionSheet.Item("OpenSubtitles", "Search online subtitles", action = { showSubtitleSearch() })
        items += PlayerActionSheet.Item("Choose subtitle file", action = { Pickers.launch(this, subtitleFilePicker, arrayOf("*/*")) })
        items += PlayerActionSheet.Item("Subtitles off", selected = !castSubtitleWanted) {
            castSubtitleWanted = false
            mainHandler.removeCallbacks(castSubtitleSender)
            castController?.applySubtitle(null)
        }
        if (saved != null) {
            items += PlayerActionSheet.Item(
                "Downloaded · ${saved.language.uppercase(java.util.Locale.ROOT)}",
                "Saved on this device · select to show on the TV",
                selected = castSubtitleWanted,
                trailingAction = { removeSavedSubtitle() },
                trailingDescription = "Delete downloaded subtitle",
                action = { sendSubtitleToCast() }
            )
            items += PlayerActionSheet.Item("Subtitle settings", "Sync, font size and text colour", action = { showSubtitlePlayerSettings() })
        }
        playerActionSheet.addItems(items)
    }

    private fun restoreLocalAfterCast(positionMs: Long) {
        AureaOfflineCastServer.stop()
        castLoadPending = false
        castOwnsPlayback = false; hideCastPanel()
        castSubtitleWanted = false
        mainHandler.removeCallbacks(castSubtitleSender)
        castController?.subtitle = null
        if (positionMs > 0L) lastKnownPositionMs = positionMs
        if (!activityStarted || isFinishing || isDestroyed) {
            resumeWhenForeground = !isFinishing
            return
        }
        resumeWhenForeground = false
        lifecycleScope.launch {
            try {
                val resumeUrl = withContext(Dispatchers.IO) {
                    val source = db.source(sourceId) ?: error("The IPTV source is no longer available")
                    val kind = Kind.valueOf(kindName)
                    val item = db.mediaById(sourceId, kind, itemUid)
                        ?: db.mediaById(sourceId, kind, itemLegacyId)
                        ?: error("The current item is no longer indexed")
                    SourceMediaResolver.resolve(this@VlcFallbackActivity, source, item, forceProviderRefresh = true)
                }
                if (resumeUrl.isBlank()) error("The provider did not return a new playback URL")
                currentRawUrl = resumeUrl
                val vlc = libVlc ?: error("The phone player is unavailable")
                val active = mediaPlayer ?: error("The phone player is unavailable")
                val media = createVlcMedia(vlc, resumeUrl)
                active.setMedia(media)
                media.release()
                active.play()
                val target = if (isLive) 0L else lastKnownPositionMs
                val shouldResume = castPreviousLocalPlaying
                mainHandler.postDelayed({
                    if (activityStarted && !isFinishing && !isDestroyed && mediaPlayer === active) {
                        if (target > 0L) runCatching { active.setTime(target) }
                        if (!shouldResume) runCatching { active.pause() }
                        updatePlayButton()
                        updateTimeline()
                    }
                }, 450L)
                updatePlayButton()
                showControls()
                Toast.makeText(this@VlcFallbackActivity, "Returned to phone playback", Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                setStatus(UserError.text(failure, "Could not restore phone playback"))
                Toast.makeText(this@VlcFallbackActivity, "Could not resume playback on this device", Toast.LENGTH_LONG).show()
            }
        }
    }

    private var castEndGraceToken = 0
    private var awaitingPhoneResumeAfterCast = false

    private fun togglePlayback() {
        if (awaitingPhoneResumeAfterCast) {
            awaitingPhoneResumeAfterCast = false
            castPreviousLocalPlaying = true
            restoreLocalAfterCast(lastKnownPositionMs)
            return
        }
        if (castOwnsPlayback) {
            castController?.togglePlayback()
            updatePlayButton()
            showControls()
            return
        }
        val player = mediaPlayer ?: return
        val willPlay = !player.isPlaying()
        if (willPlay) player.play() else player.pause()
        updatePlayButton()
        if (TvFocus.isTv(this) && !controlsVisible) tvSeekOsd.showPlayState(willPlay, safeTime(), if (isLive) 0L else safeDuration())
        else showControls()
    }

    private fun updatePlayButton() {
        if (!::playButton.isInitialized) return
        val playing = if (castOwnsPlayback) castController?.isPlaying() == true else mediaPlayer?.isPlaying() == true
        if (::playerChrome.isInitialized) playerChrome.setPlaying(playing)
    }

    /**
     * TV: the progress bar is never switched off while it's selected. While a seek loads, the
     * player briefly says it can't seek; switching the bar off then took the selection away
     * and it landed on another control. Seeking is simply not done until the player can.
     */
    private fun setSeekEnabled(enabled: Boolean) {
        seekBar.isEnabled = enabled || (TvFocus.isTv(this) && seekBar.isFocused)
    }

    private fun updateTimeline() {
        if (castOwnsPlayback) {
            val position = castController?.positionMs()?.coerceAtLeast(0L) ?: lastKnownPositionMs
            val duration = castController?.durationMs()?.coerceAtLeast(0L) ?: 0L
            if (position > 0L) lastKnownPositionMs = position
            elapsedLabel.text = if (isLive) "LIVE" else formatTime(position)
            durationLabel.text = if (isLive) "LIVE" else if (duration > 0L) formatTime(duration) else "--:--"
        if (::playerChrome.isInitialized) playerChrome.setTime(position, duration)
        if (::playerChrome.isInitialized) playerChrome.setTime(position, duration)
            setSeekEnabled(!isLive && duration > 0L)
            if (!seeking && duration > 0L && !isLive) seekBar.progress = ((position.coerceAtMost(duration) * 1000L) / duration).toInt().coerceIn(0, 1000)
            updatePlayButton()
            if (duration > 0L && position > 0L) {
                val now = android.os.SystemClock.elapsedRealtime()
                if (now - lastHistoryWriteAt >= 15_000L) saveHistory(position, duration)
            }
            return
        }
        val player = mediaPlayer ?: return
        val position = player.getTime().coerceAtLeast(0L)
        val duration = player.getLength().coerceAtLeast(0L)
        if (position > 0L) lastKnownPositionMs = position
        elapsedLabel.text = if (isLive) "LIVE" else formatTime(position)
        durationLabel.text = if (isLive) "LIVE" else if (duration > 0L) formatTime(duration) else "--:--"
        setSeekEnabled(!isLive && duration > 0L && player.isSeekable())
        if (!seeking && duration > 0L && !isLive) {
            seekBar.progress = ((position.coerceAtMost(duration) * 1000L) / duration).toInt().coerceIn(0, 1000)
        }
        updatePlayButton()
        maybeAutoSubtitle(position)
        if (introSkipper == null && ::playerRoot.isInitialized) introSkipper = IntroSkipper(this, playerRoot)
        introSkipper?.update(kindName == Kind.SERIES.name && !isLive, sourceId, parentId, position, duration) { target ->
            runCatching { player.setTime(target) }
            lastKnownPositionMs = target
        }
        if (duration > 0L && position > 0L) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastHistoryWriteAt >= 15_000L) saveHistory(position, duration)
        }
    }

    private var introSkipper: IntroSkipper? = null

    private fun providerSubtitleTracks() =
        runCatching { mediaPlayer?.spuTracks?.filter { it.id >= 0 }.orEmpty() }.getOrDefault(emptyList())

    private fun enableProviderSubtitle(tracks: List<org.videolan.libvlc.MediaPlayer.TrackDescription>) {
        if (tracks.isEmpty()) return
        val lang = PlaybackPreferences.subtitleLanguage(this).lowercase()
        val pick = tracks.firstOrNull { lang.isNotBlank() && it.name.orEmpty().lowercase().contains(lang) } ?: tracks.first()
        runCatching { mediaPlayer?.setSpuTrack(pick.id) }
    }

    private fun maybeAutoSubtitle(positionMs: Long) {
        // Wait ~8 s so the stream's own subtitle tracks are known before deciding.
        if (positionMs < 8_000L || isLive || castOwnsPlayback) return
        val kind = runCatching { Kind.valueOf(kindName) }.getOrNull() ?: return
        val providerTracks = providerSubtitleTracks()
        if (providerTracks.isNotEmpty()) {
            // The stream already carries subtitles: switch one on instead of downloading.
            if (AutoSubtitles.shouldTry(this, sourceId, itemUid, kind, requireKey = false) && (mediaPlayer?.spuTrack ?: -1) < 0) {
                enableProviderSubtitle(providerTracks)
            }
            return
        }
        if (!AutoSubtitles.shouldTry(this, sourceId, itemUid, kind)) return
        val uidAtStart = itemUid
        val sourceAtStart = sourceId
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val item = runCatching { db.mediaById(sourceAtStart, kind, uidAtStart) }.getOrNull()
                val hint = item?.let { runCatching { com.techgorb.iptv.nativeapp.data.SubtitleSearchHint.forItem(db, it) }.getOrNull() }
                AutoSubtitles.fetch(this@VlcFallbackActivity, sourceAtStart, uidAtStart, title, kind,
                    PlaybackPreferences.subtitleLanguage(this@VlcFallbackActivity), hint)
            }
            if (file != null && !isFinishing && !isDestroyed && itemUid == uidAtStart) {
                // Provider subtitles that showed up while searching win: drop the download.
                val providerNow = providerSubtitleTracks()
                if (providerNow.isNotEmpty()) {
                    withContext(Dispatchers.IO) { runCatching { SubtitleMemory.remove(this@VlcFallbackActivity, sourceAtStart, uidAtStart) } }
                    if ((mediaPlayer?.spuTrack ?: -1) < 0) enableProviderSubtitle(providerNow)
                    return@launch
                }
                activateDownloadedSubtitle(file)
                Toast.makeText(this@VlcFallbackActivity, "Subtitles found and enabled", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun seekBy(deltaMs: Long) {
        if (castOwnsPlayback) {
            if (isLive) return
            val position = castController?.positionMs() ?: lastKnownPositionMs
            val duration = castController?.durationMs() ?: 0L
            if (duration > 0L) {
                val target = (position + deltaMs).coerceIn(0L, duration)
                castController?.seekTo(target)
                lastKnownPositionMs = target
                showControls()
            }
            return
        }
        val player = mediaPlayer ?: return
        val duration = player.getLength().coerceAtLeast(0L)
        if (duration <= 0L || !player.isSeekable()) return
        val target = (player.getTime() + deltaMs).coerceIn(0L, duration)
        player.setTime(target)
        lastKnownPositionMs = target
        // TV full screen: only the slim time bar, the controls stay away.
        if (TvFocus.isTv(this) && !controlsVisible) tvSeekOsd.showSeek(deltaMs, target, duration)
        else if (TvFocus.isTv(this)) { updateTimeline(); scheduleHide() }
        else showControls()
    }

    private val tvSeekOsd by lazy { TvSeekOsd(playerRoot) }

    /** TV: the player takes the remote itself while its controls are hidden. */
    override fun handlesRemoteKeysItself(): Boolean = TvFocus.isTv(this) && !controlsVisible &&
        !(::playerActionSheet.isInitialized && playerActionSheet.isShowing)

    /** Back, one step at a time: the open panel (to the one it came from), then (TV) the controls, then leave. */
    private fun stepBack(): Boolean {
        if (::playerActionSheet.isInitialized && playerActionSheet.back()) return true
        if (episodeRailMade && episodeRail.isShown) { episodeRail.hide(); return true }
        if (TvFocus.isTv(this) && controlsVisible) { setControlsVisible(false); return true }
        return false
    }

    /** TV, Live: Left / Right with the controls hidden show what's on (the channel banner). */
    private fun announceCurrentChannel() {
        if (sourceId <= 0L || itemUid.isBlank()) return
        lifecycleScope.launch {
            val pair = withContext(Dispatchers.IO) {
                runCatching { db.source(sourceId)?.let { src -> db.mediaById(sourceId, Kind.LIVE, itemUid)?.let { src to it } } }.getOrNull()
            } ?: return@launch
            if (!isFinishing && !isDestroyed) announceChannel(pair.first, pair.second)
        }
    }

    private fun saveHistory(positionMs: Long? = null, durationMs: Long? = null) {
        if (sourceId <= 0L || itemUid.isBlank()) return
        if (itemUid.startsWith("catchup:") || itemUid.startsWith("recording:")) return
        if (kindName != Kind.MOVIE.name && kindName != Kind.SERIES.name) return
        val savedPosition = positionMs ?: if (castOwnsPlayback)
            (castController?.positionMs() ?: lastKnownPositionMs) else safeTime().takeIf { it > 0L } ?: lastKnownPositionMs
        val savedDuration = durationMs ?: if (castOwnsPlayback) castController?.durationMs() ?: 0L else safeDuration()
        WatchHistory.save(this, WatchHistory.Entry(
            sourceId = sourceId, id = itemUid, kind = kindName, title = title,
            position = savedPosition.coerceAtLeast(0L), duration = savedDuration.coerceAtLeast(0L),
            watchedAt = System.currentTimeMillis(), categoryId = categoryId, parentId = parentId
        ), legacyId = itemLegacyId)
        lastHistoryWriteAt = android.os.SystemClock.elapsedRealtime()
    }

    private fun safeTime(player: MediaPlayer? = mediaPlayer): Long = runCatching { player?.getTime()?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
    private fun safeDuration(): Long = runCatching { mediaPlayer?.getLength()?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)

    private fun setStatus(value: String) {
        if (!::statusLabel.isInitialized) return
        statusLabel.text = value
        statusLabel.visibility = if (value.isBlank()) View.GONE else View.VISIBLE
    }

    private fun showFatal(message: String) {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val label = TextView(this).apply {
            text = message + "\n\nTap Back to return."
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(20), dp(28), dp(20))
        }
        root.addView(label, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
    }

    private fun toggleControls() {
        if (controlsVisible) setControlsVisible(false) else showControls()
    }

    private fun showControls() {
        setControlsVisible(true)
        scheduleHide()
    }

    private fun scheduleHide() {
        mainHandler.removeCallbacks(hideControls)
        mainHandler.removeCallbacks(recheckHide)
        if (::playerActionSheet.isInitialized && playerActionSheet.isShowing) return
        if (mediaPlayer?.isPlaying() == true && !seeking) mainHandler.postDelayed(hideControls, 4_500L)
        else if (controlsVisible && !seeking) mainHandler.postDelayed(recheckHide, 1_000L)
    }
    private val recheckHide = Runnable { if (controlsVisible) scheduleHide() }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        if (visible && TvFocus.isTv(this)) { zapBanner.dismiss(); tvSeekOsd.dismiss() }
        if (::playerChrome.isInitialized) playerChrome.setControlsVisible(visible)
        if (!visible && episodeRailMade) episodeRail.hide()
        if (!visible && ::playerActionSheet.isInitialized) playerActionSheet.dismiss()
    }

    private fun showAudioTracks(anchor: View) {
        val player = mediaPlayer ?: return
        val tracks = runCatching { player.getAudioTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { it.id != -1 }
        val selectedId = runCatching { player.getAudioTrack() }.getOrDefault(-1)
        val body = showPlayerSheet("Audio", if (tracks.isEmpty()) "No alternate audio tracks" else "Choose an audio track")
        val items = mutableListOf<PlayerActionSheet.Item>()
        tracks.forEachIndexed { index, track ->
            val label = track.name?.takeIf { it.isNotBlank() } ?: "Audio track ${index + 1}"
            items += PlayerActionSheet.Item(label, selected = track.id == selectedId) {
                val changed = runCatching { player.setAudioTrack(track.id) }.getOrDefault(false)
                if (!changed) Toast.makeText(this, "That audio track couldn't be selected.", Toast.LENGTH_SHORT).show()
                else if (kindName == Kind.SERIES.name) SeriesTrackMemory.setAudio(this, sourceId, parentId, label)
                showControls()
            }
        }
        if (tracks.isEmpty()) items += PlayerActionSheet.Item("Default audio", "The stream exposes no alternate audio tracks", selected = true, action = { showControls() })
        playerActionSheet.addItems(items)
    }
    private fun showSubtitleTracks() {
        if (castOwnsPlayback) { showCastSubtitleMenu(); return }
        val player = mediaPlayer ?: return
        val tracks = runCatching { player.getSpuTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { it.id != -1 }
        val selectedId = runCatching { player.getSpuTrack() }.getOrDefault(-1)
        val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
        showPlayerSheet("Subtitles", "Select a subtitle")
        val items = mutableListOf<PlayerActionSheet.Item>()
        // Keep online/local subtitle actions at the top so they remain visible
        // even when a stream exposes many subtitle tracks.
        items += PlayerActionSheet.Item("OpenSubtitles", "Search online subtitles", action = { showSubtitleSearch() })
        items += PlayerActionSheet.Item("Choose subtitle file", action = {
            Pickers.launch(this, subtitleFilePicker, arrayOf("*/*"))
        })
        items += PlayerActionSheet.Item("Subtitles off", selected = selectedId == -1) {
            val changed = runCatching { player.setSpuTrack(-1) }.getOrDefault(false)
            if (!changed) Toast.makeText(this, "Subtitles could not be disabled.", Toast.LENGTH_SHORT).show()
            else if (kindName == Kind.SERIES.name) SeriesTrackMemory.setSubtitle(this, sourceId, parentId, "", true)
            showControls()
        }
        tracks.forEachIndexed { index, track ->
            val label = track.name?.takeIf { it.isNotBlank() } ?: "Subtitle track ${index + 1}"
            items += PlayerActionSheet.Item(label, selected = track.id == selectedId) {
                val changed = runCatching { player.setSpuTrack(track.id) }.getOrDefault(false)
                if (!changed) Toast.makeText(this, "That subtitle track couldn't be selected.", Toast.LENGTH_SHORT).show()
                else if (kindName == Kind.SERIES.name) SeriesTrackMemory.setSubtitle(this, sourceId, parentId, label, false)
                showControls()
            }
        }
        if (saved != null) {
            val savedPath = intent.getStringExtra(EXTRA_SUBTITLE_PATH).orEmpty()
            items += PlayerActionSheet.Item(
                "Downloaded · ${saved.language.uppercase(java.util.Locale.ROOT)}",
                "Saved on this device · select to enable",
                selected = savedPath == saved.file.absolutePath,
                trailingAction = { removeSavedSubtitle() },
                trailingDescription = "Delete downloaded subtitle",
                action = { activateDownloadedSubtitle(saved.file) }
            )
        }
        // One entry for timing (sync), font size and colour, at the end.
        items += PlayerActionSheet.Item("Subtitle settings", "Timing, font size and text colour", action = { showSubtitlePlayerSettings() })
        playerActionSheet.addItems(items)
    }
    private fun showPlaybackSpeeds() {
        val player = mediaPlayer ?: return
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val current = runCatching { player.getRate() }.getOrDefault(1.0f)
        val body = showPlayerSheet("Playback speed", "Choose playback speed")
        playerActionSheet.addItems(speeds.map { speed ->
            val label = if (speed == 1.0f) "Normal · 1×" else "${speed}×"
            PlayerActionSheet.Item(label, selected = kotlin.math.abs(current - speed) < 0.01f) {
                val changed = runCatching { player.setRate(speed); true }.getOrDefault(false)
                if (changed) {
                    // Not saved for every video: the speed goes back with this video's result only.
                    playerChrome.setSpeed(speed)
                } else Toast.makeText(this, "Playback speed couldn't be changed.", Toast.LENGTH_SHORT).show()
                showControls()
            }
        })
    }
    private fun configureGestureControls(surface: View) {
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val tapSeeker = DoubleTapSeeker(surface) { seekBy(it) }
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { if (!isLive) tapSeeker.onDown(e); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!isLive && tapSeeker.recentlySeeking()) return true
                surface.performClick()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (e.x < surface.width * 0.4f) {
                    if (isLive) switchLiveChannel(-1) else tapSeeker.doubleTap(false)
                } else if (e.x > surface.width * 0.6f) {
                    if (isLive) switchLiveChannel(1) else tapSeeker.doubleTap(true)
                } else {
                    togglePlayback()
                }
                return true
            }
        })
        surface.setOnClickListener { toggleControls() }
        val pinch = PinchZoom(this, { setAspectRatio(1) }, { setAspectRatio(0) })
        surface.setOnTouchListener { view, event ->
            if (pinch.onTouchEvent(event)) return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureDownX = event.x
                    gestureDownY = event.y
                    gestureStartPosition = safeTime()
                    gestureSeekTarget = gestureStartPosition
                    gestureStartVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    gestureStartBrightness = window.attributes.screenBrightness.takeIf { it in 0.01f..1f } ?: 0.5f
                    gestureMode = 0
                    detector.onTouchEvent(event)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    detector.onTouchEvent(event)
                    val dx = event.x - gestureDownX
                    val dy = event.y - gestureDownY
                    if (gestureMode == 0 && (kotlin.math.abs(dx) > dp(18) || kotlin.math.abs(dy) > dp(18))) {
                        gestureMode = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) 1
                            else if (gestureDownX < surface.width / 2f) 2 else 3
                        mainHandler.removeCallbacks(hideControls)
                    }
                    when (gestureMode) {
                        1 -> {
                            if (isLive) showGestureHint(if (dx < 0f) "Next channel" else "Previous channel")
                            else {
                                val duration = safeDuration()
                                val step = (dx / dp(90).toFloat() * 10_000L).toLong()
                                gestureSeekTarget = if (duration > 0L) (gestureStartPosition + step).coerceIn(0L, duration)
                                    else (gestureStartPosition + step).coerceAtLeast(0L)
                                showGestureHint("Seek to ${formatTime(gestureSeekTarget)}")
                            }
                        }
                        2 -> {
                            val level = (gestureStartBrightness - dy / surface.height.coerceAtLeast(1)).coerceIn(0.05f, 1f)
                            window.attributes = window.attributes.apply { screenBrightness = level }
                            showGestureHint("Brightness ${(level * 100).toInt()}%")
                        }
                        3 -> {
                            val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val value = (gestureStartVolume -
                                (dy / surface.height.coerceAtLeast(1) * maxVolume * 1.5f).toInt()).coerceIn(0, maxVolume)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                            showGestureHint("Volume ${(value * 100 / maxVolume)}%")
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val completed = gestureMode
                    if (completed == 0) detector.onTouchEvent(event) else {
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        detector.onTouchEvent(cancel)
                        cancel.recycle()
                    }
                    when (completed) {
                        1 -> if (isLive) switchLiveChannel(if (event.x < gestureDownX) 1 else -1)
                            else seekToGestureTarget()
                        2, 3 -> showControls()
                    }
                    if (completed != 0) mainHandler.postDelayed(hideControls, 4_500L)
                    gestureMode = 0
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gestureMode = 0
                    detector.onTouchEvent(event)
                    true
                }
                else -> { detector.onTouchEvent(event); true }
            }
        }
    }

    private fun seekToGestureTarget() {
        val player = mediaPlayer ?: return
        if (!player.isSeekable()) return
        runCatching { player.setTime(gestureSeekTarget) }
        lastKnownPositionMs = gestureSeekTarget
        showControls()
    }

    private fun showGestureHint(message: String) {
        if (!::gestureHint.isInitialized) return
        gestureHint.text = message
        gestureHint.visibility = View.VISIBLE
        mainHandler.removeCallbacks(gestureHintHide)
        mainHandler.postDelayed(gestureHintHide, 1_100L)
    }

    /** Live channel zap reuses the same indexed source/category neighbour as Media3. */
    /** Channel up/down ([direction]) or straight to [target] (channel number). */
    /** Tunes channel [number]: the user's own channel numbers first, else the position in this category. */
    private fun goToChannelNumber(number: Int, onMissing: () -> Unit) {
        lifecycleScope.launch {
            val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@launch
            val target = LivePreviewHandoff.channelOrder.getOrNull(number - 1)?.takeIf { it.sourceId == source.id }
                ?: EpisodeNavigator.channelByNumber(this@VlcFallbackActivity, db, source, categoryId, number)
            if (isFinishing || isDestroyed) return@launch
            if (target == null) { onMissing(); return@launch }
            runCatching { playerActionSheet.dismiss() }
            switchLiveChannel(0, target)
        }
    }

    /** Remote number keys (Live TV). */
    /** TV: the channel banner (number, name, Now / Next) after a channel change. */
    private val zapBanner by lazy { ZapBanner(this) }

    private fun announceChannel(source: Source, channel: MediaEntry) {
        if (!TvFocus.isTv(this) || castOwnsPlayback) return
        zapBanner.show(channel.name, null, "")
        lifecycleScope.launch {
            // Channel number = place in this category's list (1, 2, 3 … from the top).
            val number = withContext(Dispatchers.IO) { runCatching { db.livePosition(source.id, categoryId.takeIf { it.isNotBlank() }, channel.uid) }.getOrNull() }
            if (number != null && !isFinishing && !isDestroyed) zapBanner.show(channel.name, number, "")
            val text = runCatching { EpisodeNavigator.nowNextText(EpisodeNavigator.nowNext(db, source, channel), this@VlcFallbackActivity) }.getOrDefault("")
            if (!isFinishing && !isDestroyed) zapBanner.update(channel.name, text)
        }
    }

    private val channelDigits by lazy {
        ChannelDigitEntry(this) { number -> goToChannelNumber(number) { Toast.makeText(this, "No channel $number", Toast.LENGTH_SHORT).show() } }
    }

    // Quick channel up/down: the first press tunes at once; further presses within a moment only
    // move the banner, and the channel you stop on is tuned 0.35 s after the last press. Each
    // tune opens a stream at the provider, and passing nine channels in two seconds opened nine
    // (a one-connection account can then stall the one you wanted).
    private var zapTarget: MediaEntry? = null
    private var lastZapPressAt = 0L
    private val zapLock = kotlinx.coroutines.sync.Mutex()
    private val zapCommit = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (switchingLiveChannel || zapLock.isLocked) { mainHandler.postDelayed(this, 120L); return }
            val target = zapTarget ?: return
            zapTarget = null
            switchLiveChannelNow(0, target)
        }
    }

    private fun switchLiveChannel(direction: Int, target: MediaEntry? = null) {
        if (target != null || direction == 0) { cancelPendingZap(); switchLiveChannelNow(direction, target); return }
        if (!isLive || sourceId <= 0L || itemUid.isBlank()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val quick = zapTarget != null || switchingLiveChannel || now - lastZapPressAt < 800L
        lastZapPressAt = now
        if (!quick) { switchLiveChannelNow(direction, null); return }
        val category = categoryId.takeIf { it.isNotBlank() }
        lifecycleScope.launch {
            zapLock.withLock {
                // A tune still under way: count from the channel it lands on, not the old one.
                var waited = 0
                while (switchingLiveChannel && waited < 60) { kotlinx.coroutines.delay(30L); waited++ }
                val from = zapTarget?.uid ?: itemUid
                val next = withContext(Dispatchers.IO) {
                    runCatching {
                        db.mediaNeighbor(sourceId, Kind.LIVE, from, category, direction)?.takeIf { it.uid != from }
                            ?: category?.let { db.mediaNeighbor(sourceId, Kind.LIVE, from, null, direction)?.takeIf { it.uid != from } }
                    }.getOrNull()
                } ?: return@withLock
                if (isFinishing || isDestroyed) return@withLock
                zapTarget = next
                val source = withContext(Dispatchers.IO) { db.source(sourceId) }
                if (source != null && zapTarget === next) announceChannel(source, next)
            }
            mainHandler.removeCallbacks(zapCommit)
            mainHandler.postDelayed(zapCommit, 350L)
        }
    }

    private fun cancelPendingZap() {
        zapTarget = null
        mainHandler.removeCallbacks(zapCommit)
    }

    private fun switchLiveChannelNow(direction: Int, target: MediaEntry? = null) {
        if (!isLive || switchingLiveChannel || sourceId <= 0L || itemUid.isBlank()) return
        if (target != null && target.uid == itemUid) return
        switchingLiveChannel = true
        if (!TvFocus.isTv(this)) showGestureHint("Switching channel…")
        lifecycleScope.launch {
            try {
                val sourceAndNext = withContext(Dispatchers.IO) {
                    val source = db.source(sourceId) ?: error("The source is no longer available")
                    val current = db.mediaById(sourceId, Kind.LIVE, itemUid)
                        ?: error("The current channel is no longer indexed")
                    val preferredCategory = categoryId.takeIf { it.isNotBlank() }
                    var next = target ?: db.mediaNeighbor(sourceId, Kind.LIVE, current.uid, preferredCategory, direction)
                    if (next?.uid == current.uid) next = null
                    if (next == null && target == null && preferredCategory != null) {
                        next = db.mediaNeighbor(sourceId, Kind.LIVE, current.uid, null, direction)
                            ?.takeIf { it.uid != current.uid }
                    }
                    val selected = next ?: error("No other channels are indexed for this source")
                    val resolved = SourceMediaResolver.resolve(this@VlcFallbackActivity, source, selected)
                    val candidates = LiveStreamPolicy.candidates(
                        XtreamM3uApiCapability.effectiveType(this@VlcFallbackActivity, source, selected), selected, resolved
                    ).ifEmpty { listOf(resolved) }
                    Triple(source, selected, candidates)
                }
                val source = sourceAndNext.first
                val selected = sourceAndNext.second
                val candidates = sourceAndNext.third.mapNotNull { raw ->
                    val value = raw.trim()
                    if (value.isBlank()) return@mapNotNull null
                    runCatching {
                        val parsed = PlaylistUrls.parse(value)
                        val scheme = Uri.parse(parsed.url).scheme.orEmpty().lowercase()
                        value.takeIf {
                            scheme in setOf("https", "rtsp", "rtsps") ||
                                (scheme == "http" && source.allowInsecureHttp)
                        }
                    }.getOrNull()
                }.distinct()
                val first = candidates.firstOrNull() ?: error(
                    if (!source.allowInsecureHttp) "No secure playable URL was returned. Approve unencrypted HTTP in source settings only if you trust this provider."
                    else "This channel has no supported playable URL"
                )
                if (castOwnsPlayback) {
                    val payload = AureaCastPayloadFactory.fromSource(source, selected, first)
                    val directUrl = AureaCastPayloadFactory.publicDefaultReceiverUrl(payload)
                    castController?.subtitle = null
                    castController?.load(selected.name, true, payload.optString("contentType"), 0L, payload, directUrl,
                        relayRawUrl = first,
                        relaySourceId = source.id, relayKind = selected.kind.name, relayUid = selected.uid) { success, reason ->
                        if (success) {
                            saveHistory(lastKnownPositionMs, castController?.durationMs() ?: 0L)
                            alternateUrls = candidates
                            alternateUrlIndex = 0
                            currentRawUrl = first
                            itemUid = selected.uid
                            itemLegacyId = selected.id
                            title = selected.name
                            categoryId = selected.categoryId
                            parentId = selected.parentId
                            lastKnownPositionMs = 0L
                            titleLabel.text = title
                            intent.putExtra(EXTRA_ITEM_UID, itemUid)
                                .putExtra(EXTRA_ITEM_ID, itemLegacyId)
                                .putExtra(EXTRA_TITLE, title)
                                .putExtra(EXTRA_CATEGORY_ID, categoryId)
                                .putExtra(EXTRA_PARENT_ID, parentId)
                                .putExtra(EXTRA_URL, first)
                                .putStringArrayListExtra(EXTRA_ALTERNATE_URLS, ArrayList(candidates))
                            setStatus("")
                            updatePlayButton(); updateTimeline()
                            refreshLiveInfo()
                            Toast.makeText(this@VlcFallbackActivity, "TV channel changed", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@VlcFallbackActivity, reason ?: "Could not change TV channel", Toast.LENGTH_LONG).show()
                        }
                    }
                    return@launch
                }
                alternateUrls = candidates
                alternateUrlIndex = 0
                currentRawUrl = first
                primaryPlaybackStarted = false
                primaryFallbackIssued = false
                requestedTracksApplied = false
                startPositionMs = 0L
                lastKnownPositionMs = 0L
                itemUid = selected.uid
                itemLegacyId = selected.id
                title = selected.name
                categoryId = selected.categoryId
                parentId = selected.parentId
                titleLabel.text = title
                intent.putExtra(EXTRA_ITEM_UID, itemUid)
                    .putExtra(EXTRA_ITEM_ID, itemLegacyId)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_CATEGORY_ID, categoryId)
                    .putExtra(EXTRA_PARENT_ID, parentId)
                    .putExtra(EXTRA_URL, first)
                    .putStringArrayListExtra(EXTRA_ALTERNATE_URLS, ArrayList(candidates))
                intent.putExtra(EXTRA_AUDIO_TRACK_LABEL, "")
                    .putExtra(EXTRA_AUDIO_TRACK_LANGUAGE, "")
                    .putExtra(EXTRA_VIDEO_TRACK_LABEL, "")
                    .putExtra(EXTRA_VIDEO_TRACK_LANGUAGE, "")
                    .putExtra(EXTRA_SUBTITLE_TRACK_LABEL, "")
                    .putExtra(EXTRA_SUBTITLE_TRACK_LANGUAGE, "")
                    .putExtra(EXTRA_SUBTITLE_TRACK_STATE_KNOWN, false)
                intent.removeExtra(EXTRA_SUBTITLE_PATH)
                val vlc = libVlc ?: error("The video engine is unavailable")
                val active = mediaPlayer ?: error("The video player is unavailable")
                setStatus("Connecting to ${selected.name}…")
                refreshLiveInfo()
                val media = createVlcMedia(vlc, first)
                active.setMedia(media)
                media.release()
                active.play()
                updatePlayButton()
                schedulePrimaryStartupTimeout()
                announceChannel(source, selected)
                PlaybackDiagnostics.record(this@VlcFallbackActivity, "VLC_LIVE_CHANNEL_SWITCH", source.type.name,
                    Kind.LIVE.name, 0L, 0L, 1, null, "channelChanged=true candidateCount=${candidates.size}")
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                Toast.makeText(this@VlcFallbackActivity, UserError.text(failure, "Couldn't change channel"), Toast.LENGTH_LONG).show()
                showControls()
            } finally {
                switchingLiveChannel = false
            }
        }
    }

    private val liveInfoTask = object : Runnable {
        override fun run() { refreshLiveInfo(); mainHandler.postDelayed(this, 60_000L) }
    }

    /** Live: the guide's now / next programme under the channel name. */
    private fun refreshLiveInfo() {
        if (!isLive || sourceId <= 0L || !::playerChrome.isInitialized) return
        val uid = itemUid
        lifecycleScope.launch {
            val text = runCatching {
                val source = withContext(Dispatchers.IO) { db.source(sourceId) } ?: return@runCatching ""
                val channel = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.LIVE, uid) } ?: return@runCatching ""
                EpisodeNavigator.nowNextText(EpisodeNavigator.nowNext(db, source, channel), this@VlcFallbackActivity)
            }.getOrDefault("")
            if (!isFinishing && !isDestroyed && itemUid == uid) playerChrome.setInfo(text)
        }
    }

    /** Live: type a channel number (your own numbers, else the position in this category). */
    private fun showChannelNumberPad() {
        val body = showPlayerSheet("Go to channel", "Your channel numbers, or the position in this category")
        val input = MobileUi.input(this, "Channel number").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val go = MobileUi.primaryButton(this, "Go") { }
        body.addView(input, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        body.addView(go, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        go.setOnClickListener {
            val number = input.text.toString().trim().toIntOrNull()
            if (number == null || number <= 0) { input.error = "Enter a number"; return@setOnClickListener }
            goToChannelNumber(number) { input.error = "No channel $number" }
        }
        input.setOnEditorActionListener { _, _, _ -> go.performClick(); true }
        input.requestFocus()
        runCatching { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(input, 0) }
    }

    private fun showAdvancedControls() {
        val hasVideoTracks = runCatching { mediaPlayer?.getVideoTracks()?.any { it.id != -1 } == true }.getOrDefault(false)
        val items = mutableListOf<PlayerActionSheet.Item>()
        if (isLive && !TvFocus.isTv(this)) items += PlayerActionSheet.Item("Channel list", "Channels in this category", action = { showChannelList() })
        if (isLive) items += PlayerActionSheet.Item("Go to channel number", "Type a channel number", action = { showChannelNumberPad() })
        if (!isLive && !TvFocus.isTv(this) && kindName == Kind.SERIES.name && parentId.isNotBlank())
            items += PlayerActionSheet.Item("Episodes", "Choose a season and episode", action = { showEpisodeList() })
        // TV: nothing the control buttons already do (Audio, Subtitles and their settings, speed).
        val tvButtons = TvFocus.isTvContextPublic(this)
        if (!tvButtons) items += PlayerActionSheet.Item("Audio", action = { showAudioTracks(audioButton) })
        if (!isLive && !tvButtons) items += PlayerActionSheet.Item("Subtitles", action = { showSubtitleTracks() })
        if (!tvButtons) items += PlayerActionSheet.Item("Playback speed", action = { showPlaybackSpeeds() })
        if (!isLive && !tvButtons) items += PlayerActionSheet.Item("Subtitle settings", "Sync, font size and text colour", action = { showSubtitlePlayerSettings() })
        if (hasVideoTracks) items += PlayerActionSheet.Item("Video quality", action = { showVideoTracks() })
        items += PlayerActionSheet.Item("Volume boost", VolumeBoost.label(), action = { showVolumeBoostChoices() })
        items += PlayerActionSheet.Item("Clock & time on screen", PlayerInfoChoices.summary(this), action = { showPlayerInfoChoices() })
        items += PlayerActionSheet.Item("Audio delay", audioDelayLabel(), action = { showAudioDelayChoices() })
        items += PlayerActionSheet.Item("Sleep timer", SleepTimer.label(), action = { showSleepTimerChoices() })
        val tvPlayer = TvFocus.isTvContextPublic(this)   // TV: no touch lock, no screenshots to a gallery
        if (!tvPlayer) items += PlayerActionSheet.Item("Screenshot", "Save this frame to Pictures/AUREA", action = {
            runCatching { playerActionSheet.dismiss() }
            FrameGrab.capture(this, FrameGrab.findSurface(videoLayout)) { ok ->
                PlayerOsd.show(playerRoot, if (ok) "Screenshot saved" else "Screenshot not available for this stream")
            }
        })
        if (!tvPlayer) items += PlayerActionSheet.Item("Lock screen", "Ignore touches (pocket / kids)", action = {
            runCatching { playerActionSheet.dismiss() }
            playerChrome.setControlsVisible(false)
            touchLock.lock()
        })
        items += PlayerActionSheet.Item("Stream information", action = { showStreamInformation() })
        showPlayerSheet("Player options", "Playback settings")
        playerActionSheet.addItems(items)
    }
    private val touchLock by lazy { TouchLock(playerRoot) { showControls() } }

    private fun showPlayerInfoChoices() {
        showPlayerSheet("Clock & time on screen", "Shown while the controls are hidden")
        playerActionSheet.addItems(PlayerInfoChoices.items(this) {
            playerChrome.applyInfoOverlays(); updateTimeline()
        })
    }

    private fun showVolumeBoostChoices() {
        showPlayerSheet("Volume boost", "For quiet streams and dialogue")
        playerActionSheet.addItems(VolumeBoost.levels.map { level ->
            PlayerActionSheet.Item(if (level == 0) "Off" else "+$level %", selected = VolumeBoost.level == level, action = {
                runCatching { mediaPlayer?.setVolume(VolumeBoost.vlcVolume(level)) }
                PlayerOsd.show(playerRoot, "Volume boost ${VolumeBoost.label()}")
                runCatching { playerActionSheet.dismiss() }
            })
        })
    }

    private fun audioDelayLabel(): String {
        val ms = runCatching { (mediaPlayer?.getAudioDelay() ?: 0L) / 1000L }.getOrDefault(0L)
        return if (ms == 0L) "In sync" else "${if (ms > 0) "+" else ""}$ms ms"
    }

    private fun showAudioDelayChoices() {
        showPlayerSheet("Audio delay", "If voices are early or late compared with lips")
        val steps = listOf(-1000L, -500L, -250L, -100L, 0L, 100L, 250L, 500L, 1000L)
        val current = runCatching { (mediaPlayer?.getAudioDelay() ?: 0L) / 1000L }.getOrDefault(0L)
        playerActionSheet.addItems(steps.map { ms ->
            val label = when { ms == 0L -> "In sync"; ms < 0 -> "Sound earlier · $ms ms"; else -> "Sound later · +$ms ms" }
            PlayerActionSheet.Item(label, selected = current == ms, action = {
                runCatching { mediaPlayer?.setAudioDelay(ms * 1000L) }
                PlayerOsd.show(playerRoot, "Audio delay ${audioDelayLabel()}")
                runCatching { playerActionSheet.dismiss() }
            })
        })
    }

    private fun showSleepTimerChoices() {
        showPlayerSheet("Sleep timer", "Pause playback after")
        playerActionSheet.addItems(SleepTimer.options.map { m ->
            PlayerActionSheet.Item(if (m == 0) "Off" else "$m minutes", action = {
                SleepTimer.set(m) { runCatching { mediaPlayer?.pause(); updatePlayButton() } }
                PlayerOsd.show(videoHost, if (m == 0) "Sleep timer off" else "Sleep in $m min")
                runCatching { playerActionSheet.dismiss() }
            })
        })
    }

    private fun showVideoTracks() {
        val player = mediaPlayer ?: return
        val tracks = runCatching { player.getVideoTracks()?.toList().orEmpty() }.getOrDefault(emptyList())
            .filter { it.id != -1 }
        if (tracks.isEmpty()) {
            Toast.makeText(this, "No alternate video quality is available for this stream.", Toast.LENGTH_SHORT).show()
            return
        }
        val selectedId = runCatching { player.getVideoTrack() }.getOrDefault(-1)
        showPlayerSheet("Video quality", "Choose an available video track")
        playerActionSheet.addItems(tracks.mapIndexed { index, track ->
            val label = track.name?.takeIf { it.isNotBlank() } ?: "Video track ${index + 1}"
            PlayerActionSheet.Item(label, selected = track.id == selectedId) {
                if (!runCatching { player.setVideoTrack(track.id) }.getOrDefault(false))
                    Toast.makeText(this, "That video track could not be selected.", Toast.LENGTH_SHORT).show()
                showControls()
            }
        })
    }

    private fun setAspectRatio(index: Int) {
        val player = mediaPlayer ?: return
        aspectModeIndex = index.coerceIn(aspectModes.indices)
        val mode = aspectModes[aspectModeIndex]
        val applied = runCatching {
            when (mode) {
                "Fill screen" -> { player.setAspectRatio(null); player.setVideoScale(MediaPlayer.ScaleType.SURFACE_FIT_SCREEN) }   // crop to fill
                "Stretch" -> { player.setAspectRatio(null); player.setVideoScale(MediaPlayer.ScaleType.SURFACE_FILL) }   // stretch to fill
                "Best fit" -> { player.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT); player.setAspectRatio(null) }
                else -> { player.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT); player.setAspectRatio(mode) }
            }
            true
        }.getOrDefault(false)
        if (applied) {
            getSharedPreferences("mobile_player", MODE_PRIVATE).edit().putInt("aspect_ratio_index", aspectModeIndex).apply()
            playerChrome.setAspectLabel(mode)
            PlayerOsd.show(videoHost, mode)
        } else PlayerOsd.show(videoHost, "Picture size not available")
        showControls()
    }
    private var syncPill: SubtitleSyncPill? = null

    /** Floating − / + pill over the video (VLC shifts any subtitle track, embedded too). */
    private fun showSubtitleSync() {
        runCatching { playerActionSheet.dismiss() }
        val pill = syncPill ?: SubtitleSyncPill(videoHost,
            currentMs = {
                val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
                saved?.offsetMs ?: runCatching { mediaPlayer?.getSpuDelay()?.div(1_000L) ?: 0L }.getOrDefault(0L)
            },
            adjust = { delta -> adjustSubtitleSync(delta) },
            playback = object : SubtitleSyncPill.Playback {
                override fun isPlaying() = mediaPlayer?.isPlaying == true
                override fun toggle() { mediaPlayer?.let { if (it.isPlaying) it.pause() else it.play() } }
                override fun seekBy(ms: Long) { mediaPlayer?.let { it.time = (it.time + ms).coerceAtLeast(0L) } }
            }).also { syncPill = it }
        pill.show()
    }

    private fun showSubtitlePlayerSettings() {
        val appearance = SubtitleAppearanceSettings.load(this)
        val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
        val currentOffset = saved?.offsetMs ?: runCatching { mediaPlayer?.getSpuDelay()?.div(1_000L) ?: 0L }.getOrDefault(0L)
        showPlayerSheet("Subtitle settings", "Adjust captions while the video is playing")
        playerActionSheet.addItems(listOf(
            PlayerActionSheet.Item("Font size · ${appearance.fontSizeSp.toInt()} sp", "Choose caption size", action = { showSubtitleFontSizes() }),
            PlayerActionSheet.Item("Text colour", SubtitleAppearanceSettings.textColors.firstOrNull { it.second == appearance.textColor }?.first ?: "White", action = { showSubtitleTextColors() }),
            PlayerActionSheet.Item("Subtitle sync · ${if (currentOffset >= 0) "+" else ""}${currentOffset} ms", "Earlier / later timing", action = { showSubtitleSync() }),
            PlayerActionSheet.Item("Reset subtitle appearance", "White · 18 sp · transparent background", action = {
                SubtitleAppearanceSettings.save(this, SubtitleAppearance())
                Toast.makeText(this, "Subtitle style saved. It will apply when the current media is reloaded.", Toast.LENGTH_LONG).show()
                showSubtitlePlayerSettings()
            })
        ))
    }

    private fun showSubtitleFontSizes() {
        val current = SubtitleAppearanceSettings.load(this)
        showPlayerSheet("Subtitle font size", "Choose a readable caption size")
        playerActionSheet.addItems(SubtitleAppearanceSettings.fontSizesSp.map { size ->
            PlayerActionSheet.Item("${size.toInt()} sp", selected = current.fontSizeSp == size, action = {
                SubtitleAppearanceSettings.save(this, current.copy(fontSizeSp = size))
                Toast.makeText(this, "Subtitle font size saved. It will apply when the current media is reloaded.", Toast.LENGTH_LONG).show()
                showSubtitlePlayerSettings()
            })
        })
    }

    private fun showSubtitleTextColors() {
        val current = SubtitleAppearanceSettings.load(this)
        showPlayerSheet("Subtitle text colour", "Choose caption text colour")
        playerActionSheet.addItems(SubtitleAppearanceSettings.textColors.map { (label, color) ->
            PlayerActionSheet.Item(label, selected = current.textColor == color, action = {
                SubtitleAppearanceSettings.save(this, current.copy(textColor = color))
                Toast.makeText(this, "Subtitle colour saved. It will apply when the current media is reloaded.", Toast.LENGTH_LONG).show()
                showSubtitlePlayerSettings()
            })
        })
    }
    private fun adjustSubtitleSync(deltaMs: Long): Long? {
        if (castOwnsPlayback) {
            val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
            if (saved == null) {
                Toast.makeText(this, "Timing works on downloaded subtitles. Select Subtitles → OpenSubtitles.", Toast.LENGTH_LONG).show()
                return null
            }
            val nextMs = if (deltaMs == Long.MIN_VALUE) 0L else (saved.offsetMs + deltaMs).coerceIn(-300_000L, 300_000L)
            runCatching { SubtitleMemory.setOffset(this, sourceId, itemUid, nextMs) }
            // Each change reloads the TV's stream, so send once the taps have stopped.
            mainHandler.removeCallbacks(castSubtitleSender)
            mainHandler.postDelayed(castSubtitleSender, 1500L)
            return nextMs
        }
        val player = mediaPlayer ?: return null
        val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
        val currentMs = saved?.offsetMs ?: runCatching { player.getSpuDelay() / 1_000L }.getOrDefault(0L)
        val nextMs = if (deltaMs == Long.MIN_VALUE) 0L else (currentMs + deltaMs).coerceIn(-300_000L, 300_000L)
        val applied = runCatching { player.setSpuDelay(nextMs * 1_000L); true }.getOrDefault(false)
        if (saved != null) runCatching { SubtitleMemory.setOffset(this, sourceId, itemUid, nextMs) }
        return if (applied) nextMs else null
    }

    private fun showSubtitleApiKeyPanel() {
        val panel = showPlayerSheet("OpenSubtitles", "API key")
        val keyInput = MobileUi.input(this, "OpenSubtitles API key", secret = true).apply {
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val status = MobileUi.text(this, "Enter your API key to search for subtitles.", 10.5f).apply {
            setTextColor(MobileUi.MUTED)
            maxLines = 2
        }
        val saveButton = MobileUi.primaryButton(this, "Save & enable") { }
        keyInput.setText(OpenSubtitlesClient.apiKey(this))
        panel.addView(MobileUi.withShowButton(this, keyInput), LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4) })
        panel.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        panel.addView(saveButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })

        fun saveKey() {
            val key = keyInput.text.toString().trim()
            if (key.isBlank()) {
                keyInput.error = "Enter an API key"
                return
            }
            keyInput.isEnabled = false
            saveButton.isEnabled = false
            status.text = "Saving…"
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) {
                    OpenSubtitlesClient.saveAndEnableApiKey(this@VlcFallbackActivity, key)
                }
                if (isFinishing || isDestroyed) return@launch
                keyInput.isEnabled = true
                saveButton.isEnabled = true
                if (saved) {
                    (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                        ?.hideSoftInputFromWindow(keyInput.windowToken, 0)
                    keyInput.clearFocus()
                    playerActionSheet.dismiss()
                    showSubtitleSearchPanel()
                } else {
                    status.text = "The key could not be saved securely. Check secure storage and try again."
                    status.setTextColor(MobileUi.DANGER)
                }
            }
        }
        saveButton.setOnClickListener { saveKey() }
        keyInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) { saveKey(); true } else false
        }
        keyInput.post {
            if (!isFinishing && !isDestroyed) {
                keyInput.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                    ?.showSoftInput(keyInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun showSubtitleSearch() {
        lifecycleScope.launch {
            val configured = withContext(Dispatchers.IO) {
                OpenSubtitlesClient.enabled(this@VlcFallbackActivity) &&
                    OpenSubtitlesClient.apiKey(this@VlcFallbackActivity).isNotBlank()
            }
            if (isFinishing || isDestroyed) return@launch
            if (configured) showSubtitleSearchPanel() else showSubtitleApiKeyPanel()
        }
    }

    private fun showSubtitleSearchPanel() {
        val body = showPlayerSheet("OpenSubtitles", "Search online subtitles for this title")
        val suggested = OpenSubtitlesClient.suggestedQuery(title)
        val isEpisodeSearch = kindName == Kind.SERIES.name
        var hint = com.techgorb.iptv.nativeapp.data.SubtitleSearchHint.Hint(suggested.first, null, null, suggested.second)
        val query = MobileUi.input(this, if (isEpisodeSearch) "Series name" else "Movie title").apply {
            setText(suggested.first)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or
                EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        fun numberInput(label: String) = MobileUi.input(this, label).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val seasonInput = if (isEpisodeSearch) numberInput("Season") else null
        val episodeInput = if (isEpisodeSearch) numberInput("Episode") else null
        val status = MobileUi.text(this, if (isEpisodeSearch) "Search by series, season and episode" else "Search by title", 10.5f).apply { setTextColor(MobileUi.MUTED) }
        val searchButton = MobileUi.primaryButton(this, "Search subtitles") { }
        body.addView(query, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        if (seasonInput != null && episodeInput != null) {
            val numbers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            numbers.addView(seasonInput, LinearLayout.LayoutParams(0, dp(46), 1f))
            numbers.addView(episodeInput, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(8) })
            body.addView(numbers, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        }
        // Fill in the series name and season/episode numbers from the provider's details.
        val kindAtOpen = runCatching { Kind.valueOf(kindName) }.getOrNull()
        val sourceAtOpen = sourceId
        val uidAtOpen = itemUid
        if (kindAtOpen != null) lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { db.mediaById(sourceAtOpen, kindAtOpen, uidAtOpen)?.let { com.techgorb.iptv.nativeapp.data.SubtitleSearchHint.forItem(db, it) } }.getOrNull()
            } ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            if (query.text.toString().trim().equals(suggested.first, ignoreCase = true)) query.setText(found.query)
            if (seasonInput?.text.isNullOrBlank()) found.season?.let { seasonInput?.setText(it.toString()) }
            if (episodeInput?.text.isNullOrBlank()) found.episode?.let { episodeInput?.setText(it.toString()) }
            hint = found
        }
        body.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        body.addView(searchButton, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                searchButton.performClick()
                true
            } else false
        }
        searchButton.setOnClickListener {
            val searchText = query.text.toString().trim()
            if (searchText.isBlank()) { query.error = "Enter a title"; return@setOnClickListener }
            searchButton.isEnabled = false
            searchButton.text = "Searching…"
            status.text = "Searching OpenSubtitles…"
            lifecycleScope.launch {
                try {
                    val results = withContext(Dispatchers.IO) {
                        OpenSubtitlesClient.search(
                            this@VlcFallbackActivity, searchText,
                            PlaybackPreferences.subtitleLanguage(this@VlcFallbackActivity).ifBlank { OpenSubtitlesClient.defaultLanguages() },
                            isEpisodeSearch,
                            seasonNumber = seasonInput?.text?.toString()?.trim()?.toIntOrNull(),
                            episodeNumber = episodeInput?.text?.toString()?.trim()?.toIntOrNull(),
                            year = hint.year.takeIf { searchText.equals(hint.query, ignoreCase = true) }
                        )
                    }
                    if (isFinishing || isDestroyed) return@launch
                    if (results.isEmpty()) {
                        status.text = "No matching subtitles found. Try a shorter title."
                        searchButton.isEnabled = true
                        searchButton.text = "Search subtitles"
                        return@launch
                    }
                    showPlayerSheet("Choose a subtitle", "${results.size} matches")
                    playerActionSheet.addItems(results.map { result ->
                        PlayerActionSheet.Item(
                            result.release,
                            "${result.language.uppercase(java.util.Locale.ROOT)} · ${result.downloads} downloads",
                            action = {
                                lifecycleScope.launch {
                                    try {
                                        setStatus("Downloading subtitle…")
                                        val downloadedFile = withContext(Dispatchers.IO) {
                                            // OpenSubtitlesClient.download() already imports, parses and
                                            // persists the payload in filesDir/subtitles. Do not import
                                            // the same bytes again: the deterministic import path returns
                                            // the same File, so deleting the first handle would delete the
                                            // file just saved in SubtitleMemory.
                                            val file = OpenSubtitlesClient.download(
                                                this@VlcFallbackActivity, result.fileId, "${sourceId}_${itemUid}"
                                            )
                                            require(file.isFile && file.length() > 0L) {
                                                "OpenSubtitles returned a subtitle that could not be saved."
                                            }
                                            SubtitleMemory.save(
                                                this@VlcFallbackActivity, sourceId, itemUid, file, 0L, result.language
                                            )
                                            file
                                        }
                                        setStatus("")
                                        activateDownloadedSubtitle(downloadedFile)
                                        Toast.makeText(this@VlcFallbackActivity, "Subtitle downloaded and enabled", Toast.LENGTH_LONG).show()
                                    } catch (failure: Exception) {
                                        if (failure is kotlinx.coroutines.CancellationException) throw failure
                                        setStatus("")
                                        Toast.makeText(this@VlcFallbackActivity, UserError.text(failure, "Subtitle download failed"), Toast.LENGTH_LONG).show()
                                        showControls()
                                    }
                                }
                            }
                        )
                    })
                } catch (failure: Exception) {
                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                    status.text = UserError.text(failure, "Subtitle search failed")
                    searchButton.isEnabled = true
                    searchButton.text = "Search subtitles"
                }
            }
        }
    }
    private fun activateDownloadedSubtitle(file: File) {
        if (!file.isFile) return
        if (castOwnsPlayback) { sendSubtitleToCast(); return }
        val active = mediaPlayer ?: return
        val vlc = libVlc ?: return
        val url = currentRawUrl.ifBlank { alternateUrls.getOrNull(alternateUrlIndex) ?: intent.getStringExtra(EXTRA_URL).orEmpty() }
        if (url.isBlank()) return
        val position = safeTime().takeIf { it > 0L } ?: lastKnownPositionMs
        val speed = runCatching { active.getRate() }.getOrDefault(1.0f).coerceIn(0.5f, 2.0f)
        intent.putExtra(EXTRA_SUBTITLE_PATH, file.absolutePath)
        startPositionMs = position.coerceAtLeast(0L)
        lastKnownPositionMs = startPositionMs
        requestedTracksApplied = false
        try {
            val media = createVlcMedia(vlc, url)
            active.setMedia(media)
            media.release()
            active.play()
            mainHandler.postDelayed({
                if (!isFinishing && mediaPlayer === active) runCatching { active.setRate(speed) }
            }, 450L)
            showControls()
        } catch (failure: Throwable) {
            Toast.makeText(this, "Subtitle was saved, but could not be activated: ${failure.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    private fun removeSavedSubtitle() {
        val saved = if (sourceId > 0L && itemUid.isNotBlank()) SubtitleMemory.get(this, sourceId, itemUid) else null
        if (saved == null) {
            Toast.makeText(this, "No downloaded subtitle is saved for this title", Toast.LENGTH_SHORT).show()
            return
        }
        com.techgorb.iptv.nativeapp.data.AutoSubtitles.declined(this, sourceId, itemUid)
        val removed = runCatching { SubtitleMemory.remove(this, sourceId, itemUid) }.getOrDefault(false)
        if (removed) {
            intent.removeExtra(EXTRA_SUBTITLE_PATH)
            runCatching { mediaPlayer?.setSpuTrack(-1) }
            Toast.makeText(this, "Downloaded subtitle removed", Toast.LENGTH_SHORT).show()
        } else Toast.makeText(this, "Could not remove the subtitle", Toast.LENGTH_LONG).show()
        showControls()
    }
    private fun showStreamInformation() {
        val player = mediaPlayer
        val duration = safeDuration()
        val position = safeTime()
        val rows = listOf(
            "Playback" to if (player?.isPlaying() == true) "Playing" else "Paused / connecting",
            "Position" to formatTime(position),
            "Duration" to if (duration > 0L) formatTime(duration) else "Live / unknown",
            "Stream type" to kindName,
            "Audio tracks" to runCatching { player?.getAudioTracks()?.size ?: 0 }.getOrDefault(0).toString(),
            "Subtitle tracks" to runCatching { player?.getSpuTracks()?.size ?: 0 }.getOrDefault(0).toString()
        )
        val body = showPlayerSheet("Stream information", "Current playback details")
        rows.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundedBackground(MobileUi.PANEL_ALT, dp(10))
            }
            row.addView(MobileUi.text(this, label, 10f, true).apply { setTextColor(MobileUi.MUTED) })
            row.addView(MobileUi.text(this, value, 12.5f, true).apply { setTextColor(MobileUi.TEXT) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            playerActionSheet.addCustom(row, 5)
        }
    }
    private fun installPlayerSheetImeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(playerRoot) { _, insets ->
            playerActionSheet.updateImeInset(insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            insets
        }
        ViewCompat.requestApplyInsets(playerRoot)
    }

    private fun showPlayerSheet(title: String, subtitle: String = ""): LinearLayout {
        if (!::playerActionSheet.isInitialized) throw IllegalStateException("Player controls are not ready")
        mainHandler.removeCallbacks(hideControls)
        val body = playerActionSheet.show(title, subtitle)
        installPlayerSheetImeInsets()
        mainHandler.removeCallbacks(hideControls)
        setControlsVisible(true)
        return body
    }

    private fun roundedBackground(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun validHeader(value: String): String = value.trim().takeIf {
        it.isNotEmpty() && it.length <= 150 && '\r' !in it && '\n' !in it
    }.orEmpty()

    private fun formatTime(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0L) "%d:%02d:%02d".format(hours, minutes, seconds)
        else "%02d:%02d".format(minutes, seconds)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun isPortraitCompactPlayer(): Boolean = !isLive && !fullscreenOverride &&
        (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT || windowedOverride)

    private var playerRootWidthWatcherInstalled = false

    private fun applyResponsivePlayerLayout() {
        if (!::playerRoot.isInitialized || !::videoHost.isInitialized) return
        val compact = isPortraitCompactPlayer()
        // Same stale-landscape-width fix as the main player (see MobilePlayerActivity).
        val configWidth = (resources.configuration.screenWidthDp * resources.displayMetrics.density).toInt()
        val rootMatches = playerRoot.width > 0 && playerRoot.height > 0 &&
            (playerRoot.height > playerRoot.width) == (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT)
        val width = if (rootMatches) playerRoot.width
        else listOf(playerRoot.width, configWidth, resources.displayMetrics.widthPixels).filter { it > 0 }
            .let { if (it.isEmpty()) dp(360) else if (compact && !windowedOverride) it.min() else it.first() }
        val screenHeight = (resources.configuration.screenHeightDp * resources.displayMetrics.density).toInt().takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val videoHeight = if (compact) (width * 9f / 16f).toInt().coerceAtLeast(dp(180))
            .coerceAtMost((screenHeight * 0.6f).toInt().coerceAtLeast(dp(180))) else -1
        if (!playerRootWidthWatcherInstalled) {
            playerRootWidthWatcherInstalled = true
            playerRoot.addOnLayoutChangeListener { _, l, _, r, _, oldL, _, oldR, _ ->
                if (r - l != oldR - oldL) playerRoot.post { applyResponsivePlayerLayout() }
            }
        }
        val videoLayoutParams = (videoHost.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(-1, -1)
        videoLayoutParams.width = -1
        videoLayoutParams.height = videoHeight
        videoLayoutParams.gravity = android.view.Gravity.TOP
        videoHost.layoutParams = videoLayoutParams
        vodInfoPanel?.let { panel ->
            panel.visibility = if (compact) View.VISIBLE else View.GONE
            val params = (panel.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(-1, -1)
            params.width = -1; params.height = -1; params.topMargin = if (compact) videoHeight else 0
            panel.layoutParams = params
        }
        if (::playerChrome.isInitialized) {
            playerChrome.setFullscreen(!compact)
            playerChrome.setRotationLocked(orientationLocked)
            playerChrome.setCompactMode(compact)
        }
        enterImmersiveMode()
    }

    private fun toggleRotationLock() {
        orientationLocked = !orientationLocked
        forcedOrientation = null
        orientationWatcher?.disable()
        requestedOrientation = if (orientationLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED
        else if (isLive) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
        if (::playerChrome.isInitialized) playerChrome.setRotationLocked(orientationLocked)
        Toast.makeText(this, if (orientationLocked) "Screen rotation locked" else "Screen rotation unlocked", Toast.LENGTH_SHORT).show()
    }

    /** Phone: Full screen turns to landscape, Exit back to the portrait player (see MobilePlayerActivity). */
    private fun toggleFullscreen() {
        val portraitNow = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        if (!orientationLocked && !isLive && !TvFocus.isTv(this)) {
            fullscreenOverride = false
            windowedOverride = false
            forceOrientation(if (portraitNow) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            showControls()
            return
        }
        if (portraitNow) {
            fullscreenOverride = !fullscreenOverride
            windowedOverride = false
        } else {
            windowedOverride = !windowedOverride
            fullscreenOverride = false
        }
        applyResponsivePlayerLayout()
        if (::playerChrome.isInitialized) playerChrome.setFullscreen(fullscreenOverride || !isPortraitCompactPlayer())
        showControls()
    }

    private var forcedOrientation: Int? = null
    private var orientationWatcher: android.view.OrientationEventListener? = null

    /** Turns the screen now; back to auto-rotate once the phone is held that way. */
    private fun forceOrientation(orientation: Int) {
        forcedOrientation = orientation
        requestedOrientation = orientation
        val watcher = orientationWatcher ?: object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                val forced = forcedOrientation ?: return
                if (degrees == ORIENTATION_UNKNOWN) return
                val heldPortrait = degrees <= 20 || degrees >= 340
                val heldLandscape = degrees in 70..110 || degrees in 250..290
                if (if (forced == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) heldPortrait else heldLandscape) {
                    forcedOrientation = null
                    disable()
                    if (!orientationLocked && !isFinishing) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
                }
            }
        }.also { orientationWatcher = it }
        if (watcher.canDetectOrientation()) watcher.enable() else forcedOrientation = null
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        playerRoot.post { applyResponsivePlayerLayout() }
    }

    private var compactInsetPadding = false
    private var edgeInsetsInstalled = false

    /** Same as the Media3 player: always edge-to-edge, compact mode pads from live insets. */
    private fun applyEdgeInsets(compact: Boolean) {
        compactInsetPadding = compact
        val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
        if (!edgeInsetsInstalled) {
            edgeInsetsInstalled = true
            ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
                if (compactInsetPadding) {
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else v.setPadding(0, 0, 0, 0)
                insets
            }
        }
        if (!compact) content.setPadding(0, 0, 0, 0)
        ViewCompat.requestApplyInsets(content)
    }

    private fun enterImmersiveMode() {
        val compact = ::videoHost.isInitialized && isPortraitCompactPlayer()
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        applyEdgeInsets(compact)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (compact) (View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION) else (
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersiveMode()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> { togglePlayback(); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (castOwnsPlayback) castController?.let { if (!it.isPlaying()) it.togglePlayback() } else mediaPlayer?.play(); updatePlayButton(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (castOwnsPlayback) castController?.let { if (it.isPlaying()) it.togglePlayback() } else mediaPlayer?.pause(); updatePlayButton(); return true }
            KeyEvent.KEYCODE_HEADSETHOOK -> { togglePlayback(); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> { remoteSeek(false, event); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> { remoteSeek(true, event); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> { remoteNext(1); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> { remoteNext(-1); return true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { closePlayer(); return true }
            KeyEvent.KEYCODE_BACK -> { if (!stepBack()) closePlayer(); return true }
        }
        // With the controls hidden, the D-pad works like a TV: up/down change channel,
        // left/right seek, OK shows the controls. With controls shown it moves focus.
        if (!controlsVisible && TvFocus.isTv(this)) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (isLive) { switchLiveChannel(1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isLive) { switchLiveChannel(-1); return true }
                // Series, watching: Down brings up the row of episodes.
                else if (event?.repeatCount == 0 && kindName == Kind.SERIES.name && parentId.isNotBlank()) { openEpisodeRail(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!isLive) remoteSeek(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, event)
                else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) showChannelList()   // Live: Left opens the channel list
                else announceCurrentChannel()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { showControls(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // Hidden controls may still hold focus; route the D-pad to the TV-style keys first.
    /** Remote ⏪ ⏩ / Left / Right: 10 s a press, faster while held (TV); one seek when let go. */
    private fun remoteSeek(forward: Boolean, event: KeyEvent?) {
        if (!TvFocus.isTv(this) || castOwnsPlayback || isLive) { seekBy(if (forward) 10_000L else -10_000L); return }
        if (!remoteSeeker.step(forward, event?.repeatCount ?: 0)) seekBy(if (forward) 10_000L else -10_000L)
    }

    private val remoteSeeker by lazy {
        RemoteSeeker(
            position = { safeTime() },
            duration = { if (mediaPlayer?.isSeekable() == true) safeDuration() else 0L },
            seekTo = { target -> mediaPlayer?.setTime(target); lastKnownPositionMs = target; seeking = false; updateTimeline(); if (controlsVisible) scheduleHide() },
            preview = { delta, target, total ->
                if (!controlsVisible) tvSeekOsd.showSeek(delta, target, total)
                else {
                    seeking = true
                    mainHandler.removeCallbacks(hideControls)
                    if (::seekBar.isInitialized && total > 0L) seekBar.progress = ((target * 1000L) / total).toInt().coerceIn(0, 1000)
                    if (::elapsedLabel.isInitialized) elapsedLabel.text = formatTime(target)
                }
            })
    }

    private fun isSeekKey(code: Int) = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
        code == KeyEvent.KEYCODE_MEDIA_REWIND || code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Subtitle timing control open: its keys (Up / Down / OK / Back) go to it, nothing else.
        if (syncPill?.hasFocus == true &&
            event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) return super.dispatchKeyEvent(event)
        // Seek button let go: seek now (holding only moved the target).
        if (event.action == KeyEvent.ACTION_UP && isSeekKey(event.keyCode) && remoteSeeker.active) { remoteSeeker.release(); return true }
        // Moving around the controls keeps them on screen.
        if (event.action == KeyEvent.ACTION_DOWN && controlsVisible) scheduleHide()
        // TV remote number keys change channel (OK confirms, Back cancels while digits show).
        if (event.action == KeyEvent.ACTION_DOWN && isLive && TvFocus.isTv(this) && currentFocus !is android.widget.EditText &&
            (channelDigits.digitOf(event.keyCode) != null || channelDigits.active) && channelDigits.onKey(event.keyCode)) return true
        // TV, series: Down from the buttons opens the row of episodes.
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && TvFocus.isTv(this) &&
            controlsVisible && !isLive && kindName == Kind.SERIES.name && parentId.isNotBlank() && focusOnControlRow() &&
            !(::playerActionSheet.isInitialized && playerActionSheet.isShowing)) {
            openEpisodeRail()
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && handlesRemoteKeysItself() && event.keyCode in TV_DPAD_KEYS &&   // not while a panel is open
            onKeyDown(event.keyCode, event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** Remote Next / Previous: channel for live, episode (or 30 s skip) otherwise. */
    private fun remoteNext(direction: Int) {
        when {
            isLive -> switchLiveChannel(direction)
            kindName == Kind.SERIES.name && parentId.isNotBlank() -> stepEpisode(direction)
            else -> seekBy(direction * 30_000L)
        }
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        com.techgorb.iptv.nativeapp.data.PlaybackActivity.enter()
        castController?.attach()
        schedulePrimaryStartupTimeout()
        if (castOwnsPlayback && castController?.hasSession() != true) {
            AureaOfflineCastServer.stop()
            castOwnsPlayback = false; hideCastPanel()
            awaitingPhoneResumeAfterCast = true
            setStatus("Casting ended · tap ▶\uFE0E to continue on this device")
        } else if (!castOwnsPlayback && resumeWhenForeground && !isFinishing) {
            resumeWhenForeground = false
            mainHandler.post {
                if (!isFinishing && !isDestroyed && !castOwnsPlayback) {
                    runCatching { mediaPlayer?.play() }
                    updatePlayButton()
                }
            }
        }
    }

    /** YouTube-style picture-in-picture when the user presses Home during playback. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (TvFocus.isTv(this)) return   // TV: pressing Home stops playback (no picture-in-picture)
        if (android.os.Build.VERSION.SDK_INT < 26 || castOwnsPlayback) return
        if (!com.techgorb.iptv.nativeapp.data.FeaturePreferences.pictureInPicture(this)) return
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        if (!(mediaPlayer?.isPlaying == true)) return
        runCatching {
            enterPictureInPictureMode(android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational(16, 9)).build())
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            runCatching { playerChrome.setControlsVisible(false) }
            runCatching { if (::playerActionSheet.isInitialized) playerActionSheet.dismiss() }
        }
    }

    override fun onStop() {
        activityStarted = false
        com.techgorb.iptv.nativeapp.data.PlaybackActivity.leave()
        mainHandler.removeCallbacks(frameStatsTask)
        mainHandler.removeCallbacks(stuckPictureTask)
        cancelPendingZap()
        castController?.detach()
        mainHandler.removeCallbacks(primaryStartupTimeout)
        saveHistory()
        // The Cast receiver owns its own network session. Never resume or keep
        // local playback running behind it when this Activity leaves the screen.
        resumeWhenForeground = !castOwnsPlayback && !isFinishing && mediaPlayer?.isPlaying() == true
        if (!castOwnsPlayback && resumeWhenForeground) runCatching { mediaPlayer?.pause() }
        super.onStop()
    }

    private var audioFocusRequest: android.media.AudioFocusRequest? = null

    /** Same as Media3: media audio focus so Bluetooth speakers and headsets play our sound. */
    private fun requestCarAudioFocus() {
        if (audioFocusRequest != null || android.os.Build.VERSION.SDK_INT < 26) return
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return
        val request = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener { change ->
                if (change == android.media.AudioManager.AUDIOFOCUS_LOSS || change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    runOnUiThread { if (!castOwnsPlayback) runCatching { mediaPlayer?.pause(); updatePlayButton() } }
            }.build()
        if (runCatching { audio.requestAudioFocus(request) }.getOrDefault(0) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            audioFocusRequest = request
    }

    override fun onDestroy() {
        orientationWatcher?.disable()
        audioFocusRequest?.let { req -> runCatching { getSystemService(android.media.AudioManager::class.java)?.abandonAudioFocusRequest(req) } }
        audioFocusRequest = null
        mainHandler.removeCallbacks(timelineTask)
        mainHandler.removeCallbacks(hideControls)
        mainHandler.removeCallbacks(liveInfoTask)
        mainHandler.removeCallbacks(primaryStartupTimeout)
        mainHandler.removeCallbacks(gestureHintHide)
        mainHandler.removeCallbacks(frameStatsTask)
        mainHandler.removeCallbacks(stuckPictureTask)
        // Stopping LibVLC waits for its network read to end, which takes seconds (once
        // 18 s) on a slow or stuck stream. Close the relay first so that read ends at once,
        // then stop and release on a background thread: leaving the player never freezes.
        releaseProxyUrls()
        val player = mediaPlayer
        val vlc = libVlc
        mediaPlayer = null
        libVlc = null
        runCatching { player?.setEventListener(null) }
        runCatching { player?.detachViews() }
        if (player != null || vlc != null) TEARDOWN.execute {
            runCatching { player?.stop() }
            runCatching { player?.release() }
            runCatching { vlc?.release() }
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    companion object {
        /** One background thread for LibVLC stop/release (they can block on the network). */
        private val TEARDOWN = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "aurea-vlc-teardown").apply { isDaemon = true }
        }
        private const val FRAME_STATS_EVERY_MS = 15_000L
        const val RESULT_RETRY_WITH_MEDIA3 = 10101
        const val RESULT_USER_CLOSED = 10102
        const val EXTRA_RESULT_POSITION_MS = "vlc_result_position_ms"
        const val EXTRA_RESULT_ITEM_UID = "vlc_result_item_uid"
        const val EXTRA_RESULT_ITEM_ID = "vlc_result_item_id"
        const val EXTRA_RESULT_TITLE = "vlc_result_title"
        const val EXTRA_RESULT_CATEGORY_ID = "vlc_result_category_id"
        const val EXTRA_RESULT_PARENT_ID = "vlc_result_parent_id"
        const val EXTRA_RESULT_PLAYBACK_SPEED = "vlc_result_playback_speed"
        const val EXTRA_RESULT_AUDIO_TRACK_LABEL = "vlc_result_audio_track_label"
        const val EXTRA_RESULT_VIDEO_TRACK_LABEL = "vlc_result_video_track_label"
        const val EXTRA_RESULT_SUBTITLE_TRACK_LABEL = "vlc_result_subtitle_track_label"
        const val EXTRA_RESULT_SUBTITLE_TRACK_STATE_KNOWN = "vlc_result_subtitle_track_state_known"
        const val EXTRA_RESULT_SUBTITLE_TRACK_ENABLED = "vlc_result_subtitle_track_enabled"
        const val EXTRA_AUDIO_TRACK_LABEL = "vlc_audio_track_label"
        const val EXTRA_AUDIO_TRACK_LANGUAGE = "vlc_audio_track_language"
        const val EXTRA_VIDEO_TRACK_LABEL = "vlc_video_track_label"
        const val EXTRA_VIDEO_TRACK_LANGUAGE = "vlc_video_track_language"
        const val EXTRA_SUBTITLE_TRACK_LABEL = "vlc_subtitle_track_label"
        const val EXTRA_SUBTITLE_TRACK_LANGUAGE = "vlc_subtitle_track_language"
        const val EXTRA_SUBTITLE_TRACK_STATE_KNOWN = "vlc_subtitle_track_state_known"
        const val EXTRA_SUBTITLE_TRACK_ENABLED = "vlc_subtitle_track_enabled"
        const val EXTRA_PRIMARY_ATTEMPT = "vlc_primary_attempt"
        const val EXTRA_ALTERNATE_URLS = "vlc_alternate_urls"
        const val EXTRA_URL = "vlc_url"
        const val EXTRA_TITLE = "vlc_title"
        const val EXTRA_SOURCE_ID = "vlc_source_id"
        const val EXTRA_SOURCE_TYPE = "vlc_source_type"
        const val EXTRA_KIND = "vlc_kind"
        const val EXTRA_ITEM_UID = "vlc_item_uid"
        const val EXTRA_ITEM_ID = "vlc_item_id"
        const val EXTRA_CATEGORY_ID = "vlc_category_id"
        const val EXTRA_PARENT_ID = "vlc_parent_id"
        const val EXTRA_POSITION_MS = "vlc_position_ms"
        const val EXTRA_ALLOW_HTTP = "vlc_allow_http"
        const val EXTRA_SUBTITLE_PATH = "vlc_subtitle_path"
        const val EXTRA_PLAYBACK_SPEED = "vlc_playback_speed"
    }
}

private val TV_DPAD_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
