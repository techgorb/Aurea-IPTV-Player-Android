package com.techgorb.iptv.nativeapp.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Base64
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.LibraryResult
import androidx.media3.session.SessionError
import androidx.core.app.NotificationCompat
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.TvDatabase
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One Media3 media-library/session owner shared by the phone player, lock screen,
 * Bluetooth media keys and Android Auto. Live TV is browsable as audio content;
 * the car library never exposes VOD video categories.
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
    private val browseScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recoveryInFlightFor: ExoPlayer? = null

    /** Android Auto / lock-screen buttons: -10 s and +10 s (custom actions). */
    private val seekBack10 = androidx.media3.session.SessionCommand(CMD_BACK_10, android.os.Bundle.EMPTY)
    private val seekForward10 = androidx.media3.session.SessionCommand(CMD_FWD_10, android.os.Bundle.EMPTY)
    private val carButtons: List<androidx.media3.session.CommandButton> by lazy {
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
                .setCustomLayout(carButtons)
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

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> = Futures.immediateFuture(
            // Android Auto removed (0.13.4): no car/browse clients are declared any more.
            LibraryResult.ofItem(libraryNode(ROOT_ID, "AUREA", browsable = true), params)
        )

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = asyncFuture {
            val children = withContext(Dispatchers.IO) { loadLibraryChildren(parentId, page, pageSize) }
            LibraryResult.ofItemList(ImmutableList.copyOf(children), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String
        ): ListenableFuture<LibraryResult<MediaItem>> = asyncFuture {
            val result = withContext(Dispatchers.IO) { loadLibraryItem(mediaId) }
            if (result == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            else LibraryResult.ofItem(result, null)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> = asyncFuture {
            require(mediaItems.size == 1) { "Choose one Live TV channel at a time in Android Auto." }
            val requested = mediaItems.single()
            val pending = withContext(Dispatchers.IO) { resolveRequestedLiveChannel(requested.mediaId) }
            withContext(Dispatchers.Main.immediate) {
                val current = PlayerBackgroundRuntime.snapshot()
                val target = if (current != null && current.kind == Kind.LIVE && current.source.id == pending.source.id) {
                    current.player
                } else {
                    IptvPlaybackFactory.create(
                        this@PlaybackKeepAliveService,
                        pending.source.id,
                        live = true,
                        allowInsecureHttp = pending.source.allowInsecureHttp,
                        backgroundAllowed = true
                    )
                }
                // Switch the media session first so the prior session player is not
                // released while Android Auto is dispatching its set-media-item call.
                attachSession(target)
                if (current?.player === target) {
                    PlayerBackgroundRuntime.updateItem(target, pending.source, pending.item, pending.url)
                    PlaybackRecoveryManager.updateItem(target, pending.item, pending.url)
                } else {
                    PlayerBackgroundRuntime.keep(target, pending.source, pending.item, pending.url, pending.item.extension)
                    PlaybackRecoveryManager.attach(
                        this@PlaybackKeepAliveService, target, pending.source, pending.item,
                        pending.url, pending.item.extension, offline = false
                    )
                }
                val playable = IptvPlaybackFactory.mediaItem(
                    target,
                    PlaylistUrls.parse(pending.url).url,
                    pending.source.server,
                    pending.item.extension
                ).buildUpon()
                    .setMediaId(requested.mediaId)
                    .setMediaMetadata(CarMediaMetadata.forEntry(pending.source, pending.item))
                    .build()
                updateSessionAndNotification()
                listOf(playable)
            }
        }
    }

    private data class PendingLiveChannel(val source: Source, val item: MediaEntry, val url: String)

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
            // Android Auto may connect before the phone UI has started playback.
            // An idle player keeps the media-library browser discoverable; it is
            // replaced by a source-configured player when a channel is selected.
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
        // Do not stop the service merely because a browser connected before a
        // playback item existed. The bound MediaLibraryService can still browse.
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
        val wrapped = AutomotiveCommandPlayer(player)
        val existingSession = mediaSession
        if (existingSession == null) {
            mediaSession = MediaLibrarySession.Builder(this, wrapped, libraryCallback)
                .setId("aurea-live-media")
                .setCustomLayout(carButtons)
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
            !TvPreferences.autoNextEpisode(this)) {
            stopEndedBackgroundSession(endedPlayer, endedSession)
            return
        }
        if (!AutoNextEpisodeGuard.claim(endedSession.source.id, endedSession.item.uid)) return
        recoveryScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    val database = TvDatabase(applicationContext)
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
                ).buildUpon().setMediaMetadata(CarMediaMetadata.forEntry(latest.source, next)).build()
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

    /** Android Auto / Bluetooth next & previous switch Live channel, not video time. */
    private inner class AutomotiveCommandPlayer(private val delegate: Player) : ForwardingPlayer(delegate) {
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
                    val db = TvDatabase(applicationContext)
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
                        .buildUpon().setMediaMetadata(CarMediaMetadata.forEntry(initial.source, next)).build(),
                    0L
                )
                player.prepare()
                player.playWhenReady = true
                updateSessionAndNotification()
            } catch (failure: Exception) {
                if (failure !is kotlinx.coroutines.CancellationException) {
                    PlaybackDiagnostics.record(
                        this@PlaybackKeepAliveService, "AUTOMOTIVE_LIVE_CHANNEL_STEP_FAILED",
                        initial.source.type.name, initial.kind.name, initial.player.currentPosition,
                        0L, 0, failure, "direction=$direction"
                    )
                }
            } finally { liveSkipInFlight = false }
        }
    }

    private fun <T> asyncFuture(block: suspend () -> T): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        browseScope.launch {
            try { future.set(block()) }
            catch (failure: Exception) { future.setException(failure) }
        }
        return future
    }

    private fun libraryNode(id: String, title: String, browsable: Boolean, playable: Boolean = false): MediaItem =
        MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setIsBrowsable(browsable).setIsPlayable(playable).build()
        ).build()

    private fun sourceNode(source: Source): MediaItem = libraryNode(sourceNodeId(source.id), source.name, true)
    private fun categoryNode(sourceId: Long, categoryId: String, title: String): MediaItem =
        libraryNode(categoryNodeId(sourceId, categoryId), title, true)

    private fun liveNode(source: Source, item: MediaEntry): MediaItem = MediaItem.Builder()
        .setMediaId(liveNodeId(source.id, item.uid))
        .setMediaMetadata(CarMediaMetadata.forEntry(source, item, browsable = false, playable = true))
        .build()

    private suspend fun loadLibraryChildren(parentId: String, page: Int, pageSize: Int): List<MediaItem> {
        val database = TvDatabase(applicationContext)
        try {
            val pageNumber = page.coerceAtLeast(0)
            val size = pageSize.coerceIn(1, 100)
            val offset = (pageNumber * size).coerceAtMost(20_000)
            return when {
                parentId == ROOT_ID -> database.sources().filter { source ->
                    val categories = database.categories(source.id, Kind.LIVE)
                    categories.any { BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE, it.id) } ||
                        (categories.isEmpty() && database.count(source.id, Kind.LIVE) > 0 &&
                            BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE, null))
                }.drop(offset).take(size).map(::sourceNode)

                parentId.startsWith(SOURCE_PREFIX) -> {
                    val sourceId = parentId.removePrefix(SOURCE_PREFIX).toLongOrNull() ?: return emptyList()
                    val source = database.source(sourceId) ?: return emptyList()
                    val categories = database.categories(sourceId, Kind.LIVE)
                    val nodes = if (categories.isEmpty()) {
                        if (database.count(sourceId, Kind.LIVE) > 0 &&
                            BackgroundPlaybackPreferences.enabled(applicationContext, sourceId, Kind.LIVE, null))
                            listOf(categoryNode(sourceId, ALL_CHANNELS_CATEGORY, "All live channels")) else emptyList()
                    } else categories.filter { category ->
                        BackgroundPlaybackPreferences.enabled(applicationContext, sourceId, Kind.LIVE, category.id)
                    }.map { categoryNode(sourceId, it.id, it.name) }
                    nodes.drop(offset).take(size)
                }

                parentId.startsWith(CATEGORY_PREFIX) -> {
                    val parsed = parseCategoryNode(parentId) ?: return emptyList()
                    val source = database.source(parsed.first) ?: return emptyList()
                    if (!BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE,
                            parsed.second.takeUnless { it == ALL_CHANNELS_CATEGORY })) return emptyList()
                    val items = if (parsed.second == ALL_CHANNELS_CATEGORY) {
                        database.media(source.id, Kind.LIVE, limit = size, offset = offset)
                    } else {
                        database.railMedia(source.id, Kind.LIVE, parsed.second, limit = size, offset = offset)
                    }
                    items.filter { BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE, it.categoryId) }
                        .map { liveNode(source, it) }
                }
                else -> emptyList()
            }
        } finally { database.close() }
    }

    private suspend fun loadLibraryItem(mediaId: String): MediaItem? {
        val parsed = parseLiveNode(mediaId) ?: return null
        val database = TvDatabase(applicationContext)
        try {
            val source = database.source(parsed.first) ?: return null
            val item = database.mediaById(source.id, Kind.LIVE, parsed.second) ?: return null
            if (!BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE, item.categoryId)) return null
            return liveNode(source, item)
        } finally { database.close() }
    }

    private suspend fun resolveRequestedLiveChannel(mediaId: String): PendingLiveChannel {
        val parsed = parseLiveNode(mediaId) ?: error("Unsupported Android Auto media item")
        val database = TvDatabase(applicationContext)
        try {
            val source = database.source(parsed.first) ?: error("IPTV source is no longer available")
            val item = database.mediaById(source.id, Kind.LIVE, parsed.second)
                ?: error("Live channel is no longer indexed")
            if (!BackgroundPlaybackPreferences.enabled(applicationContext, source.id, Kind.LIVE, item.categoryId)) {
                error("Background playback is disabled for ${item.categoryName}")
            }
            val url = resolveLiveUrl(source, item)
            require(url.isNotBlank()) { "This channel has no playable stream URL" }
            val streamUrl = PlaylistUrls.parse(url).url
            require(!streamUrl.startsWith("http://", true) || source.allowInsecureHttp) {
                "This source returned HTTP. Approve unencrypted HTTP in source settings first."
            }
            return PendingLiveChannel(source, item, url)
        } finally { database.close() }
    }

    private suspend fun resolveLiveUrl(source: Source, item: MediaEntry): String =
        SourceMediaResolver.resolve(applicationContext, source, item)

    private fun sourceNodeId(sourceId: Long) = "$SOURCE_PREFIX$sourceId"
    private fun categoryNodeId(sourceId: Long, categoryId: String) = "$CATEGORY_PREFIX$sourceId:${encodeId(categoryId)}"
    private fun liveNodeId(sourceId: Long, uid: String) = "$LIVE_PREFIX$sourceId:${encodeId(uid)}"
    private fun encodeId(value: String): String = Base64.encodeToString(
        value.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )
    private fun decodeId(value: String): String? = runCatching {
        String(Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
    }.getOrNull()
    private fun parseCategoryNode(value: String): Pair<Long, String>? {
        val parts = value.removePrefix(CATEGORY_PREFIX).split(':', limit = 2)
        if (parts.size != 2) return null
        val sourceId = parts[0].toLongOrNull() ?: return null
        val category = decodeId(parts[1]) ?: return null
        return sourceId to category
    }
    private fun parseLiveNode(value: String): Pair<Long, String>? {
        val parts = value.removePrefix(LIVE_PREFIX).split(':', limit = 2)
        if (!value.startsWith(LIVE_PREFIX) || parts.size != 2) return null
        val sourceId = parts[0].toLongOrNull() ?: return null
        val uid = decodeId(parts[1]) ?: return null
        return sourceId to uid
    }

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
        browseScope.cancel()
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
        private const val ROOT_ID = "aurea_live_root"
        private const val SOURCE_PREFIX = "source:"
        private const val CATEGORY_PREFIX = "category:"
        private const val LIVE_PREFIX = "live:"
        private const val ALL_CHANNELS_CATEGORY = "__aurea_all_live_channels__"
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

        fun stopForCategory(context: Context, sourceId: Long, kind: Kind, categoryId: String) {
            val active = PlayerBackgroundRuntime.snapshot() ?: return
            if (active.source.id != sourceId || active.kind != kind || active.item.categoryId != categoryId) return
            if (BackgroundPlaybackPreferences.enabled(context, sourceId, kind, categoryId)) return
            // A preference edit must not interrupt a video still visible on the
            // phone. MobilePlayerActivity.onStop() will enforce the new policy.
            if (PlayerBackgroundRuntime.isPlayerUiVisible()) return
            if (!PlayerBackgroundRuntime.releaseIf(active.player)) return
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
