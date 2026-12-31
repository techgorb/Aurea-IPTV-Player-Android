package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import androidx.media3.common.PlaybackException
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.BackgroundPlaybackPreferences
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.WeakHashMap

/** One recovery policy shared by foreground and background playback. */
@UnstableApi
object PlaybackRecoveryManager {
    private class State(
        val context: Context,
        val player: ExoPlayer,
        val source: Source,
        var item: MediaEntry,
        var url: String,
        val mimeType: String,
        val offline: Boolean,
        val cacheBackedOffline: Boolean,
        var cacheKey: String
    ) {
        var attempts = 0
        var windowStartedAt = 0L
        var clientRefreshAttempted = false
        var xtreamExtensionRefreshAttempted = false
        var softwareFallbackRequested = false
        var vlcFallbackRequested = false
        var decoderMode: String = "hardware_first"
        var pendingRecoveryPosition: Long? = null
        var pendingRecoveryAttempt: Int = 0
        var pendingRecoveryReason: String = ""
        var retryJob: Job? = null
        var uiMessage = ""
        var decoderName: String = ""
        var videoFormat: String = ""
        var hevcInventoryLogged: Boolean = false
        var softwareFallbackVerificationPending: Boolean = false
        var softwareFallbackFrameLogged: Boolean = false
        var audioDecoder: String = ""
        var audioFormat: String = ""
        var watchdog: Job? = null
        var freezeRestarts = 0
        var freezeWindowStartedAt = 0L
        lateinit var listener: Player.Listener
        lateinit var analyticsListener: AnalyticsListener
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val states = WeakHashMap<ExoPlayer, State>()

    @Synchronized
    fun attach(
        context: Context,
        player: ExoPlayer,
        source: Source,
        item: MediaEntry,
        url: String,
        mimeType: String = "",
        offline: Boolean = false,
        cacheBackedOffline: Boolean = false,
        cacheKey: String = ""
    ) {
        val existing = states[player]
        if (existing != null) {
            // Do not overwrite a URL refreshed after the original activity was
            // created with the stale pre-redirect URL held by its saved snapshot.
            if (existing.url.isBlank()) existing.url = url
            // Keep the exact Media3 custom cache key with the player owner. It is
            // required when a provider URL refresh rebuilds the MediaItem for a
            // progressive offline download or an online cached VOD stream.
            if (cacheKey.isNotBlank()) existing.cacheKey = cacheKey
            return
        }
        val appContext = context.applicationContext
        val state = State(appContext, player, source, item, url, mimeType, offline, cacheBackedOffline, cacheKey)
        val prefs = appContext.getSharedPreferences("native_tv_playback_network", Context.MODE_PRIVATE)
        state.decoderMode = prefs.getString("decoder_mode_${source.id}",
            com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference.media3Order(appContext))
            .orEmpty().takeIf { it in setOf("default", "hardware_first", "software_first") }
            ?: com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference.media3Order(appContext)
        state.softwareFallbackVerificationPending = prefs.getBoolean("software_decoder_fallback_pending_${source.id}", false)
        if (state.softwareFallbackVerificationPending) {
            prefs.edit().remove("software_decoder_fallback_pending_${source.id}").apply()
        }
        state.analyticsListener = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                state.decoderName = decoderName.filter { it.isLetterOrDigit() || it in "._-" }.take(100)
                PlaybackDiagnostics.record(
                    state.context, "VIDEO_DECODER_INITIALIZED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), 0, null,
                    "decoder=${state.decoderName} mode=${state.decoderMode}"
                )
            }

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                state.videoFormat = listOfNotNull(
                    format.sampleMimeType,
                    format.codecs,
                    if (format.width > 0 && format.height > 0) "${format.width}x${format.height}" else null,
                    format.frameRate.takeIf { it > 0f }?.let { "${it}fps" }
                ).joinToString(" ").filter { it.isLetterOrDigit() || it in "._-/ x" }.take(120)
                PlaybackDiagnostics.record(
                    state.context, "VIDEO_INPUT_FORMAT_CHANGED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), 0, null,
                    "format=${state.videoFormat} mode=${state.decoderMode}"
                )
                if (format.sampleMimeType.equals(androidx.media3.common.MimeTypes.VIDEO_H265, ignoreCase = true) &&
                    !state.hevcInventoryLogged) {
                    state.hevcInventoryLogged = true
                    val inventory = IptvPlaybackFactory.hevcDecoderInventory(state.context)
                    PlaybackDiagnostics.record(
                        state.context, "HEVC_DECODER_INVENTORY", state.source.type.name,
                        state.item.kind.name, player.currentPosition, bufferAhead(player), 0, null,
                        "selected=${state.decoderName.ifBlank { "unknown" }} candidates=$inventory"
                    )
                }
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                state.audioDecoder = decoderName.filter { it.isLetterOrDigit() || it in "._-" }.take(100)
                PlaybackDiagnostics.record(
                    state.context, "AUDIO_DECODER_INITIALIZED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), 0, null,
                    "decoder=${state.audioDecoder}"
                )
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                state.audioFormat = listOfNotNull(
                    format.sampleMimeType, format.codecs,
                    format.channelCount.takeIf { it > 0 }?.let { "${it}ch" },
                    format.sampleRate.takeIf { it > 0 }?.let { "${it}Hz" }
                ).joinToString(" ").filter { it.isLetterOrDigit() || it in "._-/ " }.take(100)
                PlaybackDiagnostics.record(
                    state.context, "AUDIO_INPUT_FORMAT_CHANGED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), 0, null,
                    "format=${state.audioFormat}"
                )
            }
        }
        player.addAnalyticsListener(state.analyticsListener)
        state.listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = recover(state, error)
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    state.uiMessage = ""
                    val pendingPosition = state.pendingRecoveryPosition
                    if (pendingPosition != null) {
                        val attempt = state.pendingRecoveryAttempt
                        val reason = state.pendingRecoveryReason.ifBlank { "retry" }
                        state.pendingRecoveryPosition = null
                        state.pendingRecoveryReason = ""
                        PlaybackDiagnostics.record(
                            state.context, "RECOVERY_CONFIRMED", state.source.type.name,
                            state.item.kind.name, player.currentPosition, bufferAhead(player), attempt,
                            null, "reason=$reason resumedFromMs=$pendingPosition"
                        )
                    }
                    scope.launch {
                        delay(30_000L)
                        if (player.isPlaying && state.retryJob?.isActive != true) {
                            state.attempts = 0
                            state.windowStartedAt = 0L
                            state.clientRefreshAttempted = false
                            state.xtreamExtensionRefreshAttempted = false
                            state.softwareFallbackRequested = false
                            state.decoderMode = com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference.media3Order(state.context)
                            prefs.edit()
                                .remove("decoder_mode_${source.id}")
                                .remove("decoder_mode_pending_${source.id}")
                                .remove("software_decoder_fallback_pending_${source.id}")
                                .remove("prefer_software_decoder_${source.id}")
                                .apply()
                        }
                    }
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && player.isPlaying) state.uiMessage = ""
            }
        }
        states[player] = state
        player.addListener(state.listener)
        if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.LIVE && !offline) startFreezeWatch(state)
    }

    /**
     * Live only: a channel that says it is playing, has video waiting, but whose position does not
     * move for 6 s is frozen (seen on Xtream: the first picture stayed on screen, no error, no
     * buffering). It is re-tuned from the live edge, at most three times a minute, and logged with
     * the audio and video formats so the cause is visible in the app log.
     */
    private fun startFreezeWatch(state: State) {
        state.watchdog?.cancel()
        state.watchdog = scope.launch {
            val player = state.player
            var lastPosition = -1L
            var lastFrames = -2L
            var stillSince = 0L
            var idleChecks = 0
            while (true) {
                delay(2_000L)
                if (states[player] !== state) return@launch
                // Released (or stopped for good) without detach: stop watching after a minute so
                // this loop never keeps an old player alive.
                idleChecks = if (runCatching { player.playbackState == Player.STATE_IDLE }.getOrDefault(true)) idleChecks + 1 else 0
                if (idleChecks >= 30) return@launch
                val position = runCatching { player.currentPosition }.getOrDefault(0L)
                val ahead = runCatching { bufferAhead(player) }.getOrDefault(0L)
                val frozenCandidate = runCatching {
                    player.playWhenReady && player.playbackState == Player.STATE_READY && ahead > 2_000L
                }.getOrDefault(false)
                val now = android.os.SystemClock.elapsedRealtime()
                // Pictures leaving the video decoder (shown, dropped or skipped). Sound can keep the
                // clock moving while the picture is stuck: that counts as frozen too.
                val frames = runCatching {
                    if (player.videoFormat == null) -1L else player.videoDecoderCounters?.let {
                        it.ensureUpdated(); (it.renderedOutputBufferCount + it.droppedBufferCount + it.skippedOutputBufferCount).toLong()
                    } ?: -1L
                }.getOrDefault(-1L)
                val pictureStuck = frames >= 0 && frames == lastFrames && position != lastPosition
                lastFrames = frames
                if (!frozenCandidate || (position != lastPosition && !pictureStuck)) {
                    lastPosition = position; stillSince = now; continue
                }
                lastPosition = position
                if (now - stillSince < 6_000L) continue
                if (now - state.freezeWindowStartedAt > 60_000L) { state.freezeWindowStartedAt = now; state.freezeRestarts = 0 }
                stillSince = now
                if (state.freezeRestarts >= 3) continue
                state.freezeRestarts++
                PlaybackDiagnostics.record(
                    state.context, "LIVE_FROZEN_RESTART", state.source.type.name,
                    state.item.kind.name, position, ahead, state.freezeRestarts, null,
                    "audio=${state.audioFormat.ifBlank { "none" }} audioDecoder=${state.audioDecoder.ifBlank { "none" }} " +
                        "video=${state.videoFormat.ifBlank { "unknown" }} videoDecoder=${state.decoderName.ifBlank { "unknown" }} " +
                        "stuck=" + (if (pictureStuck) "picture" else "clock")
                )
                // Second stuck picture in a minute: Media3 can't show this channel (seen on SD 576-line
                // channels even with both frame splittings). The full-screen player hands it to VLC.
                if (pictureStuck && state.freezeRestarts >= 2) {
                    val handler = stuckPictureHandlers[player]
                    if (handler != null) {
                        PlaybackDiagnostics.record(state.context, "LIVE_PICTURE_TO_VLC", state.source.type.name,
                            state.item.kind.name, position, ahead, state.freezeRestarts, null,
                            "video=${state.videoFormat.ifBlank { "unknown" }} videoDecoder=${state.decoderName.ifBlank { "unknown" }}")
                        runCatching { handler() }
                        continue
                    }
                }
                // A stuck picture: the next attempt splits the channel's frames the other way.
                val split = pictureStuck && runCatching { com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.toggleAccessUnitDetection(player) }.getOrDefault(false)
                if (split) PlaybackDiagnostics.record(state.context, "LIVE_FRAME_SPLIT_SWITCHED", state.source.type.name,
                    state.item.kind.name, position, ahead, state.freezeRestarts, null, "after=stuck_picture")
                // stop() rebuilds the decoders as well as the connection.
                runCatching { player.stop(); player.prepare(); player.play() }
            }
        }
    }

    @Synchronized
    fun updateItem(player: ExoPlayer, item: MediaEntry, url: String) {
        states[player]?.let { state ->
            state.item = item
            if (url.isNotBlank()) state.url = url
            state.cacheKey = ""
        }
    }

    private val stuckPictureHandlers = java.util.Collections.synchronizedMap(java.util.WeakHashMap<ExoPlayer, () -> Unit>())

    /** The full-screen player: what to do when Media3 can't show a live channel's picture. */
    fun setStuckPictureHandler(player: ExoPlayer, handler: (() -> Unit)?) {
        if (handler == null) stuckPictureHandlers.remove(player) else stuckPictureHandlers[player] = handler
    }

    @Synchronized
    fun detach(player: ExoPlayer?) {
        player?.let { states[it]?.watchdog?.cancel() }
        if (player == null) return
        val state = states.remove(player) ?: return
        state.retryJob?.cancel()
        player.removeListener(state.listener)
        player.removeAnalyticsListener(state.analyticsListener)
    }

    @Synchronized
    fun uiMessage(player: ExoPlayer?): String? = player?.let { states[it]?.uiMessage?.takeIf(String::isNotBlank) }

    /** Called by the foreground player after a frame is actually rendered. */
    @Synchronized
    fun onRenderedFirstFrame(player: ExoPlayer?) {
        val state = player?.let { states[it] } ?: return
        if (!state.softwareFallbackVerificationPending || state.softwareFallbackFrameLogged) return
        state.softwareFallbackFrameLogged = true
        PlaybackDiagnostics.record(
            state.context, "DECODER_ALTERNATE_FALLBACK_CONFIRMED", state.source.type.name,
            state.item.kind.name, player.currentPosition, bufferAhead(player), 1, null,
            "firstFrame=true mode=${state.decoderMode} decoder=${state.decoderName.ifBlank { "unknown" }} format=${state.videoFormat.ifBlank { "unknown" }}"
        )
        state.softwareFallbackVerificationPending = false
    }

    /** Consumed by the owning Activity after this manager's error listener has run. */
    @Synchronized
    fun takeSoftwareFallbackRequest(player: ExoPlayer?): Boolean {
        val state = player?.let { states[it] } ?: return false
        val requested = state.softwareFallbackRequested
        state.softwareFallbackRequested = false
        return requested
    }

    /**
     * A live transport-format retry uses the same Media3 instance. If it succeeds,
     * cancel the decoder rebuild requested by the preceding error so its one-shot
     * software/hardware preference cannot leak into a later channel or title.
     */
    @Synchronized
    fun cancelDecoderRetryForAlternateLiveFormat(player: ExoPlayer?) {
        val state = player?.let { states[it] } ?: return
        val prefs = state.context.getSharedPreferences("native_tv_playback_network", Context.MODE_PRIVATE)
        val pendingKey = "decoder_mode_pending_${state.source.id}"
        val hasPendingMode = prefs.getBoolean(pendingKey, false)
        if (!state.softwareFallbackRequested && !hasPendingMode) return
        state.softwareFallbackRequested = false
        state.softwareFallbackVerificationPending = false
        state.decoderMode = com.techgorb.iptv.nativeapp.provider.PlayerDecoderPreference.media3Order(state.context)
        state.uiMessage = ""
        prefs.edit()
            .remove("decoder_mode_${state.source.id}")
            .remove(pendingKey)
            .remove("software_decoder_fallback_pending_${state.source.id}")
            .remove("prefer_software_decoder_${state.source.id}")
            .apply()
        PlaybackDiagnostics.record(
            state.context, "DECODER_ALTERNATE_FALLBACK_CANCELLED", state.source.type.name,
            state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts,
            null, "reason=alternate_live_format_selected"
        )
        PlaybackKeepAliveService.refresh(state.context)
    }

    /** Consumed by the owning Activity after native decoder fallback is exhausted. */
    @Synchronized
    fun takeVlcFallbackRequest(player: ExoPlayer?): Boolean {
        val state = player?.let { states[it] } ?: return false
        val requested = state.vlcFallbackRequested
        state.vlcFallbackRequested = false
        return requested
    }

    /**
     * Background playback is owned by the Media3 foreground-service session.
     * Do not replace that owner with the foreground-only LibVLC Activity after a
     * Media3 error. Media3 may still try its alternate decoder before reaching here.
     */
    private fun blockVlcFallbackForBackground(
        state: State,
        error: PlaybackException,
        reason: String
    ): Boolean {
        if (!BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)) return false
        state.vlcFallbackRequested = false
        state.uiMessage = "Playback couldn't continue."
        PlaybackDiagnostics.record(
            state.context, "VLC_FALLBACK_BLOCKED_BACKGROUND", state.source.type.name,
            state.item.kind.name, state.player.currentPosition, bufferAhead(state.player),
            state.attempts + 1, error,
            "reason=background_playback_enabled requested=$reason media3SessionRetained=true"
        )
        PlaybackKeepAliveService.refresh(state.context)
        return true
    }

    private fun recover(state: State, error: PlaybackException) {
        val player = state.player
        if (!player.playWhenReady || state.retryJob?.isActive == true) return
        // A visible phone player may have already switched to its next supported live
        // format. Do not race that intentional fallback with a second recovery request.
        if (state.item.kind == Kind.LIVE && player.playbackState == Player.STATE_BUFFERING) return
        val status = PlaybackDiagnostics.httpStatus(error)
        val causes = generateSequence<Throwable>(error) { it.cause }.toList()
        val codecFailure = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            causes.any { it.javaClass.simpleName.contains("CodecException", true) || it.javaClass.simpleName.contains("DecoderInitializationException", true) }
        val unsupportedContainer = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        val unsupportedDecodeFormat = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
        val cacheBackedOffline = state.offline && state.cacheBackedOffline
        if (cacheBackedOffline && unsupportedContainer) {
            // A container/parser failure cannot be repaired by changing Media3's
            // decoder order. Keep the encrypted adaptive cache as the only source.
            state.uiMessage = "This saved adaptive download needs Media3 playback."
            PlaybackDiagnostics.record(state.context, "OFFLINE_CODEC_FALLBACK_BLOCKED", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts, error,
                "reason=cache_only_offline_unsupported_container")
            return
        }
        if (unsupportedContainer) {
            if (blockVlcFallbackForBackground(state, error, "unsupported_container")) return
            state.vlcFallbackRequested = true
            state.uiMessage = "Connecting…"
            PlaybackDiagnostics.record(state.context, "VLC_FALLBACK_REQUESTED", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1, error,
                "engine=libvlc reason=unsupported_container")
            PlaybackKeepAliveService.refresh(state.context)
            return
        }
        if (codecFailure || unsupportedDecodeFormat) {
            val prefs = state.context.getSharedPreferences("native_tv_playback_network", Context.MODE_PRIVATE)
            val codecDetails = PlaybackDiagnostics.codecDetails(error)
            val unsupportedSetting = codecDetails.contains("classification=unsupported_setting")
            val nextMode = when (state.decoderMode) {
                // Auto may have selected the same failing platform codec. For the
                // known OMX_ErrorUnsupportedSetting failure, jump directly to the
                // opposite software-first ordering rather than retrying hardware.
                "default" -> if (unsupportedSetting) "software_first" else "hardware_first"
                "hardware_first" -> "software_first"
                else -> null
            }
            val previousMode = state.decoderMode
            if (nextMode != null && !state.softwareFallbackRequested) {
                // Decoder retries stay inside Media3, including background sessions
                // and encrypted cache-only downloads. The new player receives the
                // exact same offline cache namespace; only engine changes are blocked.
                state.softwareFallbackRequested = true
                state.decoderMode = nextMode
                prefs.edit()
                    .putString("decoder_mode_${state.source.id}", nextMode)
                    .putBoolean("decoder_mode_pending_${state.source.id}", true)
                    .putBoolean("software_decoder_fallback_pending_${state.source.id}", true)
                    .apply()
                state.uiMessage = if (nextMode == "hardware_first")
                    "Trying another device video decoder…" else "Trying the software video decoder…"
                PlaybackDiagnostics.record(
                    state.context, "DECODER_ALTERNATE_FALLBACK_REQUESTED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1,
                    error, "newPlayerRequired=true mode=$nextMode reason=${if (unsupportedSetting) "unsupported_setting_fast_path" else "decoder_recovery"} previousMode=$previousMode decoder=${state.decoderName.ifBlank { "unknown" }} format=${state.videoFormat.ifBlank { "unknown" }} $codecDetails cacheOnly=$cacheBackedOffline background=${BackgroundPlaybackPreferences.enabled(state.context, state.source.id, state.item.kind, state.item.categoryId)}"
                )
                PlaybackKeepAliveService.refresh(state.context)
                return
            }
            if (cacheBackedOffline) {
                // Do not let LibVLC bypass an encrypted adaptive download's Media3
                // cache after all in-engine decoder modes have been tried.
                state.uiMessage = "This saved adaptive download could not be decoded."
                PlaybackDiagnostics.record(state.context, "OFFLINE_CODEC_FALLBACK_BLOCKED", state.source.type.name,
                    state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1, error,
                    "reason=cache_only_decoder_modes_exhausted mode=${state.decoderMode}")
                return
            }
            if (blockVlcFallbackForBackground(state, error,
                if (unsupportedSetting) "unsupported_setting_fast_path" else "media3_decoder_modes_exhausted")) return
            state.vlcFallbackRequested = true
            state.uiMessage = "Connecting…"
            PlaybackDiagnostics.record(
                state.context, "DECODER_RECOVERY_EXHAUSTED", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1,
                error, "decoderModesExhausted=true nextEngine=libvlc mode=${state.decoderMode} decoder=${state.decoderName.ifBlank { "unknown" }} format=${state.videoFormat.ifBlank { "unknown" }} $codecDetails"
            )
            PlaybackDiagnostics.record(state.context, "VLC_FALLBACK_REQUESTED", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1, error,
                "engine=libvlc reason=${if (unsupportedSetting) "unsupported_setting_fast_path" else "media3_decoder_modes_exhausted"}")
            PlaybackKeepAliveService.refresh(state.context)
            return
        }
        if (state.offline) {
            state.uiMessage = "Offline playback could not read the saved media. Check Downloads → Needs attention."
            PlaybackDiagnostics.record(state.context, "OFFLINE_PLAYBACK_ERROR", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts, error)
            return
        }
        val rejected = status != null && status in 400..499 && status !in setOf(408, 425, 429)
        // Refresh Xtream media location only for native/API-backed Xtream rows.
        // A direct M3U URL remains authoritative even when its source also has a
        // verified get.php companion API.
        val usesXtreamMediaRoute = state.source.type == SourceType.XTREAM ||
            (state.source.type == SourceType.M3U && state.item.url.isBlank() &&
                XtreamM3uApiCapability.providerSource(state.context, state.source) != null)
        if (status in setOf(401, 403, 404) && usesXtreamMediaRoute) {
            recoverXtreamNotFound(state, error)
            return
        }
        val transientHttp = status != null && status in setOf(408, 425, 429, 500, 502, 503, 504)
        val transport = causes.any {
            it is java.net.SocketTimeoutException || it is java.net.SocketException ||
                it is java.net.UnknownHostException || it is java.net.ConnectException ||
                it is java.io.EOFException || it is IOException
        }
        val media3Network = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        if (!rejected && !transientHttp && !transport && !media3Network) {
            state.uiMessage = terminalMessage(status, error, "Playback could not recover")
            PlaybackDiagnostics.record(state.context, "RECOVERY_NOT_APPLICABLE", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts + 1, error)
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (state.windowStartedAt == 0L || now - state.windowStartedAt > 5 * 60_000L) {
            state.windowStartedAt = now
            state.attempts = 0
            state.clientRefreshAttempted = false
        }
        if ((rejected && state.clientRefreshAttempted) || state.attempts >= 4) {
            state.uiMessage = terminalMessage(status, error, "Automatic recovery was exhausted")
            PlaybackDiagnostics.record(state.context, "RECOVERY_EXHAUSTED", state.source.type.name,
                state.item.kind.name, player.currentPosition, bufferAhead(player), state.attempts, error)
            return
        }
        state.attempts++
        val attempt = state.attempts
        val position = player.currentPosition.coerceAtLeast(0L)
        val buffer = bufferAhead(player)
        val trackParameters = player.trackSelectionParameters
        val resume = player.playWhenReady
        if (rejected) state.clientRefreshAttempted = true
        state.uiMessage = if (buffer > 2_500L) "Recovering stream…" else "Reconnecting…"
        PlaybackKeepAliveService.refresh(state.context)
        PlaybackDiagnostics.record(state.context, "PLAYBACK_ERROR", state.source.type.name,
            state.item.kind.name, position, buffer, attempt, error)
        state.retryJob = scope.launch {
            val waitMs = when {
                rejected -> 350L
                status == 429 -> 1_500L
                else -> (600L * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(4_800L)
            }
            delay(waitMs)
            if (!player.playWhenReady || player.playbackState == Player.STATE_ENDED) return@launch
            try {
                val refresh = rejected || (attempt >= 2 && (
                    (transientHttp && status in setOf(500, 502, 503, 504)) ||
                        (status == null && transport)
                    ))
                if (refresh && !state.offline) {
                    val freshUrl = withContext(Dispatchers.IO) {
                        resolveUrl(state.context, state.source, state.item, forcePortalHandshake = rejected)
                    }
                    if (freshUrl.isBlank()) throw IOException("Provider returned an empty playback URL")
                    state.url = freshUrl
                    PlayerBackgroundRuntime.updateResolvedUrl(player, freshUrl)
                    val refreshedItem = IptvPlaybackFactory.mediaItem(
                        player, freshUrl, state.source.server, state.mimeType, state.cacheKey
                    )
                    if (state.item.kind == Kind.LIVE) player.setMediaItem(refreshedItem)
                    else player.setMediaItem(refreshedItem, position)
                    player.trackSelectionParameters = trackParameters
                } else if (state.item.kind == Kind.LIVE) {
                    player.seekToDefaultPosition()
                } else {
                    player.seekTo(position)
                }
                state.pendingRecoveryPosition = position
                state.pendingRecoveryAttempt = attempt
                state.pendingRecoveryReason = if (refresh) "provider_url_refresh" else "stream_retry"
                player.prepare()
                player.playWhenReady = resume
                state.uiMessage = if (refresh) "Waiting for refreshed provider stream…" else "Waiting for stream recovery…"
                PlaybackKeepAliveService.refresh(state.context)
                PlaybackDiagnostics.record(state.context, "RECOVERY_RETRY_ISSUED", state.source.type.name,
                    state.item.kind.name, position, buffer, attempt, error,
                    if (refresh) "fresh provider URL requested; awaiting actual playback" else "same URL retry issued; awaiting actual playback")
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                state.pendingRecoveryPosition = null
                state.uiMessage = terminalMessage(status, error, "Stream recovery failed")
                PlaybackKeepAliveService.refresh(state.context)
                PlaybackDiagnostics.record(state.context, "RECOVERY_SETUP_FAILED", state.source.type.name,
                    state.item.kind.name, position, buffer, attempt, error, failure.javaClass.simpleName)
            } finally {
                state.retryJob = null
            }
        }
    }

    private fun recoverXtreamNotFound(state: State, error: PlaybackException) {
        val player = state.player
        val item = state.item
        if (state.xtreamExtensionRefreshAttempted) {
            state.uiMessage = "Provider media URL was not found. The same URL will not be retried."
            PlaybackDiagnostics.record(state.context, "RECOVERY_NOT_APPLICABLE", state.source.type.name,
                item.kind.name, player.currentPosition, bufferAhead(player), state.attempts, error,
                "reason=http_404_no_same_url_retry extensionRefreshAttempted=${state.xtreamExtensionRefreshAttempted}")
            return
        }
        val apiSource = XtreamM3uApiCapability.providerSource(state.context, state.source)
        if (apiSource == null) {
            state.uiMessage = "Provider media URL was not found · HTTP 404. No verified Xtream API is available for this source."
            return
        }
        state.xtreamExtensionRefreshAttempted = true
        val position = player.currentPosition.coerceAtLeast(0L)
        val resume = player.playWhenReady
        val trackParameters = player.trackSelectionParameters
        val oldExtension = item.extension.ifBlank { "unknown" }
        state.uiMessage = "Checking the provider's VOD format…"
        state.retryJob = scope.launch {
            try {
                val xtreamProvider = XtreamProvider(apiSource)
                val location = withContext(Dispatchers.IO) {
                    xtreamProvider.refreshMediaLocation(state.item, forceServerRefresh = true)
                }
                if (location == null) {
                    state.uiMessage = "The provider did not return a usable refreshed media location."
                    PlaybackDiagnostics.record(state.context, "XTREAM_EXTENSION_REFRESH_NOT_AVAILABLE",
                        state.source.type.name, item.kind.name, position, bufferAhead(player), 1, error,
                        "previousExtension=$oldExtension alternateExtensionPresent=false")
                    return@launch
                }
                val freshUrl = xtreamProvider.playbackUrl(state.item, location)
                if (freshUrl.isBlank() || freshUrl == state.url) {
                    state.uiMessage = "The provider returned the same media location; it cannot be retried."
                    PlaybackDiagnostics.record(state.context, "XTREAM_EXTENSION_REFRESH_NOT_AVAILABLE",
                        state.source.type.name, item.kind.name, position, bufferAhead(player), 1, error,
                        "previousExtension=$oldExtension providerExtension=${location.extension} streamIdChanged=${location.streamId != (if (item.kind == Kind.SERIES) item.id.substringAfterLast('/') else item.id)} urlChanged=false")
                    return@launch
                }
                val refreshed = state.item.copy(extension = location.extension)
                state.item = refreshed
                // Persist only a changed extension. The provider's stream ID is a
                // playback locator, not the local row identity used by history/subtitles.
                if (!refreshed.extension.equals(item.extension, true)) {
                    withContext(Dispatchers.IO) {
                        val db = CatalogDatabase(state.context)
                        try { db.putMedia(listOf(refreshed)) } finally { db.close() }
                    }
                }
                state.url = freshUrl
                PlayerBackgroundRuntime.updateResolvedUrl(player, freshUrl)
                val refreshedMediaItem = IptvPlaybackFactory.mediaItem(
                    player, freshUrl, state.source.server, state.mimeType, state.cacheKey
                )
                player.setMediaItem(refreshedMediaItem, position)
                player.trackSelectionParameters = trackParameters
                state.pendingRecoveryPosition = position
                state.pendingRecoveryAttempt = 1
                state.pendingRecoveryReason = "xtream_extension_refresh"
                player.prepare()
                player.playWhenReady = resume
                state.uiMessage = "Retrying with the provider's refreshed media location…"
                PlaybackKeepAliveService.refresh(state.context)
                PlaybackDiagnostics.record(state.context, "XTREAM_EXTENSION_REFRESHED",
                    state.source.type.name, item.kind.name, position, bufferAhead(player), 1, error,
                    "previousExtension=$oldExtension newExtension=${location.extension} streamIdChanged=${location.streamId != (if (item.kind == Kind.SERIES) item.id.substringAfterLast('/') else item.id)} route=${if (item.kind == Kind.MOVIE) "movie" else "series"} immediateRetry=true")
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                state.uiMessage = "The provider's media location could not be refreshed."
                PlaybackDiagnostics.record(state.context, "XTREAM_EXTENSION_REFRESH_FAILED",
                    state.source.type.name, item.kind.name, position, bufferAhead(player), 1, error,
                    "failureType=${failure.javaClass.simpleName}")
            } finally {
                state.retryJob = null
            }
        }
    }

    private suspend fun resolveUrl(context: Context, source: Source, item: MediaEntry, forcePortalHandshake: Boolean = false): String =
        com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(
            context, source, item, forceProviderRefresh = forcePortalHandshake
        )

    private fun bufferAhead(player: ExoPlayer): Long =
        (player.bufferedPosition - player.currentPosition).coerceAtLeast(0L)

    private fun terminalMessage(status: Int?, error: PlaybackException, prefix: String): String =
        if (status != null) "$prefix · HTTP $status. Review this source's Playback connection options or try again."
        else "$prefix · ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}. Check the source connection and try again."
}
