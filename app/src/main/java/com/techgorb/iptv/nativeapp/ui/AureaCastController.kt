package com.techgorb.iptv.nativeapp.ui

import android.net.Uri
import androidx.appcompat.app.AppCompatActivity
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.TextTrackStyle
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import android.os.Handler
import android.os.Looper
import com.techgorb.iptv.nativeapp.R
import org.json.JSONObject
import java.util.UUID

/** Small sender-side wrapper. Google Cast owns discovery/session reconnect; AUREA supplies media metadata and provider handoff data. */
class AureaCastController(
    private val activity: AppCompatActivity,
    routeButton: MediaRouteButton,
    private val listener: Listener
) {
    interface Listener {
        fun onCastSessionConnected(restored: Boolean)
        fun onCastSessionEnded(lastPositionMs: Long)
        fun onCastError(message: String)
        /** The TV reached the end of the title (used for auto next episode). */
        fun onCastItemFinished() {}
    }

    // Watches the TV player for "finished" and logs why the TV stopped (diagnostics).
    private var watchedClient: RemoteMediaClient? = null
    private var loading = false
    private var lastIdleKey = ""
    private val remoteWatcher = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val remote = watchedClient ?: return
            if (remote.playerState != MediaStatus.PLAYER_STATE_IDLE) { lastIdleKey = ""; return }
            val reason = remote.idleReason
            val key = "${remote.mediaInfo?.contentId}:$reason"
            if (key == lastIdleKey) return
            lastIdleKey = key
            val name = when (reason) {
                MediaStatus.IDLE_REASON_FINISHED -> "finished"; MediaStatus.IDLE_REASON_ERROR -> "error"
                MediaStatus.IDLE_REASON_CANCELED -> "stopped"; MediaStatus.IDLE_REASON_INTERRUPTED -> "replaced"; else -> "none"
            }
            if (reason != MediaStatus.IDLE_REASON_NONE) log("TV_IDLE", "reason=$name")
            // The TV started, then gave up (a load still in progress reports its own error).
            if (reason == MediaStatus.IDLE_REASON_ERROR && !loading) listener.onCastError(
                "The TV couldn't play this video. Its format or audio (often AC3/DTS in MKV files) isn't supported by the TV. " +
                    "Try another version of the title, or play it on the phone.")
            if (reason == MediaStatus.IDLE_REASON_FINISHED) listener.onCastItemFinished()
        }
    }

    private fun watch(session: CastSession?) {
        val client = session?.remoteMediaClient
        if (client === watchedClient) return
        runCatching { watchedClient?.unregisterCallback(remoteWatcher) }
        watchedClient = client
        lastIdleKey = ""
        runCatching { client?.registerCallback(remoteWatcher) }
    }

    private val configuredReceiverId = runCatching {
        activity.getString(R.string.aurea_cast_receiver_app_id).trim()
    }.getOrDefault("")
    val hasCustomReceiver: Boolean = configuredReceiverId.isNotBlank() && !configuredReceiverId.startsWith("REPLACE_", true)
    private var castContext: CastContext? = null
    private var attached = false
    private var lastPositionMs = 0L
    private val mainHandler = Handler(Looper.getMainLooper())

    private fun log(event: String, details: String = "") =
        com.techgorb.iptv.nativeapp.data.AppLog.record(activity, "CAST", event, details)

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = log("SESSION_STARTING", "receiver=${if (hasCustomReceiver) "aurea" else "default"}")
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            log("SESSION_STARTED")
            watch(session)
            listener.onCastSessionConnected(false)
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            log("SESSION_START_FAILED", "code=$error")
            listener.onCastError("Could not connect to the TV. Check that it is available on the same network.")
        }
        override fun onSessionEnding(session: CastSession) {
            lastPositionMs = positionMs()
        }
        override fun onSessionEnded(session: CastSession, error: Int) {
            log("SESSION_ENDED", "code=$error")
            watch(null)
            com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.stopCastRelay()
            CastRelayService.stop(activity.applicationContext)
            lastPositionMs = runCatching { session.remoteMediaClient?.approximateStreamPosition ?: lastPositionMs }.getOrDefault(lastPositionMs)
            listener.onCastSessionEnded(lastPositionMs)
            lastPositionMs = 0L
        }
        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            watch(session)
            listener.onCastSessionConnected(true)
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            log("SESSION_RESUME_FAILED", "code=$error")
            listener.onCastError("The TV connection could not be restored.")
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) {
            lastPositionMs = positionMs()
        }
    }

    init {
        if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) {
            // The TV is the screen: no casting from it. Google Cast is never started, which saves
            // its start-up and the device discovery on the network every time a player opens.
            routeButton.visibility = android.view.View.GONE
            routeButton.isEnabled = false
        } else {
            try {
                castContext = CastContext.getSharedInstance(activity)
                CastButtonFactory.setUpMediaRouteButton(activity.applicationContext, routeButton)
            } catch (e: Exception) {
                com.techgorb.iptv.nativeapp.data.AppLog.recordError(activity, "CAST", "CAST_UNAVAILABLE", e,
                    "Google Play services Cast could not start on this device")
            }
            // One Cast menu for every kind of TV: Google Cast devices and DLNA smart TVs
            // (Samsung, LG, …). Which one plays is decided by the TV picked.
            DlnaCast.register(activity)
            routeButton.routeSelector = androidx.mediarouter.media.MediaRouteSelector.Builder()
                .apply { runCatching { castContext?.mergedSelector }.getOrNull()?.let { addSelector(it) } }
                .addControlCategory(DlnaCast.CATEGORY)
                .build()
            routeButton.isEnabled = true
        }
    }

    private val dlnaEvents = object : DlnaCast.Events {
        override fun dlnaConnected(restored: Boolean) { log("DLNA_SESSION_STARTED"); listener.onCastSessionConnected(restored) }
        override fun dlnaEnded(lastPositionMs: Long) { log("DLNA_SESSION_ENDED"); listener.onCastSessionEnded(lastPositionMs) }
        override fun dlnaError(message: String) = listener.onCastError(message)
        override fun dlnaFinished() = listener.onCastItemFinished()
    }

    /** A DLNA smart TV is in use (not Google Cast). */
    private val dlna: Boolean get() = DlnaCast.isActive

    fun attach() {
        if (!com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) {
            DlnaCast.events = dlnaEvents
            if (DlnaCast.isActive && DlnaCast.mediaLoaded) listener.onCastSessionConnected(true)
        }
        val context = castContext ?: return
        if (!attached) {
            context.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            attached = true
        }
        val session = context.sessionManager.currentCastSession
        watch(session)
        if (session != null && runCatching { session.remoteMediaClient?.hasMediaSession() == true }.getOrDefault(false)) {
            listener.onCastSessionConnected(true)
        }
    }

    fun detach() {
        if (DlnaCast.events === dlnaEvents) DlnaCast.events = null
        val context = castContext ?: return
        if (attached) {
            runCatching { context.sessionManager.removeSessionManagerListener(sessionListener, CastSession::class.java) }
            attached = false
        }
        watch(null)
    }

    /** Loads a public URL on Google's default receiver, or sends private provider data only to the registered AUREA receiver. */
    /**
     * Fresh provider link for the relay when the TV seeks and the old link was
     * single-use or expired (Stalker, Xtream redirects). Runs on a relay thread.
     */
    private fun linkRefresher(sourceId: Long, kindName: String, uid: String): (() -> String?)? {
        if (sourceId <= 0L || uid.isBlank()) return null
        val ctx = activity.applicationContext
        return {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    val db = com.techgorb.iptv.nativeapp.data.CatalogDatabase(ctx)
                    val source = db.source(sourceId) ?: return@runBlocking null
                    if (source.type == com.techgorb.iptv.nativeapp.data.SourceType.M3U &&
                        com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.providerSource(ctx, source) == null) return@runBlocking null
                    val kind = runCatching { com.techgorb.iptv.nativeapp.data.Kind.valueOf(kindName) }.getOrNull() ?: return@runBlocking null
                    val item = db.mediaById(sourceId, kind, uid) ?: return@runBlocking null
                    com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(ctx, source, item, forceProviderRefresh = true)
                }
            }.onSuccess { log("RELAY_LINK_REFRESHED", "ok=${!it.isNullOrBlank()}") }
             .onFailure { log("RELAY_LINK_REFRESH_FAILED", it.javaClass.simpleName) }
             .getOrNull()
        }
    }

    fun load(
        title: String,
        isLive: Boolean,
        mimeType: String,
        currentTimeMs: Long,
        providerPayload: JSONObject,
        defaultReceiverUrl: String?,
        relayRawUrl: String? = null,
        relaySourceId: Long = -1L,
        relayKind: String = "",
        relayUid: String = "",
        completion: (Boolean, String?) -> Unit
    ) {
        val userCompletion = completion
        @Suppress("NAME_SHADOWING")
        val completion: (Boolean, String?) -> Unit = { ok, reason ->
            log(if (ok) "PLAYING_ON_TV" else "CAST_FAILED", if (ok) "" else "reason=\"${reason.orEmpty().take(160)}\"")
            userCompletion(ok, reason)
        }
        if (dlna) { loadOnSmartTv(title, isLive, currentTimeMs, providerPayload, defaultReceiverUrl, relayRawUrl, relaySourceId, relayKind, relayUid, completion); return }
        val session = castContext?.sessionManager?.currentCastSession
        val remote = session?.remoteMediaClient
        if (session == null || remote == null) {
            completion(false, "Choose a TV from the Cast menu first.")
            return
        }
        var mediaUrl = if (hasCustomReceiver) "urn:aurea:cast:provider-media" else defaultReceiverUrl
        var relayContentType: String? = null
        var mode = if (hasCustomReceiver) "aurea_receiver" else "direct"
        if (!hasCustomReceiver && mediaUrl.isNullOrBlank() && !relayRawUrl.isNullOrBlank()) {
            // Provider streams that need headers/credentials: the phone relays them
            // over Wi-Fi, so the TV never sees the login and gets the right headers.
            mediaUrl = try {
                com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.registerForCast(relayRawUrl,
                    refresh = linkRefresher(relaySourceId, relayKind, relayUid))
            } catch (e: Exception) {
                completion(false, e.message ?: "Could not start the phone relay for casting.")
                return
            }
            relayContentType = com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.castContentType(mediaUrl)
            mode = "phone_relay"
        }
        if (mediaUrl.isNullOrBlank()) {
            completion(false, "This stream can’t be cast.")
            return
        }
        log("LOAD_REQUESTED", "mode=$mode live=$isLive type=${relayContentType ?: mimeType.ifBlank { "auto" }} kind=${providerPayload.optString("kind")}")
        val providerCredentials = if (hasCustomReceiver) providerPayload.toString() else null
        if (providerCredentials != null && providerCredentials.length > MAX_CAST_CREDENTIALS_CHARS) {
            completion(false, "The provider handoff is too large to send safely to the TV.")
            return
        }
        val metadataType = when {
            isLive -> MediaMetadata.MEDIA_TYPE_GENERIC
            providerPayload.optString("kind") == "series" -> MediaMetadata.MEDIA_TYPE_TV_SHOW
            else -> MediaMetadata.MEDIA_TYPE_MOVIE
        }
        val metadata = MediaMetadata(metadataType).apply {
            putString(MediaMetadata.KEY_TITLE, title.take(160))
            putString(MediaMetadata.KEY_SUBTITLE, if (isLive) "Live TV" else "AUREA")
        }
        val contentType = (relayContentType ?: mimeType.ifBlank {
            providerPayload.optString("contentType").ifBlank { inferMimeType(defaultReceiverUrl ?: providerPayload.optString("mediaUrl")) }
        }).let { if (it.equals("video/x-matroska", true)) "video/mp4" else it } // see LocalStreamProxy.castContentType
        // A unique non-secret content ID lets the sender distinguish a fresh
        // LOAD from the receiver's previous item when changing Live channels.
        val resolvedMediaUrl: String = mediaUrl ?: return
        val loadContentId = if (hasCustomReceiver) "$resolvedMediaUrl:${UUID.randomUUID()}" else resolvedMediaUrl
        val sub = subtitle
        val info = MediaInfo.Builder(loadContentId)
            .setContentType(contentType)
            .setStreamType(if (isLive) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setMetadata(metadata)
            .apply { if (sub != null) withSubtitle(this, sub) }
            .build()
        lastCredentials = providerCredentials
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(currentTimeMs.coerceAtLeast(0L))
            .apply {
                if (sub != null) setActiveTrackIds(longArrayOf(SUBTITLE_TRACK_ID))
                if (hasCustomReceiver) {
                    setCredentials(providerCredentials ?: "")
                    setCredentialsType(AUREA_CREDENTIALS_TYPE)
                }
            }
            .build()
        var finished = false
        var statusCallback: RemoteMediaClient.Callback? = null
        var timeout: Runnable? = null
        loading = true
        fun finish(success: Boolean, reason: String?) {
            if (finished) return
            finished = true
            loading = false
            timeout?.let(mainHandler::removeCallbacks)
            statusCallback?.let { callback -> runCatching { remote.unregisterCallback(callback) } }
            if (success) {
                lastPositionMs = currentTimeMs.coerceAtLeast(0L)
                // The phone serves this stream (relay or downloaded file): keep it alive in the background.
                if (mode == "phone_relay" || providerPayload.optString("type") == "local-file") {
                    CastRelayService.start(activity.applicationContext, title)
                    CastRelayService.offerUnrestrictedBattery(activity)
                }
            }
            completion(success, reason)
        }
        try {
            // A successful LOAD command only means the receiver accepted the request.
            // Wait until its remote player actually reaches PLAYING before the caller
            // releases the phone-side provider connection. This prevents a false
            // handoff when a receiver accepts a URL but cannot fetch/decode it.
            timeout = Runnable {
                finish(false, "The TV accepted the request but did not start playback. Check provider access and stream compatibility.")
            }
            statusCallback = object : RemoteMediaClient.Callback() {
                override fun onStatusUpdated() {
                    val thisLoadIsActive = remote.mediaInfo?.contentId == loadContentId
                    when (remote.playerState) {
                        MediaStatus.PLAYER_STATE_PLAYING -> if (thisLoadIsActive) finish(true, null)
                        MediaStatus.PLAYER_STATE_IDLE -> if (thisLoadIsActive && remote.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                            log("TV_PLAYER_ERROR", "idleReason=error type=$contentType")
                            finish(false, "The TV could not open this provider stream. It may require unsupported authentication, headers or codecs.")
                        }
                    }
                }
            }
            remote.registerCallback(statusCallback!!)
            timeout?.let { mainHandler.postDelayed(it, 30_000L) }
            remote.load(request).setResultCallback { result ->
                if (!result.status.isSuccess) {
                    finish(false, result.status.statusMessage?.takeIf { it.isNotBlank() }
                        ?: "The TV could not accept this playback request.")
                } else {
                    if (remote.playerState == MediaStatus.PLAYER_STATE_PLAYING && remote.mediaInfo?.contentId == loadContentId)
                        finish(true, null)
                }
            }
        } catch (e: Exception) {
            log("LOAD_EXCEPTION", e.javaClass.simpleName)
            finish(false, "The TV rejected the playback request.")
        }
    }

    /**
     * DLNA smart TV: its own player opens a link. A public link or a downloaded file goes
     * as it is; a provider stream goes through the phone relay, so the TV never needs the
     * login or special headers.
     */
    private fun loadOnSmartTv(title: String, isLive: Boolean, currentTimeMs: Long, providerPayload: JSONObject,
                              directUrl: String?, relayRawUrl: String?, relaySourceId: Long, relayKind: String, relayUid: String,
                              completion: (Boolean, String?) -> Unit) {
        val local = providerPayload.optString("type") == "local-file"
        var mode = "direct"
        val url = when {
            !directUrl.isNullOrBlank() -> directUrl
            !relayRawUrl.isNullOrBlank() -> try {
                mode = "phone_relay"
                com.techgorb.iptv.nativeapp.provider.LocalStreamProxy.registerForCast(relayRawUrl,
                    refresh = linkRefresher(relaySourceId, relayKind, relayUid), smartTv = true)
            } catch (e: Exception) {
                completion(false, e.message ?: "Could not start the phone relay for casting."); return
            }
            else -> providerPayload.optString("mediaUrl").takeIf { it.startsWith("http", true) }
        }
        if (url.isNullOrBlank()) { completion(false, "This stream can’t be cast."); return }
        val mime = providerPayload.optString("contentType").takeIf { local && it.isNotBlank() && !it.contains("mpegurl", true) }
            ?: DlnaCast.mimeFor(url, isLive)
        log("LOAD_REQUESTED", "mode=$mode target=dlna live=$isLive type=$mime")
        loading = true
        DlnaCast.load(title, url, mime, isLive, currentTimeMs) { ok, reason ->
            loading = false
            if (ok && (mode == "phone_relay" || local)) {
                CastRelayService.start(activity.applicationContext, title)
                CastRelayService.offerUnrestrictedBattery(activity)
            }
            completion(ok, reason)
        }
    }

    /** A subtitle the TV shows as a text track (WebVTT served by the phone). */
    data class CastSubtitle(val url: String, val language: String)

    /** Sent with the next [load]; [applySubtitle] changes it during playback. */
    var subtitle: CastSubtitle? = null
    private var lastCredentials: String? = null

    private fun withSubtitle(builder: MediaInfo.Builder, sub: CastSubtitle) {
        val track = MediaTrack.Builder(SUBTITLE_TRACK_ID, MediaTrack.TYPE_TEXT)
            .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
            .setContentId(sub.url)
            .setContentType("text/vtt")
            .setName("Subtitles")
            .apply { sub.language.takeIf { it.length in 2..3 && it.all(Char::isLetter) }?.let { setLanguage(it) } }
            .build()
        val look = SubtitleAppearanceSettings.load(activity)
        val style = TextTrackStyle().apply {
            fontScale = (look.fontSizeSp / 18f).coerceIn(0.6f, 2f)
            foregroundColor = look.textColor
            backgroundColor = look.backgroundArgb
            edgeType = TextTrackStyle.EDGE_TYPE_DROP_SHADOW
            edgeColor = android.graphics.Color.BLACK
        }
        builder.setMediaTracks(listOf(track)).setTextTrackStyle(style)
    }

    /**
     * Shows [sub] on the TV, or turns subtitles off (null). The TV's track list is fixed
     * per load, so a new or re-timed subtitle reloads the same stream at the current
     * position (a short pause); turning them off needs no reload.
     */
    fun applySubtitle(sub: CastSubtitle?, completion: (Boolean) -> Unit = {}) {
        subtitle = sub
        if (dlna) return completion(false)   // smart TVs (DLNA) take no subtitle track from us
        val remote = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return completion(false)
        val current = remote.mediaInfo ?: return completion(false)
        if (sub == null) {
            runCatching { remote.setActiveMediaTracks(longArrayOf()).setResultCallback { completion(it.status.isSuccess) } }
                .onFailure { completion(false) }
            return
        }
        val contentId = current.contentId ?: return completion(false)
        val info = MediaInfo.Builder(contentId)
            .setContentType(current.contentType ?: "video/mp4")
            .setStreamType(current.streamType)
            .apply { current.metadata?.let { setMetadata(it) }; current.customData?.let { setCustomData(it) } }
            .apply { withSubtitle(this, sub) }
            .build()
        val live = current.streamType == MediaInfo.STREAM_TYPE_LIVE
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(!remote.isPaused)
            .setCurrentTime(if (live) 0L else remote.approximateStreamPosition.coerceAtLeast(0L))
            .setActiveTrackIds(longArrayOf(SUBTITLE_TRACK_ID))
            .apply {
                val credentials = lastCredentials
                if (hasCustomReceiver && credentials != null) {
                    setCredentials(credentials); setCredentialsType(AUREA_CREDENTIALS_TYPE)
                }
            }
            .build()
        log("SUBTITLE_SENT", "reload=true")
        runCatching { remote.load(request).setResultCallback { completion(it.status.isSuccess) } }
            .onFailure { completion(false) }
    }

    fun hasSession(): Boolean = dlna || castContext?.sessionManager?.currentCastSession != null

    fun isConnected(): Boolean = if (dlna) DlnaCast.mediaLoaded else runCatching {
        castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.hasMediaSession() == true
    }.getOrDefault(false)

    fun isPlayingTitle(title: String): Boolean = if (dlna) DlnaCast.mediaLoaded && DlnaCast.title == title else runCatching {
        val remote = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return@runCatching false
        remote.hasMediaSession() && remote.mediaInfo?.metadata?.getString(MediaMetadata.KEY_TITLE) == title
    }.getOrDefault(false)

    fun isPlaying(): Boolean = if (dlna) DlnaCast.isPlaying() else runCatching {
        castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.isPlaying == true
    }.getOrDefault(false)

    fun positionMs(): Long = if (dlna) DlnaCast.positionNow() else runCatching {
        castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.approximateStreamPosition
            ?.coerceAtLeast(0L) ?: lastPositionMs
    }.getOrDefault(lastPositionMs)

    fun durationMs(): Long = if (dlna) DlnaCast.durationMs else runCatching {
        castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.streamDuration
            ?.coerceAtLeast(0L) ?: 0L
    }.getOrDefault(0L)

    fun togglePlayback() {
        if (dlna) return DlnaCast.togglePlayback()
        val remote = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        runCatching { if (remote.isPlaying) remote.pause() else remote.play() }
    }

    fun seekTo(positionMs: Long) {
        if (dlna) return DlnaCast.seekTo(positionMs)
        val remote = castContext?.sessionManager?.currentCastSession?.remoteMediaClient ?: return
        runCatching { remote.seek(MediaSeekOptions.Builder().setPosition(positionMs.coerceAtLeast(0L)).build()) }
    }

    fun deviceName(): String = if (dlna) DlnaCast.active?.name ?: "TV" else runCatching {
        castContext?.sessionManager?.currentCastSession?.castDevice?.friendlyName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "TV"

    /** Current TV volume, 0..1. */
    fun volume(): Double = if (dlna) DlnaCast.volume else runCatching { castContext?.sessionManager?.currentCastSession?.volume }.getOrNull() ?: 0.0

    /** TV volume, 0..1 (step = ±0.05). */
    fun adjustVolume(step: Double) {
        if (dlna) return DlnaCast.setVolume(DlnaCast.volume + step)
        val session = castContext?.sessionManager?.currentCastSession ?: return
        runCatching { session.volume = (session.volume + step).coerceIn(0.0, 1.0) }
    }

    fun endSession(stopReceiver: Boolean = true) {
        if (dlna) return DlnaCast.end(stopTv = stopReceiver)
        runCatching { castContext?.sessionManager?.endCurrentSession(stopReceiver) }
    }

    companion object {
        const val AUREA_CREDENTIALS_TYPE = "com.aurea.cast.provider.v1"
        private const val SUBTITLE_TRACK_ID = 1L
        private const val MAX_CAST_CREDENTIALS_CHARS = 16_384

        private fun inferMimeType(url: String): String {
            val path = runCatching { Uri.parse(url).path.orEmpty().lowercase() }.getOrDefault("")
            return when {
                path.endsWith(".m3u8") -> "application/x-mpegURL"
                path.endsWith(".mpd") -> "application/dash+xml"
                path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
                path.endsWith(".ts") -> "video/mp2t"
                path.endsWith(".mp3") -> "audio/mpeg"
                path.endsWith(".aac") -> "audio/aac"
                else -> "application/x-mpegURL"
            }
        }
    }
}

/** Builds a small provider-specific handoff. Secrets are sent in Cast credentials, never in media metadata. */
object AureaCastPayloadFactory {
    fun fromSource(source: com.techgorb.iptv.nativeapp.data.Source,
                   item: com.techgorb.iptv.nativeapp.data.MediaEntry,
                   resolvedUrl: String): JSONObject = when (source.type) {
        com.techgorb.iptv.nativeapp.data.SourceType.XTREAM -> xtream(
            com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer.normalizeXtreamServer(source.server),
            source.username, source.password,
            when (item.kind) {
                com.techgorb.iptv.nativeapp.data.Kind.LIVE -> "live"
                com.techgorb.iptv.nativeapp.data.Kind.MOVIE -> "movie"
                com.techgorb.iptv.nativeapp.data.Kind.SERIES -> "series"
            },
            if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.SERIES && item.parentId.isNotBlank()) item.id.substringAfterLast('/') else item.id,
            item.extension
        ).put("allowInsecureHttp", source.allowInsecureHttp)
            .put("catalogId", if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.SERIES) item.parentId.ifBlank { item.id.substringBeforeLast('/', item.id) } else item.id)
            .put("seriesId", if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.SERIES) item.parentId.ifBlank { item.id.substringBeforeLast('/', "") } else "")
            .put("episodeId", if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.SERIES) item.id.substringAfterLast('/') else "")
        com.techgorb.iptv.nativeapp.data.SourceType.M3U -> m3u(resolvedUrl.ifBlank { item.url }, item.kind.name.lowercase())
            .put("allowInsecureHttp", source.allowInsecureHttp)
        com.techgorb.iptv.nativeapp.data.SourceType.STALKER -> stalkerResolved(resolvedUrl.ifBlank { item.url }, item.kind.name.lowercase())
            .put("allowInsecureHttp", source.allowInsecureHttp)
    }

    fun xtream(server: String, username: String, password: String, kind: String, streamId: String, extension: String): JSONObject {
        require(server.length <= 2048 && (server.startsWith("http://", true) || server.startsWith("https://", true))) { "Invalid Xtream server address" }
        require(username.isNotBlank() && password.isNotBlank() && username.length <= 512 && password.length <= 512) { "Xtream credentials are missing or too long" }
        require(streamId.isNotBlank() && streamId.length <= 256 && !streamId.contains('/') && !streamId.contains('\\')) { "Invalid stream ID" }
        val ext = extension.ifBlank { if (kind == "live") "ts" else "mp4" }
        require(Regex("[A-Za-z0-9]{1,12}").matches(ext)) { "Invalid stream extension" }
        val contentType = when (ext.lowercase()) {
            "m3u8" -> "application/x-mpegURL"
            "mpd" -> "application/dash+xml"
            "mp4", "m4v" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "aac" -> "audio/aac"
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            else -> if (kind == "live") "video/mp2t" else "video/mp4"
        }
        return JSONObject()
            .put("type", "xtream")
            .put("kind", kind)
            .put("server", server.trimEnd('/'))
            .put("username", username)
            .put("password", password)
            .put("streamId", streamId)
            .put("extension", ext)
            .put("contentType", contentType)
            .put("allowInsecureHttp", false)
    }

    fun m3u(mediaUrlWithHeaders: String, kind: String): JSONObject {
        val request = com.techgorb.iptv.nativeapp.provider.PlaylistUrls.parse(mediaUrlWithHeaders)
        val uri = Uri.parse(request.url)
        require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) { "Only HTTP(S) M3U streams can be Cast" }
        require(request.url.length <= 8192) { "The M3U playback address is too long to hand off securely" }
        val headers = JSONObject()
        val unsupportedHeaders = org.json.JSONArray()
        // Browser-based Cast receivers cannot override several forbidden Fetch
        // headers (Cookie, Host, Origin, Referer, User-Agent). Retain their names
        // (never values) so the receiver can fail clearly instead of silently
        // trying a stream without authentication headers.
        request.headers.forEach { (key, value) ->
            val normalized = key.lowercase()
            val supported = normalized == "authorization" || normalized in setOf(
                "x-api-key", "x-auth-token", "x-playback-token", "x-iptv-token"
            )
            if (supported && value.isNotBlank() && value.length <= 2048 && !value.contains('\r') && !value.contains('\n')) {
                headers.put(key, value)
            } else if (!supported && value.isNotBlank()) {
                unsupportedHeaders.put(key.take(64))
            }
        }
        return JSONObject()
            .put("type", "m3u")
            .put("kind", kind)
            .put("mediaUrl", request.url)
            .put("contentType", inferUrlMime(request.url))
            .put("headers", headers)
            .put("unsupportedHeaders", unsupportedHeaders)
    }

    /** Stalker URLs are already provider-resolved on the phone. Browser receivers cannot perform every MAG portal handshake. */
    /** Casts an offline file through the phone's short-lived LAN HTTP server. */
    fun localFile(mediaUrl: String, mimeType: String, extension: String = ""): JSONObject {
        val uri = Uri.parse(mediaUrl)
        require(uri.scheme.equals("http", true) && !uri.host.isNullOrBlank() && !uri.encodedAuthority.orEmpty().contains('@')) {
            "The local download is not reachable over the home network"
        }
        require(mediaUrl.length <= 8192) { "The local playback address is too long" }
        val fallbackMime = when (extension.trim().trimStart('.').lowercase()) {
            "mkv" -> "video/x-matroska"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"
            "aac", "m4a" -> "audio/mp4"
            else -> inferUrlMime(mediaUrl)
        }
        return JSONObject().put("type", "local-file").put("mediaUrl", mediaUrl)
            .put("contentType", mimeType.ifBlank { fallbackMime })
            .put("allowInsecureHttp", true)
    }

    fun stalkerResolved(resolvedUrl: String, kind: String): JSONObject {
        val request = com.techgorb.iptv.nativeapp.provider.PlaylistUrls.parse(resolvedUrl)
        val uri = Uri.parse(request.url)
        require(uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) { "The provider did not return a Cast-compatible URL" }
        require(request.url.length <= 8192) { "The provider playback address is too long to hand off securely" }
        return JSONObject().put("type", "stalker-resolved").put("kind", kind)
            .put("mediaUrl", request.url).put("contentType", inferUrlMime(request.url))
    }

    private fun inferUrlMime(url: String): String {
        val path = runCatching { Uri.parse(url).path.orEmpty().lowercase() }.getOrDefault("")
        return when {
            path.endsWith(".m3u8") -> "application/x-mpegURL"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
            path.endsWith(".mp3") -> "audio/mpeg"
            path.endsWith(".aac") -> "audio/aac"
            else -> "video/mp2t"
        }
    }

    /** The standard Google receiver can open a public playlist URL or AUREA's token-protected LAN file URL. */
    fun publicDefaultReceiverUrl(payload: JSONObject): String? {
        val payloadType = payload.optString("type")
        if (payloadType == "local-file") {
            val local = payload.optString("mediaUrl")
            val localUri = runCatching { Uri.parse(local) }.getOrNull() ?: return null
            if (!localUri.scheme.equals("http", true) || localUri.host.isNullOrBlank() || localUri.encodedAuthority.orEmpty().contains('@')) return null
            return local
        }
        if (payloadType != "m3u" || payload.optJSONObject("headers")?.length() != 0) return null
        if ((payload.optJSONArray("unsupportedHeaders")?.length() ?: 0) > 0) return null
        val url = payload.optString("mediaUrl")
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return null
        if (uri.encodedAuthority.orEmpty().contains('@')) return null
        if (uri.scheme.equals("http", true) && !payload.optBoolean("allowInsecureHttp", false)) return null
        val pathSegments = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        if (pathSegments.any { it.equals("get.php", true) || it.equals("player_api.php", true) }) return null
        val pathHasCredentialRoute = pathSegments.indices.any { index ->
            pathSegments[index].lowercase() in setOf("live", "movie", "series") &&
                index + 2 < pathSegments.size && pathSegments[index + 1].isNotBlank() && pathSegments[index + 2].isNotBlank()
        }
        if (pathHasCredentialRoute) return null
        val sensitiveKeys = setOf("username", "user", "password", "pass", "token", "auth", "authorization", "apikey", "api_key", "signature", "sig", "session", "mac", "key")
        val query = uri.encodedQuery.orEmpty().split('&').map { it.substringBefore('=').lowercase() }
        if (query.any { key -> key in sensitiveKeys || sensitiveKeys.any { sensitive -> key.startsWith("${sensitive}_") || key.endsWith("_${sensitive}") } }) return null
        return url
    }
}
