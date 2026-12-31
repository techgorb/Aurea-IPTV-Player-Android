package com.techgorb.iptv.nativeapp.provider

import androidx.annotation.OptIn

import android.content.Context
import android.media.MediaCodecList
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.PlaceholderDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.datasource.HttpDataSource
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.ConnectException
import java.io.EOFException
import com.techgorb.iptv.nativeapp.data.OfflineMediaCache
import androidx.media3.common.util.UnstableApi
import java.io.IOException
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import java.util.WeakHashMap
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/** Media3 streaming tuned for IPTV: fast channel start, per-source user agent, redirect-friendly. */
@OptIn(UnstableApi::class)
object IptvPlaybackFactory {
    private data class HttpProfile(val factory: HttpDataSource.Factory, val userAgent: String)
    private val httpFactories=WeakHashMap<ExoPlayer,HttpProfile>()

    /** Retry only transient transport/server failures. Bad requests and authorization
     * failures are surfaced promptly so MobilePlayerActivity can refresh the provider URL. */
    private class IptvLoadErrorPolicy(private val live: Boolean = false) : DefaultLoadErrorHandlingPolicy(4) {
        override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
            val error = loadErrorInfo.exception
            val responseCode = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
                .firstOrNull()?.responseCode
            if (responseCode != null) {
                if (responseCode in setOf(408, 425, 429, 500, 502, 503, 504)) {
                    if (loadErrorInfo.errorCount > 4) return androidx.media3.common.C.TIME_UNSET
                    return (500L shl (loadErrorInfo.errorCount - 1).coerceIn(0, 3)).coerceAtMost(4_000L)
                }
                // Live: a one-connection account refuses the new channel (401/403/458/509) while the
                // previous channel's connection is still closing. Ask again shortly, twice.
                if (live && responseCode in setOf(401, 403, 458, 509) && loadErrorInfo.errorCount <= 2)
                    return 1_500L * loadErrorInfo.errorCount
                // Do not repeatedly issue an identical rejected HTTP request.
                if (responseCode in 400..499) return androidx.media3.common.C.TIME_UNSET
            }
            val causes = generateSequence<Throwable>(error) { it.cause }.toList()
            val transientTransport = causes.any {
                it is SocketTimeoutException || it is SocketException || it is UnknownHostException ||
                    it is ConnectException || it is EOFException
            }
            if (transientTransport) {
                if (loadErrorInfo.errorCount > 4) return androidx.media3.common.C.TIME_UNSET
                return (500L shl (loadErrorInfo.errorCount - 1).coerceIn(0, 3)).coerceAtMost(4_000L)
            }
            return super.getRetryDelayMsFor(loadErrorInfo)
        }
    }
    /** IPTV providers routinely bounce http<->https between portal and edge servers. */
    const val CROSS_PROTOCOL_DEFAULT=true
    fun allowCrossProtocol(context:Context,sourceId:Long):Boolean =
        context.getSharedPreferences("native_tv_playback_network",Context.MODE_PRIVATE)
            .getBoolean("allow_cross_protocol_$sourceId",CROSS_PROTOCOL_DEFAULT)

    fun create(
        context:Context, sourceId:Long=-1L, live:Boolean=true,
        allowInsecureHttp:Boolean=false, backgroundAllowed:Boolean=false,
        offlineCacheId:String?=null, offlineFilePlayback:Boolean=false
    ):ExoPlayer {
        // A player may outlive MobilePlayerActivity while the foreground media
        // service keeps it alive. Never retain an Activity context in the player,
        // renderers or DataSource factory.
        val appContext = context.applicationContext
        val prefs=appContext.getSharedPreferences("native_tv_playback_network",Context.MODE_PRIVATE)
        val chosen=prefs.getString("user_agent_$sourceId","").orEmpty().trim()
        val agent=chosen.takeIf {it.length in 1..150 && !it.contains('\r') && !it.contains('\n')}
            ?: IptvRequestProfiles.aureaUserAgent(android.os.Build.VERSION.RELEASE)
        val allowMediaRedirectsAcrossSchemes = allowInsecureHttp && allowCrossProtocol(context, sourceId)
        // Use OkHttp with AUREA's explicit redirect policy. DefaultHttpDataSource
        // reuses request properties across manual cross-protocol redirects; that can
        // leak M3U Cookie/Authorization headers to a CDN. This interceptor preserves
        // safe playback headers while stripping secrets on every cross-origin hop.
        val mediaHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            // IPTV edge servers can pause briefly between large media chunks.
            .readTimeout(35, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(ProviderMediaRedirectInterceptor(allowMediaRedirectsAcrossSchemes))
            .build()
        val dataSource = OkHttpDataSource.Factory(mediaHttpClient)
            .setUserAgent(agent)
            .setDefaultRequestProperties(IptvRequestProfiles.mediaHeaders(android.os.Build.VERSION.RELEASE) + mapOf("User-Agent" to agent))
        val extractors=DefaultExtractorsFactory()
            // No FLAG_DETECT_ACCESS_UNITS: on streams that mark every frame (an AUD, as broadcast TS does)
            // Media3 1.5.1 then also emitted each 6-byte marker as a picture of its own with the same
            // time. Hardware decoders showed ~13 pictures and stopped while the sound went on: the
            // Xtream Live freeze (checked on a captured channel: 1727 samples instead of 845).
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)
            // Seeking by estimated bitrate is for files. A live TS channel has no length: treated
            // as seekable, a reconnect asked the server for an old byte position (IPTV servers
            // ignore it and replay from their buffer), so the same clip played again and again.
            .setConstantBitrateSeekingEnabled(!live)
        // Start playing after ~1 s of media instead of the 2.5 s default, which is
        // what made every channel switch feel slow. Rebuffer a little more for stability.
        // Low data mode (Settings > Low data mode): cap quality and keep a shorter
        // read-ahead so stopping early does not waste already-downloaded minutes.
        val lowData = offlineCacheId.isNullOrBlank() && !offlineFilePlayback &&
            com.techgorb.iptv.nativeapp.data.FeaturePreferences.lowDataActive(appContext)
        val loadControl=if (lowData && !live) DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 1_500, 5_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build() else if (live) DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 500, 2_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build() else DefaultLoadControl.Builder()
            // Films: up to 50 s ahead, but never more than the memory budget. A time-first
            // 90 s buffer meant 0.5–1 GB for a 4K/8K remux (50–100 Mbit/s): TV boxes ran out
            // of memory and 4K/8K would not play. The byte limit wins now, as in other players.
            .setBufferDurationsMs(15_000, 50_000, 2_000, 4_000)
            .setTargetBufferBytes(if (com.techgorb.iptv.nativeapp.ui.TvFocus.isTvContextPublic(appContext)) 96 * 1024 * 1024 else 64 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        // A decoder retry is an ordered preference, never a codec whitelist. Both
        // hardware and software candidates remain available to Media3 for fallback.
        // The pending marker is consumed here so a failed old session cannot force
        // a future, unrelated title to keep using the same decoder order.
        val decoderModeKey = "decoder_mode_$sourceId"
        val decoderModePendingKey = "decoder_mode_pending_$sourceId"
        val decoderModePending = prefs.getBoolean(decoderModePendingKey, false)
        val requestedDecoderMode = if (decoderModePending) {
            prefs.edit().remove(decoderModePendingKey).apply()
            prefs.getString(decoderModeKey, PlayerDecoderPreference.media3Order(appContext)).orEmpty()
        } else {
            // Recovery overrides are one-shot. Normal sessions follow the user's
            // global Hardware / Software / Auto choice from Playback settings.
            prefs.edit().remove(decoderModeKey).remove("prefer_software_decoder_$sourceId").apply()
            PlayerDecoderPreference.media3Order(appContext)
        }
        val decoderMode = requestedDecoderMode.takeIf {
            it == "default" || it == "hardware_first" || it == "software_first"
        } ?: "hardware_first"
        // Prefer the device's real hardware decoder on the first attempt. Keep
        // every platform candidate in the returned list so Media3 can still
        // fall back where the hardware codec rejects a particular HEVC profile.
        // The decoder inventory is logged once per player for HEVC only; no URLs,
        // credentials or request headers are included.
        val hevcCandidatesLogged = java.util.concurrent.atomic.AtomicBoolean(false)
        val decoderSelector = MediaCodecSelector { mimeType, secure, tunneling ->
            val available = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            if (mimeType.equals(MimeTypes.VIDEO_H265, ignoreCase = true) &&
                hevcCandidatesLogged.compareAndSet(false, true)) {
                val summary = available.take(16).joinToString(separator = ";") { info ->
                    val safeName = info.name.filter { it.isLetterOrDigit() || it in "._-" }.take(80)
                    "$safeName:hardware=${info.hardwareAccelerated}:software=${info.softwareOnly}"
                }
                android.util.Log.i(
                    "AUREADecoder",
                    "source=$sourceId mime=$mimeType secure=$secure tunneling=$tunneling candidates=${available.size} list=$summary"
                )
            }
            when (decoderMode) {
                // Some Android builds report a Google software codec as
                // hardwareAccelerated. Treat well-known software codec names as
                // software regardless of that flag, and put Qualcomm/QTI and other
                // OEM codec names ahead of unknown implementations when the flag is
                // incomplete. Keep every candidate in the list for genuine fallback.
                "hardware_first" -> available.sortedBy { info -> hardwareDecoderRank(info.name, info.hardwareAccelerated, info.softwareOnly) }
                "software_first" -> available.sortedBy { info ->
                    if (isKnownSoftwareCodec(info.name) || info.softwareOnly || !info.hardwareAccelerated) 0 else 1
                }
                else -> available
            }
        }
        // TV, Live: Qualcomm video decoders that move their output from one screen surface to
        // another (full screen -> the Live preview window) kept showing an old frame between new
        // ones, so the preview shook. Media3's own remedy for such decoders: start the decoder
        // afresh on the new surface. Live on TV only; films and phones are unchanged.
        val restartDecoderOnSurfaceChange = live &&
            appContext.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        val renderers=object : DefaultRenderersFactory(appContext) {
            override fun buildVideoRenderers(
                context: android.content.Context, extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: android.os.Handler, eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
                allowedVideoJoiningTimeMs: Long, out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>
            ) {
                super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                    eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
                if (!restartDecoderOnSurfaceChange) return
                val at = out.indexOfFirst { it.javaClass == androidx.media3.exoplayer.video.MediaCodecVideoRenderer::class.java }
                if (at < 0) return
                out[at] = object : androidx.media3.exoplayer.video.MediaCodecVideoRenderer(
                    context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs, enableDecoderFallback,
                    eventHandler, eventListener, DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY
                ) {
                    override fun codecNeedsSetOutputSurfaceWorkaround(name: String): Boolean =
                        name.startsWith("c2.qti.", ignoreCase = true) || name.startsWith("OMX.qcom.", ignoreCase = true) ||
                            super.codecNeedsSetOutputSurfaceWorkaround(name)
                }
            }
        }
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(decoderSelector)
            // Enable optional Media3 extension renderers when present. Core Android
            // MediaCodec renderers remain available; ON lets extensions provide a
            // fallback for formats the device platform cannot decode.
            // Live TV: the bundled FFmpeg audio decoder goes first. Live channels often carry AC3 /
            // MP2 audio that the device's own decoder either lacks or stalls on, which froze the
            // picture on its first frame (the player clock follows the audio). Films keep the device
            // decoders first (and so audio pass-through to a receiver).
            .setExtensionRendererMode(if (live && offlineCacheId.isNullOrBlank() && !offlineFilePlayback)
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        // Enforce the per-source HTTP choice on every fetched resource, not only
        // the top-level stream URL. HLS/DASH manifests may reference separate
        // absolute HTTP segment URLs even when the manifest itself is HTTPS.
        val guardedDataSource = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(appContext, dataSource),
            object : ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                    val scheme = dataSpec.uri.scheme.orEmpty()
                    // file:// is permitted only when MobilePlayerActivity resolved and
                    // validated a persisted FILE offline record. Online items cannot use it.
                    if (!(offlineFilePlayback && scheme.equals("file", true)) &&
                        !PlaybackNetworkPolicy.isAllowedScheme(scheme, allowInsecureHttp)) {
                        throw IOException("This source has not approved this media URL scheme")
                    }
                    return dataSpec
                }
            }
        )
        // Offline CACHE records use a cache-only source. A cache miss fails instead of
        // silently contacting the provider, so completed downloads remain genuinely offline.
        val activeDataSource: androidx.media3.datasource.DataSource.Factory = if (!offlineCacheId.isNullOrBlank()) {
            // Offline-only records deliberately fail closed on cache miss. Do not
            // fall back to a provider URL for content the user expects to be offline.
            CacheDataSource.Factory()
                .setCache(OfflineMediaCache.get(appContext))
                .setCacheKeyFactory(OfflineMediaCache.cacheKeyFactory(offlineCacheId))
                .setUpstreamDataSourceFactory(PlaceholderDataSource.FACTORY)
        } else {
            // Online playback must never fail merely because the optional stream
            // cache cannot be created (low disk, filesystem issue, stale index, etc.).
            // In that case bypass caching and use the same guarded network source.
            // Live TV is never cached: a channel's address never changes, so after a reconnect the
            // cache handed back the earlier minutes of the channel (stored under the same address)
            // instead of the live picture, and kept replaying them.
            // Films are not copied into a disk cache while they play either: writing every
            // byte of a 4K stream to storage as well competed with playback on TV boxes.
            guardedDataSource
        }
        val sourceFactory = DefaultMediaSourceFactory(activeDataSource,extractors)
            .setLoadErrorHandlingPolicy(IptvLoadErrorPolicy(live))
        android.util.Log.i("AUREADecoder", "source=$sourceId mode=$decoderMode")
        val player=ExoPlayer.Builder(appContext,renderers)
            // Keep the CPU/network path alive only when the user explicitly enabled
            // background playback for this session. This never forces the display on.
            .setWakeMode(if (backgroundAllowed) C.WAKE_MODE_NETWORK else C.WAKE_MODE_NONE)
            // Media audio with audio focus: routes sound to Bluetooth speakers and headsets,
            // and pauses for calls / other media apps.
            .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setMediaSourceFactory(sourceFactory)
            .setLoadControl(loadControl)
            // The 10-second increments are builder configuration in Media3 1.5.1.
            // The session wrapper removes seek commands for non-seekable Live streams.
            .setSeekBackIncrementMs(10_000L)
            .setSeekForwardIncrementMs(10_000L)
            .build()
        com.techgorb.iptv.nativeapp.data.AppLog.record(appContext, "PLAYBACK", "PLAYER_CREATED",
            "engine=Media3 live=$live offline=${!offlineCacheId.isNullOrBlank() || offlineFilePlayback} lowData=$lowData")
        if (lowData) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_WIDTH,
                    com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_HEIGHT)
                .setMaxVideoBitrate(com.techgorb.iptv.nativeapp.data.FeaturePreferences.LOW_DATA_MAX_BITRATE)
                .build()
        }
        if (offlineCacheId.isNullOrBlank()) synchronized(httpFactories) {httpFactories[player]=HttpProfile(dataSource,agent)}
        if (live) stopOtherLiveStreams(appContext, player)
        if (live) synchronized(tsSettings) { tsSettings[player] = extractors }
        return player
    }

    private val tsSettings = java.util.WeakHashMap<ExoPlayer, DefaultExtractorsFactory>()
    private val accessUnitDetection = java.util.Collections.newSetFromMap(java.util.WeakHashMap<ExoPlayer, Boolean>())

    /**
     * A live channel whose picture is stuck: switch how its TS frames are split and let the caller
     * reload. Channels that mark every frame need "detect access units" off (the default); a few
     * SD channels mark none and show nothing without it. Each call flips it. False for non-live.
     */
    fun toggleAccessUnitDetection(player: ExoPlayer): Boolean = synchronized(tsSettings) {
        val extractors = tsSettings[player] ?: return false
        val on = !accessUnitDetection.contains(player)
        if (on) accessUnitDetection.add(player) else accessUnitDetection.remove(player)
        extractors.setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
            (if (on) DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS else 0))
        true
    }

    private val livePlayers = java.util.Collections.newSetFromMap(java.util.WeakHashMap<ExoPlayer, Boolean>())
    /**
     * One live stream at a time. Most IPTV accounts allow a single connection: when a new live
     * player started while an earlier one (the preview, or one kept for the way back) was still
     * downloading, the provider cut one of them and the picture froze after a few seconds.
     * The earlier player is stopped (its connection closes), not released, so its owner can
     * still prepare it again.
     */
    private fun stopOtherLiveStreams(context: Context, newest: ExoPlayer) {
        val others = synchronized(livePlayers) { livePlayers.toList().also { livePlayers.add(newest) } }
        others.filter { it !== newest }.forEach { old ->
            val stop = Runnable {
                runCatching {
                    if (old.playbackState != androidx.media3.common.Player.STATE_IDLE) {
                        old.stop()
                        com.techgorb.iptv.nativeapp.data.AppLog.record(context, "PLAYBACK", "EARLIER_LIVE_STREAM_STOPPED", "")
                    }
                }
            }
            if (android.os.Looper.myLooper() == old.applicationLooper) stop.run()
            else android.os.Handler(old.applicationLooper).post(stop)
        }
    }

    private fun isKnownSoftwareCodec(codecName: String): Boolean {
        val name = codecName.lowercase()
        return name.startsWith("omx.google.") || name.startsWith("c2.android.") ||
            name.contains("google.software") || name.contains("software.decoder")
    }

    private fun hardwareDecoderRank(codecName: String, hardwareAccelerated: Boolean, softwareOnly: Boolean): Int {
        if (softwareOnly || isKnownSoftwareCodec(codecName)) return 3
        if (hardwareAccelerated) return 0
        val name = codecName.lowercase()
        val likelyOemHardware = listOf("qcom", "qti", "exynos", "mtk", "mediatek", "kirin", "hisilicon", "amlogic")
            .any(name::contains)
        return if (likelyOemHardware) 1 else 2
    }

    /** Compact HEVC decoder inventory suitable for the credential-safe support log. */
    fun hevcDecoderInventory(context: Context): String = runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .asSequence()
            .filterNot { it.isEncoder }
            .filter { info -> info.supportedTypes.any { it.equals(MimeTypes.VIDEO_H265, ignoreCase = true) } }
            .sortedBy { info -> hardwareDecoderRank(info.name, info.isHardwareAccelerated, info.isSoftwareOnly) }
            .take(10)
            .joinToString(",") { info ->
                val caps = runCatching { info.getCapabilitiesForType(MimeTypes.VIDEO_H265) }.getOrNull()
                val profiles = caps?.profileLevels?.map { it.profile }?.distinct()?.sorted()?.joinToString(".").orEmpty()
                val safeName = info.name.filter { it.isLetterOrDigit() || it in "._-" }.take(42)
                "$safeName:h${if (info.isHardwareAccelerated) 1 else 0}s${if (info.isSoftwareOnly) 1 else 0}p${profiles.ifBlank { "na" }}"
            }
            .ifBlank { "none" }
    }.getOrDefault("unavailable")

    /** Headers after a playlist's `|` suffix apply to all HLS segments and
     * subsequent redirects, not just to the top-level manifest request. */
    fun mediaItem(player:ExoPlayer,url:String,playlistUrl:String="",mimeTypeHint:String="",customCacheKey:String=""):MediaItem {
        val stream=PlaylistUrls.parse(url)
        val defaults=PlaylistUrls.parse(playlistUrl).headers
        synchronized(httpFactories) {
            httpFactories[player]?.let { profile ->
                // Reference traffic showed identity transfer encoding on media
                // requests. Keep byte representation stable for manifests/segments;
                // explicit source and playlist headers still override these defaults.
                profile.factory.setDefaultRequestProperties(
                    IptvRequestProfiles.mediaHeaders(android.os.Build.VERSION.RELEASE) +
                        mapOf("User-Agent" to profile.userAgent) + defaults + stream.headers
                )
            }
        }
        val path=stream.url.substringBefore('?').substringBefore('#')
        val inferredMimeType = PlaybackFormatPolicy.mimeType(stream.url, mimeTypeHint)
        return MediaItem.Builder().setUri(stream.url).apply {
            // ProgressiveDownloader caches using DownloadRequest.id as the DataSpec
            // key. Reuse that identical key for offline playback; otherwise playback
            // looks up a URL-derived key and reports a cache miss for a completed file.
            if (customCacheKey.isNotBlank()) setCustomCacheKey(customCacheKey)
            when {
                inferredMimeType.equals("application/x-mpegURL", true) -> setMimeType(MimeTypes.APPLICATION_M3U8)
                inferredMimeType.equals("application/dash+xml", true) -> setMimeType(MimeTypes.APPLICATION_MPD)
                !inferredMimeType.isNullOrBlank() -> setMimeType(inferredMimeType)
                path.endsWith(".m3u8",true) -> setMimeType(MimeTypes.APPLICATION_M3U8)
                path.endsWith(".mpd",true) -> setMimeType(MimeTypes.APPLICATION_MPD)
            }
        }.build()
    }
}
