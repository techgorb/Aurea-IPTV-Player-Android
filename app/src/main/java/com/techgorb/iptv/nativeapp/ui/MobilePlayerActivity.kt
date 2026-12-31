package com.techgorb.iptv.nativeapp.ui

import androidx.annotation.OptIn

import android.content.pm.ActivityInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.MotionEvent
import android.view.GestureDetector
import android.media.AudioManager
import android.widget.FrameLayout
import android.widget.EditText
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import android.widget.Toast
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.net.Uri
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.whenResumed
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.common.PlaybackException
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory
import com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.PlaybackBackendPolicy
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.usage.SharedPreferencesUsageStore
import com.techgorb.iptv.nativeapp.usage.UsageActivity
import com.techgorb.iptv.nativeapp.usage.UsageLedger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

/** Touch-oriented player shell. LibVLC is first choice; Media3 handles automatic fallback and protected/background sessions. */
@OptIn(UnstableApi::class)
class MobilePlayerActivity : AppCompatActivity(), TvRemoteKeys {
    companion object {
        /** Opened from the Live TV preview: on Back, hand the playing channel back to it. */
        const val EXTRA_FROM_LIVE_PREVIEW = "fromLivePreview"
    }

    private lateinit var db: CatalogDatabase
    private var player: androidx.media3.exoplayer.ExoPlayer? = null
    /** True only after the foreground playback service was launched while this Activity was visible. */
    private var backgroundServiceStarted = false
    private var usageAnalyticsListener: AnalyticsListener? = null
    private var playbackUiListener: Player.Listener? = null
    private var videoSizeUiListener: Player.Listener? = null
    private var playbackStartJob: kotlinx.coroutines.Job? = null
    private var resolvedPlaybackUrl = ""
    private var activeMimeType = ""
    /** Media3 DataSpec custom key for progressive offline entries or the online cache. */
    private var activeOfflineCacheKey = ""
    /** Cache-only namespace for completed adaptive/progressive offline records; not a DataSpec custom key. */
    private var activeOfflineCacheId = ""
    private var isOfflinePlayback = false
    private var activeOfflineRecord: OfflineRecord? = null
    private lateinit var playerView: PlayerView
    private lateinit var playerRoot: FrameLayout
    private var introSkipper: IntroSkipper? = null
    private lateinit var videoHost: FrameLayout
    private var vodInfoPanel: LinearLayout? = null
    private var vodInfoContent: LinearLayout? = null
    private var vodTmdbSection: LinearLayout? = null
    private var vodTmdbRequestToken = 0
    private var orientationLocked = false
    private var fullscreenOverride = false
    private var windowedOverride = false
    private lateinit var playerChrome: UnifiedPlayerChrome
    private lateinit var playerActionSheet: PlayerActionSheet
    private var castController: AureaCastController? = null
    private var castOwnsPlayback = false
    private var castLoadPending = false
    private var castPreviousLocalPlaying = false
    private var lastCastPositionMs = 0L
    private var castRestorePending = false
    private var sendToTvWhenReady = false
    private var castLocalRestorePending = false
    private var castResumeAfterReturn = true
    private var castEndGraceToken = 0
    private var awaitingPhoneResumeAfterCast = false
    private var downloadedSubtitleOverlay: DownloadedSubtitleOverlay? = null
    private var downloadedSubtitleGeneration = 0
    private var pendingLocalSubtitleTarget: Pair<Long, String>? = null
    private val subtitleFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val target = pendingLocalSubtitleTarget
        pendingLocalSubtitleTarget = null
        if (uri != null && target != null) importPhoneSubtitle(uri, target.first, target.second)
    }
    /** True while the internal LibVLC-first player is covering this Activity. */
    private var primaryVlcAttemptInFlight = false
    /** Set only after LibVLC asks us to retry the current item through Media3. */
    private var forceMedia3ForCurrentItem = false
    private var pendingPrimaryFallbackPositionMs: Long? = null
    private var pendingVlcAudioTrackLabel = ""
    private var pendingVlcVideoTrackLabel = ""
    private var pendingVlcSubtitleTrackLabel = ""
    private var pendingVlcSubtitleTrackStateKnown = false
    private var pendingVlcSubtitleTrackEnabled = true
    private var pendingVlcTrackHintsApplied = false
    private var pendingVlcTrackRestoreAttempts = 0
    private val primaryVlcLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        primaryVlcAttemptInFlight = false
        when (result.resultCode) {
            VlcFallbackActivity.RESULT_RETRY_WITH_MEDIA3 -> {
                forceMedia3ForCurrentItem = true
                // LibVLC may have zapped to a different Live channel before a
                // format/decoder failure. Continue Media3 with that exact channel,
                // not the stale item captured when the VLC Activity was launched.
                result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_ITEM_UID)
                    ?.takeIf { it.isNotBlank() }?.let { intent.putExtra("itemId", it) }
                result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_TITLE)
                    ?.takeIf { it.isNotBlank() }?.let { intent.putExtra("title", it) }
                result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_CATEGORY_ID)
                    ?.let { intent.putExtra("categoryId", it) }
                result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_PARENT_ID)
                    ?.let { intent.putExtra("parentId", it) }
                pendingPrimaryFallbackPositionMs = result.data?.getLongExtra(
                    VlcFallbackActivity.EXTRA_RESULT_POSITION_MS, 0L
                )?.coerceAtLeast(0L) ?: 0L
                val returnedSpeed = result.data?.getFloatExtra(VlcFallbackActivity.EXTRA_RESULT_PLAYBACK_SPEED, -1f) ?: -1f
                if (returnedSpeed in 0.5f..2.0f) {
                    getSharedPreferences("mobile_player", MODE_PRIVATE).edit()
                        .putFloat("playback_speed", returnedSpeed).putString("playback_speed_item", speedItemKey).apply()
                }
                pendingVlcAudioTrackLabel = result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_AUDIO_TRACK_LABEL).orEmpty()
                pendingVlcVideoTrackLabel = result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_VIDEO_TRACK_LABEL).orEmpty()
                pendingVlcSubtitleTrackLabel = result.data?.getStringExtra(VlcFallbackActivity.EXTRA_RESULT_SUBTITLE_TRACK_LABEL).orEmpty()
                pendingVlcSubtitleTrackStateKnown = result.data?.getBooleanExtra(
                    VlcFallbackActivity.EXTRA_RESULT_SUBTITLE_TRACK_STATE_KNOWN, false
                ) == true
                pendingVlcSubtitleTrackEnabled = result.data?.getBooleanExtra(
                    VlcFallbackActivity.EXTRA_RESULT_SUBTITLE_TRACK_ENABLED, true
                ) ?: true
                pendingVlcTrackHintsApplied = false
                pendingVlcTrackRestoreAttempts = 0
                PlaybackDiagnostics.record(
                    this, "PRIMARY_VLC_RETRY_WITH_MEDIA3",
                    playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                    pendingPrimaryFallbackPositionMs ?: 0L, 0L, 1, null,
                    "automatic=true reason=libvlc_unavailable"
                )
                startPlayback()
            }
            VlcFallbackActivity.RESULT_USER_CLOSED -> finish()
            else -> {
                // Do not silently loop back into LibVLC if Android recreates or
                // terminates the child Activity without a playback result.
                if (!isFinishing) finish()
            }
        }
    }
    private lateinit var message: TextView
    private var playingSource: Source? = null
    private var playingEntry: MediaEntry? = null
    private var cachedTmdbDurationMs: Long? = null
    private var ratioIndex = 0
    private val ratioModes = listOf("Best fit", "Fill screen", "Stretch", "16:9", "4:3", "21:9")
    private var ratioButton: TextView? = null
    private var optionsPanel: View? = null
    private var optionsScrim: View? = null
    private var gestureHint: TextView? = null
    private var previousChannelButton: TextView? = null
    private var nextChannelButton: TextView? = null
    private var isLivePlayback = false
    private var switchingLiveChannel = false
    private var liveCandidates: List<String> = emptyList()
    private var liveCandidateIndex = 0
    private var videoFrameRendered = false
    private var frameCheckGeneration = 0
    private lateinit var controlsOverlay: LinearLayout
    private lateinit var topControls: LinearLayout
    private lateinit var middleControls: FrameLayout
    private lateinit var bottomControls: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var playPauseButton: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var elapsedView: TextView
    private lateinit var durationView: TextView
    private var controlsVisible = true
    private var userSeeking = false
    private var playerActivityResumed = false

    private var liveStalledSince = 0L
    private var liveUnsupportedVideoHandled = false
    private var bufferingSinceMs = 0L
    private var bufferingAheadAtStart = 0L
    private var liveStallRecoveries = 0
    private var liveStallLastRecoveryAt = 0L

    /** Live: "buffering" while many seconds are already downloaded means the decoder is stuck
     *  (jumping to the live point did not free it). First time: reload the channel. Again
     *  within two minutes: hand the channel to VLC, which plays these streams more reliably. */
    private fun liveStallCheck(active: Player, now: Long) {
        val ahead = active.bufferedPosition - active.currentPosition
        val stuck = isLivePlayback && active.playWhenReady && active.playbackState == Player.STATE_BUFFERING && ahead > 8_000L
        if (!stuck) { liveStalledSince = 0L; return }
        if (liveStalledSince == 0L) { liveStalledSince = now; return }
        if (now - liveStalledSince < 4_000L) return
        if (now - liveStallLastRecoveryAt > 120_000L) liveStallRecoveries = 0
        liveStallRecoveries++
        liveStallLastRecoveryAt = now
        liveStalledSince = 0L
        val exo = active as? androidx.media3.exoplayer.ExoPlayer
        val counters = exo?.videoDecoderCounters?.let { "videoRendered=${it.renderedOutputBufferCount} videoDropped=${it.droppedBufferCount} videoSkipped=${it.skippedOutputBufferCount}" }.orEmpty()
        val audio = exo?.audioDecoderCounters?.let { "audioIn=${it.queuedInputBufferCount}" }.orEmpty() +
            " audioFormat=${exo?.audioFormat?.sampleMimeType.orEmpty()} videoFormat=${exo?.videoFormat?.sampleMimeType.orEmpty()}"
        val source = playingSource; val item = playingEntry
        val toVlc = liveStallRecoveries >= 2 && exo != null && source != null && item != null && !isOfflinePlayback &&
            !BackgroundPlaybackPreferences.enabled(this, source.id, Kind.LIVE, item.categoryId)
        PlaybackDiagnostics.record(this, "LIVE_STALL_RECOVERY", source?.type?.name.orEmpty(),
            item?.kind?.name.orEmpty(), active.currentPosition, active.bufferedPosition.coerceAtLeast(0L), liveStallRecoveries, null,
            "aheadMs=$ahead $counters $audio action=" + if (toVlc) "libvlc" else "reload")
        if (toVlc) {
            liveStallRecoveries = 0
            launchVlcFallback(exo!!, source!!, item!!, Kind.LIVE,
                PlaybackException("Live picture stuck while buffered", null, PlaybackException.ERROR_CODE_TIMEOUT))
        } else {
            // Nothing shown at all although seconds are downloaded: split the frames the other way.
            if (exo != null && (exo.videoDecoderCounters?.renderedOutputBufferCount ?: 0) == 0 && exo.videoFormat != null)
                runCatching { com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.toggleAccessUnitDetection(exo) }
            active.stop(); active.prepare(); active.play()
        }
    }

    private var lastTimelineDiagnosticAtMs = 0L
    private val controlsHandler = Handler(Looper.getMainLooper())
    private val hideControlsTask = Runnable { setControlsVisible(false) }
    private val progressTask = object : Runnable {
        override fun run() {
            updateTimeline()
            // Keep the ticker alive even while the initial stream is resolving, but
            // never let an already-running callback resurrect itself after onStop().
            if (playerActivityResumed && !isFinishing && !isDestroyed) controlsHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        isLivePlayback = intent.getStringExtra("kind") == Kind.LIVE.name
        requestedOrientation = if (isLivePlayback) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
        enterImmersivePlaybackMode()
        // Every title starts in Best fit (the whole picture, its own shape). Another size chosen
        // with the size button lasts for this playback only.
        ratioIndex = 0

        playerRoot = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val root = playerRoot
        videoHost = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        root.addView(videoHost, FrameLayout.LayoutParams(-1, -1, android.view.Gravity.TOP))
        if (!isLivePlayback) {
            vodInfoPanel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(MobileUi.BG)
                val scroll = android.widget.ScrollView(this@MobilePlayerActivity).apply {
                    isFillViewport = false
                    clipToPadding = false
                    setPadding(0, 0, 0, dp(24))
                }
                vodInfoContent = LinearLayout(this@MobilePlayerActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(16), dp(18), dp(22))
                }
                scroll.addView(vodInfoContent, android.widget.FrameLayout.LayoutParams(-1, -2))
                addView(scroll, LinearLayout.LayoutParams(-1, -1))
            }
            renderVodInfo(null)
            root.addView(vodInfoPanel, FrameLayout.LayoutParams(-1, -1, android.view.Gravity.TOP))
        }
        // Use a TextureView surface for consistent Media3 composition.
        // Mirror that phone-playback surface as a compatibility path for devices
        // whose HEVC codec fails while attaching Media3's default SurfaceView.
        // This does not add startup delay or claim support for unsupported profiles.
        // TV: a SurfaceView instead (4K / HDR video through a TextureView is a green screen on
        // many TV chips; the SurfaceView passes it straight to the TV's video hardware).
        playerView = layoutInflater.inflate(
            if (TvFocus.isTv(this)) R.layout.aurea_tv_player_surface_view else R.layout.aurea_mobile_player_texture_view, root, false
        ) as PlayerView
        playerView.apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
            SubtitleAppearanceSettings.applyTo(subtitleView, SubtitleAppearanceSettings.load(this@MobilePlayerActivity))
        }
        videoHost.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        playerView.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob ->
            if (r - l != or_ - ol || b - t != ob - ot) playerView.post { applyAspectRatio() }
        }
        PlaybackDiagnostics.record(
            this, "PHONE_PLAYER_SURFACE_SELECTED", intent.getStringExtra("sourceType").orEmpty(),
            intent.getStringExtra("kind").orEmpty(), 0L, 0L, 0, null,
            if (TvFocus.isTv(this)) "surface=surface_view" else "surface=texture_view"
        )
        downloadedSubtitleOverlay = DownloadedSubtitleOverlay(this, videoHost) { player }

        // The same backend-neutral chrome is used by the LibVLC surface. Only the
        // callbacks below differ; controls, gestures, hit targets and panels do not.
        val tapSurface = View(this).apply {
            // TVs have no touch screen: no gesture detectors there, only remote keys.
            val tv = TvFocus.isTv(this@MobilePlayerActivity)
            isClickable = !tv
            isFocusable = false
            setBackgroundColor(Color.TRANSPARENT)
            if (!tv) configurePlayerGestures(this)
        }
        videoHost.addView(tapSurface, FrameLayout.LayoutParams(-1, -1))

        playerChrome = UnifiedPlayerChrome(
            this, videoHost, intent.getStringExtra("title").orEmpty().ifBlank { "Now playing" }, isLivePlayback,
            UnifiedPlayerChrome.Callbacks(
                onClose = { finish() },
                onPlayPause = {
                    if (awaitingPhoneResumeAfterCast) {
                        awaitingPhoneResumeAfterCast = false
                        castResumeAfterReturn = true
                        restoreLocalAfterCast(lastCastPositionMs)
                    } else if (castOwnsPlayback) castController?.togglePlayback()
                    else player?.let { active -> if (active.isPlaying) active.pause() else active.play() }
                    updateTransportState(); showPlayerControls()
                },
                onSeekBackward = { seekBy(-10_000L) },
                onSeekForward = { seekBy(10_000L) },
                onPreviousChannel = { switchLiveChannel(-1) },
                onNextChannel = { switchLiveChannel(1) },
                onAudio = { showTrackChoices(C.TRACK_TYPE_AUDIO, it) },
                onSubtitles = { showSubtitleMenu() },
                onSpeed = { showPlaybackSpeedChoices() },
                onAspectRatio = { setAspectRatio((ratioIndex + 1) % ratioModes.size) },
                onMore = { showPlaybackOptionsPanel() },
                onToggleRotationLock = { toggleRotationLock() },
                onToggleFullscreen = { toggleFullscreen() },
                onPreviousEpisode = { stepEpisode(-1) },
                onNextEpisode = { stepEpisode(1) },
                onEpisodes = { if (isLivePlayback) showChannelList() else if (!(TvFocus.isTv(this) && openEpisodeRail())) showEpisodeList() }
            )
        )
        castController = AureaCastController(this, playerChrome.castButton, object : AureaCastController.Listener {
            override fun onCastSessionConnected(restored: Boolean) {
                if (playingEntry == null) {
                    castRestorePending = restored
                    return
                }
                if (restored && castController?.isPlayingTitle(playingEntry?.name.orEmpty()) == true) {
                    castOwnsPlayback = true; showCastPanel()
                    castLoadPending = false
                    lastCastPositionMs = castController?.positionMs() ?: lastCastPositionMs
                    releaseLocalPlayerForCast()
                    updateTransportState(); updateTimeline()
                    Toast.makeText(this@MobilePlayerActivity, "Connected to TV", Toast.LENGTH_SHORT).show()
                } else {
                    startCastHandoff()
                }
            }
            override fun onCastSessionEnded(lastPositionMs: Long) {
                castLoadPending = false
                val wasCasting = castOwnsPlayback
                castRestorePending = false
                if (!wasCasting) { castOwnsPlayback = false; hideCastPanel(); return }
                if (lastPositionMs > 0L) lastCastPositionMs = lastPositionMs
                // Cast sessions often drop and reconnect by themselves within seconds.
                // Never start the phone immediately: that opens a second provider
                // connection and kills the TV stream on one-connection accounts.
                castEndGraceToken++
                val token = castEndGraceToken
                message.text = "TV connection lost · reconnecting…"; message.visibility = View.VISIBLE
                videoHost.postDelayed({
                    if (token != castEndGraceToken || isFinishing || isDestroyed) return@postDelayed
                    if (castController?.hasSession() == true) {
                        // Reconnected: the TV is still ours.
                        message.visibility = View.GONE
                        if (castController?.isConnected() == true) { showCastPanel(); updateTransportState() }
                        else { castOwnsPlayback = false; startCastHandoff() }
                        return@postDelayed
                    }
                    castOwnsPlayback = false; hideCastPanel()
                    AureaOfflineCastServer.stop()
                    awaitingPhoneResumeAfterCast = true
                    message.text = "Casting ended · tap ▶\uFE0E to continue on this device"; message.visibility = View.VISIBLE
                    updateTransportState(); showPlayerControls()
                }, 8_000L)
            }
            override fun onCastError(message: String) {
                Toast.makeText(this@MobilePlayerActivity, message, Toast.LENGTH_LONG).show()
            }
            override fun onCastItemFinished() { castAutoNextEpisode() }
        })
        playerActionSheet = PlayerActionSheet(this, root) {
            ViewCompat.setOnApplyWindowInsetsListener(playerRoot, null)
            scheduleControlsHide()
        }
        controlsOverlay = playerChrome.overlay
        topControls = playerChrome.topControls
        middleControls = playerChrome.middleControls
        bottomControls = playerChrome.bottomControls
        titleView = playerChrome.titleView
        playPauseButton = playerChrome.playPauseButton
        seekBar = playerChrome.seekBar
        elapsedView = playerChrome.elapsedView
        durationView = playerChrome.durationView
        ratioButton = playerChrome.aspectButton
        playerChrome.setAspectLabel(ratioModes[ratioIndex])
        previousChannelButton = playerChrome.previousChannelButton
        nextChannelButton = playerChrome.nextChannelButton

        // TV: Left / Right on the progress bar seek (10 s a press, faster while held).
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (!TvFocus.isTv(this) || isLivePlayback || castOwnsPlayback ||
                (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT)) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) remoteSeek(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, event) else remoteSeeker.release()
            true
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val duration = if (castOwnsPlayback) castController?.durationMs() ?: 0L
                        else player?.let(::playbackDuration)?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                    elapsedView.text = formatTime(duration * progress / 1000L)
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true; showPlayerControls() }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                if (castOwnsPlayback) {
                    val duration = castController?.durationMs() ?: 0L
                    if (!isLivePlayback && duration > 0L) castController?.seekTo(duration * (bar?.progress ?: 0) / 1000L)
                } else {
                    val active = player
                    val duration = active?.let(::playbackDuration) ?: C.TIME_UNSET
                    if (!isLivePlayback && active != null && duration > 0L && duration != C.TIME_UNSET)
                        active.seekTo(duration * (bar?.progress ?: 0) / 1000L)
                }
                userSeeking = false
                updateTimeline(); scheduleControlsHide()
            }
        })
        message = MobileUi.text(this, "Connecting…", 13f, true).apply {
            setTextColor(Color.WHITE); setPadding(dp(16), dp(10), dp(16), dp(10))
            background = chromeBackground(0xCC0B0D10.toInt())
            gravity = android.view.Gravity.CENTER
        }
        videoHost.addView(message, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (stepBack()) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
        applyResponsivePlayerLayout()
        updateTransportState()
        updateTimeline()
        controlsHandler.post(progressTask)
        scheduleControlsHide()
        startPlayback()
    }

    private fun startCastHandoff() {
        val controller = castController ?: return
        if (castLoadPending || castOwnsPlayback) return
        val source = playingSource ?: run { controller.endSession(true); return }
        val item = playingEntry ?: run { controller.endSession(true); return }
        val offlineRecord = activeOfflineRecord
        castLoadPending = true
        castPreviousLocalPlaying = player?.isPlaying == true
        castResumeAfterReturn = castPreviousLocalPlaying
        val position = player?.currentPosition?.coerceAtLeast(0L) ?: lastCastPositionMs
        runCatching { player?.pause() }
        updateTransportState()

        val payloadAndUrl = runCatching {
            if (isOfflinePlayback) {
                val saved = offlineRecord ?: throw IOException("The completed offline record could not be found")
                val localUrl = AureaOfflineCastServer.start(this, saved)
                val mime = activeMimeType.ifBlank { saved.mimeType }
                val payload = AureaCastPayloadFactory.localFile(localUrl, mime, saved.extension)
                payload to localUrl
            } else {
                AureaOfflineCastServer.stop()
                val url = resolvedPlaybackUrl
                if (url.isBlank()) throw IOException("The current provider stream is not ready to cast")
                val companion = XtreamM3uApiCapability.providerSource(this@MobilePlayerActivity, source)
                val payload = if (source.type == SourceType.M3U && item.url.isBlank() && companion != null) {
                    // Only API-only catalogue rows need the companion login. A real
                    // playlist row keeps its exact signed URL and per-entry headers.
                    AureaCastPayloadFactory.fromSource(companion, item, XtreamProvider(companion).playbackUrl(item))
                } else {
                    AureaCastPayloadFactory.fromSource(source, item, if (source.type == SourceType.M3U) item.url else url)
                }
                payload to AureaCastPayloadFactory.publicDefaultReceiverUrl(payload)
            }
        }.getOrElse { failure ->
            castLoadPending = false
            AureaOfflineCastServer.stop()
            if (castPreviousLocalPlaying) runCatching { player?.play() }
            Toast.makeText(this, UserError.text(failure, "Could not prepare this item for casting"), Toast.LENGTH_LONG).show()
            controller.endSession(true)
            return
        }
        val payload = payloadAndUrl.first
        val directUrl = payloadAndUrl.second

        // The TV receives provider credentials only in the Cast credentials field.
        // For Xtream, the custom receiver authenticates and resolves server_info and
        // VOD details on the TV itself. The phone request is stopped before handoff
        // so providers with one-session limits can accept the TV's request.
        // A downloaded subtitle that is showing (or was on the previous episode) goes to the TV too.
        castSubtitleWanted = item.kind != Kind.LIVE && (downloadedSubtitleOverlay?.isActive == true || castSubtitleWanted)
        controller.subtitle = if (castSubtitleWanted) runCatching { buildCastSubtitle(source.id, item.uid) }.getOrNull() else null
        val localStopped = player?.let { active -> runCatching { active.stop() }.isSuccess } == true
        controller.load(item.name, item.kind == Kind.LIVE,
            payload.optString("contentType", activeMimeType), position, payload, directUrl,
            relayRawUrl = if (isOfflinePlayback) null else resolvedPlaybackUrl,
            relaySourceId = source.id, relayKind = item.kind.name, relayUid = item.uid) { success, reason ->
            castLoadPending = false
            if (success) {
                castOwnsPlayback = true; showCastPanel()
                awaitingPhoneResumeAfterCast = false; castEndGraceToken++
                lastCastPositionMs = position
                releaseLocalPlayerForCast()
                message.text = "Playing on TV"
                message.visibility = View.VISIBLE
                Toast.makeText(this@MobilePlayerActivity, "Playing on TV", Toast.LENGTH_SHORT).show()
                updateTimeline()
            } else {
                castOwnsPlayback = false; hideCastPanel()
                AureaOfflineCastServer.stop()
                if (localStopped) player?.let { active ->
                    runCatching {
                        active.seekTo(position.coerceAtLeast(0L))
                        active.prepare()
                        if (castPreviousLocalPlaying) active.play() else active.pause()
                    }
                } else if (castPreviousLocalPlaying) runCatching { player?.play() }
                Toast.makeText(this@MobilePlayerActivity, reason ?: "Could not start casting", Toast.LENGTH_LONG).show()
                controller.endSession(true)
                updateTransportState()
            }
        }
    }

    /** Release the provider connection after the receiver has started playback.
     * This is important for providers that enforce one active playback session. */
    private fun releaseLocalPlayerForCast() {
        val active = player ?: return
        playerView.player = null
        usageAnalyticsListener?.let(active::removeAnalyticsListener)
        playbackUiListener?.let(active::removeListener)
        videoSizeUiListener?.let(active::removeListener)
        usageAnalyticsListener = null
        playbackUiListener = null
        videoSizeUiListener = null
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.release()
        downloadedSubtitleOverlay = null
        if (PlayerBackgroundRuntime.player() === active) {
            PlaybackKeepAliveService.stop(this)
        } else {
            PlaybackRecoveryManager.detach(active)
            runCatching { active.release() }
            PlayerBackgroundRuntime.clearIf(active)
            if (backgroundServiceStarted) runCatching { stopService(Intent(this, PlaybackKeepAliveService::class.java)) }
        }
        player = null
        backgroundServiceStarted = false
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private var castPanel: CastRemotePanel? = null

    /** Phone remote over the video area while the TV plays (YouTube-style). */
    private fun showCastPanel() {
        if (!::videoHost.isInitialized) return
        val panel = castPanel ?: CastRemotePanel(this, { castController }, { isLivePlayback },
            onSubtitles = { castPanel?.let { showSubtitleMenu() } },
            onSync = { showSubtitleSyncFloater() },
            onStep = { direction -> if (isLivePlayback) switchLiveChannel(direction) else stepEpisode(direction) },
            canStep = { isLivePlayback || playingEntry?.let { it.kind == Kind.SERIES && it.parentId.isNotBlank() } == true }) {
            castController?.endSession(true)
        }.also { castPanel = it }
        if (panel.parent == null) videoHost.addView(panel, FrameLayout.LayoutParams(-1, -1))
        panel.show()
    }

    private fun hideCastPanel() { castPanel?.hide() }

    /** The viewer wants the downloaded subtitle shown on the TV (kept for the next episode). */
    private var castSubtitleWanted = false
    private val castSubtitleSender = Runnable { sendSubtitleToCast() }

    /** The saved subtitle for a title as WebVTT on the phone's Wi-Fi relay (sync offset applied). */
    private fun buildCastSubtitle(sourceId: Long, itemUid: String): AureaCastController.CastSubtitle? {
        val saved = SubtitleMemory.get(this, sourceId, itemUid) ?: return null
        val cues = com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser.parse(saved.file, saved.offsetMs)
        if (cues.isEmpty()) return null
        val vtt = com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser.toWebVtt(cues).toByteArray(Charsets.UTF_8)
        val url = com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.registerCastSubtitle(vtt)
        return AureaCastController.CastSubtitle(url, saved.language)
    }

    /** Sends the current title's saved subtitle (with its timing) to the TV. */
    private fun sendSubtitleToCast() {
        controlsHandler.removeCallbacks(castSubtitleSender)
        val controller = castController ?: return
        val source = playingSource ?: return
        val item = playingEntry ?: return
        if (!castOwnsPlayback) return
        lifecycleScope.launch {
            val sub = withContext(Dispatchers.IO) { runCatching { buildCastSubtitle(source.id, item.uid) }.getOrNull() }
            if (isFinishing || isDestroyed || !castOwnsPlayback || playingEntry?.uid != item.uid) return@launch
            if (sub == null) {
                Toast.makeText(this@MobilePlayerActivity, "No readable subtitle saved for this title.", Toast.LENGTH_LONG).show()
                return@launch
            }
            castSubtitleWanted = true
            controller.applySubtitle(sub) { ok ->
                if (!isFinishing && !isDestroyed) Toast.makeText(this@MobilePlayerActivity,
                    if (ok) "Subtitles on the TV" else "The TV couldn't load the subtitles", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun restoreLocalAfterCast(positionMs: Long) {
        AureaOfflineCastServer.stop()
        castLoadPending = false
        castOwnsPlayback = false; hideCastPanel()
        castSubtitleWanted = false
        controlsHandler.removeCallbacks(castSubtitleSender)
        castController?.subtitle = null
        if (positionMs > 0L) lastCastPositionMs = positionMs
        pendingPrimaryFallbackPositionMs = lastCastPositionMs.coerceAtLeast(0L)
        castLocalRestorePending = true
        message.visibility = View.GONE
        if (playerActivityResumed && !isFinishing && !isDestroyed && player == null) startPlayback()
        updateTransportState(); updateTimeline()
        Toast.makeText(this, "Returned to phone playback", Toast.LENGTH_SHORT).show()
    }

    private fun seekBy(deltaMs: Long) {
        if (castOwnsPlayback) {
            if (isLivePlayback) return
            val position = castController?.positionMs() ?: lastCastPositionMs
            val duration = castController?.durationMs() ?: 0L
            if (duration > 0L) {
                val target = (position + deltaMs).coerceIn(0L, duration)
                castController?.seekTo(target)
                lastCastPositionMs = target
                afterRemoteSeek(deltaMs, target, duration)
            }
            return
        }
        val active = player ?: return
        if (isLivePlayback) return
        val duration = active.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (active.currentPosition + deltaMs).coerceIn(0L, duration)
        active.seekTo(target)
        afterRemoteSeek(deltaMs, target, if (duration == Long.MAX_VALUE) 0L else duration)
    }

    /** TV full screen: seek shows only the slim time bar; the controls stay away. */
    private fun afterRemoteSeek(deltaMs: Long, target: Long, duration: Long) {
        if (TvFocus.isTv(this) && !controlsVisible) { tvSeekOsd.showSeek(deltaMs, target, duration); return }
        if (TvFocus.isTv(this)) { updateTimeline(); scheduleControlsHide(); return }
        showGestureHint(if (deltaMs < 0) "−10 seconds" else "+10 seconds")
        showPlayerControls()
    }

    private val tvSeekOsd by lazy { TvSeekOsd(playerRoot) }

    /** TV: the player takes the remote itself while its controls are hidden. */
    override fun handlesRemoteKeysItself(): Boolean = TvFocus.isTv(this) && !controlsVisible && optionsPanel == null &&
        !(::playerActionSheet.isInitialized && playerActionSheet.isShowing)

    /** Back, one step at a time: the open panel (to the one it came from), then (TV) the controls, then leave. */
    private fun stepBack(): Boolean {
        if (::playerActionSheet.isInitialized && playerActionSheet.back()) return true
        if (episodeRailMade && episodeRail.isShown) { episodeRail.hide(); return true }
        if (optionsPanel != null) { closePlaybackOptionsPanel(); return true }
        if (TvFocus.isTv(this) && controlsVisible) { setControlsVisible(false); return true }
        return false
    }

    /** Video-surface gestures: single tap toggles chrome, double tap seeks, horizontal swipe scrubs,
     * left-side vertical swipe controls brightness and right-side swipe controls media volume. */
    private fun configurePlayerGestures(surface: View) {
        var downX = 0f
        var downY = 0f
        var startPosition = 0L
        var seekTarget = 0L
        var startVolume = 0
        var startBrightness = 0.5f
        var gestureMode = 0 // 0 tap, 1 seek/channel, 2 brightness, 3 volume
        val audio = getSystemService(AUDIO_SERVICE) as AudioManager
        val tapSeeker = DoubleTapSeeker(surface) { seekBy(it) }
        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { if (!isLivePlayback) tapSeeker.onDown(e); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean =
                if (!isLivePlayback && tapSeeker.recentlySeeking()) true else surface.performClick()
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (optionsPanel != null || (::playerActionSheet.isInitialized && playerActionSheet.isShowing)) return true
                when {
                    e.x < surface.width * 0.4f && !isLivePlayback -> tapSeeker.doubleTap(false)
                    e.x > surface.width * 0.6f && !isLivePlayback -> tapSeeker.doubleTap(true)
                    e.x < surface.width * 0.34f && isLivePlayback -> switchLiveChannel(-1)
                    e.x > surface.width * 0.66f && isLivePlayback -> switchLiveChannel(1)
                    else -> {
                        player?.let { if (it.isPlaying) it.pause() else it.play() }
                        updateTransportState()
                        showPlayerControls()
                    }
                }
                return true
            }
        })
        surface.setOnClickListener {
            if (optionsPanel == null && !(::playerActionSheet.isInitialized && playerActionSheet.isShowing)) togglePlayerControls()
        }
        val pinch = PinchZoom(this, { setAspectRatio(1) }, { setAspectRatio(0) })
        surface.setOnTouchListener { _, event ->
            if (pinch.onTouchEvent(event)) return@setOnTouchListener true
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    startPosition = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                    seekTarget = startPosition
                    startVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                    startBrightness = window.attributes.screenBrightness.takeIf { it in 0.01f..1f } ?: 0.5f
                    gestureMode = 0
                    gestureDetector.onTouchEvent(event)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    gestureDetector.onTouchEvent(event)
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (gestureMode == 0 && (kotlin.math.abs(dx) > dp(18) || kotlin.math.abs(dy) > dp(18))) {
                        gestureMode = if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) 1
                            else if (downX < surface.width / 2f) 2 else 3
                        controlsHandler.removeCallbacks(hideControlsTask)
                    }
                    when (gestureMode) {
                        1 -> {
                            if (!isLivePlayback) {
                                val duration = player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L
                                val step = (dx / dp(90).toFloat() * 10_000L).toLong()
                                seekTarget = if (duration > 0L) (startPosition + step).coerceIn(0L, duration)
                                    else (startPosition + step).coerceAtLeast(0L)
                                showGestureHint("Seek to ${formatTime(seekTarget)}")
                            } else showGestureHint(if (dx < 0) "Next channel" else "Previous channel")
                        }
                        2 -> {
                            val level = (startBrightness - dy / surface.height.coerceAtLeast(1)).coerceIn(0.05f, 1f)
                            window.attributes = window.attributes.apply { screenBrightness = level }
                            showGestureHint("Brightness ${(level * 100).toInt()}%")
                        }
                        3 -> {
                            val maxVolume = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val value = (startVolume - (dy / surface.height.coerceAtLeast(1) * maxVolume * 1.5f).toInt()).coerceIn(0, maxVolume)
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
                            showGestureHint("Volume ${(value * 100 / maxVolume)}%")
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val completedMode = gestureMode
                    if (completedMode == 0) {
                        gestureDetector.onTouchEvent(event)
                    } else {
                        // A drag must never fall through as a tap/double-tap.
                        // Cancel the detector's pending tap state before applying the gesture.
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        gestureDetector.onTouchEvent(cancel)
                        cancel.recycle()
                    }
                    when (completedMode) {
                        1 -> if (isLivePlayback) switchLiveChannel(if (event.x < downX) 1 else -1)
                            else player?.seekTo(seekTarget)
                        2, 3 -> showPlayerControls()
                    }
                    if (completedMode != 0) scheduleControlsHide()
                    gestureMode = 0
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gestureMode = 0
                    gestureDetector.onTouchEvent(event)
                    true
                }
                else -> gestureDetector.onTouchEvent(event)
            }
        }
    }

    private fun showGestureHint(label: String) {
        val hint = gestureHint ?: MobileUi.text(this, "", 12f, true).apply {
            setTextColor(Color.WHITE)
            gravity = android.view.Gravity.CENTER
            setPadding(dp(16), dp(9), dp(16), dp(9))
            background = chromeBackground(0xDD0B0D10.toInt())
            elevation = dp(12).toFloat()
            gestureHint = this
            playerRoot.addView(this, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
        }
        hint.text = label
        hint.visibility = View.VISIBLE
        hint.removeCallbacks(hideGestureHint)
        hint.postDelayed(hideGestureHint, 850L)
    }

    private val hideGestureHint = Runnable { gestureHint?.visibility = View.GONE }

    private fun closePlaybackOptionsPanel() {
        if (::playerActionSheet.isInitialized && playerActionSheet.isShowing) playerActionSheet.dismiss()
        optionsPanel?.findFocus()?.let { focused ->
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        ViewCompat.setOnApplyWindowInsetsListener(playerRoot, null)
        optionsPanel?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        optionsScrim?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        optionsPanel = null
        optionsScrim = null
        if (controlsVisible) scheduleControlsHide()
    }

    /** Shared options panel used by the Media3 and LibVLC playback paths. */
    private fun showPlaybackOptionsPanel() {
        showSharedPlayerSheet("Player options", "Playback settings")
        // TV: no touch lock, no screenshots to a gallery, and nothing the control buttons already
        // do (Episodes, Audio, Subtitles and their settings, speed).
        val tvPlayer = TvFocus.isTvContextPublic(this)
        val choices = mutableListOf<PlayerActionSheet.Item>()
        if (isLivePlayback) {
            // TV: the Channels button in the controls (or Left) opens the list; not repeated here.
            if (!TvFocus.isTv(this)) choices += PlayerActionSheet.Item("Channel list", "Channels in this category", action = { showChannelList() })
            choices += PlayerActionSheet.Item("Go to channel number", "Type a channel number", action = { showChannelNumberPad() })
        }
        playingEntry?.takeIf { !TvFocus.isTv(this) && !isLivePlayback && it.kind == Kind.SERIES && it.parentId.isNotBlank() }?.let {
            if (!tvPlayer) choices += PlayerActionSheet.Item("Episodes", "Choose a season and episode", action = { showEpisodeList() })
        }
        if (!tvPlayer) choices += PlayerActionSheet.Item("Audio", trackSummary(C.TRACK_TYPE_AUDIO), action = {
            showTrackChoices(C.TRACK_TYPE_AUDIO, playerChrome.audioButton)
        })
        if (!isLivePlayback && !tvPlayer) choices += PlayerActionSheet.Item("Subtitles", action = {
            showSubtitleMenu()
        })
        if (!tvPlayer) choices += PlayerActionSheet.Item("Playback speed", playbackSpeedLabel(), action = {
            showPlaybackSpeedChoices()
        })
        if (!isLivePlayback && !tvPlayer) choices += PlayerActionSheet.Item("Subtitle settings", "Sync, font size and text colour", action = {
            showSubtitlePlayerSettings()
        })
        val videoCount = player?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_VIDEO }
            ?.sumOf { group -> (0 until group.length).count { group.isTrackSupported(it) } } ?: 0
        if (videoCount > 1) choices += PlayerActionSheet.Item("Video quality", action = {
            showTrackChoices(C.TRACK_TYPE_VIDEO, playerChrome.moreButton)
        })
        choices += PlayerActionSheet.Item("Volume boost", VolumeBoost.label(), action = { showVolumeBoostChoices() })
        choices += PlayerActionSheet.Item("Clock & time on screen", PlayerInfoChoices.summary(this), action = { showPlayerInfoChoices() })
        choices += PlayerActionSheet.Item("Sleep timer", SleepTimer.label(), action = { showSleepTimerChoices() })
        if (!tvPlayer) choices += PlayerActionSheet.Item("Screenshot", "Save this frame to Pictures/AUREA", action = {
            runCatching { playerActionSheet.dismiss() }
            FrameGrab.capture(this, playerView.videoSurfaceView ?: FrameGrab.findSurface(playerView)) { ok ->
                PlayerOsd.show(playerRoot, if (ok) "Screenshot saved" else "Screenshot not available for this stream")
            }
        })
        if (!tvPlayer) choices += PlayerActionSheet.Item("Lock screen", "Ignore touches (pocket / kids)", action = {
            runCatching { playerActionSheet.dismiss() }
            playerChrome.setControlsVisible(false)
            touchLock.lock()
        })
        choices += PlayerActionSheet.Item("Stream information", action = {
            showPlayerInfoPanel("Stream information", playerInfoRows())
        })
        playerActionSheet.addItems(choices)
    }

    private val touchLock by lazy { TouchLock(playerRoot) { showPlayerControls() } }

    private fun showVolumeBoostChoices() {
        showSharedPlayerSheet("Volume boost", "For quiet streams and dialogue")
        playerActionSheet.addItems(VolumeBoost.levels.map { level ->
            PlayerActionSheet.Item(if (level == 0) "Off" else "+$level %", selected = VolumeBoost.level == level, action = {
                VolumeBoost.applyToSession(runCatching { player?.audioSessionId ?: 0 }.getOrDefault(0), level)
                PlayerOsd.show(playerRoot, "Volume boost ${VolumeBoost.label()}")
                runCatching { playerActionSheet.dismiss() }
            })
        })
    }

    private fun showPlayerInfoChoices() {
        showSharedPlayerSheet("Clock & time on screen", "Shown while the controls are hidden")
        playerActionSheet.addItems(PlayerInfoChoices.items(this) {
            playerChrome.applyInfoOverlays(); updateTimeline()
        })
    }

    private fun showSleepTimerChoices() {
        showSharedPlayerSheet("Sleep timer", "Pause playback after")
        playerActionSheet.addItems(SleepTimer.options.map { m ->
            PlayerActionSheet.Item(if (m == 0) "Off" else "$m minutes", action = {
                SleepTimer.set(m) { runCatching { player?.pause() }; PlayerBackgroundRuntime.player()?.pause() }
                PlayerOsd.show(playerRoot, if (m == 0) "Sleep timer off" else "Sleep in $m min")
                runCatching { playerActionSheet.dismiss() }
            })
        })
    }

    private fun trackSummary(type: Int): String {
        val count = player?.currentTracks?.groups
            ?.filter { it.type == type }
            ?.sumOf { group -> (0 until group.length).count { group.isTrackSupported(it) } }
            ?: 0
        return if (count == 0) "Automatic · no alternate tracks" else "$count available"
    }

    private fun playerInfoRows(): List<Pair<String, String>> {
        val active = player
        return listOf(
            "Playback" to if (active?.isPlaying == true) "Playing" else "Paused / connecting",
            "Position" to formatTime(active?.currentPosition ?: 0L),
            "Duration" to (active?.duration?.takeIf { it > 0L && it != C.TIME_UNSET }?.let(::formatTime) ?: "Live / unknown"),
            "Stream type" to (playingEntry?.kind?.name ?: "Unknown"),
            "Audio tracks" to (active?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_AUDIO }?.sumOf { it.length }?.toString() ?: "0"),
            "Subtitle tracks" to (active?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }?.sumOf { it.length }?.toString() ?: "0")
        )
    }

    /** Read-only playback information uses the same sheet as all other controls. */
    private fun showPlayerInfoPanel(title: String, rows: List<Pair<String, String>>) {
        showSharedPlayerSheet(title, "Current playback details")
        rows.forEach { (label, value) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = chromeBackground(MobileUi.PANEL_ALT)
            }
            row.addView(MobileUi.text(this, label, 10f, true).apply { setTextColor(MobileUi.MUTED) })
            row.addView(MobileUi.text(this, value.ifBlank { "Not available" }, 12.5f, true).apply {
                setTextColor(MobileUi.TEXT)
                maxLines = 2
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            playerActionSheet.addCustom(row, 5)
        }
    }

    private fun dp(value: Int): Int = MobileUi.dp(this, value)

    private fun chromeBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(15).toFloat()
        setStroke(dp(1), 0x2826303B)
    }

    private fun togglePlayerControls() {
        if (controlsVisible) setControlsVisible(false) else showPlayerControls()
    }

    private fun showPlayerControls() {
        setControlsVisible(true)
        scheduleControlsHide()
    }

    private fun scheduleControlsHide() {
        controlsHandler.removeCallbacks(hideControlsTask)
        controlsHandler.removeCallbacks(recheckHideTask)
        // TV: also when the player can't say it is playing (a stream handed over from the Live
        // preview): the controls hide unless the video is paused.
        val playingOrHandedOver = player?.isPlaying == true ||
            (TvFocus.isTv(this) && player?.playWhenReady != false && player?.playbackState != Player.STATE_ENDED)
        if (playingOrHandedOver && !userSeeking && optionsPanel == null &&
            !(::playerActionSheet.isInitialized && playerActionSheet.isShowing))
            // Test builds keep them longer so the phone test can read and tap them.
            controlsHandler.postDelayed(hideControlsTask, if (com.techgorb.iptv.nativeapp.BuildConfig.EMULATOR_TEST) 60_000L else 4_000L)
        // Not playing yet (or a stream handed over from the Live preview, already playing, so
        // no "started" event comes): check again shortly, so the controls never stay up for good.
        else if (controlsVisible && player?.playWhenReady == true && !userSeeking)
            controlsHandler.postDelayed(recheckHideTask, 1_000L)
    }
    private val recheckHideTask = Runnable { if (controlsVisible) scheduleControlsHide() }

    private var subtitleLiftPx = -1
    /** Subtitles move above the controls and episode row while those show (they covered them). */
    private fun updateSubtitleLift() {
        if (!::playerView.isInitialized) return
        val rootH = playerView.height.takeIf { it > 0 } ?: return
        var lift = 0
        if (controlsVisible && ::playerChrome.isInitialized) {
            val loc = IntArray(2); val rootLoc = IntArray(2)
            playerView.getLocationInWindow(rootLoc)
            val tops = runCatching { listOfNotNull(seekBar.takeIf { it.isShown },
                playerChrome.episodeRailHost.takeIf { it.isShown }, playerChrome.actionsRow.takeIf { it.isShown })
                .map { it.getLocationInWindow(loc); loc[1] - rootLoc[1] } }.getOrDefault(emptyList())
            tops.minOrNull()?.let { top -> lift = (rootH - top + (8 * resources.displayMetrics.density).toInt()).coerceIn(0, rootH * 3 / 4) }
        }
        if (lift == subtitleLiftPx) return
        subtitleLiftPx = lift
        playerView.subtitleView?.setBottomPaddingFraction(if (lift > 0) lift.toFloat() / rootH else androidx.media3.ui.SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION)
        downloadedSubtitleOverlay?.setLift(if (lift > 0) (lift - (28 * resources.displayMetrics.density).toInt()).coerceAtLeast(0) else 0)
    }

    private fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        if (visible && TvFocus.isTv(this)) { zapBanner.dismiss(); tvSeekOsd.dismiss() }
        if (::playerChrome.isInitialized) playerChrome.setControlsVisible(visible)
        if (!visible && episodeRailMade) episodeRail.hide()
        playerView.post { updateSubtitleLift() }
        if (!visible) {
            closePlaybackOptionsPanel()
            closeSubtitleSearchPanel()
        }
    }

    private fun updateTransportState() {
        val playing = if (castOwnsPlayback) castController?.isPlaying() == true else player?.isPlaying == true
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
        if (!::seekBar.isInitialized) return
        val active = player
        if (castOwnsPlayback) {
            val position = castController?.positionMs()?.coerceAtLeast(0L) ?: lastCastPositionMs
            val duration = castController?.durationMs()?.coerceAtLeast(0L) ?: 0L
            if (position > 0L) lastCastPositionMs = position
            elapsedView.text = if (isLivePlayback) "LIVE" else formatTime(position)
            durationView.text = if (isLivePlayback) "LIVE" else if (duration > 0L) formatTime(duration) else "--:--"
            if (::playerChrome.isInitialized) playerChrome.setTime(position, duration)
            val canSeek = !isLivePlayback && duration > 0L
            setSeekEnabled(canSeek)
            seekBar.isIndeterminate = false
            if (!userSeeking && canSeek) seekBar.progress = PlaybackTimelinePolicy.progressPermille(position.coerceIn(0L, duration), duration) ?: 0
            updateTransportState()
            return
        }
        val position = active?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val duration = active?.let(::playbackDuration) ?: C.TIME_UNSET
        elapsedView.text = if (isLivePlayback) "LIVE" else formatTime(position)
        durationView.text = if (isLivePlayback) "LIVE" else if (duration == C.TIME_UNSET || duration <= 0L) "--:--" else formatTime(duration)
        if (::playerChrome.isInitialized) playerChrome.setTime(position, if (duration == C.TIME_UNSET) 0L else duration)
        val hasDuration = duration > 0L && duration != C.TIME_UNSET
        val canSeek = hasDuration && active?.isCurrentMediaItemSeekable != false
        setSeekEnabled(!isLivePlayback && canSeek)
        // A truthful media timeline needs a known duration. When a provider omits it,
        // show a moving indeterminate line and live elapsed time instead of leaving a
        // misleading zero-percent thumb frozen on screen. As soon as Media3, provider
        // metadata, watch history or a confirmed TMDB runtime supplies duration, the
        // exact seekable percentage replaces this indicator.
        seekBar.isIndeterminate = !isLivePlayback && !hasDuration && active != null &&
            (active.isPlaying || active.playbackState == Player.STATE_BUFFERING)
        if (!userSeeking && hasDuration) {
            val boundedPosition = position.coerceIn(0L, duration)
            seekBar.progress = PlaybackTimelinePolicy.progressPermille(boundedPosition, duration) ?: 0
        } else if (!userSeeking && !isLivePlayback && !hasDuration) {
            seekBar.progress = 0
        }
        if (introSkipper == null && ::playerRoot.isInitialized) introSkipper = IntroSkipper(this, playerRoot)
        val skipEntry = playingEntry
        // Wait ~8 s so the stream's own subtitle tracks are known before deciding.
        if (skipEntry != null && position > 8_000L && !isLivePlayback && !castOwnsPlayback &&
            playingSource?.let { SeriesTrackMemory.titleSubtitle(this, it.id, skipEntry.uid) } == null) {
            val src = playingSource
            val providerHasSubtitles = runCatching { active?.currentTracks?.containsType(C.TRACK_TYPE_TEXT) == true }.getOrDefault(false)
            if (src != null && providerHasSubtitles && com.techgorb.iptv.nativeapp.data.FeaturePreferences.autoSubtitles(this) &&
                AutoSubtitles.shouldTry(this, src.id, skipEntry.uid, skipEntry.kind, requireKey = false)) {
                // The stream already carries subtitles: switch them on instead of downloading.
                active?.let { p ->
                    runCatching {
                        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .setPreferredTextLanguage(PlaybackPreferences.subtitleLanguage(this).ifBlank { null })
                            .setSelectUndeterminedTextLanguage(true).build()
                    }
                }
            } else if (src != null && !providerHasSubtitles && AutoSubtitles.shouldTry(this, src.id, skipEntry.uid, skipEntry.kind)) {
                val playerAtStart = active
                lifecycleScope.launch {
                    val file = withContext(Dispatchers.IO) {
                        val hint = runCatching { com.techgorb.iptv.nativeapp.data.SubtitleSearchHint.forItem(db, skipEntry) }.getOrNull()
                        AutoSubtitles.fetch(this@MobilePlayerActivity, src.id, skipEntry.uid, skipEntry.name, skipEntry.kind,
                            PlaybackPreferences.subtitleLanguage(this@MobilePlayerActivity), hint)
                    }
                    if (file != null && !isFinishing && !isDestroyed && player === playerAtStart && playingEntry?.uid == skipEntry.uid) {
                        // Provider subtitles that showed up while searching win: drop the download.
                        val providerNow = runCatching { playerAtStart?.currentTracks?.containsType(C.TRACK_TYPE_TEXT) == true }.getOrDefault(false)
                        if (providerNow) {
                            withContext(Dispatchers.IO) { runCatching { SubtitleMemory.remove(this@MobilePlayerActivity, src.id, skipEntry.uid) } }
                            playerAtStart?.let { p ->
                                runCatching {
                                    p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setPreferredTextLanguage(PlaybackPreferences.subtitleLanguage(this@MobilePlayerActivity).ifBlank { null })
                                        .setSelectUndeterminedTextLanguage(true).build()
                                }
                            }
                            return@launch
                        }
                        enableDownloadedSubtitle(file)
                        Toast.makeText(this@MobilePlayerActivity, "Subtitles found and enabled", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        introSkipper?.update(skipEntry?.kind == Kind.SERIES && !isLivePlayback, skipEntry?.sourceId ?: -1L,
            skipEntry?.parentId.orEmpty(), position, if (hasDuration) duration else 0L) { target -> active?.seekTo(target) }
        updateSubtitleLift()
        if (active != null) {
            val now = android.os.SystemClock.elapsedRealtime()
            liveStallCheck(active, now)
            if (now - lastTimelineDiagnosticAtMs >= 15_000L) {
                lastTimelineDiagnosticAtMs = now
                val safeDuration = if (hasDuration) duration else -1L
                val seekable = runCatching { active.isCurrentMediaItemSeekable }.getOrDefault(false)
                val state = runCatching { active.playbackState }.getOrDefault(Player.STATE_IDLE)
                PlaybackDiagnostics.record(this, "PLAYBACK_TIMELINE_TICK", playingSource?.type?.name.orEmpty(),
                    playingEntry?.kind?.name.orEmpty(), position, active.bufferedPosition.coerceAtLeast(0L), 0, null,
                    "durationMs=$safeDuration seekable=$seekable state=$state playing=${active.isPlaying}")
            }
        }
        val recoveryMessage = PlaybackRecoveryManager.uiMessage(active)
        if (!recoveryMessage.isNullOrBlank()) {
            message.text = recoveryMessage
            message.visibility = View.VISIBLE
        } else if (active?.isPlaying == true && (message.text.toString().startsWith("Reconnect", true) ||
                message.text.toString().startsWith("Recover", true) || message.text.toString().startsWith("Stream recovery", true))) {
            message.visibility = View.GONE
        }
        updateTransportState()
        if (::playerChrome.isInitialized) playerChrome.setSpeed(active?.playbackParameters?.speed ?: 1.0f)
    }

    private fun playbackDuration(active: androidx.media3.common.Player): Long {
        val reported = active.duration
        if (reported > 0L && reported != C.TIME_UNSET) return reported
        val timeline = active.currentTimeline
        if (!timeline.isEmpty) {
            val window = androidx.media3.common.Timeline.Window()
            runCatching { timeline.getWindow(active.currentMediaItemIndex, window) }
            val windowDuration = window.durationMs
            if (windowDuration > 0L && windowDuration != C.TIME_UNSET) return windowDuration
        }
        return providerDurationMillis() ?: C.TIME_UNSET
    }

    /** Provider-supplied duration is a fallback for streams whose timeline omits duration. */
    private fun providerDurationMillis(): Long? {
        val metadata = runCatching { org.json.JSONObject(playingEntry?.stalkerMeta.orEmpty()) }
            .getOrDefault(org.json.JSONObject())
        val info = metadata.optJSONObject("info") ?: metadata.optJSONObject("movie_data")
        val values = buildList {
            for (key in listOf("duration", "runtime", "time")) {
                add(metadata.opt(key)?.takeUnless { it == org.json.JSONObject.NULL }?.toString())
                add(info?.opt(key)?.takeUnless { it == org.json.JSONObject.NULL }?.toString())
            }
        }
        val providerDuration = PlaybackTimelinePolicy.durationMillis(values)
        if (providerDuration != null) return providerDuration
        // A previous playback session may already have learned the stream duration
        // even when the current provider response omits it. Treat saved WatchHistory
        // duration as milliseconds (not provider seconds) and use it only for this
        // exact source/title identity.
        val sourceId = playingSource?.id ?: return null
        val item = playingEntry ?: return null
        val historyDuration = WatchHistory.list(this).firstOrNull { entry ->
            entry.sourceId == sourceId && entry.kind == item.kind.name &&
                (entry.id == item.uid || entry.id == item.id)
        }?.duration?.takeIf { it in 1_000L..(24L * 60L * 60L * 1000L) }
        return historyDuration ?: cachedTmdbDurationMs
    }

    private fun formatTime(milliseconds: Long): String {
        val total = (milliseconds / 1000L).coerceAtLeast(0L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        else String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, seconds)
    }

    private fun setAspectRatio(index: Int) {
        ratioIndex = index.coerceIn(ratioModes.indices)
        getSharedPreferences("mobile_player", MODE_PRIVATE).edit()
            .putInt("aspect_ratio_index", ratioIndex).apply()
        ratioButton?.contentDescription = "Change picture size. Current mode: ${ratioModes[ratioIndex]}"
        if (::playerChrome.isInitialized) playerChrome.setAspectLabel(ratioModes[ratioIndex])
        applyAspectRatio()
        PlayerOsd.show(playerRoot, ratioModes[ratioIndex])
        showPlayerControls()
    }

    /** Applies the same four aspect-ratio modes exposed by the LibVLC player. */
    private fun applyAspectRatio() {
        if (!::playerView.isInitialized) return
        val mode = ratioModes[ratioIndex]
        val surface = playerView.videoSurfaceView ?: return
        val video = player?.videoSize
        val videoRatio = if (video != null && video.width > 0 && video.height > 0)
            video.width.toFloat() * video.pixelWidthHeightRatio / video.height.toFloat() else 16f / 9f
        // Every mode is worked out here from the Best fit frame (the video's own shape, as large as
        // fits), by scaling the picture: one consistent path, whatever surface the device uses.
        // (Fill and Stretch relied on the frame re-laying itself out, which didn't always happen.)
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        surface.scaleX = 1f
        surface.scaleY = 1f
        val w = playerView.width.toFloat(); val h = playerView.height.toFloat()
        if (w > 0f && h > 0f) {
            val screen = w / h
            // The Best fit frame.
            val (fw, fh) = if (videoRatio > screen) w to w / videoRatio else h * videoRatio to h
            fun box(target: Float) = if (target > screen) w to w / target else h * target to h
            val (sx, sy) = when (mode) {
                "Fill screen" -> maxOf(w / fw, h / fh).let { it to it }        // fills, edges cropped
                "Stretch" -> (w / fw) to (h / fh)                               // fills, shape bent
                "16:9" -> box(16f / 9f).let { (bw, bh) -> bw / fw to bh / fh }
                "4:3" -> box(4f / 3f).let { (bw, bh) -> bw / fw to bh / fh }
                "21:9" -> box(21f / 9f).let { (bw, bh) -> bw / fw to bh / fh }
                else -> 1f to 1f
            }
            surface.scaleX = sx.coerceIn(0.25f, 4f)
            surface.scaleY = sy.coerceIn(0.25f, 4f)
        }
        playerChrome.setAspectLabel(mode)
    }

    /** YouTube-style portrait information panel, populated only from indexed provider metadata. */
    private fun renderVodInfo(item: MediaEntry?) {
        val content = vodInfoContent ?: return
        content.removeAllViews()
        val metadata = item?.let { VodMetadata.parse(it.stalkerMeta) } ?: VodMetadata()
        val title = item?.name ?: intent.getStringExtra("title").orEmpty().ifBlank { "Now playing" }
        content.addView(MobileUi.text(this, title, 21f, true).apply {
            setTextColor(Color.WHITE)
            maxLines = 3
            setLineSpacing(0f, 1.03f)
        }, LinearLayout.LayoutParams(-1, -2))

        val facts = listOfNotNull(
            metadata.year.takeIf { it.isNotBlank() },
            metadata.rating.takeIf { it.isNotBlank() && it != "0" }?.let { "★ $it" },
            metadata.duration.takeIf { it.isNotBlank() },
            item?.categoryName?.takeIf { it.isNotBlank() }
        ).joinToString("   ·   ")
        if (facts.isNotBlank()) {
            content.addView(MobileUi.text(this, facts, 12f, true).apply { setTextColor(MobileUi.ACCENT) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        content.addView(View(this).apply { setBackgroundColor(MobileUi.STROKE) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(14); bottomMargin = dp(14) })

        // Phone, portrait: what to watch next under the video (like YouTube). Episodes come
        // first (right under the title); for a movie, its sequels and similar titles follow
        // the details.
        val upNextHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val playingSrc = playingSource
        if (item != null && item.kind == Kind.SERIES && playingSrc != null && !TvFocus.isTv(this)) {
            content.addView(upNextHost, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
            upNext.showEpisodes(upNextHost, playingSrc, item)
        }

        val description = metadata.description
        if (description.isNotBlank()) content.addView(MobileUi.text(this, description, 13f).apply {
            setTextColor(MobileUi.MUTED)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2))

        listOf(
            "Genres" to metadata.genres,
            "Cast" to metadata.cast,
            "Director" to metadata.director,
            "Original title" to metadata.originalTitle,
            "Language" to metadata.language
        ).filter { it.second.isNotBlank() }.forEach { (label, value) ->
            content.addView(MobileUi.text(this, label, 11f, true).apply { setTextColor(Color.WHITE) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            content.addView(MobileUi.text(this, value, 12f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }

        if (item != null && item.kind == Kind.MOVIE && !TvFocus.isTv(this)) {
            content.addView(upNextHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            upNext.showMovieExtras(upNextHost, item)
        }

        renderPlayerTmdb(item, content)
    }

    private val upNext by lazy {
        PortraitUpNext(this, db) { target -> if (target.kind == Kind.SERIES) playEpisode(target) else playOtherTitle(target) }
    }

    /** Another movie from the portrait "up next" lists: it plays here, in place of this one. */
    private fun playOtherTitle(target: MediaEntry) {
        if (target.uid == playingEntry?.uid && target.sourceId == playingSource?.id) return
        saveCurrentHistory()
        intent.putExtra("sourceId", target.sourceId)
        intent.putExtra("kind", target.kind.name)
        intent.putExtra("itemId", target.uid)
        intent.putExtra("title", target.name)
        intent.putExtra("categoryId", target.categoryId)
        intent.removeExtra("parentId")
        intent.removeExtra("startFromBeginning")
        intent.removeExtra("forceResume")
        intent.removeExtra("offlineOnly")
        castOwnsPlayback = false
        vodInfoScrollToTop()
        startPlayback()
    }

    private fun vodInfoScrollToTop() {
        (vodInfoContent?.parent as? android.widget.ScrollView)?.scrollTo(0, 0)
        (vodInfoContent?.parent as? androidx.core.widget.NestedScrollView)?.scrollTo(0, 0)
    }

    /** TMDB enrichment remains optional and supplements (never replaces) provider metadata. */
    private fun renderPlayerTmdb(item: MediaEntry?, content: LinearLayout) {
        vodTmdbRequestToken++
        val token = vodTmdbRequestToken
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = MobileUi.card(this@MobilePlayerActivity, 16)
            setPadding(dp(14), dp(13), dp(14), dp(14))
        }
        vodTmdbSection = section
        content.addView(section, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        section.addView(MobileUi.text(this, "MORE DETAILS · TMDB", 10f, true).apply {
            setTextColor(MobileUi.ACCENT)
            letterSpacing = 0.10f
        }, LinearLayout.LayoutParams(-1, -2))

        if (item == null) {
            section.visibility = View.GONE
            return
        }
        if (item.kind != Kind.MOVIE && item.kind != Kind.SERIES) { section.visibility = View.GONE; return }
        if (!TmdbSettings.enabled(this)) {
            section.visibility = View.GONE
            return
        }
        if (TmdbSettings.apiKey(this).isBlank()) {
            section.visibility = View.GONE
            return
        }
        section.addView(MobileUi.text(this, "Loading details…", 11f).apply {
            setTextColor(MobileUi.MUTED)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })

        val sourceId = item.sourceId
        val itemUid = item.uid
        lifecycleScope.launch {
            val match = withContext(Dispatchers.IO) {
                runCatching { TmdbClient.lookup(this@MobilePlayerActivity, item) }.getOrNull()
            }
            if (token != vodTmdbRequestToken || isFinishing || isDestroyed ||
                playingSource?.id != sourceId || playingEntry?.uid != itemUid || vodTmdbSection !== section) return@launch
            section.removeAllViews()
            section.addView(MobileUi.text(this@MobilePlayerActivity, "MORE DETAILS · TMDB", 10f, true).apply {
                setTextColor(MobileUi.ACCENT)
                letterSpacing = 0.10f
            }, LinearLayout.LayoutParams(-1, -2))
            if (match == null) {
                section.addView(MobileUi.text(this@MobilePlayerActivity,
                    (com.techgorb.iptv.nativeapp.data.TmdbClient.lastError ?: "No TMDB match."), 11f).apply {
                    setTextColor(MobileUi.MUTED)
                    setLineSpacing(dp(2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
                return@launch
            }
            val year = match.releaseDate.take(4)
            val facts = listOfNotNull(
                year.takeIf(String::isNotBlank),
                match.rating.takeIf { it > 0.0 }?.let { "★ ${String.format(java.util.Locale.getDefault(), "%.1f", it)}" },
                match.runtime.takeIf(String::isNotBlank),
                match.voteCount.takeIf { it > 0 }?.let { "$it votes" }
            ).joinToString("   ·   ")
            section.addView(MobileUi.text(this@MobilePlayerActivity, match.title, 15f, true).apply {
                setTextColor(Color.WHITE)
                maxLines = 2
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            if (facts.isNotBlank()) section.addView(MobileUi.text(this@MobilePlayerActivity, facts, 11f, true).apply {
                setTextColor(MobileUi.ACCENT)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            fun addTmdbField(label: String, value: String) {
                if (value.isBlank()) return
                section.addView(MobileUi.text(this@MobilePlayerActivity, label, 10.5f, true).apply {
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                section.addView(MobileUi.text(this@MobilePlayerActivity, value, 11.5f).apply {
                    setTextColor(MobileUi.MUTED)
                    setLineSpacing(dp(2).toFloat(), 1f)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
            addTmdbField("Overview", match.overview)
            addTmdbField("Genres", match.genres)
            addTmdbField(if (item.kind == Kind.SERIES) "Cast" else "Cast", match.cast)
            addTmdbField(if (item.kind == Kind.SERIES) "Creator / director" else "Director", match.director)
            section.addView(MobileUi.text(this@MobilePlayerActivity, "Details from TMDB", 9f).apply {
                setTextColor(MobileUi.MUTED)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }
    }

    private fun isPortraitCompactPlayer(): Boolean = !isLivePlayback && !fullscreenOverride &&
        (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT || windowedOverride)

    private var playerRootWidthWatcherInstalled = false

    private fun applyResponsivePlayerLayout() {
        if (!::playerRoot.isInitialized || !::videoHost.isInitialized) return
        val compact = isPortraitCompactPlayer()
        // Right after leaving full screen, playerRoot can still report the landscape width,
        // which made the "16:9" preview as tall as the backdrop. Use the new orientation's
        // width (the re-layout listener below corrects any remaining difference).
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
            params.width = -1
            params.height = -1
            params.topMargin = if (compact) videoHeight else 0
            panel.layoutParams = params
        }
        if (::playerChrome.isInitialized) {
            playerChrome.setFullscreen(!compact)
            playerChrome.setRotationLocked(orientationLocked)
            playerChrome.setCompactMode(compact)
        }
        enterImmersivePlaybackMode()
    }

    private fun toggleRotationLock() {
        orientationLocked = !orientationLocked
        forcedOrientation = null
        orientationWatcher?.disable()
        requestedOrientation = if (orientationLocked) ActivityInfo.SCREEN_ORIENTATION_LOCKED
        else if (isLivePlayback) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR
        if (::playerChrome.isInitialized) playerChrome.setRotationLocked(orientationLocked)
        Toast.makeText(this, if (orientationLocked) "Screen rotation locked" else "Screen rotation unlocked", Toast.LENGTH_SHORT).show()
    }

    /**
     * Phone, like YouTube: Full screen turns the picture to landscape and Exit turns it back to
     * the portrait player (video on top, details below), instead of stretching the player over
     * the tall screen. Auto-rotate takes over again once the phone is physically turned the
     * same way. With rotation locked (or on a tablet held in landscape) it switches the layout
     * in place, as before.
     */
    private fun toggleFullscreen() {
        val portrait = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        if (!orientationLocked && !isLivePlayback && !TvFocus.isTv(this)) {
            fullscreenOverride = false
            windowedOverride = false
            forceOrientation(if (portrait) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            showPlayerControls()
            return
        }
        if (portrait) {
            fullscreenOverride = !fullscreenOverride
            windowedOverride = false
        } else {
            windowedOverride = !windowedOverride
            fullscreenOverride = false
        }
        applyResponsivePlayerLayout()
        if (::playerChrome.isInitialized) playerChrome.setFullscreen(fullscreenOverride || !isPortraitCompactPlayer())
        showPlayerControls()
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
                val matches = if (forced == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) heldPortrait else heldLandscape
                if (matches) {
                    forcedOrientation = null
                    disable()
                    if (!orientationLocked && !isFinishing) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
                }
            }
        }.also { orientationWatcher = it }
        if (watcher.canDetectOrientation()) watcher.enable()
        else { forcedOrientation = null }   // no sensor: stay as chosen
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        playerRoot.post { applyResponsivePlayerLayout() }
    }

    private var compactInsetPadding = false
    private var edgeInsetsInstalled = false

    /**
     * The window always draws edge-to-edge. In the portrait compact player the
     * content pads itself from the *current* status/navigation bar insets; full
     * screen uses no padding. Toggling decorFitsSystemWindows / FLAG_FULLSCREEN on
     * every rotation left a stale blank strip at the top after leaving full screen.
     */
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

    private fun enterImmersivePlaybackMode() {
        val compact = ::videoHost.isInitialized && isPortraitCompactPlayer()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN or
            android.view.WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
        applyEdgeInsets(compact)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            window.statusBarColor = Color.TRANSPARENT
            // Black is the safe fallback if a vendor temporarily reveals the
            // gesture/navigation area; never flash the theme's grey strip.
            window.navigationBarColor = Color.BLACK
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            window.navigationBarDividerColor = Color.BLACK
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // Use both the modern insets controller and the legacy immersive flags.
        // The latter still matters on some Android 10/One UI builds where the
        // gesture-navigation handle otherwise leaves a grey strip at the bottom.
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (compact) (View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        else (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
        WindowInsetsControllerCompat(window, window.decorView).apply {
            if (compact) show(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            else hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enterImmersivePlaybackMode()
        // TV: the controls always time out (e.g. full screen from the Live preview, where the
        // stream is already playing and no "started" event comes).
        if (hasFocus && TvFocus.isTv(this) && controlsVisible) scheduleControlsHide()
    }

    override fun onStart() {
        super.onStart()
        com.techgorb.iptv.nativeapp.data.PlaybackActivity.enter()
        castController?.attach()
        if (castOwnsPlayback && castController?.hasSession() != true) {
            castOwnsPlayback = false; hideCastPanel()
            awaitingPhoneResumeAfterCast = true
            message.text = "Casting ended · tap ▶\uFE0E to continue on this device"; message.visibility = View.VISIBLE
        }
    }

    override fun onResume() {
        super.onResume()
        playerActivityResumed = true
        PlayerBackgroundRuntime.setPlayerUiVisible(true)
        enterImmersivePlaybackMode()
        playerView.subtitleView?.let { subtitleView ->
            SubtitleAppearanceSettings.applyTo(subtitleView, SubtitleAppearanceSettings.load(this))
        }
        downloadedSubtitleOverlay?.refreshAppearance()
        player?.let(::updateScreenOnForPlayback)
        if (castOwnsPlayback && castController?.hasSession() == true) {
            updateTimeline()
        } else if (player == null && playbackStartJob?.isActive != true && !primaryVlcAttemptInFlight) startPlayback()
        controlsHandler.removeCallbacks(progressTask)
        // Re-start the ticker unconditionally: startPlayback() may still be resolving
        // the retained background session when onResume runs. A player created after
        // this callback must not inherit a permanently stopped seek-bar updater.
        controlsHandler.post(progressTask)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        forceMedia3ForCurrentItem = false
        pendingPrimaryFallbackPositionMs = null
        pendingVlcAudioTrackLabel = ""
        pendingVlcVideoTrackLabel = ""
        pendingVlcSubtitleTrackLabel = ""
        pendingVlcSubtitleTrackStateKnown = false
        pendingVlcTrackHintsApplied = false
        pendingVlcTrackRestoreAttempts = 0
        primaryVlcAttemptInFlight = false
        startPlayback()
    }

    private fun startPlayback() {
        if (playbackStartJob?.isActive == true) return
        playbackStartJob = lifecycleScope.launch {
            try {
                val sourceId = intent.getLongExtra("sourceId", -1L)
                val kind = Kind.valueOf(intent.getStringExtra("kind") ?: Kind.LIVE.name)
                val itemId = intent.getStringExtra("itemId").orEmpty()
                val offlineOnlyRequested = intent.getBooleanExtra("offlineOnly", false)
                backgroundServiceStarted = false
                val offlineLookup = withContext(Dispatchers.IO) {
                    val available = OfflineContentStore.find(this@MobilePlayerActivity, sourceId, kind, itemId)
                    val indexed = if (available == null) OfflineContentStore.indexedRecords(this@MobilePlayerActivity)
                        .firstOrNull { it.sourceId == sourceId && it.kind == kind && (it.uid == itemId || it.id == itemId) }
                    else available
                    available to indexed
                }
                val offlineRecord = offlineLookup.first
                activeOfflineRecord = offlineRecord
                if (offlineOnlyRequested && offlineRecord == null) {
                    error(if (offlineLookup.second != null)
                        "Download incomplete. See Downloads."
                    else "No longer downloaded.")
                }
                val offlinePlayback = offlineRecord?.takeIf { it.storageKind == "CACHE" }?.let {
                    SegmentedMediaDownloader.decryptPlaybackInfo(it.encryptedPlaybackInfo)
                }
                val source = withContext(Dispatchers.IO) {
                    db.source(sourceId) ?: offlineRecord?.let { Source(id = it.sourceId, name = it.sourceName.ifBlank { "Offline library" }, type = SourceType.M3U, server = "") }
                } ?: error("Missing source")
                val handed = pendingEpisodeEntry?.takeIf { it.sourceId == sourceId && it.uid == itemId }
                pendingEpisodeEntry = null
                val item = withContext(Dispatchers.IO) { db.mediaById(sourceId, kind, itemId) } ?: handed ?: offlineRecord?.mediaEntry() ?: error("Media item not found")
                playingSource = source
                playingEntry = item
                if (castRestorePending || (castController?.isConnected() == true && castController?.isPlayingTitle(item.name) == true)) {
                    if (castController?.isPlayingTitle(item.name) == true) {
                        castRestorePending = false
                        if (kind != Kind.LIVE) renderVodInfo(item) // details below the remote in portrait
                        castOwnsPlayback = true; showCastPanel()
                        lastCastPositionMs = castController?.positionMs() ?: 0L
                        message.text = "Playing on TV"
                        message.visibility = View.VISIBLE
                        updateTransportState(); updateTimeline()
                        return@launch
                    }
                    castRestorePending = false
                }
                // Already casting something else: send this title to the TV instead of
                // also opening it on the phone (a second provider connection makes
                // one-connection accounts drop the TV stream).
                sendToTvWhenReady = castController?.hasSession() == true
                if (kind != Kind.LIVE) renderVodInfo(item)
                AutoNextEpisodeGuard.activate(source.id, item.uid)
                // If the provider omits duration and Media3 has no finite timeline,
                // a previously validated TMDB runtime is a safe fallback for the
                // seek-bar scale. It is loaded once, never from the 500ms UI ticker.
                cachedTmdbDurationMs = withContext(Dispatchers.IO) {
                    TmdbClient.cachedRuntime(this@MobilePlayerActivity, item)?.let(PlaybackTimelinePolicy::parseDuration)
                }
                titleView.text = item.name
                playerChrome.setEpisodeMode(!isLivePlayback && item.kind == Kind.SERIES && item.parentId.isNotBlank())
                playerChrome.setChannelListMode(isLivePlayback)
                if (isLivePlayback) refreshLiveInfo() else playerChrome.setInfo("")

                // Reattach to the existing process-wide player instead of creating a
                // second ExoPlayer when the user returns from Home/another tab or the
                // notification. This preserves the exact playback session and buffer.
                val retained = PlayerBackgroundRuntime.snapshot()
                val retainedNeedsSoftwareFallback = retained?.let {
                    PlaybackRecoveryManager.takeSoftwareFallbackRequest(it.player)
                } == true
                if (retained != null && !retainedNeedsSoftwareFallback &&
                    PlayerBackgroundRuntime.matches(sourceId, kind, item.uid)) {
                    val active = retained.player
                    player = active
                    resolvedPlaybackUrl = retained.resolvedUrl
                    activeMimeType = retained.mimeType
                    activeOfflineCacheKey = retained.cacheKey
                    activeOfflineCacheId = retained.offlineCacheId
                    isOfflinePlayback = retained.offline
                    isLivePlayback = kind == Kind.LIVE
                    liveCandidates = if (resolvedPlaybackUrl.isNotBlank())
                        LiveStreamPolicy.candidates(XtreamM3uApiCapability.effectiveType(this@MobilePlayerActivity, source, item), item, resolvedPlaybackUrl) else emptyList()
                    liveCandidateIndex = 0
                    backgroundServiceStarted = if (BackgroundPlaybackPreferences.enabled(
                            this@MobilePlayerActivity, source.id, item.kind, item.categoryId
                        )) runCatching { PlaybackKeepAliveService.start(this@MobilePlayerActivity, active) }.getOrDefault(false)
                        else false
                    if (!backgroundServiceStarted) PlayerBackgroundRuntime.clearIf(active)
                    playerView.player = active
                    PlaybackRecoveryManager.attach(this@MobilePlayerActivity, active, source, item,
                        retained.resolvedUrl, retained.mimeType, retained.offline,
                        cacheBackedOffline = retained.offlineCacheId.isNotBlank(),
                        cacheKey = retained.cacheKey)
                    installPlayerListeners(active, source, item, kind)
                    if (downloadedSubtitleOverlay == null) downloadedSubtitleOverlay = DownloadedSubtitleOverlay(this@MobilePlayerActivity, videoHost) { player }
                    message.visibility = View.GONE
                    updateTransportState(); updateTimeline()
                    controlsHandler.removeCallbacks(progressTask)
                    controlsHandler.post(progressTask)
                    val savedSubtitle = withContext(Dispatchers.IO) {
                        SubtitleMemory.get(this@MobilePlayerActivity, source.id, item.uid)
                    }
                    savedSubtitle?.let { enableDownloadedSubtitle(it.file) }
                    updateScreenOnForPlayback(active)
                    return@launch
                } else if (retained != null) {
                    // A different title was explicitly requested: stop the previous
                    // background session before creating the new one.
                    PlaybackKeepAliveService.stop(this@MobilePlayerActivity)
                }

                val savedResumePosition = if (intent.getBooleanExtra("startFromBeginning", false)) 0L else
                    WatchHistory.resume(this@MobilePlayerActivity, sourceId, item.uid, kind.name, item.id)
                val resumePosition = pendingPrimaryFallbackPositionMs?.also {
                    pendingPrimaryFallbackPositionMs = null
                } ?: savedResumePosition
                val url = when {
                    offlineRecord?.storageKind == "CACHE" -> offlinePlayback?.url.orEmpty()
                    offlineRecord != null -> OfflineContentStore.file(this@MobilePlayerActivity, offlineRecord).toURI().toString()
                    else -> withContext(Dispatchers.IO) {
                        SourceMediaResolver.resolve(this@MobilePlayerActivity, source, item)
                    }
                }
                if (url.isBlank()) error("No playable stream URL")
                val playbackUrl = if (offlineRecord?.storageKind == "CACHE") url else PlaylistUrls.parse(url).url
                resolvedPlaybackUrl = url
                activeMimeType = offlineRecord?.mimeType?.takeIf { it.isNotBlank() } ?: offlinePlayback?.mimeType.orEmpty()
                activeOfflineCacheKey = when {
                    offlineRecord?.storageKind == "CACHE" && offlineRecord.cacheKeyMode == "custom" -> offlineRecord.cacheId
                    offlineRecord == null && kind != Kind.LIVE -> PlaybackStreamCache.key(source.id, item.uid)
                    else -> ""
                }
                isOfflinePlayback = offlineRecord != null
                // Every CACHE record, including URI-keyed HLS/DASH entries, is
                // cache-only. Keep its namespace separate from a progressive
                // DownloadRequest custom key, which must not be applied to URI mode.
                activeOfflineCacheId = offlineRecord
                    ?.takeIf { it.storageKind == "CACHE" }?.cacheId.orEmpty()
                if (offlineRecord?.storageKind != "CACHE" && playbackUrl.startsWith("http://", true) && !source.allowInsecureHttp) {
                    error("This source returned an unencrypted HTTP stream. Explicit HTTP approval is required in source settings.")
                }
                liveCandidates = LiveStreamPolicy.candidates(XtreamM3uApiCapability.effectiveType(this@MobilePlayerActivity, source, item), item, url)
                liveCandidateIndex = 0
                videoFrameRendered = false
                ++frameCheckGeneration
                // Speed belongs to the video it was chosen for: any other video starts at normal speed.
                speedItemKey = "${source.id}:${item.uid}"
                val speedPrefs = getSharedPreferences("mobile_player", MODE_PRIVATE)
                val savedSpeed = (if (speedPrefs.getString("playback_speed_item", null) == speedItemKey)
                    speedPrefs.getFloat("playback_speed", 1.0f) else 1.0f).coerceIn(0.5f, 2.0f)
                val backgroundAllowed = BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, source.id, kind, item.categoryId)
                val encryptedCacheOnly = offlineRecord?.storageKind == "CACHE"
                val preferredVlcUrl = liveCandidates.firstOrNull() ?: url
                val preferredVlcScheme = runCatching { Uri.parse(PlaylistUrls.parse(preferredVlcUrl).url).scheme.orEmpty().lowercase() }
                    .getOrDefault("")
                val vlcCanOpen = preferredVlcScheme in setOf("http", "https", "rtsp", "rtsps", "file", "content") &&
                    PlaybackBackendPolicy.canUseLibVlc(preferredVlcUrl, if (preferredVlcScheme in setOf("http", "https")) source.server else "")
                // Live TV opens in LibVLC first. Movies and episodes open in Media3 (the
                // device's own video pipeline, smoothest for 4K/8K); LibVLC takes over if
                // Media3 fails or shows no picture in time (see scheduleVodStartupFallback).
                vodVlcAlreadyTried = forceMedia3ForCurrentItem
                if (kind == Kind.LIVE && !forceMedia3ForCurrentItem && !encryptedCacheOnly && !backgroundAllowed && vlcCanOpen) {
                    val savedSubtitlePath = if (kind == Kind.LIVE) "" else withContext(Dispatchers.IO) {
                        SubtitleMemory.get(this@MobilePlayerActivity, source.id, item.uid)
                            ?.file?.takeIf { it.isFile }?.absolutePath.orEmpty()
                    }
                    val launched = launchPrimaryVlc(
                        source, item, kind, liveCandidates.ifEmpty { listOf(url) },
                        resumePosition, savedSpeed, savedSubtitlePath
                    )
                    if (launched) return@launch
                    // If Android cannot open the internal VLC Activity, continue
                    // directly into the Media3 path inside this same start job.
                    forceMedia3ForCurrentItem = true
                }
                forceMedia3ForCurrentItem = false
                // Next episode (or another title) in this same screen: release the finished
                // player first so its media can't stay attached to the new title.
                player?.let { old ->
                    playerView.player = null
                    if (PlayerBackgroundRuntime.player() === old) PlaybackKeepAliveService.stop(this@MobilePlayerActivity)
                    else { PlaybackRecoveryManager.detach(old); runCatching { old.release() } }
                    PlayerBackgroundRuntime.clearIf(old)
                    player = null
                }
                val active = IptvPlaybackFactory.create(
                    this@MobilePlayerActivity, source.id, kind == Kind.LIVE,
                    source.allowInsecureHttp, backgroundAllowed,
                    offlineCacheId = activeOfflineCacheId.takeIf { it.isNotBlank() },
                    offlineFilePlayback = offlineRecord?.storageKind == "FILE"
                )
                player = active
                if (downloadedSubtitleOverlay == null) {
                    downloadedSubtitleOverlay = DownloadedSubtitleOverlay(this@MobilePlayerActivity, videoHost) { player }
                }
                active.playbackParameters = PlaybackParameters(savedSpeed)
                playerView.player = active
                PlaybackRecoveryManager.attach(this@MobilePlayerActivity, active, source, item,
                    url, activeMimeType, isOfflinePlayback,
                    cacheBackedOffline = activeOfflineCacheId.isNotBlank(),
                    cacheKey = activeOfflineCacheKey)
                installPlayerListeners(active, source, item, kind)
                active.setMediaItem(mediaItemForPlayback(
                    active, liveCandidates.firstOrNull() ?: url, source.server,
                    mimeTypeHint = activeMimeType,
                    offlineCacheKey = activeOfflineCacheKey
                ), resumePosition)
                if (resumePosition > 0L && kind != Kind.LIVE) active.seekTo(resumePosition)
                if (kind == Kind.SERIES) SeriesTrackMemory.get(this@MobilePlayerActivity, source.id, item.parentId)?.let { choice ->
                    runCatching {
                        val b = active.trackSelectionParameters.buildUpon()
                        choice.audio.removePrefix("lang:").takeIf { it.isNotBlank() }?.let { b.setPreferredAudioLanguage(it) }
                        if (choice.subtitleOff) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        else choice.subtitle.removePrefix("lang:").takeIf { it.isNotBlank() }?.let { b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(it) }
                        active.trackSelectionParameters = b.build()
                    }
                }
                // This title's own subtitle choice wins (resume keeps the subtitles that were on).
                val titleSubtitle = if (kind == Kind.LIVE) null else SeriesTrackMemory.titleSubtitle(this@MobilePlayerActivity, source.id, item.uid)
                titleSubtitle?.let { choice ->
                    runCatching {
                        val b = active.trackSelectionParameters.buildUpon()
                        when {
                            choice.subtitleOff || choice.subtitle == "downloaded" -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            choice.subtitle.startsWith("lang:") -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setPreferredTextLanguage(choice.subtitle.removePrefix("lang:")).setSelectUndeterminedTextLanguage(true)
                            else -> b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setSelectUndeterminedTextLanguage(true)
                        }
                        active.trackSelectionParameters = b.build()
                    }
                }
                VolumeBoost.applyToSession(runCatching { active.audioSessionId }.getOrDefault(0))
                if (sendToTvWhenReady && castController?.hasSession() == true) {
                    sendToTvWhenReady = false
                    com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobilePlayerActivity, "CAST", "SENT_TO_TV_INSTEAD_OF_PHONE", "kind=${kind.name.lowercase()}")
                    message.text = "Sending to TV…"; message.visibility = View.VISIBLE
                    startCastHandoff()
                    return@launch
                }
                sendToTvWhenReady = false
                active.prepare()
                active.playWhenReady = if (castLocalRestorePending) castResumeAfterReturn else true
                if (castLocalRestorePending) castLocalRestorePending = false
                // A downloaded subtitle comes back on unless this title was last set to off or to a stream track.
                if (!isLivePlayback && (titleSubtitle == null || titleSubtitle.subtitle == "downloaded")) {
                    val savedSubtitle = withContext(Dispatchers.IO) {
                        SubtitleMemory.get(this@MobilePlayerActivity, source.id, item.uid)
                    }
                    savedSubtitle?.let { enableDownloadedSubtitle(it.file) }
                }
                // Android 12+ can reject a foreground-service start once the Activity
                // has already moved to the background. Start it now, while the player
                // screen is visible; onStop only transfers ownership, never starts it.
                updateScreenOnForPlayback(active)
                if (backgroundAllowed) {
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4107)
                    }
                    PlayerBackgroundRuntime.keep(active, source, item, url, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)
                    runCatching { PlaybackKeepAliveService.start(this@MobilePlayerActivity, active) }
                        .onSuccess { started ->
                            backgroundServiceStarted = started
                            if (!started) PlayerBackgroundRuntime.clearIf(active)
                        }
                        .onFailure {
                            backgroundServiceStarted = false
                            PlayerBackgroundRuntime.clearIf(active)
                            Toast.makeText(this@MobilePlayerActivity,
                                "Background play blocked by Android battery settings.",
                                Toast.LENGTH_LONG).show()
                        }
                }
                if (isLivePlayback && liveCandidates.size > 1) scheduleVideoFrameCheck()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                message.text = "Unable to start this stream. Check the source or try another item."
                Toast.makeText(this@MobilePlayerActivity, "Playback could not start", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Foreground auto-next. The background service runs the same resolver when
     * this Activity is stopped; a shared guard prevents the two listeners from
     * advancing the same episode twice.
     */
    /** Auto next episode while the TV is playing: same countdown, the next episode goes to the TV. */
    private fun castAutoNextEpisode() {
        if (!castOwnsPlayback || !PlaybackPreferences.autoNextEpisode(this)) return
        val source = playingSource ?: return
        val current = playingEntry ?: return
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return
        if (!AutoNextEpisodeGuard.claim(source.id, current.uid)) return
        lifecycleScope.launch {
            val next = runCatching { AutoNextEpisodeResolver.findNext(db, source, current) }.getOrNull() ?: return@launch
            if (isFinishing || isDestroyed || playingEntry?.uid != current.uid) return@launch
            runCatching { com.techgorb.iptv.nativeapp.ui.WatchedMarks.set(this@MobilePlayerActivity, source.id, current.uid, true) }
            val accepted = kotlinx.coroutines.CompletableDeferred<Boolean>()
            NextEpisodeCountdown.show(this@MobilePlayerActivity, next.name) { accepted.complete(true) }
            kotlinx.coroutines.withTimeoutOrNull(60_000L) { accepted.await() } ?: return@launch
            if (isFinishing || isDestroyed || playingEntry?.uid != current.uid || castController?.hasSession() != true) return@launch
            com.techgorb.iptv.nativeapp.data.AppLog.record(this@MobilePlayerActivity, "CAST", "AUTO_NEXT_EPISODE")
            intent.putExtra("sourceId", source.id)
            intent.putExtra("kind", Kind.SERIES.name)
            intent.putExtra("itemId", next.uid)
            intent.putExtra("title", next.name)
            intent.putExtra("categoryId", next.categoryId)
            intent.putExtra("parentId", next.parentId)
            intent.removeExtra("startFromBeginning")
            castOwnsPlayback = false
            startPlayback()   // a live cast session sends it straight to the TV
        }
    }

    /** [immediate]: the remote's Next button, so no countdown and no auto-next setting needed. */
    private fun maybeAutoPlayNextEpisode(endedPlayer: androidx.media3.exoplayer.ExoPlayer, immediate: Boolean = false) {
        if (!immediate && !PlaybackPreferences.autoNextEpisode(this)) return
        val source = playingSource ?: return
        val current = playingEntry ?: return
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return
        if (!immediate && !AutoNextEpisodeGuard.claim(source.id, current.uid)) return
        lifecycleScope.launch {
            try {
                val next = AutoNextEpisodeResolver.findNext(db, source, current)
                if (next == null || isFinishing || isDestroyed || player !== endedPlayer ||
                    playingSource?.id != source.id || playingEntry?.uid != current.uid) return@launch
                val runtime = PlayerBackgroundRuntime.snapshot()
                if (runtime != null && (runtime.player !== endedPlayer || runtime.item.uid != current.uid)) return@launch
                saveCurrentHistory()
                if (immediate) Toast.makeText(this@MobilePlayerActivity, "Next: ${next.name}", Toast.LENGTH_SHORT).show()
                else {
                    val accepted = kotlinx.coroutines.CompletableDeferred<Boolean>()
                    NextEpisodeCountdown.show(this@MobilePlayerActivity, next.name) { accepted.complete(true) }
                    kotlinx.coroutines.withTimeoutOrNull(60_000L) { accepted.await() } ?: return@launch
                }
                if (isFinishing || isDestroyed || player !== endedPlayer || playingEntry?.uid != current.uid) return@launch
                intent.putExtra("sourceId", source.id)
                intent.putExtra("kind", Kind.SERIES.name)
                intent.putExtra("itemId", next.uid)
                intent.putExtra("title", next.name)
                intent.putExtra("categoryId", next.categoryId)
                intent.putExtra("parentId", next.parentId)
                intent.removeExtra("startFromBeginning")
                startPlayback()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message.text = "Couldn't load the next episode"
                message.visibility = View.VISIBLE
            }
        }
    }

    /** Open LibVLC first for provider streams and ordinary offline files. Media3 remains
     * the automatic fallback when LibVLC cannot open or decode the stream. Protected
     * encrypted adaptive-cache downloads deliberately stay on Media3. */
    private fun launchPrimaryVlc(
        source: Source,
        item: MediaEntry,
        kind: Kind,
        candidateUrls: List<String>,
        positionMs: Long,
        speed: Float,
        subtitlePath: String
    ): Boolean {
        if (primaryVlcAttemptInFlight || isFinishing || isDestroyed) return false
        val urls = candidateUrls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val url = urls.firstOrNull() ?: resolvedPlaybackUrl
        if (url.isBlank()) {
            message.text = "This stream couldn't be played. Try opening it again."
            message.visibility = View.VISIBLE
            return false
        }
        val launchIntent = buildVlcIntent(
            source, item, kind, url, positionMs, speed, subtitlePath,
            primaryAttempt = true, alternateUrls = urls
        )
        PlaybackDiagnostics.record(
            this, "PRIMARY_VLC_LAUNCH", source.type.name, kind.name,
            positionMs, 0L, 0, null, "engine=libvlc automatic=true first_choice=true"
        )
        saveCurrentHistory()
        controlsHandler.removeCallbacks(progressTask)
        controlsHandler.removeCallbacks(hideControlsTask)
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.release()
        downloadedSubtitleOverlay = null
        playerView.player = null
        val active = player
        player = null
        if (active != null && PlayerBackgroundRuntime.player() === active) {
            PlaybackKeepAliveService.stop(this)
        } else if (active != null) {
            PlaybackRecoveryManager.detach(active)
            runCatching { active.release() }
            PlayerBackgroundRuntime.clearIf(active)
        }
        backgroundServiceStarted = false
        primaryVlcAttemptInFlight = true
        return try {
            primaryVlcLauncher.launch(launchIntent)
            overridePendingTransition(0, 0)
            true
        } catch (failure: Throwable) {
            primaryVlcAttemptInFlight = false
            PlaybackDiagnostics.record(
                this, "PRIMARY_VLC_LAUNCH_FAILED", source.type.name, kind.name,
                positionMs, 0L, 1, null, "automatic=true failure=${failure.javaClass.simpleName}"
            )
            false
        }
    }

    private fun buildVlcIntent(
        source: Source,
        item: MediaEntry,
        kind: Kind,
        url: String,
        positionMs: Long,
        speed: Float,
        subtitlePath: String,
        primaryAttempt: Boolean,
        alternateUrls: List<String> = emptyList()
    ): Intent = Intent(this, VlcFallbackActivity::class.java).apply {
        putExtra(VlcFallbackActivity.EXTRA_URL, PlaybackBackendPolicy.withSourceHeaders(url, source.server))
        putExtra(VlcFallbackActivity.EXTRA_TITLE, item.name)
        putExtra(VlcFallbackActivity.EXTRA_SOURCE_ID, source.id)
        putExtra(VlcFallbackActivity.EXTRA_SOURCE_TYPE, source.type.name)
        putExtra(VlcFallbackActivity.EXTRA_KIND, kind.name)
        putExtra(VlcFallbackActivity.EXTRA_ITEM_UID, item.uid)
        putExtra(VlcFallbackActivity.EXTRA_ITEM_ID, item.id)
        putExtra(VlcFallbackActivity.EXTRA_CATEGORY_ID, item.categoryId)
        putExtra(VlcFallbackActivity.EXTRA_PARENT_ID, item.parentId)
        putExtra(VlcFallbackActivity.EXTRA_POSITION_MS, positionMs.coerceAtLeast(0L))
        putExtra(VlcFallbackActivity.EXTRA_ALLOW_HTTP, source.allowInsecureHttp)
        putExtra(VlcFallbackActivity.EXTRA_SUBTITLE_PATH, subtitlePath)
        putExtra(VlcFallbackActivity.EXTRA_PLAYBACK_SPEED, speed.coerceIn(0.5f, 2.0f))
        putExtra(VlcFallbackActivity.EXTRA_PRIMARY_ATTEMPT, primaryAttempt)
        if (alternateUrls.isNotEmpty()) {
            putStringArrayListExtra(
                VlcFallbackActivity.EXTRA_ALTERNATE_URLS,
                ArrayList(alternateUrls.map { PlaybackBackendPolicy.withSourceHeaders(it, source.server) })
            )
        }
    }

    private fun installPlayerListeners(
        active: androidx.media3.exoplayer.ExoPlayer,
        source: Source,
        item: MediaEntry,
        kind: Kind
    ) {
        usageAnalyticsListener?.let(active::removeAnalyticsListener)
        playbackUiListener?.let(active::removeListener)
        videoSizeUiListener?.let(active::removeListener)
        val usageMeter = UsageLedger(SharedPreferencesUsageStore(this))
        val usageActivity = UsageActivity.forKind(kind.name)
        usageAnalyticsListener = object : AnalyticsListener {
            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) =
                accountPlaybackBytes(usageMeter, source.id, usageActivity, loadEventInfo.bytesLoaded)
            override fun onLoadCanceled(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) =
                accountPlaybackBytes(usageMeter, source.id, usageActivity, loadEventInfo.bytesLoaded)
            override fun onLoadError(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData, error: IOException, wasCanceled: Boolean) =
                accountPlaybackBytes(usageMeter, source.id, usageActivity, loadEventInfo.bytesLoaded)
        }
        usageAnalyticsListener?.let(active::addAnalyticsListener)
        playbackUiListener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                updateScreenOnForPlayback(active)
            }
            override fun onPlaybackStateChanged(state: Int) {
                updateScreenOnForPlayback(active)
                // Every buffering spell over 1.5 s: how long, and how much was already downloaded.
                val nowMs = android.os.SystemClock.elapsedRealtime()
                if (state == Player.STATE_BUFFERING && bufferingSinceMs == 0L) {
                    bufferingSinceMs = nowMs; bufferingAheadAtStart = active.bufferedPosition - active.currentPosition
                } else if (state != Player.STATE_BUFFERING && bufferingSinceMs != 0L) {
                    val took = nowMs - bufferingSinceMs
                    bufferingSinceMs = 0L
                    if (took > 1_500L) PlaybackDiagnostics.record(this@MobilePlayerActivity, "BUFFERING_SPELL", playingSource?.type?.name.orEmpty(),
                        playingEntry?.kind?.name.orEmpty(), active.currentPosition, active.bufferedPosition.coerceAtLeast(0L), 0, null,
                        "tookMs=$took aheadAtStartMs=$bufferingAheadAtStart endState=$state live=$isLivePlayback")
                }
                if (state == Player.STATE_READY) {
                    applyPendingPrimaryVlcTrackHints(active)
                    message.visibility = View.GONE
                    playerView.post { applyAspectRatio() }
                    updateTransportState(); updateTimeline()
                    if (isLivePlayback && liveCandidates.size > 1 && !videoFrameRendered) scheduleVideoFrameCheck()
                } else if (state == Player.STATE_BUFFERING) {
                    val remaining = (active.bufferedPosition - active.currentPosition).coerceAtLeast(0L)
                    if (remaining <= 2_500L) {
                        message.text = PlaybackRecoveryManager.uiMessage(active) ?: "Buffering…"
                        message.visibility = if (PlaybackRecoveryManager.uiMessage(active) != null || remaining <= 2_500L) View.VISIBLE else View.GONE
                    }
                    updateTransportState()
                } else if (state == Player.STATE_ENDED) {
                    updateTransportState()
                    // The MediaLibraryService owns completion while it is attached;
                    // the Activity handles only sessions whose background service
                    // failed to start, preventing two independent next-item requests.
                    if (!backgroundServiceStarted) maybeAutoPlayNextEpisode(active)
                }
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                applyPendingPrimaryVlcTrackHints(active)
                if (isLivePlayback) PlaybackRecoveryManager.setStuckPictureHandler(active) {
                    val src = playingSource; val entry = playingEntry
                    if (player === active && src != null && entry != null && !isOfflinePlayback &&
                        !BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, src.id, Kind.LIVE, entry.categoryId)) {
                        // VLC's hardware decoder freezes on the same channels, so it decodes this one in software.
                        com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference.markSoftwareVideo(this@MobilePlayerActivity, src.id, entry.uid)
                        launchVlcFallback(active, src, entry, Kind.LIVE,
                            PlaybackException("Live picture stuck while sound plays", null, PlaybackException.ERROR_CODE_DECODING_FAILED))
                    }
                }
                // Live channel whose picture format this device can't decode at all (for example
                // MPEG-2 on a TV without that decoder): Media3 plays only the sound on a black
                // screen and reports no error. Hand it to VLC, which decodes it in software.
                val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                val src = playingSource; val entry = playingEntry
                if (isLivePlayback && !liveUnsupportedVideoHandled && videoGroups.isNotEmpty() &&
                    videoGroups.none { g -> (0 until g.length).any { g.isTrackSupported(it) } } &&
                    src != null && entry != null && !isOfflinePlayback && player === active &&
                    !BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, src.id, Kind.LIVE, entry.categoryId)) {
                    liveUnsupportedVideoHandled = true
                    val fmt = videoGroups.first().getTrackFormat(0)
                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "LIVE_VIDEO_UNSUPPORTED", src.type.name, Kind.LIVE.name,
                        active.currentPosition, active.bufferedPosition.coerceAtLeast(0L), 0, null,
                        "format=${fmt.sampleMimeType.orEmpty()} ${fmt.codecs.orEmpty()} ${fmt.width}x${fmt.height} nextEngine=libvlc")
                    launchVlcFallback(active, src, entry, Kind.LIVE,
                        PlaybackException("This device cannot decode the channel's picture", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
                }
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val runtime = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === active }
                val updated = runtime?.item ?: return
                if (playingEntry?.uid != updated.uid) {
                    playingEntry = updated
                    intent.putExtra("itemId", updated.uid)
                    intent.putExtra("title", updated.name)
                    titleView.text = updated.name
                    message.visibility = View.GONE
                    updateTransportState(); updateTimeline()
                }
            }
            override fun onRenderedFirstFrame() {
                videoFrameRendered = true
                ++frameCheckGeneration
                PlaybackRecoveryManager.onRenderedFirstFrame(active)
                message.visibility = View.GONE
                updateTimeline()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateTransportState()
                updateScreenOnForPlayback(active)
                if (isPlaying) {
                    message.visibility = View.GONE
                    scheduleControlsHide()
                } else if (TvFocus.isTv(this@MobilePlayerActivity) && !controlsVisible) {
                    // TV full screen: a seek's short buffering must not bring up the controls (the
                    // Left / Right still being pressed would then move between buttons). Paused: the slim bar.
                    if (!active.playWhenReady && !castOwnsPlayback) {
                        val duration = active.duration.takeIf { it > 0L && it != C.TIME_UNSET && !isLivePlayback } ?: 0L
                        tvSeekOsd.showPlayState(false, active.currentPosition, duration)
                    }
                } else {
                    showPlayerControls()
                }
            }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = updateTimeline()
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = updateTimeline()
            override fun onEvents(player: Player, events: Player.Events) = updateTimeline()
            override fun onPlayerError(error: PlaybackException) {
                // Capture the actual renderer/codec failure before attempting any
                // recovery. Without this, subtitle-adjacent crashes looked like a
                // generic reconnect and the diagnostic export missed MediaCodec details.
                val errorPosition = runCatching { active.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                val errorBuffered = runCatching { active.bufferedPosition.coerceAtLeast(0L) }.getOrDefault(0L)
                PlaybackDiagnostics.record(this@MobilePlayerActivity, "PLAYER_ERROR",
                    source.type.name, kind.name, errorPosition, errorBuffered,
                    attempt = 0, error = error,
                    note = "downloadedSubtitleOverlayActive=${downloadedSubtitleOverlay?.isActive == true} ${PlaybackDiagnostics.codecDetails(error)}")
                if (tryNextLiveFormat()) {
                    PlaybackRecoveryManager.cancelDecoderRetryForAlternateLiveFormat(active)
                    return
                }
                if (PlaybackRecoveryManager.takeSoftwareFallbackRequest(active)) {
                    retryWithAlternateDecoder(active, source, item, kind)
                    return
                }
                if (PlaybackRecoveryManager.takeVlcFallbackRequest(active)) {
                    launchVlcFallback(active, source, item, kind, error)
                    return
                }
                message.text = PlaybackRecoveryManager.uiMessage(active) ?: "Reconnecting…"
                message.visibility = if ((active.bufferedPosition - active.currentPosition) <= 2_500L) View.VISIBLE else View.GONE
            }
        }
        active.addListener(playbackUiListener!!)
        if (kind != Kind.LIVE) scheduleVodStartupFallback(active, source, item, kind)
        videoSizeUiListener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                playerView.post { applyAspectRatio() }
            }
        }
        active.addListener(videoSizeUiListener!!)
    }

    private fun selectedMedia3TrackHint(
        active: androidx.media3.exoplayer.ExoPlayer,
        type: Int
    ): Pair<String, String>? = runCatching {
        active.currentTracks.groups.asSequence()
            .filter { it.type == type }
            .flatMap { group ->
                (0 until group.length).asSequence()
                    .filter { group.isTrackSelected(it) }
                    .map { index -> group.getTrackFormat(index) }
            }
            .map { format ->
                val language = format.language?.takeUnless { it.equals("und", true) }.orEmpty()
                val label = format.label?.takeIf { it.isNotBlank() } ?: language
                language to label
            }
            .firstOrNull { it.second.isNotBlank() }
    }.getOrNull()

    private fun applyPendingPrimaryVlcTrackHints(active: androidx.media3.exoplayer.ExoPlayer) {
        if (pendingVlcTrackHintsApplied || (pendingVlcAudioTrackLabel.isBlank() &&
                pendingVlcVideoTrackLabel.isBlank() && pendingVlcSubtitleTrackLabel.isBlank() &&
                !pendingVlcSubtitleTrackStateKnown)) return
        if (active.playbackState != Player.STATE_READY) return
        pendingVlcTrackRestoreAttempts++
        val builder = active.trackSelectionParameters.buildUpon()
        var audioRestored = false
        var videoRestored = false
        var subtitleRestored = false
        var changed = false
        fun normalized(value: String): String = value.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        fun match(type: Int, label: String): Pair<androidx.media3.common.Tracks.Group, Int>? {
            val requested = normalized(label)
            if (requested.isBlank()) return null
            val candidates = active.currentTracks.groups.filter { it.type == type }.flatMap { group ->
                (0 until group.length).filter { group.isTrackSupported(it) }.mapNotNull { index ->
                    val format = group.getTrackFormat(index)
                    val candidateLabel = normalized(format.label.orEmpty())
                    val language = normalized(format.language.orEmpty())
                    val score = when {
                        candidateLabel == requested -> 0
                        candidateLabel.isNotBlank() && candidateLabel.contains(requested) -> 1
                        language == requested -> 2
                        requested.contains(language) && language.isNotBlank() -> 3
                        else -> 99
                    }
                    if (score < 99) Triple(group, index, score) else null
                }
            }
            return candidates.minByOrNull { it.third }?.let { it.first to it.second }
        }

        if (pendingVlcAudioTrackLabel.isNotBlank()) {
            val selected = match(C.TRACK_TYPE_AUDIO, pendingVlcAudioTrackLabel)
            if (selected != null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                builder.setOverrideForType(TrackSelectionOverride(selected.first.mediaTrackGroup, listOf(selected.second)))
                changed = true
                audioRestored = true
                pendingVlcAudioTrackLabel = ""
            }
        }
        if (pendingVlcVideoTrackLabel.isNotBlank()) {
            val selected = match(C.TRACK_TYPE_VIDEO, pendingVlcVideoTrackLabel)
            if (selected != null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                builder.setOverrideForType(TrackSelectionOverride(selected.first.mediaTrackGroup, listOf(selected.second)))
                changed = true
                videoRestored = true
                pendingVlcVideoTrackLabel = ""
            }
        }
        if (pendingVlcSubtitleTrackStateKnown) {
            if (!pendingVlcSubtitleTrackEnabled) {
                builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                changed = true
                subtitleRestored = true
                pendingVlcSubtitleTrackStateKnown = false
                pendingVlcSubtitleTrackLabel = ""
            } else if (pendingVlcSubtitleTrackLabel.isBlank()) {
                // VLC did not expose a selected track label. Do not leave an
                // unresolvable subtitle request attached to a later title.
                pendingVlcSubtitleTrackStateKnown = false
            } else {
                val selected = match(C.TRACK_TYPE_TEXT, pendingVlcSubtitleTrackLabel)
                if (selected != null) {
                    builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    builder.setOverrideForType(TrackSelectionOverride(selected.first.mediaTrackGroup, listOf(selected.second)))
                    changed = true
                    subtitleRestored = true
                    pendingVlcSubtitleTrackStateKnown = false
                    pendingVlcSubtitleTrackLabel = ""
                }
            }
        }
        if (changed) active.trackSelectionParameters = builder.build()
        if (pendingVlcTrackRestoreAttempts >= 4) {
            // If the new stream has different language names, keep the engine's
            // automatic selection rather than leaking stale hints into a future item.
            pendingVlcAudioTrackLabel = ""
            pendingVlcVideoTrackLabel = ""
            pendingVlcSubtitleTrackLabel = ""
            pendingVlcSubtitleTrackStateKnown = false
        }
        if (pendingVlcAudioTrackLabel.isBlank() && pendingVlcVideoTrackLabel.isBlank() &&
            !pendingVlcSubtitleTrackStateKnown) {
            pendingVlcTrackHintsApplied = true
            PlaybackDiagnostics.record(
                this, "MEDIA3_TRACK_HANDOFF_RESTORED", playingSource?.type?.name.orEmpty(),
                playingEntry?.kind?.name.orEmpty(), active.currentPosition, active.bufferedPosition, 1, null,
                "audio=${if (audioRestored) "matched" else "default"} video=${if (videoRestored) "matched" else "default"} subtitle=${if (subtitleRestored) "restored" else "default"} attempts=$pendingVlcTrackRestoreAttempts"
            )
        }
    }

    /**
     * Internal compatibility path. Media3 uses ExoPlayer as its playback engine;
     * when its parser/decoder recovery is exhausted, this launches LibVLC without
     * exposing engine selection to the viewer.
     */
    private fun launchVlcFallback(
        failed: androidx.media3.exoplayer.ExoPlayer,
        listenerSource: Source,
        listenerItem: MediaEntry,
        kind: Kind,
        error: PlaybackException
    ) {
        if (player !== failed || isFinishing || isDestroyed) return
        // After changing channel in full screen the same player plays a new channel, but its
        // listeners still carry the first one: VLC opened with the old channel's name and history.
        val item = playingEntry?.takeIf { it.kind == listenerItem.kind } ?: listenerItem
        val source = playingSource?.takeIf { it.id == item.sourceId } ?: listenerSource
        val url = resolvedPlaybackUrl.takeIf { it.isNotBlank() }
        if (url == null) {
            message.text = "This stream couldn't be played. Try opening it again."
            message.visibility = View.VISIBLE
            return
        }
        if (!PlaybackBackendPolicy.canUseLibVlc(url, source.server)) {
            message.text = "This stream needs headers the other player can’t send."
            message.visibility = View.VISIBLE
            PlaybackDiagnostics.record(this, "VLC_FALLBACK_SKIPPED_HEADERS", source.type.name, kind.name,
                failed.currentPosition.coerceAtLeast(0L), 0L, 0, error,
                "reason=unsupported_custom_http_headers")
            return
        }
        val position = runCatching { failed.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        val speed = runCatching { failed.playbackParameters.speed }.getOrDefault(1.0f).coerceIn(0.5f, 2.0f)
        val savedSubtitle = if (downloadedSubtitleOverlay?.isActive == true) {
            runCatching { SubtitleMemory.get(this, source.id, item.uid) }.getOrNull()
        } else null
        launchVlcPlayer(source, item, kind, url, position, speed,
            savedSubtitle?.file?.takeIf { it.isFile }?.absolutePath.orEmpty(), error, failed)
    }

    /** Shared, credential-safe handoff for automatic compatibility fallback. */
    private fun launchVlcPlayer(
        source: Source,
        item: MediaEntry,
        kind: Kind,
        url: String,
        positionMs: Long,
        speed: Float,
        subtitlePath: String,
        error: PlaybackException? = null,
        failedPlayer: androidx.media3.exoplayer.ExoPlayer? = null
    ) {
        if (isFinishing || isDestroyed) return
        if (url.isBlank()) {
            message.text = "This stream couldn't be played. Try opening it again."
            message.visibility = View.VISIBLE
            return
        }
        val vlcIntent = buildVlcIntent(
            source, item, kind, url, positionMs, speed, subtitlePath,
            primaryAttempt = false, alternateUrls = liveCandidates
        )
        failedPlayer?.let { failed ->
            selectedMedia3TrackHint(failed, C.TRACK_TYPE_AUDIO)?.let { hint ->
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_AUDIO_TRACK_LANGUAGE, hint.first)
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_AUDIO_TRACK_LABEL, hint.second)
            }
            selectedMedia3TrackHint(failed, C.TRACK_TYPE_VIDEO)?.let { hint ->
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_VIDEO_TRACK_LANGUAGE, hint.first)
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_VIDEO_TRACK_LABEL, hint.second)
            }
            val hasSubtitleTracks = failed.currentTracks.groups.any { it.type == C.TRACK_TYPE_TEXT }
            if (subtitlePath.isBlank() && hasSubtitleTracks) {
                val selectedSubtitle = selectedMedia3TrackHint(failed, C.TRACK_TYPE_TEXT)
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_SUBTITLE_TRACK_STATE_KNOWN, true)
                vlcIntent.putExtra(VlcFallbackActivity.EXTRA_SUBTITLE_TRACK_ENABLED, selectedSubtitle != null)
                selectedSubtitle?.let { hint ->
                    vlcIntent.putExtra(VlcFallbackActivity.EXTRA_SUBTITLE_TRACK_LANGUAGE, hint.first)
                    vlcIntent.putExtra(VlcFallbackActivity.EXTRA_SUBTITLE_TRACK_LABEL, hint.second)
                }
            }
        }
        PlaybackDiagnostics.record(this, "VLC_FALLBACK_LAUNCH", source.type.name, kind.name,
            positionMs, 0L, 1, error, "engine=libvlc automatic=true")

        saveCurrentHistory()
        controlsHandler.removeCallbacks(progressTask)
        controlsHandler.removeCallbacks(hideControlsTask)
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.release()
        downloadedSubtitleOverlay = null
        playerView.player = null
        val active = player
        player = null
        backgroundServiceStarted = false
        if (active != null && PlayerBackgroundRuntime.player() === active) {
            // The service owns and releases the retained Media3 player.
            PlaybackKeepAliveService.stop(this)
        } else {
            PlaybackRecoveryManager.detach(active)
            runCatching { active?.release() }
            PlayerBackgroundRuntime.clearIf(active)
        }
        runCatching {
            startActivity(vlcIntent)
            finish()
        }.onFailure {
            PlaybackDiagnostics.record(this, "VLC_LAUNCH_FAILED", source.type.name,
                kind.name, positionMs, 0L, 1, null,
                "automatic=true failure=${it.javaClass.simpleName}")
            message.text = "Can’t play this stream."
            message.visibility = View.VISIBLE
        }
    }

    /** Rebuild a failed decoder session using the next ordered hardware/software candidate list. */
    private fun retryWithAlternateDecoder(
        failed: androidx.media3.exoplayer.ExoPlayer,
        source: Source,
        item: MediaEntry,
        kind: Kind
    ) {
        if (player !== failed || isFinishing || isDestroyed) return
        val resumePosition = runCatching { failed.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        val playWhenReady = failed.playWhenReady
        val speed = failed.playbackParameters.speed
        val tracks = failed.trackSelectionParameters
        if (resumePosition > 0L) saveCurrentHistory()
        message.text = "Adjusting playback…"
        message.visibility = View.VISIBLE
        // PlaybackRecoveryManager has already selected and persisted the next
        // decoder order (hardware_first, then software_first). The factory consumes
        // its one-shot pending marker; do not overwrite that decision here.
        // Stop the old foreground session before releasing its player. The retained
        // URL, offline cache identity and source record remain in Activity state.
        backgroundServiceStarted = false
        val retainedIsFailedPlayer = PlayerBackgroundRuntime.player() === failed
        if (retainedIsFailedPlayer) {
            PlaybackKeepAliveService.stop(this)
        } else {
            PlaybackRecoveryManager.detach(failed)
            runCatching { failed.release() }
        }
        playerView.player = null
        player = null
        lifecycleScope.launch {
            try {
                delay(180L)
                if (isFinishing || isDestroyed || playingSource?.id != source.id || playingEntry?.uid != item.uid) return@launch
                val backgroundAllowed = BackgroundPlaybackPreferences.enabled(this@MobilePlayerActivity, source.id, kind, item.categoryId)
                val replacement = IptvPlaybackFactory.create(
                    this@MobilePlayerActivity, source.id, kind == Kind.LIVE, source.allowInsecureHttp,
                    backgroundAllowed, offlineCacheId = activeOfflineCacheId.takeIf { it.isNotBlank() },
                    offlineFilePlayback = isOfflinePlayback && activeOfflineCacheId.isBlank()
                )
                player = replacement
                replacement.playbackParameters = PlaybackParameters(speed)
                replacement.trackSelectionParameters = tracks
                playerView.player = replacement
                PlaybackRecoveryManager.attach(this@MobilePlayerActivity, replacement, source, item,
                    resolvedPlaybackUrl, activeMimeType, isOfflinePlayback,
                    cacheBackedOffline = activeOfflineCacheId.isNotBlank(),
                    cacheKey = activeOfflineCacheKey)
                installPlayerListeners(replacement, source, item, kind)
                val url = resolvedPlaybackUrl.takeIf { it.isNotBlank() }
                    ?: error("The current playback URL is no longer available")
                replacement.setMediaItem(mediaItemForPlayback(
                    replacement, PlaylistUrls.parse(url).url, source.server, activeMimeType, activeOfflineCacheKey
                ), resumePosition)
                replacement.prepare()
                replacement.playWhenReady = playWhenReady
                PlayerBackgroundRuntime.keep(replacement, source, item, resolvedPlaybackUrl, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)
                if (backgroundAllowed) {
                    runCatching { PlaybackKeepAliveService.start(this@MobilePlayerActivity, replacement) }
                        .onSuccess { started ->
                            backgroundServiceStarted = started
                            if (!started) PlayerBackgroundRuntime.clearIf(replacement)
                        }
                }
                updateScreenOnForPlayback(replacement)
                PlaybackDiagnostics.record(this@MobilePlayerActivity, "DECODER_ALTERNATE_FALLBACK_STARTED",
                    source.type.name, kind.name, resumePosition, 0L, 2, null,
                    "decoderMode=${getSharedPreferences("native_tv_playback_network", MODE_PRIVATE).getString("decoder_mode_${source.id}", "unknown")}")
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                message.text = "This device can’t decode this video."
                message.visibility = View.VISIBLE
                PlaybackDiagnostics.record(this@MobilePlayerActivity, "DECODER_ALTERNATE_FALLBACK_FAILED",
                    source.type.name, kind.name, resumePosition, 0L, 2, null, failure.javaClass.simpleName)
            }
        }
    }

    private fun updateScreenOnForPlayback(active: androidx.media3.exoplayer.ExoPlayer) {
        // Never re-enable KEEP_SCREEN_ON from a late player callback after the
        // Activity has gone to the background or the player has been replaced.
        val shouldKeepAwake = playerActivityResumed && !isFinishing && player === active && active.playWhenReady &&
            (active.playbackState == Player.STATE_BUFFERING || active.playbackState == Player.STATE_READY)
        if (shouldKeepAwake) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun tryNextLiveFormat(): Boolean {
        val active = player ?: return false
        if (!isLivePlayback || playingSource?.let { XtreamM3uApiCapability.effectiveType(this, it, playingEntry) } != SourceType.XTREAM || liveCandidateIndex + 1 >= liveCandidates.size) return false
        val source = playingSource ?: return false
        val entry = playingEntry ?: return false
        liveCandidateIndex++
        resolvedPlaybackUrl = liveCandidates[liveCandidateIndex]
        PlayerBackgroundRuntime.updateResolvedUrl(active, resolvedPlaybackUrl)
        videoFrameRendered = false
        ++frameCheckGeneration
        message.text = "Trying the alternate Live TV format…"
        message.visibility = View.VISIBLE
        active.setMediaItem(mediaItemForPlayback(active, liveCandidates[liveCandidateIndex], source.server))
        active.prepare()
        active.playWhenReady = true
        scheduleVideoFrameCheck()
        return true
    }

    private var vodVlcAlreadyTried = false
    private var vodStartupGeneration = 0

    /**
     * Movies and episodes start in Media3. If no picture appears within 25 s (a stalled
     * server, or a file Media3 can't read and doesn't report), hand the title to LibVLC at
     * the same position, once. Paused or background sessions are left alone.
     */
    private fun scheduleVodStartupFallback(active: androidx.media3.exoplayer.ExoPlayer, source: Source, item: MediaEntry, kind: Kind) {
        val generation = ++vodStartupGeneration
        controlsHandler.postDelayed({
            if (generation != vodStartupGeneration || player !== active || videoFrameRendered || isFinishing || isDestroyed) return@postDelayed
            if (vodVlcAlreadyTried || isOfflinePlayback || !active.playWhenReady) return@postDelayed
            if (BackgroundPlaybackPreferences.enabled(this, source.id, kind, item.categoryId)) return@postDelayed
            vodVlcAlreadyTried = true
            val error = PlaybackException("No picture within 25 s", null, PlaybackException.ERROR_CODE_TIMEOUT)
            PlaybackDiagnostics.record(this, "MEDIA3_STARTUP_TIMEOUT", source.type.name, kind.name,
                active.currentPosition.coerceAtLeast(0L), active.bufferedPosition.coerceAtLeast(0L), 0, null,
                "state=${active.playbackState} nextEngine=libvlc")
            launchVlcFallback(active, source, item, kind, error)
        }, 25_000L)
    }

    private fun scheduleVideoFrameCheck() {
        val check = ++frameCheckGeneration
        controlsHandler.postDelayed({
            if (check != frameCheckGeneration || videoFrameRendered || isFinishing || isDestroyed) return@postDelayed
            val active = player ?: return@postDelayed
            val hasVideoTrack = active.currentTracks.groups.any { group ->
                group.type == C.TRACK_TYPE_VIDEO && (0 until group.length).any { group.isTrackSupported(it) }
            }
            val hasAudioTrack = active.currentTracks.groups.any { group ->
                group.type == C.TRACK_TYPE_AUDIO && (0 until group.length).any { group.isTrackSupported(it) }
            }
            // Do not switch audio-only radio streams. If no supported audio or
            // video track has appeared by the first-frame deadline, try the one
            // alternate Xtream transport rather than waiting indefinitely.
            if ((hasVideoTrack || (!hasAudioTrack && !active.isPlaying)) && tryNextLiveFormat()) return@postDelayed
        }, 11_000L)
    }

    private fun mediaItemForPlayback(
        active: androidx.media3.exoplayer.ExoPlayer, url: String, server: String,
        mimeTypeHint: String = "", offlineCacheKey: String = ""
    ): MediaItem {
        // Downloaded subtitles are rendered in a lightweight overlay. They must not be
        // attached to a new MediaItem because setMediaItem()/prepare() interrupts video.
        val base = IptvPlaybackFactory.mediaItem(active, url, server, mimeTypeHint, offlineCacheKey)
        val source = playingSource
        val entry = playingEntry
        return if (source != null && entry != null) base.buildUpon()
            .setMediaMetadata(PlaybackMediaMetadata.forEntry(source, entry))
            .build() else base
    }

    private data class PlayerPanelChoice(
        val title: String,
        val detail: String = "",
        val selected: Boolean = false,
        val trailingAction: (() -> Unit)? = null,
        val trailingDescription: String = "",
        val action: () -> Unit
    )

    /** Keep the same themed sheet above the IME for text entry on every backend. */
    private fun installPlayerSheetImeInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(playerRoot) { _, insets ->
            playerActionSheet.updateImeInset(insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            insets
        }
        ViewCompat.requestApplyInsets(playerRoot)
    }

    /** One reusable player sheet shared by both rendering backends. */
    private fun showSharedPlayerSheet(title: String, detail: String = ""): LinearLayout {
        closeLegacyPlayerPanels()
        controlsHandler.removeCallbacks(hideControlsTask)
        val body = playerActionSheet.show(title, detail)
        installPlayerSheetImeInsets()
        controlsHandler.removeCallbacks(hideControlsTask)
        setControlsVisible(true)
        return body
    }

    private fun closeLegacyPlayerPanels() {
        optionsPanel?.findFocus()?.let { focused ->
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
        ViewCompat.setOnApplyWindowInsetsListener(playerRoot, null)
        optionsPanel?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        optionsScrim?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        optionsPanel = null
        optionsScrim = null
    }

    /** Choice rows are rendered by the same panel used by LibVLC. */
    private fun showPlayerChoicePanel(title: String, detail: String, choices: List<PlayerPanelChoice>) {
        showSharedPlayerSheet(title, detail)
        playerActionSheet.addItems(choices.map { choice ->
            PlayerActionSheet.Item(
                title = choice.title,
                detail = choice.detail,
                selected = choice.selected,
                trailingAction = choice.trailingAction,
                trailingDescription = choice.trailingDescription,
                action = choice.action
            )
        })
    }

    private fun showSubtitleMenu() {
        val active = player
        if (active == null && !castOwnsPlayback) return
        val textGroups = active?.currentTracks?.groups?.filter { it.type == C.TRACK_TYPE_TEXT }.orEmpty()
        val providerTracks = textGroups.flatMap { group ->
            (0 until group.length).filter { index -> group.isTrackSupported(index) }.map { group to it }
        }
        val source = playingSource
        val item = playingEntry
        val saved = source?.let { src -> item?.let { SubtitleMemory.get(this, src.id, it.uid) } }
        val choices = mutableListOf<PlayerPanelChoice>()
        val downloadedShowing = if (castOwnsPlayback) castSubtitleWanted else downloadedSubtitleOverlay?.isActive == true
        val anySubtitleSelected = providerTracks.any { it.first.isTrackSelected(it.second) } || downloadedShowing
        choices += PlayerPanelChoice("OpenSubtitles", "Search online subtitles") {
            searchOpenSubtitles()
        }
        choices += PlayerPanelChoice("Choose subtitle file", "Import a subtitle from this device") {
            val currentSource = playingSource
            val currentItem = playingEntry
            if (currentSource == null || currentItem == null) {
                Toast.makeText(this, "No active title is available for subtitles.", Toast.LENGTH_SHORT).show()
            } else {
                pendingLocalSubtitleTarget = currentSource.id to currentItem.uid
                Pickers.launch(this, subtitleFilePicker, arrayOf("*/*"))
            }
        }
        choices += PlayerPanelChoice("Subtitles off", "Disable captions", !anySubtitleSelected) {
            setSubtitleTrack(null)
        }
        providerTracks.forEach { (group, track) ->
            val format = group.getTrackFormat(track)
            val language = format.language?.takeUnless { it == "und" } ?: "Unknown language"
            val label = format.label?.takeIf { it.isNotBlank() } ?: language
            choices += PlayerPanelChoice(label, "Streaming · $language", group.isTrackSelected(track)) {
                setSubtitleTrack(group to track)
            }
        }
        if (saved != null) {
            choices += PlayerPanelChoice(
                title = "Downloaded · ${saved.language.uppercase(java.util.Locale.ROOT)}",
                detail = if (castOwnsPlayback) "Saved on this device · select to show on the TV" else "Saved on this device · select to enable",
                selected = downloadedShowing,
                action = { enableDownloadedSubtitle(saved.file) },
                trailingAction = { removeDownloadedSubtitle() },
                trailingDescription = "Delete downloaded subtitle"
            )
        }
        // One entry for timing (sync), font size and colour, at the end.
        choices += PlayerPanelChoice("Subtitle settings", "Timing, font size and text colour") { showSubtitlePlayerSettings() }
        showPlayerChoicePanel("Subtitles", "Select a subtitle", choices)
    }

    /** Import a phone-picked text subtitle, copy it privately, and associate it with this title. */
    private fun importPhoneSubtitle(uri: Uri, sourceId: Long, itemUid: String) {
        val sourceAtPick = playingSource
        val itemAtPick = playingEntry
        if (sourceAtPick?.id != sourceId || itemAtPick?.uid != itemUid) {
            Toast.makeText(this, "The playing title changed. Choose the subtitle again for the current title.", Toast.LENGTH_LONG).show()
            return
        }
        val generation = ++downloadedSubtitleGeneration
        lifecycleScope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    SubtitleFileImporter.importUri(this@MobilePlayerActivity, uri, "${sourceId}_$itemUid")
                }
                if (generation != downloadedSubtitleGeneration || isFinishing || isDestroyed ||
                    playingSource?.id != sourceId || playingEntry?.uid != itemUid) return@launch
                withContext(Dispatchers.IO) {
                    SubtitleMemory.save(this@MobilePlayerActivity, sourceId, itemUid, imported.file, 0L, "local")
                }
                if (generation != downloadedSubtitleGeneration || isFinishing || isDestroyed ||
                    playingSource?.id != sourceId || playingEntry?.uid != itemUid) return@launch
                // Android's document picker can temporarily stop the player Activity.
                // startPlayback restores the same title/resume position; wait for that
                // restoration and attach the file to the new active session if needed.
                // Activity Result callbacks can arrive while this Activity is STARTED
                // but before RESUMED. Wait for RESUMED so the playback restoration is
                // complete before attaching the imported cues; otherwise the import can
                // race onResume() and the subtitle appears saved but not visible.
                if (castOwnsPlayback) {
                    sendSubtitleToCast()
                } else lifecycle.whenResumed {
                    if (player == null) {
                        if (playbackStartJob?.isActive != true) startPlayback()
                        playbackStartJob?.join()
                    }
                    if (player != null && playerActivityResumed &&
                        playingSource?.id == sourceId && playingEntry?.uid == itemUid) {
                        enableDownloadedSubtitle(imported.file)
                    }
                }
                PlaybackDiagnostics.record(this@MobilePlayerActivity, "LOCAL_SUBTITLE_IMPORTED",
                    sourceAtPick.type.name, itemAtPick.kind.name,
                    runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L),
                    runCatching { player?.bufferedPosition ?: 0L }.getOrDefault(0L), 0, null,
                    "format=${imported.extension} cueCount=${imported.cueCount}")
                Toast.makeText(this@MobilePlayerActivity,
                    "${imported.extension.uppercase(java.util.Locale.ROOT)} subtitle saved for this title",
                    Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                if (generation == downloadedSubtitleGeneration) {
                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "LOCAL_SUBTITLE_IMPORT_FAILED",
                        sourceAtPick.type.name, itemAtPick.kind.name,
                        runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L),
                        runCatching { player?.bufferedPosition ?: 0L }.getOrDefault(0L),
                        0, null, "errorType=${error.javaClass.simpleName}")
                    Toast.makeText(this@MobilePlayerActivity,
                        UserError.text(error, "Could not load the selected subtitle file."), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun removeDownloadedSubtitle() {
        playerView.subtitleView?.visibility = View.VISIBLE
        val source = playingSource ?: return
        val item = playingEntry ?: return
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.hide()
        lifecycleScope.launch {
            val removed = withContext(Dispatchers.IO) {
                com.techgorb.iptv.nativeapp.data.AutoSubtitles.declined(this@MobilePlayerActivity, source.id, item.uid)
                SubtitleMemory.remove(this@MobilePlayerActivity, source.id, item.uid)
            }
            Toast.makeText(this@MobilePlayerActivity,
                if (removed) "Downloaded subtitle deleted" else "Downloaded subtitle entry removed",
                Toast.LENGTH_SHORT).show()
        }
    }

    private fun setSubtitleTrack(selection: Pair<androidx.media3.common.Tracks.Group, Int>?) {
        if (castOwnsPlayback) {
            if (selection == null) {
                castSubtitleWanted = false
                controlsHandler.removeCallbacks(castSubtitleSender)
                castController?.applySubtitle(null)
            }
            return
        }
        val active = player ?: return
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.hide()
        playerView.subtitleView?.visibility = View.VISIBLE
        val builder = active.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (selection == null) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            rememberTitleSubtitle(null, off = true)
            rememberSeriesTrack(C.TRACK_TYPE_TEXT, null)
        } else {
            val (group, track) = selection
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(track)))
            val language = group.getTrackFormat(track).language
            rememberTitleSubtitle(language, off = false)
            rememberSeriesTrack(C.TRACK_TYPE_TEXT, language ?: "und")
        }
        active.trackSelectionParameters = builder.build()
    }

    /** This title's subtitle choice, so leaving and resuming (or coming back to it later) keeps it. */
    private fun rememberTitleSubtitle(language: String?, off: Boolean, downloaded: Boolean = false) {
        val src = playingSource ?: return
        val item = playingEntry ?: return
        if (isLivePlayback) return
        val lang = language?.takeUnless { it.isBlank() || it == "und" }
        val label = when { off -> ""; downloaded -> "downloaded"; lang != null -> "lang:$lang"; else -> "any" }
        SeriesTrackMemory.setTitleSubtitle(this, src.id, item.uid, label, off)
    }

    private var syncPill: SubtitleSyncPill? = null

    /** Floating − / + pill over the video; playback continues while adjusting. */
    private fun showSubtitleSyncFloater() {
        if (::playerActionSheet.isInitialized) runCatching { playerActionSheet.dismiss() }
        val pill = syncPill ?: SubtitleSyncPill(playerRoot,
            currentMs = {
                val src = playingSource; val it = playingEntry
                if (src != null && it != null) SubtitleMemory.get(this, src.id, it.uid)?.offsetMs ?: 0L else 0L
            },
            adjust = { delta ->
                val src = playingSource; val it = playingEntry
                if (src == null || it == null || SubtitleMemory.get(this, src.id, it.uid) == null) null
                else { adjustSubtitleOffset(delta); SubtitleMemory.get(this, src.id, it.uid)?.offsetMs ?: 0L }
            },
            playback = object : SubtitleSyncPill.Playback {
                override fun isPlaying() = player?.isPlaying == true
                override fun toggle() { player?.let { if (it.isPlaying) it.pause() else it.play() } }
                override fun seekBy(ms: Long) { player?.let { it.seekTo((it.currentPosition + ms).coerceAtLeast(0L)) } }
            }).also { syncPill = it }
        val src = playingSource; val it = playingEntry
        if (src == null || it == null || SubtitleMemory.get(this, src.id, it.uid) == null) {
            Toast.makeText(this, "Timing works on downloaded subtitles. Select Subtitles → Search online.", Toast.LENGTH_LONG).show()
            return
        }
        pill.show()
    }

    /** Player-side subtitle controls; preferences also apply to the next title. */
    private fun showSubtitlePlayerSettings() {
        val current = SubtitleAppearanceSettings.load(this)
        val source = playingSource
        val item = playingEntry
        val saved = if (source != null && item != null) SubtitleMemory.get(this, source.id, item.uid) else null
        val offset = saved?.offsetMs ?: 0L
        showSharedPlayerSheet("Subtitle settings", "Changes are saved for future playback too")
        playerActionSheet.addItems(listOf(
            PlayerActionSheet.Item("Font size · ${current.fontSizeSp.toInt()} sp", "Choose caption size", action = {
                showSubtitleFontSizes()
            }),
            PlayerActionSheet.Item("Text colour", SubtitleAppearanceSettings.textColors.firstOrNull { it.second == current.textColor }?.first ?: "White", action = {
                showSubtitleTextColors()
            }),
            PlayerActionSheet.Item("Subtitle sync · ${if (offset >= 0) "+" else ""}${offset} ms",
                if (saved != null) "Opens a small − / + control over the video" else "Download a subtitle to adjust timing",
                action = { showSubtitleSyncFloater() }),
            PlayerActionSheet.Item("Reset subtitle appearance", "White text · 18 sp · transparent background", action = {
                val defaults = SubtitleAppearance()
                SubtitleAppearanceSettings.save(this, defaults)
                applySubtitleAppearanceNow()
                showSubtitlePlayerSettings()
            })
        ))
    }

    private fun showSubtitleFontSizes() {
        val current = SubtitleAppearanceSettings.load(this)
        showSharedPlayerSheet("Subtitle font size", "Choose a readable caption size")
        playerActionSheet.addItems(SubtitleAppearanceSettings.fontSizesSp.map { size ->
            PlayerActionSheet.Item("${size.toInt()} sp", selected = current.fontSizeSp == size, action = {
                SubtitleAppearanceSettings.save(this, current.copy(fontSizeSp = size))
                applySubtitleAppearanceNow()
                showSubtitlePlayerSettings()
            })
        })
    }

    private fun showSubtitleTextColors() {
        val current = SubtitleAppearanceSettings.load(this)
        showSharedPlayerSheet("Subtitle text colour", "Choose caption text colour")
        playerActionSheet.addItems(SubtitleAppearanceSettings.textColors.map { (label, color) ->
            PlayerActionSheet.Item(label, selected = current.textColor == color, action = {
                SubtitleAppearanceSettings.save(this, current.copy(textColor = color))
                applySubtitleAppearanceNow()
                showSubtitlePlayerSettings()
            })
        })
    }

    private fun applySubtitleAppearanceNow() {
        SubtitleAppearanceSettings.applyTo(playerView.subtitleView, SubtitleAppearanceSettings.load(this))
        downloadedSubtitleOverlay?.refreshAppearance()
        playerView.subtitleView?.invalidate()
    }

    private fun adjustSubtitleOffset(deltaMs: Long) {
        val source = playingSource ?: return
        val item = playingEntry ?: return
        val saved = SubtitleMemory.get(this, source.id, item.uid) ?: return
        val next = (saved.offsetMs + deltaMs).coerceIn(-300_000L, 300_000L)
        SubtitleMemory.setOffset(this, source.id, item.uid, next)
        if (castOwnsPlayback) {
            // Each change reloads the TV's stream, so send once the taps have stopped.
            controlsHandler.removeCallbacks(castSubtitleSender)
            controlsHandler.postDelayed(castSubtitleSender, 1500L)
            return
        }
        enableDownloadedSubtitle(saved.file)
    }

    /** Loads and enables the downloaded caption overlay without touching the video MediaItem. */
    private fun enableDownloadedSubtitle(original: java.io.File) {
        if (castOwnsPlayback) { sendSubtitleToCast(); return }
        val active = player ?: return
        val source = playingSource ?: return
        val item = playingEntry ?: return
        val generation = ++downloadedSubtitleGeneration
        rememberTitleSubtitle(null, off = false, downloaded = true)
        lifecycleScope.launch {
            try {
                val cues = withContext(Dispatchers.IO) {
                    val saved = SubtitleMemory.get(this@MobilePlayerActivity, source.id, item.uid)
                    val file = saved?.file ?: original
                    DownloadedSubtitleParser.parse(file, saved?.offsetMs ?: 0L)
                }
                if (generation != downloadedSubtitleGeneration || isFinishing || isDestroyed) return@launch
                // A subtitle is an independent timed-text overlay. Never replace the
                // current MediaItem, call prepare(), or alter ExoPlayer track selection
                // when a downloaded subtitle is attached. Those operations can cause
                // Media3 to rebuild renderers and destabilize active video decoding.
                if (player !== active || playingSource?.id != source.id || playingEntry?.uid != item.uid) return@launch
                // Do not touch PlayerView's embedded SubtitleView or Media3 track
                // selection here. The downloaded caption is rendered only by the
                // separate TextView overlay. This keeps subtitle activation completely
                // outside the video renderer/codec lifecycle.
                val overlay = downloadedSubtitleOverlay ?: if (playerActivityResumed) {
                    DownloadedSubtitleOverlay(this@MobilePlayerActivity, videoHost) { player }
                        .also { downloadedSubtitleOverlay = it }
                } else null
                val shown = overlay?.show(cues) == true
                if (shown) PlaybackDiagnostics.record(this@MobilePlayerActivity, "DOWNLOADED_SUBTITLE_OVERLAY_ENABLED",
                    source.type.name, item.kind.name, active.currentPosition, active.bufferedPosition, 0, null,
                    "cueCount=${cues.size}")
                if (!shown) {
                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "DOWNLOADED_SUBTITLE_OVERLAY_EMPTY",
                        source.type.name, item.kind.name, runCatching { active.currentPosition }.getOrDefault(0L), 0L)
                    Toast.makeText(this@MobilePlayerActivity, "The downloaded subtitle has no readable captions.", Toast.LENGTH_LONG).show()
                }
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                PlaybackDiagnostics.record(this@MobilePlayerActivity, "DOWNLOADED_SUBTITLE_ACTIVATION_FAILED",
                    source.type.name, item.kind.name, runCatching { active.currentPosition }.getOrDefault(0L), 0L,
                    0, null, "errorType=${error.javaClass.simpleName}")
                if (generation == downloadedSubtitleGeneration) {
                    downloadedSubtitleOverlay?.hide()
                    Toast.makeText(this@MobilePlayerActivity,
                        UserError.text(error, "Could not open the downloaded subtitle"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun searchOpenSubtitles() {
        lifecycleScope.launch {
            val configured = withContext(Dispatchers.IO) {
                OpenSubtitlesClient.enabled(this@MobilePlayerActivity) &&
                    OpenSubtitlesClient.apiKey(this@MobilePlayerActivity).isNotBlank()
            }
            if (isFinishing || isDestroyed) return@launch
            if (configured) showSubtitleSearchPanel() else showSubtitleApiKeyPanel()
        }
    }

    private fun showSubtitleApiKeyPanel() {
        closePlaybackOptionsPanel()
        closeSubtitleSearchPanel()
        val panel = showSharedPlayerSheet("OpenSubtitles", "API key")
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
                    OpenSubtitlesClient.saveAndEnableApiKey(this@MobilePlayerActivity, key)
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
                    status.text = "Couldn’t save the key."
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

    private fun episodeNumbersFromTitle(value: String): Pair<Int?, Int?>? {
        fun boundary(index: Int): Boolean = index < 0 || index >= value.length || !value[index].isLetterOrDigit()
        fun readDigits(start: Int, maxDigits: Int = 3): Pair<Int, Int>? {
            if (start !in value.indices || !value[start].isDigit()) return null
            var end = start
            while (end < value.length && value[end].isDigit() && end - start < maxDigits) end++
            return value.substring(start, end).toIntOrNull()?.let { it to end }
        }
        for (index in value.indices) {
            if (index > 0 && !boundary(index - 1)) continue
            // S07E01 (with optional whitespace around E).
            if (value[index].equals('S', true)) {
                val season = readDigits(index + 1, 2)
                if (season != null) {
                    var cursor = season.second
                    while (cursor < value.length && value[cursor].isWhitespace()) cursor++
                    if (cursor < value.length && value[cursor].equals('E', true)) {
                        cursor++
                        while (cursor < value.length && value[cursor].isWhitespace()) cursor++
                        val episode = readDigits(cursor, 3)
                        if (episode != null && boundary(episode.second)) return season.first to episode.first
                    }
                }
            }
            // 1x02.
            if (value[index].isDigit()) {
                val season = readDigits(index, 2)
                if (season != null && season.second < value.length &&
                    value[season.second].equals('x', true)) {
                    val episode = readDigits(season.second + 1, 3)
                    if (episode != null && boundary(episode.second)) return season.first to episode.first
                }
            }
            // Season 1 Episode 2 / Season 1 Ep 2.
            if (value.regionMatches(index, "season", 0, 6, true) && boundary(index + 6)) {
                var cursor = index + 6
                while (cursor < value.length && (value[cursor].isWhitespace() || value[cursor] == '#')) cursor++
                val season = readDigits(cursor, 2)
                if (season != null) {
                    cursor = season.second
                    while (cursor < value.length && value[cursor].isWhitespace()) cursor++
                    val episodeWord = when {
                        value.regionMatches(cursor, "episode", 0, 7, true) -> cursor + 7
                        value.regionMatches(cursor, "ep", 0, 2, true) -> cursor + 2
                        else -> -1
                    }
                    if (episodeWord >= 0) {
                        cursor = episodeWord
                        while (cursor < value.length && (value[cursor].isWhitespace() || value[cursor] == '#')) cursor++
                        val episode = readDigits(cursor, 3)
                        if (episode != null && boundary(episode.second)) return season.first to episode.first
                    }
                }
            }
        }
        return null
    }

    /** OpenSubtitles search uses the common player sheet for both playback engines. */
    private fun showSubtitleSearchPanel() {
        if (::playerActionSheet.isInitialized && playerActionSheet.isShowing) {
            // A subtitle menu may already be open. Rebuild it as the search panel.
            playerActionSheet.dismiss()
        }
        val sourceAtSearch = playingSource ?: return
        val itemAtSearch = playingEntry ?: return
        val sourceIdAtSearch = sourceAtSearch.id
        val itemUidAtSearch = itemAtSearch.uid
        val titleAtSearch = itemAtSearch.name
        val panel = showSharedPlayerSheet("OpenSubtitles", "Search and download subtitles")
        val hint = com.techgorb.iptv.nativeapp.data.SubtitleSearchHint.forItem(db, itemAtSearch)
        val isEpisodeSearch = itemAtSearch.kind == Kind.SERIES
        val query = MobileUi.input(this, if (isEpisodeSearch) "Series name" else "Movie title").apply {
            setText(hint.query)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val language = MobileUi.input(this, "Language code").apply {
            setText(PlaybackPreferences.subtitleLanguage(this@MobilePlayerActivity).ifBlank { OpenSubtitlesClient.defaultLanguages() })
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val resultStatus = MobileUi.text(this, "Search by title", 10.5f).apply {
            setTextColor(MobileUi.MUTED)
            maxLines = 2
        }
        val searchButton = MobileUi.primaryButton(this, "Search") { }
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                searchButton.performClick()
                true
            } else false
        }
        language.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                searchButton.performClick()
                true
            } else false
        }
        val resultsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(query, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        // Episodes: season and episode numbers, filled in from the provider's details.
        fun numberInput(label: String, value: Int?) = MobileUi.input(this, label).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine(true)
            value?.let { setText(it.toString()) }
            imeOptions = EditorInfo.IME_ACTION_NEXT or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        val seasonInput = if (isEpisodeSearch) numberInput("Season", hint.season) else null
        val episodeInput = if (isEpisodeSearch) numberInput("Episode", hint.episode) else null
        if (seasonInput != null && episodeInput != null) {
            val numbers = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            numbers.addView(seasonInput, LinearLayout.LayoutParams(0, dp(46), 1f))
            numbers.addView(episodeInput, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(8) })
            panel.addView(numbers, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        }
        panel.addView(language, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(7) })
        panel.addView(searchButton, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
        panel.addView(resultStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        playerActionSheet.addCustom(resultsList, 3)

        searchButton.setOnClickListener {
            val term = query.text.toString().trim()
            val lang = language.text.toString().trim().lowercase(java.util.Locale.ROOT).ifBlank { "en" }
            if (term.isBlank()) {
                query.error = "Enter a title"
                return@setOnClickListener
            }
            searchButton.isEnabled = false
            searchButton.text = "Searching…"
            resultStatus.text = "Searching…"
            resultsList.removeAllViews()
            lifecycleScope.launch {
                try {
                    val titleNumbers = if (isEpisodeSearch) episodeNumbersFromTitle(titleAtSearch) else null
                    val seasonNumber = seasonInput?.text?.toString()?.trim()?.toIntOrNull() ?: titleNumbers?.first
                    val episodeNumber = episodeInput?.text?.toString()?.trim()?.toIntOrNull() ?: titleNumbers?.second
                    val results = withContext(Dispatchers.IO) {
                        OpenSubtitlesClient.search(
                            this@MobilePlayerActivity, term, lang,
                            isEpisode = isEpisodeSearch,
                            seasonNumber = seasonNumber,
                            episodeNumber = episodeNumber,
                            year = hint.year.takeIf { term.equals(hint.query, ignoreCase = true) }
                        )
                    }
                    if (isFinishing || isDestroyed) return@launch
                    resultStatus.text = if (results.isEmpty()) "No matching subtitles found" else "${results.size} results"
                    results.forEach { result ->
                        val row = LinearLayout(this@MobilePlayerActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            setPadding(dp(10), dp(9), dp(8), dp(9))
                            background = chromeBackground(MobileUi.PANEL_ALT)
                        }
                        val resultDetails = LinearLayout(this@MobilePlayerActivity).apply { orientation = LinearLayout.VERTICAL }
                        resultDetails.addView(MobileUi.text(this@MobilePlayerActivity, result.release, 12f, true).apply {
                            setTextColor(MobileUi.TEXT)
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        resultDetails.addView(MobileUi.text(this@MobilePlayerActivity,
                            "${result.language.uppercase(java.util.Locale.ROOT)} · ${result.downloads} downloads", 10f).apply {
                            setTextColor(MobileUi.MUTED)
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
                        row.addView(resultDetails, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                        val downloadButton = MobileUi.button(this@MobilePlayerActivity, "↓") { }
                        downloadButton.textSize = 18f
                        downloadButton.contentDescription = "Download subtitle: ${result.release}"
                        downloadButton.setOnClickListener {
                            downloadButton.isEnabled = false
                            downloadButton.text = "…"
                            lifecycleScope.launch {
                                try {
                                    val playerAtDownloadStart = player
                                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "SUBTITLE_DOWNLOAD_STARTED",
                                        playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                                        runCatching { playerAtDownloadStart?.currentPosition ?: 0L }.getOrDefault(0L),
                                        runCatching { playerAtDownloadStart?.bufferedPosition ?: 0L }.getOrDefault(0L),
                                        0, null, "downloadStartedDuringPlayback=${playerAtDownloadStart?.isPlaying == true}")
                                    val downloaded = withContext(Dispatchers.IO) {
                                        val savedFile = OpenSubtitlesClient.download(this@MobilePlayerActivity, result.fileId,
                                            "${sourceIdAtSearch}_$itemUidAtSearch")
                                        try {
                                            val parsedCues = DownloadedSubtitleParser.parse(savedFile, 0L)
                                            require(parsedCues.isNotEmpty()) { "The downloaded subtitle contains no readable captions." }
                                            SubtitleMemory.save(this@MobilePlayerActivity, sourceIdAtSearch, itemUidAtSearch,
                                                savedFile, 0L, result.language)
                                            savedFile to parsedCues
                                        } catch (failure: Throwable) {
                                            savedFile.delete()
                                            throw failure
                                        }
                                    }
                                    if (!isFinishing && !isDestroyed && playerActivityResumed &&
                                        player === playerAtDownloadStart && playingSource?.id == sourceIdAtSearch &&
                                        playingEntry?.uid == itemUidAtSearch) {
                                        enableDownloadedSubtitle(downloaded.first)
                                        PlaybackDiagnostics.record(this@MobilePlayerActivity, "SUBTITLE_DOWNLOAD_ACTIVATION_REQUESTED",
                                            playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                                            runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L),
                                            runCatching { player?.bufferedPosition ?: 0L }.getOrDefault(0L),
                                            0, null, "cueCount=${downloaded.second.size} samePlayer=${player === playerAtDownloadStart}")
                                    } else {
                                        PlaybackDiagnostics.record(this@MobilePlayerActivity, "SUBTITLE_DOWNLOAD_SAVED_IN_BACKGROUND",
                                            playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                                            runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L), 0L,
                                            0, null, "cueCount=${downloaded.second.size}")
                                    }
                                    closeSubtitleSearchPanel()
                                    Toast.makeText(this@MobilePlayerActivity, "Subtitle saved for this title", Toast.LENGTH_LONG).show()
                                } catch (error: Exception) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    val safeError = OpenSubtitlesClient.safeDiagnosticMessage(error)
                                    val safeTrace = OpenSubtitlesClient.safeDiagnosticTrace(error)
                                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "SUBTITLE_DOWNLOAD_FAILED",
                                        playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                                        runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L),
                                        runCatching { player?.bufferedPosition ?: 0L }.getOrDefault(0L),
                                        0, null, "errorType=${error.javaClass.simpleName} detail=$safeError trace=$safeTrace")
                                    downloadButton.isEnabled = true
                                    downloadButton.text = "↓"
                                    Toast.makeText(this@MobilePlayerActivity, safeError.ifBlank { "Subtitle download failed" }, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        row.addView(downloadButton, LinearLayout.LayoutParams(dp(44), dp(44)))
                        resultsList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    }
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    val safeError = OpenSubtitlesClient.safeDiagnosticMessage(error)
                    val safeTrace = OpenSubtitlesClient.safeDiagnosticTrace(error)
                    PlaybackDiagnostics.record(this@MobilePlayerActivity, "SUBTITLE_SEARCH_FAILED",
                        playingSource?.type?.name.orEmpty(), playingEntry?.kind?.name.orEmpty(),
                        runCatching { player?.currentPosition ?: 0L }.getOrDefault(0L),
                        runCatching { player?.bufferedPosition ?: 0L }.getOrDefault(0L),
                        0, null, "errorType=${error.javaClass.simpleName} detail=$safeError trace=$safeTrace")
                    resultStatus.text = safeError.ifBlank { "Subtitle search failed" }
                } finally {
                    if (!isFinishing && !isDestroyed && playerActionSheet.isShowing) {
                        searchButton.isEnabled = true
                        searchButton.text = "Search"
                    }
                }
            }
        }
    }

    private fun closeSubtitleSearchPanel() {
        if (::playerActionSheet.isInitialized && playerActionSheet.isShowing) playerActionSheet.dismiss()
    }

    /** The video the saved speed was chosen for ("source:uid"). */
    private var speedItemKey = ""

    private fun playbackSpeedLabel(): String {
        val speed = player?.playbackParameters?.speed ?: 1.0f
        return if (speed == 1.0f) "Normal · 1×" else "${speed}×"
    }

    private fun showPlaybackSpeedChoices() {
        val active = player ?: return
        val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val current = active.playbackParameters.speed
        val choices = speeds.map { speed ->
            val label = if (speed == 1.0f) "Normal · 1×" else "${speed}×"
            PlayerPanelChoice(label, if (speed < 1f) "Slower playback" else if (speed > 1f) "Faster playback" else "Original speed",
                kotlin.math.abs(current - speed) < 0.01f) {
                active.playbackParameters = PlaybackParameters(speed)
                getSharedPreferences("mobile_player", MODE_PRIVATE).edit().putFloat("playback_speed", speed).putString("playback_speed_item", speedItemKey).apply()
                Toast.makeText(this, "Playback speed · $label", Toast.LENGTH_SHORT).show()
            }
        }
        showPlayerChoicePanel("Playback speed", "Choose a speed for video playback", choices)
    }

    /** Same audio/subtitle language for every episode of this series. */
    private fun rememberSeriesTrack(type: Int, language: String?) {
        val src = playingSource ?: return
        val item = playingEntry ?: return
        if (item.kind != Kind.SERIES || item.parentId.isBlank()) return
        val lang = language?.takeUnless { it.isBlank() || it == "und" }
        when (type) {
            C.TRACK_TYPE_AUDIO -> lang?.let { SeriesTrackMemory.setAudio(this, src.id, item.parentId, "lang:$it") }
            C.TRACK_TYPE_TEXT -> if (lang == null) SeriesTrackMemory.setSubtitle(this, src.id, item.parentId, "", language == null)
                else SeriesTrackMemory.setSubtitle(this, src.id, item.parentId, "lang:$lang", false)
        }
    }

    private fun showTrackChoices(type: Int, anchor: View) {
        val active = player ?: return
        val selectable = active.currentTracks.groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        val title = when (type) {
            C.TRACK_TYPE_VIDEO -> "Quality"
            C.TRACK_TYPE_AUDIO -> "Audio"
            else -> "Playback tracks"
        }
        val automatic = when (type) {
            C.TRACK_TYPE_VIDEO -> "Automatic quality"
            C.TRACK_TYPE_TEXT -> "Subtitles off"
            else -> "Automatic audio"
        }
        val choices = mutableListOf<PlayerPanelChoice>()
        val parameters = active.trackSelectionParameters
        val hasOverride = selectable.any { (group, _) -> parameters.overrides.containsKey(group.mediaTrackGroup) }
        val typeDisabled = parameters.disabledTrackTypes.contains(type)
        choices += PlayerPanelChoice(automatic, "Let the player choose the best available track", !hasOverride && !typeDisabled) {
            val builder = active.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
            builder.setTrackTypeDisabled(type, type == C.TRACK_TYPE_TEXT)
            active.trackSelectionParameters = builder.build()
            rememberSeriesTrack(type, null)
            if (type == C.TRACK_TYPE_TEXT) rememberTitleSubtitle(null, off = true)
        }
        selectable.forEach { (group, track) ->
            val format = group.getTrackFormat(track)
            val language = format.language?.takeUnless { it == "und" } ?: "Unknown language"
            val label = format.label?.takeIf { it.isNotBlank() } ?: language
            val description = if (type == C.TRACK_TYPE_VIDEO) {
                val size = if (format.height > 0) "${format.height}p" else "Video track"
                val bitrate = if (format.bitrate > 0) " · ${format.bitrate / 1000} kbps" else ""
                size + bitrate
            } else "$language${if (format.channelCount > 0) " · ${format.channelCount} channels" else ""}"
            choices += PlayerPanelChoice(label, description, group.isTrackSelected(track)) {
                val builder = active.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
                builder.setTrackTypeDisabled(type, false)
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(track)))
                active.trackSelectionParameters = builder.build()
                rememberSeriesTrack(type, format.language)
                if (type == C.TRACK_TYPE_TEXT) rememberTitleSubtitle(format.language, off = false)
            }
        }
        if (selectable.isEmpty()) {
            choices += PlayerPanelChoice("No alternatives available", "This stream exposes only one track") { }
        }
        showPlayerChoicePanel(title, "Choose an available stream track", choices)
    }

    /**
     * On-screen previous / next episode and the episode list: plays [target]
     * here, or on the TV while casting, resuming where it was left.
     */
    private fun playEpisode(target: MediaEntry) {
        val source = playingSource ?: return
        if (target.uid == playingEntry?.uid) return
        saveCurrentHistory()
        Toast.makeText(this, target.name, Toast.LENGTH_SHORT).show()
        intent.putExtra("sourceId", source.id)
        intent.putExtra("kind", Kind.SERIES.name)
        intent.putExtra("itemId", target.uid)
        intent.putExtra("title", target.name)
        intent.putExtra("categoryId", target.categoryId)
        intent.putExtra("parentId", target.parentId)
        intent.removeExtra("startFromBeginning")
        AutoNextEpisodeGuard.activate(source.id, target.uid)
        castOwnsPlayback = false   // a live cast session sends it straight to the TV
        // Played from this entry, as VLC does: Stalker episodes fetched from the portal are often
        // not in the saved library, and looking them up again failed ("Media item not found").
        pendingEpisodeEntry = target
        playbackStartJob?.cancel()
        startPlayback()
    }
    private var pendingEpisodeEntry: MediaEntry? = null

    private var episodeLookupRunning = false

    /** Previous (-1) or next (+1) episode from the on-screen buttons. */
    private fun stepEpisode(direction: Int) {
        val source = playingSource ?: return
        val current = playingEntry ?: return
        if (isLivePlayback || current.kind != Kind.SERIES || current.parentId.isBlank() || episodeLookupRunning) return
        episodeLookupRunning = true
        lifecycleScope.launch {
            try {
                val target = if (direction > 0) AutoNextEpisodeResolver.findNext(db, source, current)
                    else EpisodeNavigator.previous(db, source, current)
                if (playingEntry?.uid != current.uid || isFinishing || isDestroyed) return@launch
                if (target == null) {
                    Toast.makeText(this@MobilePlayerActivity,
                        if (direction > 0) "No next episode found" else "This is the first episode", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                playEpisode(target)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(this@MobilePlayerActivity, "Couldn't find the episode", Toast.LENGTH_SHORT).show()
            } finally {
                episodeLookupRunning = false
            }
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

    /** Season and episode list inside the player. */
    /** TV, series: the row of episodes under the buttons (Down, or the Episodes button). */
    private fun openEpisodeRail(): Boolean {
        val s = playingSource; val e = playingEntry
        if (s == null || e == null || e.kind != Kind.SERIES || e.parentId.isBlank()) return false
        if (!controlsVisible) showPlayerControls()
        episodeRail.show(db, s, e) { target -> setControlsVisible(false); playEpisode(target) }
        return true
    }

    private fun showEpisodeList(seasonOverride: EpisodeNavigator.SeasonRef? = null, pageOverride: Int? = null) {
        val source = playingSource ?: return
        val current = playingEntry ?: return
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return
        showSharedPlayerSheet("Episodes", "Loading…")
        lifecycleScope.launch {
            try {
                val seasons = EpisodeNavigator.seasons(db, source, current)
                val season = seasonOverride ?: EpisodeNavigator.seasonOf(current, seasons) ?: seasons.firstOrNull()
                val episodes = if (season == null) emptyList() else EpisodeNavigator.episodes(db, source, current, season)
                if (isFinishing || isDestroyed || !playerActionSheet.isShowing || playingEntry?.uid != current.uid) return@launch
                showSharedPlayerSheet("Episodes", season?.label ?: "No episode list from the provider")
                val items = mutableListOf<PlayerActionSheet.Item>()
                if (seasons.size > 1) items += PlayerActionSheet.Item("Change season", "${seasons.size} seasons") {
                    showSharedPlayerSheet("Choose a season")
                    playerActionSheet.addItems(seasons.map { ref ->
                        PlayerActionSheet.Item(ref.label, selected = ref.number == season?.number) { showEpisodeList(ref) }
                    })
                }
                // Long seasons (daily shows): 100 at a time, opening on the playing episode's block.
                val start = (pageOverride ?: EpisodeNavigator.pageStart(episodes, current.uid)).coerceIn(0, maxOf(0, episodes.size - 1))
                val page = episodes.subList(minOf(start, episodes.size), minOf(start + EpisodeNavigator.PAGE, episodes.size))
                if (episodes.size > EpisodeNavigator.PAGE) items += PlayerActionSheet.Item("Choose episodes",
                    "Showing ${page.firstOrNull()?.episode ?: 0}–${page.lastOrNull()?.episode ?: 0} of ${episodes.size}") {
                    showSharedPlayerSheet("Choose episodes")
                    playerActionSheet.addItems((episodes.indices step EpisodeNavigator.PAGE).map { from ->
                        val to = minOf(from + EpisodeNavigator.PAGE, episodes.size) - 1
                        PlayerActionSheet.Item("Episodes ${episodes[from].episode}–${episodes[to].episode}", selected = from == start) { showEpisodeList(season, from) }
                    })
                }
                val watchedKeys = runCatching { WatchedMarks.all(this@MobilePlayerActivity) }.getOrDefault(emptySet())
                items += page.map { ep ->
                    val watched = "${source.id}:${ep.entry.uid}" in watchedKeys
                    PlayerActionSheet.Item(ep.entry.name, listOfNotNull("Episode ${ep.episode}", "Watched".takeIf { watched }).joinToString(" · "),
                        selected = ep.entry.uid == current.uid) {
                        playerActionSheet.dismiss()
                        playEpisode(ep.entry)
                    }
                }
                if (items.isEmpty()) items += PlayerActionSheet.Item("No episodes found", "The provider returned no episode list") { }
                playerActionSheet.addItems(items)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!isFinishing && !isDestroyed) showSharedPlayerSheet("Episodes", "Couldn't load the episode list")
            }
        }
    }

    /** Live: the channels of this category (with numbers); choosing one tunes it here. */
    private fun showChannelList(categoryOverride: String? = null) {
        val source = playingSource ?: return
        val current = playingEntry ?: return
        val categoryId = if (intent.hasExtra("categoryId")) intent.getStringExtra("categoryId")?.takeIf { it.isNotBlank() }
            else current.categoryId.takeIf { it.isNotBlank() }
        LiveChannelPanel.show(this, playerActionSheet, { t, d -> showSharedPlayerSheet(t, d) }, db, source, current.uid, categoryId) { channel, chosenCategory ->
            // Zapping (Up/Down) now follows the category chosen here.
            intent.putExtra("categoryId", chosenCategory.orEmpty())
            if (channel.uid != playingEntry?.uid && !switchingLiveChannel) {
                switchingLiveChannel = true
                lifecycleScope.launch {
                    try { tuneLive(source, channel); announceChannel(source, channel) }
                    catch (error: Exception) {
                        if (error is kotlinx.coroutines.CancellationException) throw error
                        Toast.makeText(this@MobilePlayerActivity, UserError.text(error, "Could not switch channel"), Toast.LENGTH_LONG).show()
                    } finally { switchingLiveChannel = false }
                }
            }
        }
    }

    private val liveInfoTask = object : Runnable {
        override fun run() { refreshLiveInfo(); controlsHandler.postDelayed(this, 60_000L) }
    }
    private var liveInfoStarted = false

    /** Live: the guide's now / next programme under the channel name. */
    private fun refreshLiveInfo() {
        if (!::playerChrome.isInitialized) return
        if (!isLivePlayback) { playerChrome.setInfo(""); return }
        if (!liveInfoStarted) { liveInfoStarted = true; controlsHandler.postDelayed(liveInfoTask, 60_000L) }
        val source = playingSource ?: return
        val channel = playingEntry ?: return
        lifecycleScope.launch {
            val text = runCatching { EpisodeNavigator.nowNextText(EpisodeNavigator.nowNext(db, source, channel), this@MobilePlayerActivity) }.getOrDefault("")
            if (!isFinishing && !isDestroyed && playingEntry?.uid == channel.uid) playerChrome.setInfo(text)
        }
    }

    /** Live: type a channel number (your own numbers, else the position in this category). */
    private fun showChannelNumberPad() {
        val body = showSharedPlayerSheet("Go to channel", "Your channel numbers, or the position in this category")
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

    /** Tunes channel [number]: the user's own channel numbers first, else the position in this category. */
    private fun goToChannelNumber(number: Int, onMissing: () -> Unit) {
        val source = playingSource ?: return
        val categoryId = if (intent.hasExtra("categoryId")) intent.getStringExtra("categoryId")?.takeIf { it.isNotBlank() }
            else playingEntry?.categoryId?.takeIf { it.isNotBlank() }
        lifecycleScope.launch {
            // The number shown in the Live list (its order), else the category's A–Z order.
            val target = LivePreviewHandoff.channelOrder.getOrNull(number - 1)
                ?: EpisodeNavigator.channelByNumber(this@MobilePlayerActivity, db, source, categoryId, number)
            val targetSource = if (target != null && target.sourceId != source.id)
                withContext(Dispatchers.IO) { db.source(target.sourceId) } ?: source else source
            if (isFinishing || isDestroyed) return@launch
            if (target == null) { onMissing(); return@launch }
            runCatching { playerActionSheet.dismiss() }
            if (target.uid == playingEntry?.uid || switchingLiveChannel) return@launch
            switchingLiveChannel = true
            try { tuneLive(targetSource, target); announceChannel(targetSource, target) }
            catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Toast.makeText(this@MobilePlayerActivity, UserError.text(error, "Could not switch channel"), Toast.LENGTH_LONG).show()
            } finally { switchingLiveChannel = false }
        }
    }

    /** TV: the channel banner (number, name, Now / Next) after a channel change. */
    private val zapBanner by lazy { ZapBanner(this) }

    private fun announceChannel(source: Source, channel: MediaEntry) {
        if (!TvFocus.isTv(this) || castOwnsPlayback) return
        zapBanner.show(channel.name, null, "")
        lifecycleScope.launch {
            // Channel number = place in this category's list (1, 2, 3 … from the top).
            val number = withContext(Dispatchers.IO) { runCatching { db.livePosition(source.id, (if (intent.hasExtra("categoryId")) intent.getStringExtra("categoryId") else channel.categoryId)?.takeIf { it.isNotBlank() }, channel.uid) }.getOrNull() }
            if (number != null && !isFinishing && !isDestroyed) zapBanner.show(channel.name, number, "")
            val text = runCatching { EpisodeNavigator.nowNextText(EpisodeNavigator.nowNext(db, source, channel), this@MobilePlayerActivity) }.getOrDefault("")
            if (!isFinishing && !isDestroyed) zapBanner.update(channel.name, text)
        }
    }

    /** Remote number keys (Live TV). */
    private val channelDigits by lazy {
        ChannelDigitEntry(this) { number -> goToChannelNumber(number) { Toast.makeText(this, "No channel $number", Toast.LENGTH_SHORT).show() } }
    }

    private fun switchLiveChannel(direction: Int) {
        if (!isLivePlayback || switchingLiveChannel) return
        val source = playingSource ?: return
        val current = playingEntry ?: return
        switchingLiveChannel = true
        previousChannelButton?.isEnabled = false
        nextChannelButton?.isEnabled = false
        if (!TvFocus.isTv(this)) Toast.makeText(this, "Switching channel…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                // An empty category extra means All channels. A named category
                // keeps navigation within that category, falling back only when
                // there is no different channel in that category.
                val categoryId = if (intent.hasExtra("categoryId"))
                    intent.getStringExtra("categoryId")?.takeIf { it.isNotBlank() }
                else current.categoryId.takeIf { it.isNotBlank() }
                var next = withContext(Dispatchers.IO) {
                    db.mediaNeighbor(source.id, Kind.LIVE, current.uid, categoryId, direction)
                }
                if (next?.uid == current.uid) next = null
                if (next == null && categoryId != null) {
                    next = withContext(Dispatchers.IO) {
                        db.mediaNeighbor(source.id, Kind.LIVE, current.uid, null, direction)
                    }?.takeIf { it.uid != current.uid }
                }
                val nextItem = next ?: error("No other live channels are indexed for this source")
                tuneLive(source, nextItem)
                announceChannel(source, nextItem)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                Toast.makeText(this@MobilePlayerActivity, UserError.text(error, "Could not switch channel"), Toast.LENGTH_LONG).show()
            } finally {
                switchingLiveChannel = false
                previousChannelButton?.isEnabled = true
                nextChannelButton?.isEnabled = true
            }
        }
    }

    /**
     * Plays [nextItem] from [source] in place of the current live channel, on this
     * device or on the TV when casting. Used by channel up/down and by automatic
     * backup switching (which may move to another source).
     */
    private suspend fun tuneLive(source: Source, nextItem: MediaEntry) {
        val url = withContext(Dispatchers.IO) {
            SourceMediaResolver.resolve(this@MobilePlayerActivity, source, nextItem)
        }
        if (url.isBlank()) error("This channel has no playable URL")
        val playbackUrl = PlaylistUrls.parse(url).url
        if (playbackUrl.startsWith("http://", true) && !source.allowInsecureHttp)
            error("This source returned HTTP. Approve unencrypted HTTP in source settings first.")
        if (castOwnsPlayback) {
            saveCurrentHistory()
            val payload = AureaCastPayloadFactory.fromSource(source, nextItem, url)
            val directUrl = AureaCastPayloadFactory.publicDefaultReceiverUrl(payload)
            castController?.subtitle = null
            castController?.load(nextItem.name, true, payload.optString("contentType"), 0L, payload, directUrl,
                relayRawUrl = url, relaySourceId = source.id, relayKind = nextItem.kind.name, relayUid = nextItem.uid) { success, reason ->
                if (success) {
                    playingSource = source
                    playingEntry = nextItem
                    PlayerBackgroundRuntime.lastLiveChannel = nextItem
                    intent.putExtra("itemId", nextItem.id)
                        .putExtra("title", nextItem.name)
                        .putExtra("categoryId", nextItem.categoryId)
                        .putExtra("parentId", nextItem.parentId)
                    titleView.text = nextItem.name
                    refreshLiveInfo()
                    lastCastPositionMs = 0L
                    resolvedPlaybackUrl = url
                    message.text = "Playing on TV"
                    updateTimeline()
                } else {
                    Toast.makeText(this@MobilePlayerActivity, reason ?: "Could not change TV channel", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        val active = player ?: return
        saveCurrentHistory()
        // Reset per-channel transport state. Without this, the next
        // channel can inherit the previous channel's candidate URLs and
        // first-frame flag, causing fallback against the wrong stream.
        liveCandidates = LiveStreamPolicy.candidates(XtreamM3uApiCapability.effectiveType(this@MobilePlayerActivity, source, nextItem), nextItem, url)
        liveCandidateIndex = 0
        liveUnsupportedVideoHandled = false
        videoFrameRendered = false
        ++frameCheckGeneration
        playingSource = source
        playingEntry = nextItem
        // Live TV reads this when it comes back (before this screen's onStop runs).
        PlayerBackgroundRuntime.lastLiveChannel = nextItem
        active.setMediaItem(mediaItemForPlayback(active, liveCandidates.firstOrNull() ?: url, source.server), 0L)
        active.prepare()
        active.playWhenReady = if (castLocalRestorePending) castResumeAfterReturn else true
        if (castLocalRestorePending) castLocalRestorePending = false
        if (isLivePlayback && liveCandidates.size > 1) scheduleVideoFrameCheck()
        titleView.text = nextItem.name
        refreshLiveInfo()
        intent.putExtra("itemId", nextItem.uid)
    }

    override fun onDestroy() {
        orientationWatcher?.disable()
        controlsHandler.removeCallbacks(liveInfoTask)
        super.onDestroy()
    }

    private fun remotePlayPause(play: Boolean?) {
        if (castOwnsPlayback) castController?.let { if (play == null || play != it.isPlaying()) it.togglePlayback() }
        else player?.let { active -> val wantPlay = play ?: !active.isPlaying; if (wantPlay) active.play() else active.pause() }
        updateTransportState()
        if (TvFocus.isTv(this) && !controlsVisible && !castOwnsPlayback) player?.let { active ->
            val duration = active.duration.takeIf { it > 0L && it != C.TIME_UNSET && !isLivePlayback } ?: 0L
            tvSeekOsd.showPlayState(active.playWhenReady, active.currentPosition, duration)
        } else showPlayerControls()
    }

    /** Remote Next / Previous: channel for live, episode (or 30 s skip) otherwise. */
    private fun remoteNext(direction: Int) {
        val entry = playingEntry
        when {
            isLivePlayback -> switchLiveChannel(direction)
            entry?.kind == Kind.SERIES && entry.parentId.isNotBlank() -> stepEpisode(direction)
            else -> seekBy(direction * 30_000L)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> { remotePlayPause(null); return true }
            KeyEvent.KEYCODE_SPACE -> if (currentFocus !is android.widget.EditText) { remotePlayPause(null); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { remotePlayPause(true); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { remotePlayPause(false); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> { remoteSeek(false, event); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> { remoteSeek(true, event); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> { remoteNext(1); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> { remoteNext(-1); return true }
            KeyEvent.KEYCODE_MEDIA_STOP -> { finish(); return true }
        }
        // With the controls hidden, the D-pad works like a TV: up/down change channel,
        // left/right seek, OK shows the controls. With controls shown it moves focus.
        if (!controlsVisible && TvFocus.isTv(this)) when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> if (isLivePlayback) { switchLiveChannel(1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isLivePlayback) { switchLiveChannel(-1); return true }
                // Series, watching: Down brings up the row of episodes.
                else if (event?.repeatCount == 0 && openEpisodeRail()) return true
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val back = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                if (!isLivePlayback) remoteSeek(!back, event)
                else if (back) showChannelList()   // Live: Left opens the channel list
                else { val s = playingSource; val e = playingEntry; if (s != null && e != null) announceChannel(s, e) }   // Right: what's on
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> { showPlayerControls(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // Hidden controls may still hold focus; route the D-pad to the TV-style keys first.
    /** Remote ⏪ ⏩ / Left / Right: 10 s a press, faster while held (TV); one seek when let go. */
    private fun remoteSeek(forward: Boolean, event: KeyEvent?) {
        if (!TvFocus.isTv(this) || castOwnsPlayback || isLivePlayback) { seekBy(if (forward) 10_000L else -10_000L); return }
        if (!remoteSeeker.step(forward, event?.repeatCount ?: 0)) seekBy(if (forward) 10_000L else -10_000L)
    }

    private val remoteSeeker by lazy {
        RemoteSeeker(
            position = { player?.currentPosition ?: 0L },
            duration = { player?.let(::playbackDuration)?.takeIf { it > 0L && it != C.TIME_UNSET } ?: 0L },
            seekTo = { target -> player?.seekTo(target); userSeeking = false; updateTimeline(); if (controlsVisible) scheduleControlsHide() },
            preview = { delta, target, total ->
                if (!controlsVisible) tvSeekOsd.showSeek(delta, target, total)
                else {
                    // On the controls: the bar and the time move with the button.
                    userSeeking = true
                    controlsHandler.removeCallbacks(hideControlsTask)
                    if (::seekBar.isInitialized) seekBar.progress = PlaybackTimelinePolicy.progressPermille(target, total) ?: seekBar.progress
                    if (::elapsedView.isInitialized) elapsedView.text = formatTime(target)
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
        if (event.action == KeyEvent.ACTION_DOWN && controlsVisible) scheduleControlsHide()
        // TV remote number keys change channel (OK confirms, Back cancels while digits show).
        if (event.action == KeyEvent.ACTION_DOWN && isLivePlayback && TvFocus.isTv(this) && currentFocus !is android.widget.EditText &&
            (channelDigits.digitOf(event.keyCode) != null || channelDigits.active) && channelDigits.onKey(event.keyCode)) return true
        // TV, series: Down from the buttons opens the row of episodes.
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && TvFocus.isTv(this) &&
            controlsVisible && !isLivePlayback && focusOnControlRow() && !(::playerActionSheet.isInitialized && playerActionSheet.isShowing)) {
            if (openEpisodeRail()) return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && handlesRemoteKeysItself() && event.keyCode in PLAYER_DPAD_KEYS &&   // not while a panel is open
            onKeyDown(event.keyCode, event)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun accountPlaybackBytes(
        meter: UsageLedger,
        sourceId: Long,
        activity: UsageActivity,
        bytes: Long
    ) {
        if (bytes <= 0L) return
        val crossed = meter.recordBytes(sourceId, activity, bytes)
        crossed.groupBy { it.percent }.toSortedMap().forEach { (percent, alerts) ->
            val windows = alerts.map { it.period.label.lowercase() }.distinct().joinToString(", ")
            Toast.makeText(
                this,
                "${activity.label} reached $percent% of its $windows data limit(s). Playback continues.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun saveCurrentHistory() {
        val source = playingSource ?: return
        val item = playingEntry ?: return
        val active = player
        if (active == null && !castOwnsPlayback) return
        val position = if (castOwnsPlayback) (castController?.positionMs() ?: lastCastPositionMs).coerceAtLeast(0L)
            else runCatching { active?.currentPosition?.coerceAtLeast(0L) ?: 0L }.getOrDefault(0L)
        val duration = if (castOwnsPlayback) castController?.durationMs()?.coerceAtLeast(0L) ?: 0L else runCatching {
            active?.let(::playbackDuration)?.takeIf { it > 0L && it != androidx.media3.common.C.TIME_UNSET } ?: 0L
        }.getOrDefault(0L)
        WatchHistory.save(this, WatchHistory.Entry(
            sourceId = source.id, id = item.uid, kind = item.kind.name, title = item.name,
            position = position, duration = duration, watchedAt = System.currentTimeMillis(),
            categoryId = item.categoryId, parentId = item.parentId
        ), legacyId = item.id)
    }

    /** YouTube-style picture-in-picture when the user presses Home during playback. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (TvFocus.isTv(this)) return   // TV: pressing Home stops playback (no picture-in-picture)
        if (android.os.Build.VERSION.SDK_INT < 26 || castOwnsPlayback) return
        if (!com.techgorb.iptv.nativeapp.data.FeaturePreferences.pictureInPicture(this)) return
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        if (!(player?.isPlaying == true)) return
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

    /** Leaving for the Live TV screen: hand the channel back now. The Live screen starts again
     *  before this screen's onStop, saw no channel and tuned it a second time (a second
     *  connection to the provider, and this player was left stopped but never released). */
    override fun onPause() {
        super.onPause()
        val active = player ?: return
        val source = playingSource ?: return
        val item = playingEntry ?: return
        if (isFinishing && isLivePlayback && !castOwnsPlayback && item.kind == Kind.LIVE &&
            intent.getBooleanExtra(EXTRA_FROM_LIVE_PREVIEW, false) &&
            runCatching { active.playbackState != Player.STATE_ENDED && active.playbackState != Player.STATE_IDLE }.getOrDefault(false)) {
            PlayerBackgroundRuntime.lastLiveChannel = item
            PlayerBackgroundRuntime.keep(active, source, item, resolvedPlaybackUrl, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)
        }
    }

    override fun onStop() {
        com.techgorb.iptv.nativeapp.data.PlaybackActivity.leave()
        castController?.detach()
        playerActivityResumed = false
        PlayerBackgroundRuntime.setPlayerUiVisible(false)
        closeSubtitleSearchPanel()
        closePlaybackOptionsPanel()
        controlsHandler.removeCallbacks(hideControlsTask)
        controlsHandler.removeCallbacks(progressTask)
        controlsHandler.removeCallbacks(hideGestureHint)
        controlsHandler.removeCallbacks(recheckHideTask)
        downloadedSubtitleGeneration++
        downloadedSubtitleOverlay?.release()
        downloadedSubtitleOverlay = null
        ++frameCheckGeneration
        val active = player
        val source = playingSource
        val item = playingEntry
        if (active != null && source != null && item != null) saveCurrentHistory()
        if (isLivePlayback && item != null && item.kind == Kind.LIVE) PlayerBackgroundRuntime.lastLiveChannel = item
        if (active != null) {
            PlaybackRecoveryManager.setStuckPictureHandler(active, null)
            usageAnalyticsListener?.let(active::removeAnalyticsListener)
            playbackUiListener?.let(active::removeListener)
            videoSizeUiListener?.let(active::removeListener)
        }
        usageAnalyticsListener = null
        playbackUiListener = null
        videoSizeUiListener = null
        playerView.player = null
        val keepInBackground = !castOwnsPlayback && active != null && source != null && item != null &&
            BackgroundPlaybackPreferences.enabled(this, source.id, item.kind, item.categoryId) && backgroundServiceStarted &&
            runCatching {
                active.currentMediaItem != null && active.playbackState != Player.STATE_ENDED
            }.getOrDefault(false)
        // Back to the Live TV screen it came from: hand the playing channel back to its preview
        // (Live TV is already showing again) instead of stopping it and re-tuning the first channel.
        val handBack = !keepInBackground && isFinishing && isLivePlayback && !castOwnsPlayback &&
            active != null && source != null && item != null && intent.getBooleanExtra(EXTRA_FROM_LIVE_PREVIEW, false) &&
            runCatching { active.playbackState != Player.STATE_ENDED && active.playbackState != Player.STATE_IDLE }.getOrDefault(false)
        if (handBack) {
            PlayerBackgroundRuntime.keep(active!!, source!!, item!!, resolvedPlaybackUrl, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)
        } else if (keepInBackground) {
            // The service was already promoted to foreground while this Activity
            // was visible. Retain the player even during BUFFERING; isPlaying can
            // briefly be false during normal network/decode transitions.
            PlayerBackgroundRuntime.keep(active!!, source!!, item!!, resolvedPlaybackUrl, activeMimeType, activeOfflineCacheKey, isOfflinePlayback, activeOfflineCacheId)
        } else {
            if (active != null && PlayerBackgroundRuntime.player() === active) PlaybackKeepAliveService.stop(this)
            else {
                PlaybackRecoveryManager.detach(active)
                active?.release()
            }
            PlayerBackgroundRuntime.clearIf(active)
            backgroundServiceStarted = false
        }
        player = null
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }
}

private val PLAYER_DPAD_KEYS = setOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT,
    android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)
