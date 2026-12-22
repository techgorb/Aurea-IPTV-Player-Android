package com.techgorb.iptv.nativeapp.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One Media3 session owner shared by the player, the playback notification, the lock
 * screen and Bluetooth / headset media keys. (Nothing is browsable: Android Auto removed.)
 */
@UnstableApi
@OptIn(UnstableApi::class)
class PlaybackKeepAliveService : MediaLibraryService() {
    private var mediaSession: MediaLibrarySession? = null
    private var observedPlayer: Player? = null
    private var playerListener: Player.Listener? = null
    private var foregroundStarted = false
    private var fallbackPlayer: ExoPlayer? = null
    private var liveSkipInFlight = false
    private val recoveryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recoveryInFlightFor: ExoPlayer? = null

    /** Notification / lock-screen buttons: -10 s and +10 s (custom actions). */
    private val seekBack10 = androidx.media3.session.SessionCommand(CMD_BACK_10, android.os.Bundle.EMPTY)
    private val seekForward10 = androidx.media3.session.SessionCommand(CMD_FWD_10, android.os.Bundle.EMPTY)
    private val controlButtons: List<androidx.media3.session.CommandButton> by lazy {
        listOf(
            androidx.media3.session.CommandButton.Builder()
                .setDisplayName("Back 10 seconds").setIconResId(R.drawable.ic_ui_rewind10)
                .setSessionCommand(seekBack10).build(),
            androidx.media3.session.CommandButton.Builder()
                .setDisplayName("Forward 10 seconds").setIconResId(R.drawable.ic_ui_forward10)
                .setSessionCommand(seekForward10).build()
        )
    }

    /**
     * Downloads pause while background / mini-player playback runs and come back
     * once the user pauses or stops it. Buffering keeps them paused (playWhenReady
     * stays true), so a slow stream isn't made worse by a download restarting.
     */
    private fun updateDownloadGate(player: Player) {
        val wantsToPlay = runCatching {
            player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE
        }.getOrDefault(false)
        if (wantsToPlay) com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.acquire(this, "keepalive-service")
        else com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.release(this, "keepalive-service", PAUSED_RESUME_DELAY_MS)
    }

    private fun seekBy10(forward: Boolean) {
        val player = mediaSession?.player ?: return
        if (!player.isCurrentMediaItemSeekable) return
        val duration = player.duration
        val target = player.currentPosition + if (forward) 10_000L else -10_000L
        player.seekTo(if (duration > 0L) target.coerceIn(0L, duration) else target.coerceAtLeast(0L))
    }

    private val libraryCallback = object : MediaLibrarySession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(seekBack10).add(seekForward10).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setCustomLayout(controlButtons)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: androidx.media3.session.SessionCommand,
            args: android.os.Bundle
        ): ListenableFuture<androidx.media3.session.SessionResult> {
            when (customCommand.customAction) {
                CMD_BACK_10 -> seekBy10(false)
                CMD_FWD_10 -> seekBy10(true)
            }
            return Futures.immediateFuture(androidx.media3.session.SessionResult(androidx.media3.session.SessionResult.RESULT_SUCCESS))
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    override fun onCreate() {
        super.onCreate()
        // Background playback still uses the provider connection.
        com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.acquire(this, "keepalive-service")
        createChannel()
        val activePlayer = PlayerBackgroundRuntime.player()
        if (activePlayer != null) {
            attachSession(activePlayer)
        } else {
            // Started before the player exists (e.g. after process recovery): an idle
            // player keeps the session valid until the real one is attached.
            val idle = ExoPlayer.Builder(applicationContext).build()
            fallbackPlayer = idle
            attachSession(idle)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // MediaSessionService marks this @CallSuper: its implementation handles
        // ACTION_MEDIA_BUTTON and restores a session after process recovery.
        val mediaServiceStartResult = super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_PAUSE -> PlayerBackgroundRuntime.player()?.pause()
            ACTION_PLAY -> PlayerBackgroundRuntime.play()
            ACTION_REFRESH -> Unit
            ACTION_STOP -> {
                val owner = observedPlayer
                if (owner != null) stopIfOwnerStillCurrent(owner)
                else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            Intent.ACTION_MEDIA_BUTTON -> return mediaServiceStartResult
            null -> Unit // Initial service start or MediaSessionService crash recovery.
            else -> return mediaServiceStartResult
        }
        val player = PlayerBackgroundRuntime.player()
        if (player != null) {
            attachSession(player)
            updateSessionAndNotification()
        }
        // start() uses startForegroundService: Android kills the app unless startForeground()
        // follows within seconds, even if playback ended or was released meanwhile (leaving the
        // player quickly, switching channels). Always honour that, then stop if nothing plays.
        if (intent != null && intent.action == null && !foregroundStarted) {
            startForegroundPlaceholder()
            if (PlayerBackgroundRuntime.snapshot()?.player == null) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        // Keep MediaSessionService's sticky recovery result on an ordinary/null
        // start, but use a non-sticky result for our one-shot transport actions.
        return if (intent?.action == null) mediaServiceStartResult else START_NOT_STICKY
    }

    private fun createChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "AUREA playback", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Playback controls for content playing in the background"
                    setShowBadge(false)
                }
            )
        }
    }

    /**
     * Attach the existing process-wide ExoPlayer without creating duplicate
     * sessions. MediaSession.setPlayer requires the same application Looper;
     * every AUREA player is created on the main thread.
     */
    private fun attachSession(player: Player) {
        if (observedPlayer === player && mediaSession != null) return
        playerListener?.let { listener -> observedPlayer?.removeListener(listener) }
        val wrapped = RemoteCommandPlayer(player)
        val existingSession = mediaSession
        if (existingSession == null) {
            mediaSession = MediaLibrarySession.Builder(this, wrapped, libraryCallback)
                .setId("aurea-live-media")
                .setCustomLayout(controlButtons)
                .build()
        } else {
            existingSession.setPlayer(wrapped)
        }
        observedPlayer = player
        fallbackPlayer?.takeIf { it !== player }?.let { idle ->
            fallbackPlayer = null
            runCatching { idle.release() }
        }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updateDownloadGate(player)
                if (playbackState == Player.STATE_ENDED) {
                    val active = PlayerBackgroundRuntime.snapshot()
                    // This service is the single auto-next owner whenever attached,
                    // including while the phone Activity is visible. The Activity's
                    // listener defers to this owner to prevent duplicate transitions.
                    if (active?.player === player) {
                        if (active.kind == Kind.SERIES) maybeAutoPlayNextEpisode(active.player, active)
                        else if (!PlayerBackgroundRuntime.isPlayerUiVisible()) stopIfOwnerStillCurrent(player)
                        else updateSessionAndNotification()
                    } else updateSessionAndNotification()
                } else updateSessionAndNotification()
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) = updateSessionAndNotification()
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = updateSessionAndNotification()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                updateDownloadGate(player)
                updateSessionAndNotification()
            }
            override fun onPlayerError(error: PlaybackException) {
                val failed = player as? ExoPlayer ?: return updateSessionAndNotification()
                val requestWasConsumedHere = PlaybackRecoveryManager.takeSoftwareFallbackRequest(failed)
                val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === failed }
                    ?: return updateSessionAndNotification()
                val pendingPreference = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
                    .getBoolean("decoder_mode_pending_${active.source.id}", false)
                if (requestWasConsumedHere || pendingPreference) retryBackgroundMedia3Decoder(failed)
                else updateSessionAndNotification()
            }
        }
        playerListener = listener
        player.addListener(listener)
        updateDownloadGate(player)
        mediaSession?.setSessionActivity(
            PendingIntent.getActivity(
                this, REQUEST_OPEN_PLAYER, playerActivityIntent(),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
    }

    /**
     * Keeps series playback advancing after the phone Activity is stopped.
     * The shared one-shot guard prevents duplicate transitions when both the
     * foreground Activity and this service observed STATE_ENDED.
     */
    private fun maybeAutoPlayNextEpisode(
        endedPlayer: ExoPlayer,
        endedSession: PlayerBackgroundRuntime.Snapshot
    ) {
        if (endedSession.kind != Kind.SERIES || endedSession.item.parentId.isBlank() ||
            !PlaybackPreferences.autoNextEpisode(this)) {
            stopEndedBackgroundSession(endedPlayer, endedSession)
            return
        }
        if (!AutoNextEpisodeGuard.claim(endedSession.source.id, endedSession.item.uid)) return
        recoveryScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    val database = CatalogDatabase(applicationContext)
                    try {
                        AutoNextEpisodeResolver.findNext(database, endedSession.source, endedSession.item)
                    } finally {
                        database.close()
                    }
                }
                if (next == null) {
                    stopEndedBackgroundSession(endedPlayer, endedSession)
                    return@launch
                }
                val active = PlayerBackgroundRuntime.snapshot()?.takeIf {
                    it.player === endedPlayer && it.source.id == endedSession.source.id &&
                        it.item.uid == endedSession.item.uid && it.player.playbackState == Player.STATE_ENDED
                } ?: return@launch
                if (!BackgroundPlaybackPreferences.enabled(
                        this@PlaybackKeepAliveService, active.source.id, Kind.SERIES, next.categoryId
                    )) {
                    stopEndedBackgroundSession(endedPlayer, endedSession)
                    return@launch
                }
                val rawUrl = withContext(Dispatchers.IO) {
                    SourceMediaResolver.resolve(applicationContext, active.source, next)
                }
                require(rawUrl.isNotBlank()) { "Provider returned no URL for the next episode" }
                val streamUrl = PlaylistUrls.parse(rawUrl).url
                require(!streamUrl.startsWith("http://", true) || active.source.allowInsecureHttp) {
                    "The next episode returned HTTP but this source does not allow unencrypted connections"
                }
                val latest = PlayerBackgroundRuntime.snapshot()?.takeIf {
                    it.player === endedPlayer && it.item.uid == endedSession.item.uid &&
                        it.player.playbackState == Player.STATE_ENDED
                } ?: return@launch
                PlayerBackgroundRuntime.updateItem(endedPlayer, latest.source, next, rawUrl)
                AutoNextEpisodeGuard.activate(latest.source.id, next.uid)
                PlaybackRecoveryManager.updateItem(endedPlayer, next, rawUrl)
                val mediaItem = IptvPlaybackFactory.mediaItem(
                    endedPlayer, streamUrl, latest.source.server, next.extension
                ).buildUpon().setMediaMetadata(PlaybackMediaMetadata.forEntry(latest.source, next)).build()
                endedPlayer.setMediaItem(mediaItem, 0L)
                endedPlayer.prepare()
                endedPlayer.playWhenReady = true
                updateSessionAndNotification()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                PlaybackDiagnostics.record(
                    this@PlaybackKeepAliveService, "BACKGROUND_AUTO_NEXT_EPISODE_FAILED",
                    endedSession.source.type.name, endedSession.kind.name,
                    endedPlayer.currentPosition.coerceAtLeast(0L), 0L, 1, failure,
                    "series=${endedSession.item.parentId.take(48)}"
                )
                stopEndedBackgroundSession(endedPlayer, endedSession)
            }
        }
    }

    private fun stopEndedBackgroundSession(
        endedPlayer: ExoPlayer,
        endedSession: PlayerBackgroundRuntime.Snapshot
    ) {
        val current = PlayerBackgroundRuntime.snapshot()
        if (!PlayerBackgroundRuntime.isPlayerUiVisible() && current?.player === endedPlayer &&
            current.item.uid == endedSession.item.uid && endedPlayer.playbackState == Player.STATE_ENDED) {
            stopIfOwnerStillCurrent(endedPlayer)
        }
    }

    /** Bluetooth / headset / notification next & previous switch Live channel, not video time. */
    private inner class RemoteCommandPlayer(private val delegate: Player) : ForwardingPlayer(delegate) {
        override fun getAvailableCommands(): Player.Commands {
            val commands = super.getAvailableCommands().buildUpon()
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === delegate }
            if (active?.kind == Kind.LIVE) {
                commands.add(Player.COMMAND_SEEK_TO_NEXT)
                commands.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                commands.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                commands.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                commands.remove(Player.COMMAND_SEEK_FORWARD)
                commands.remove(Player.COMMAND_SEEK_BACK)
            } else if (active != null && delegate.isCurrentMediaItemSeekable && delegate.duration > 0L) {
                commands.add(Player.COMMAND_SEEK_FORWARD)
                commands.add(Player.COMMAND_SEEK_BACK)
            } else {
                commands.remove(Player.COMMAND_SEEK_FORWARD)
                commands.remove(Player.COMMAND_SEEK_BACK)
            }
            return commands.build()
        }

        override fun seekToNext() {
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === delegate }
            if (active?.kind == Kind.LIVE) requestLiveChannelStep(1) else super.seekToNext()
        }
        override fun seekToPrevious() {
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === delegate }
            if (active?.kind == Kind.LIVE) requestLiveChannelStep(-1) else super.seekToPrevious()
        }
        override fun seekToNextMediaItem() = seekToNext()
        override fun seekToPreviousMediaItem() = seekToPrevious()
        override fun seekForward() {
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === delegate }
            if (active?.kind != Kind.LIVE && delegate.isCurrentMediaItemSeekable) super.seekForward()
        }
        override fun seekBack() {
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === delegate }
            if (active?.kind != Kind.LIVE && delegate.isCurrentMediaItemSeekable) super.seekBack()
        }
    }

    private fun requestLiveChannelStep(direction: Int) {
        if (liveSkipInFlight || direction == 0) return
        val initial = PlayerBackgroundRuntime.snapshot() ?: return
        if (initial.kind != Kind.LIVE) return
        liveSkipInFlight = true
        recoveryScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    val db = CatalogDatabase(applicationContext)
                    try {
                        db.mediaNeighbor(initial.source.id, Kind.LIVE, initial.item.uid, initial.item.categoryId, direction)
                    } finally { db.close() }
                } ?: return@launch
                if (!BackgroundPlaybackPreferences.enabled(this@PlaybackKeepAliveService,
                        initial.source.id, Kind.LIVE, next.categoryId)) return@launch
                val url = withContext(Dispatchers.IO) { resolveLiveUrl(initial.source, next) }
                if (url.isBlank()) return@launch
                val streamUrl = PlaylistUrls.parse(url).url
                if (streamUrl.startsWith("http://", true) && !initial.source.allowInsecureHttp) return@launch
                val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === initial.player } ?: return@launch
                val player = active.player
                PlayerBackgroundRuntime.updateItem(player, initial.source, next, url)
                PlaybackRecoveryManager.updateItem(player, next, url)
                player.setMediaItem(
                    IptvPlaybackFactory.mediaItem(player, streamUrl, initial.source.server, next.extension)
                        .buildUpon().setMediaMetadata(PlaybackMediaMetadata.forEntry(initial.source, next)).build(),
                    0L
                )
                player.prepare()
                player.playWhenReady = true
                updateSessionAndNotification()
            } catch (failure: Exception) {
                if (failure !is kotlinx.coroutines.CancellationException) {
                    PlaybackDiagnostics.record(
                        this@PlaybackKeepAliveService, "LIVE_CHANNEL_STEP_FAILED",
                        initial.source.type.name, initial.kind.name, initial.player.currentPosition,
                        0L, 0, failure, "direction=$direction"
                    )
                }
            } finally { liveSkipInFlight = false }
        }
    }

    private suspend fun resolveLiveUrl(source: Source, item: MediaEntry): String =
        SourceMediaResolver.resolve(applicationContext, source, item)

    private fun retryBackgroundMedia3Decoder(failed: ExoPlayer) {
        if (recoveryInFlightFor === failed) return
        val initial = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === failed } ?: return
        if (!BackgroundPlaybackPreferences.enabled(this, initial.source.id, initial.kind, initial.item.categoryId)) return
        recoveryInFlightFor = failed
        val resumePosition = runCatching { failed.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L)
        val playWhenReady = failed.playWhenReady
        val speed = failed.playbackParameters.speed
        val trackSelection = failed.trackSelectionParameters
        recoveryScope.launch {
            var replacement: ExoPlayer? = null
            var runtimeCommitted = false
            try {
                // Give a still-alive Activity the first chance to own the rebuild.
                // Its normal foreground path stops/releases this exact runtime owner;
                // the identity check below then cancels this service-side duplicate.
                delay(120L)
                val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === failed }
                    ?: return@launch
                if (!BackgroundPlaybackPreferences.enabled(this@PlaybackKeepAliveService, active.source.id, active.kind, active.item.categoryId)) return@launch
                val url = active.resolvedUrl.takeIf { it.isNotBlank() }
                    ?: error("Background playback URL is unavailable")
                val currentDecoderPending = getSharedPreferences("native_tv_playback_network", MODE_PRIVATE)
                    .getBoolean("decoder_mode_pending_${active.source.id}", false)
                if (!currentDecoderPending) return@launch
                replacement = IptvPlaybackFactory.create(
                    this@PlaybackKeepAliveService,
                    active.source.id,
                    active.kind == com.techgorb.iptv.nativeapp.data.Kind.LIVE,
                    active.source.allowInsecureHttp,
                    backgroundAllowed = true,
                    offlineCacheId = active.offlineCacheId.takeIf { it.isNotBlank() },
                    offlineFilePlayback = active.offline && active.offlineCacheId.isBlank()
                )
                replacement.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 2.0f))
                replacement.trackSelectionParameters = trackSelection
                replacement.setMediaItem(
                    IptvPlaybackFactory.mediaItem(
                        replacement,
                        PlaylistUrls.parse(url).url,
                        active.source.server,
                        active.mimeType,
                        active.cacheKey
                    ),
                    resumePosition
                )

                // Remove this Service's listener before the runtime releases the old
                // player. PlayerBackgroundRuntime.keep applies the owner check and
                // detaches the old recovery listener without affecting newer sessions.
                if (observedPlayer === failed) {
                    playerListener?.let { failed.removeListener(it) }
                    playerListener = null
                    observedPlayer = null
                }
                PlaybackRecoveryManager.attach(
                    this@PlaybackKeepAliveService,
                    replacement,
                    active.source,
                    active.item,
                    url,
                    active.mimeType,
                    active.offline,
                    cacheBackedOffline = active.offlineCacheId.isNotBlank(),
                    cacheKey = active.cacheKey
                )
                PlayerBackgroundRuntime.keep(
                    replacement,
                    active.source,
                    active.item,
                    url,
                    active.mimeType,
                    active.cacheKey,
                    active.offline,
                    active.offlineCacheId
                )
                runtimeCommitted = true
                attachSession(replacement)
                replacement.prepare()
                replacement.playWhenReady = playWhenReady
                PlaybackDiagnostics.record(
                    this@PlaybackKeepAliveService,
                    "BACKGROUND_DECODER_ALTERNATE_FALLBACK_STARTED",
                    active.source.type.name,
                    active.kind.name,
                    resumePosition,
                    0L,
                    1,
                    null,
                    "sameMedia3Session=true cacheOnly=${active.offlineCacheId.isNotBlank()} speed=$speed"
                )
                updateSessionAndNotification()
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                replacement?.let { candidate ->
                    if (runtimeCommitted && PlayerBackgroundRuntime.player() === candidate) {
                        // The replacement already owns the runtime; retain it and
                        // reattach the service listener rather than leaving a released
                        // player in the global session after a UI notification error.
                        runCatching { attachSession(candidate) }
                        runCatching {
                            if (candidate.playbackState == Player.STATE_IDLE) candidate.prepare()
                            candidate.playWhenReady = playWhenReady
                        }
                    } else {
                        PlaybackRecoveryManager.detach(candidate)
                        runCatching { candidate.release() }
                        // A failure during the swap must not strand the old session
                        // without system transport controls.
                        if (PlayerBackgroundRuntime.player() === failed && observedPlayer !== failed) {
                            runCatching { attachSession(failed) }
                        }
                    }
                }
                PlaybackDiagnostics.record(
                    this@PlaybackKeepAliveService,
                    "BACKGROUND_DECODER_ALTERNATE_FALLBACK_FAILED",
                    initial.source.type.name,
                    initial.kind.name,
                    resumePosition,
                    0L,
                    1,
                    null,
                    "failure=${failure.javaClass.simpleName}"
                )
                updateSessionAndNotification()
            } finally {
                if (recoveryInFlightFor === failed) recoveryInFlightFor = null
            }
        }
    }

    private fun playerActivityIntent(): Intent {
        val active = PlayerBackgroundRuntime.snapshot()
        return Intent(this, MobilePlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            active?.let {
                putExtra("sourceId", it.source.id)
                putExtra("itemId", it.item.uid)
                putExtra("kind", it.kind.name)
                putExtra("title", it.title)
                putExtra("categoryId", it.item.categoryId)
            }
        }
    }

    /** Stop only this service session; keep a newer category/player alive. */
    private fun stopIfOwnerStillCurrent(owner: Player) {
        val active = PlayerBackgroundRuntime.player()
        if (active != null && active !== owner) {
            attachSession(active)
            updateSessionAndNotification()
            return
        }
        PlayerBackgroundRuntime.releaseIf(owner)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateSessionAndNotification() {
        val active = PlayerBackgroundRuntime.snapshot()
        val player = active?.player
        val session = mediaSession
        if (active == null || player == null || session == null) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val contentIntent = PendingIntent.getActivity(
            this, REQUEST_OPEN_PLAYER, playerActivityIntent(),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val primaryIntent = servicePendingIntent(if (player.playWhenReady) ACTION_PAUSE else ACTION_PLAY, REQUEST_TRANSPORT)
        val stopIntent = servicePendingIntent(ACTION_STOP, REQUEST_STOP)
        val primaryAction = Notification.Action.Builder(
            if (player.playWhenReady) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (player.playWhenReady) "Pause" else "Play", primaryIntent
        ).build()
        val stopAction = Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent).build()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(active.title)
            .setContentText(PlaybackRecoveryManager.uiMessage(active.player)
                ?: if (player.playbackState == Player.STATE_BUFFERING) "Buffering… · Aurea IPTV Player" else "Aurea IPTV Player · ${if (player.isPlaying) "Playing" else "Paused"}")
            .setContentIntent(contentIntent)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(primaryAction)
            .addAction(stopAction)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.platformToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
        if (!foregroundStarted) {
            // Android 12+ refuses startForeground() for a service the app started from the
            // background (e.g. a refresh); show the notification instead of crashing.
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                } else startForeground(NOTIFICATION_ID, notification)
                foregroundStarted = true
            }.onFailure { runCatching { manager.notify(NOTIFICATION_ID, notification) } }
        } else manager.notify(NOTIFICATION_ID, notification)
    }

    /** Minimal notification that satisfies the foreground-service contract when no session is ready. */
    private fun startForegroundPlaceholder() {
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Aurea IPTV Player")
            .setContentText("Preparing playback…")
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else startForeground(NOTIFICATION_ID, notification)
            foregroundStarted = true
        }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this, requestCode, Intent(this, PlaybackKeepAliveService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    override fun onDestroy() {
        com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.release(this, "keepalive-service")
        val owner = observedPlayer
        playerListener?.let { listener -> owner?.removeListener(listener) }
        playerListener = null
        observedPlayer = null
        mediaSession?.release()
        mediaSession = null
        if (owner != null) PlayerBackgroundRuntime.releaseIf(owner)
        fallbackPlayer?.let { runCatching { it.release() } }
        fallbackPlayer = null
        recoveryScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val PAUSED_RESUME_DELAY_MS = 20_000L
        const val CMD_BACK_10 = "aurea.seek_back_10"
        const val CMD_FWD_10 = "aurea.seek_forward_10"
        private const val CHANNEL_ID = "aurea_background_playback"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_OPEN_PLAYER = 4103
        private const val REQUEST_TRANSPORT = 4104
        private const val REQUEST_STOP = 4105
        private const val ACTION_PAUSE = "com.techgorb.iptv.nativeapp.action.PAUSE_BACKGROUND_PLAYBACK"
        private const val ACTION_PLAY = "com.techgorb.iptv.nativeapp.action.PLAY_BACKGROUND_PLAYBACK"
        private const val ACTION_STOP = "com.techgorb.iptv.nativeapp.action.STOP_BACKGROUND_PLAYBACK"
        private const val ACTION_REFRESH = "com.techgorb.iptv.nativeapp.action.REFRESH_BACKGROUND_PLAYBACK"

        fun refresh(context: Context) {
            val active = PlayerBackgroundRuntime.snapshot() ?: return
            if (!BackgroundPlaybackPreferences.enabled(context, active.source.id, active.kind, active.item.categoryId)) return
            runCatching {
                context.startService(Intent(context, PlaybackKeepAliveService::class.java).setAction(ACTION_REFRESH))
            }
        }

        fun start(context: Context, player: Player): Boolean {
            // Enforce the exact effective source/category policy at the final
            // foreground-service entry point as well as at the Activity caller.
            // Return the result so player Activities do not assume a service owns
            // the session when a stale snapshot or disabled category rejected it.
            val active = PlayerBackgroundRuntime.snapshot()?.takeIf { it.player === player } ?: return false
            if (!BackgroundPlaybackPreferences.enabled(
                    context, active.source.id, active.kind, active.item.categoryId
                )) return false
            // Android 12+ can refuse a foreground-service start once the app is in the
            // background; report "not started" instead of crashing the app.
            return runCatching {
                androidx.core.content.ContextCompat.startForegroundService(
                    context,
                    Intent(context, PlaybackKeepAliveService::class.java)
                )
            }.isSuccess
        }

        fun stop(context: Context) {
            PlayerBackgroundRuntime.player()?.let { PlayerBackgroundRuntime.releaseIf(it) }
            runCatching { context.stopService(Intent(context, PlaybackKeepAliveService::class.java)) }
        }

        fun stopForKind(context: Context, kind: Kind) {
            val active = PlayerBackgroundRuntime.snapshot() ?: return
            if (active.kind != kind) return
            if (BackgroundPlaybackPreferences.enabled(context, active.source.id, active.kind, active.item.categoryId)) return
            if (PlayerBackgroundRuntime.isPlayerUiVisible()) return
            if (!PlayerBackgroundRuntime.releaseIf(active.player)) return
            runCatching { context.stopService(Intent(context, PlaybackKeepAliveService::class.java)) }
        }
    }
}
