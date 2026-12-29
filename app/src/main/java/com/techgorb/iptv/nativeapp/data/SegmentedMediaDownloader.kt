package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.ProgressiveDownloader
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import okhttp3.OkHttpClient
import com.techgorb.iptv.nativeapp.provider.PlaybackNetworkPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Format is selected from the resolved response body and MIME, not the provider label. */
enum class OfflineStreamFormat(val label: String) {
    PROGRESSIVE("progressive"), HLS("HLS"), DASH("DASH"), SMOOTH_STREAMING("SmoothStreaming")
}

data class OfflineStreamProbe(
    val finalUrl: String,
    val mimeType: String,
    val contentLength: Long,
    val effectiveHeaders: Map<String, String>,
    val preview: String
)

data class OfflineStreamPlan(
    val format: OfflineStreamFormat,
    val mimeType: String,
    val probe: OfflineStreamProbe
)

data class OfflinePlaybackInfo(val url: String, val headers: Map<String, String>, val mimeType: String)

/**
 * Media3 Downloaders handle progressive, HLS, DASH and SmoothStreaming media. The
 * persistent cache is also the offline playback store, so manifests and every referenced
 * segment/key are available without the provider connection. This code never bypasses DRM.
 */
@UnstableApi
object SegmentedMediaDownloader {
    private const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L * 1024L
    private val generatedHttpHeaders = setOf("user-agent", "range", "accept-encoding", "connection", "host", "content-length")
    private val safeCrossOriginHeaders = setOf(
        "user-agent", "x-user-agent", "accept", "accept-language",
        "if-range", "accept-encoding", "range", "icy-metadata"
    )

    fun plan(probe: OfflineStreamProbe): OfflineStreamPlan {
        val path = runCatching { URI(probe.finalUrl).path.orEmpty().lowercase() }.getOrDefault("")
        val mime = probe.mimeType.lowercase()
        val body = probe.preview.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        val upper = body.uppercase()
        val beginsM3u = upper.startsWith("#EXTM3U")
        val looksLikeHls = beginsM3u && upper.contains("#EXT-X-")
        val looksLikeDash = upper.contains("<MPD")
        val looksLikeSmooth = upper.contains("<SMOOTHSTREAMINGMEDIA")
        val isPlainIptvPlaylist = beginsM3u && !looksLikeHls
        val mimeSaysHls = mime.contains("mpegurl")
        val binaryAtM3uPath = path.endsWith(".m3u8") && body.isNotBlank() && !beginsM3u && !looksTextual(body)
        val providerErrorText = body.isNotBlank() && looksTextual(body) && Regex(
            "(?is)^(?:unauthorized|forbidden|access denied|not found|invalid (?:username|password|token|credentials)|authentication failed|session expired|error\\b|failed\\b)"
        ).containsMatchIn(body.trim())

        val format = when {
            looksLikeHls || mimeSaysHls -> OfflineStreamFormat.HLS
            looksLikeDash || mime.contains("dash+xml") -> OfflineStreamFormat.DASH
            looksLikeSmooth || mime.contains("vnd.ms-sstr+xml") -> OfflineStreamFormat.SMOOTH_STREAMING
            mime.startsWith("video/") || mime.startsWith("audio/") -> OfflineStreamFormat.PROGRESSIVE
            binaryAtM3uPath -> OfflineStreamFormat.PROGRESSIVE
            path.endsWith(".m3u8") && !isPlainIptvPlaylist -> OfflineStreamFormat.HLS
            path.endsWith(".mpd") -> OfflineStreamFormat.DASH
            path.endsWith(".ism") || path.endsWith("/manifest") -> OfflineStreamFormat.SMOOTH_STREAMING
            mime.contains("octet-stream") || mime.isBlank() -> OfflineStreamFormat.PROGRESSIVE
            else -> OfflineStreamFormat.PROGRESSIVE
        }

        if (isPlainIptvPlaylist && format != OfflineStreamFormat.HLS) {
            throw IOException("The provider returned an IPTV M3U channel playlist, not a VOD media stream")
        }
        when (format) {
            OfflineStreamFormat.HLS -> {
                rejectUnsupportedHlsProtection(upper)
                if (upper.contains("#EXT-X-PLAYLIST-TYPE:EVENT") ||
                    ((upper.contains("#EXTINF:") || upper.contains("#EXT-X-TARGETDURATION:")) &&
                        !upper.contains("#EXT-X-ENDLIST") && !upper.contains("#EXT-X-PLAYLIST-TYPE:VOD"))) {
                    throw IOException("This HLS presentation is an expanding live/event playlist, not a finite offline VOD item")
                }
            }
            OfflineStreamFormat.DASH -> {
                if (Regex("<CONTENTPROTECTION\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                    throw IOException("This DASH presentation declares DRM/content protection. The app cannot save it without a provider-authorized offline licence.")
                }
                if (Regex("\\bTYPE\\s*=\\s*['\"]DYNAMIC['\"]", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                    throw IOException("This DASH manifest is a live/dynamic presentation, not a finite VOD download")
                }
            }
            OfflineStreamFormat.SMOOTH_STREAMING -> {
                if (Regex("<PROTECTION\\b", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                    throw IOException("This SmoothStreaming presentation declares protection. Offline DRM licensing is not configured.")
                }
                if (Regex("\\bISLIVE\\s*=\\s*['\"]TRUE['\"]", RegexOption.IGNORE_CASE).containsMatchIn(body)) {
                    throw IOException("This SmoothStreaming manifest is live and cannot be saved as a finite VOD download")
                }
            }
            OfflineStreamFormat.PROGRESSIVE -> {
                if (mime.startsWith("text/") || mime.contains("html") || mime.contains("json") ||
                    upper.startsWith("<!DOCTYPE HTML") || upper.startsWith("<HTML") || upper.startsWith("{") ||
                    providerErrorText) {
                    throw IOException("The provider returned a web page or API response instead of a media stream")
                }
                if (beginsM3u) throw IOException("The provider returned an IPTV playlist, not a playable VOD stream. Refresh the source and select the actual movie or episode.")
            }
        }

        val chosenMime = when (format) {
            OfflineStreamFormat.HLS -> MimeTypes.APPLICATION_M3U8
            OfflineStreamFormat.DASH -> MimeTypes.APPLICATION_MPD
            OfflineStreamFormat.SMOOTH_STREAMING -> MimeTypes.APPLICATION_SS
            OfflineStreamFormat.PROGRESSIVE -> when {
                mime.startsWith("video/") || mime.startsWith("audio/") -> mime
                binaryAtM3uPath -> MimeTypes.VIDEO_MP2T
                path.endsWith(".ts") -> MimeTypes.VIDEO_MP2T
                path.endsWith(".mp4") || path.endsWith(".m4v") -> MimeTypes.VIDEO_MP4
                else -> ""
            }
        }
        return OfflineStreamPlan(format, chosenMime, probe)
    }

    private fun looksTextual(value: String): Boolean = value.take(512).count { ch ->
        ch == '\n' || ch == '\r' || ch == '\t' || ch.code in 0x20..0x7e
    } >= (value.take(512).length * 0.85).toInt()

    private fun rejectUnsupportedHlsProtection(upper: String) {
        Regex("#EXT-X-(?:SESSION-)?KEY:[^\\r\\n]*", RegexOption.IGNORE_CASE).findAll(upper).forEach { match ->
            val line = match.value
            val method = Regex("METHOD\\s*=\\s*([^,\\s]+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)?.trim('"', '\'')
            val keyFormat = Regex("KEYFORMAT\\s*=\\s*([^,\\s]+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)?.trim('"', '\'')
            if (line.startsWith("#EXT-X-SESSION-KEY:", true) && !method.isNullOrBlank() && !method.equals("NONE", true)) {
                throw IOException("This HLS master uses a session-level encryption key. The offline downloader only supports media-playlist AES-128 identity keys, not session-level keys.")
            }
            if (!method.isNullOrBlank() && !method.equals("AES-128", true) && !method.equals("NONE", true)) {
                throw IOException("This HLS stream uses $method encryption/DRM. Offline download is unavailable without a provider-authorized DRM licence.")
            }
            if (!keyFormat.isNullOrBlank() && !keyFormat.equals("identity", true)) {
                throw IOException("This HLS stream uses a DRM key format. Offline DRM licensing is not configured.")
            }
        }
    }

    /**
     * Downloads progressive fallback, HLS, DASH or SmoothStreaming resources into a
     * persistent SimpleCache. Re-running with the same cacheId reuses verified cached
     * ranges/segments. The downloader instance is recreated after Pause; the cache remains.
     */
    suspend fun download(
        context: Context,
        cacheId: String,
        plan: OfflineStreamPlan,
        sourceServerUrl: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        allowInsecureHttp: Boolean,
        onProgress: (contentLength: Long, bytesDownloaded: Long, percent: Float) -> Unit,
        /** True once the user cancelled: the transfer stops at its next progress step. */
        stopRequested: () -> Boolean = { false },
        resumeValidator: String? = null
    ): Long = withContext(Dispatchers.IO) {
        require(cacheId.isNotBlank()) { "Missing offline cache identity" }
        val app = context.applicationContext
        val initialOrigin = origin(plan.probe.finalUrl)
        val sourceOrigin = origin(sourceServerUrl)
        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
            ?: "VLC/3.0.20 LibVLC/3.0.20"

        // OkHttp's network interceptor runs for each redirect exchange. It strips
        // credentials, cookies, referers and source-specific secrets if a segment/CDN
        // redirects to an unrelated host. DefaultHttpDataSource auto-followed some
        // same-protocol redirects with the original custom headers.
        val httpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .followRedirects(followRedirects)
            .followSslRedirects(followRedirects && allowInsecureHttp)
            .addNetworkInterceptor { chain ->
                val request = chain.request()
                val requestUrl = request.url
                if (!PlaybackNetworkPolicy.isAllowedScheme(requestUrl.scheme, allowInsecureHttp)) {
                    throw IOException("A media manifest or segment uses an unapproved URL scheme")
                }
                val requestOrigin = origin(requestUrl.toString())
                val trustedOrigin = requestOrigin == sourceOrigin || requestOrigin == initialOrigin
                val outbound = if (trustedOrigin) request else {
                    val safeRequest = request.newBuilder()
                    request.headers.names().filterNot { it.lowercase() in safeCrossOriginHeaders }
                        .forEach { headerName -> safeRequest.removeHeader(headerName) }
                    safeRequest.build()
                }
                val ifRange = outbound.header("If-Range")
                val response = chain.proceed(outbound)
                if (!ifRange.isNullOrBlank() && response.isSuccessful) {
                    val isEntityTag = ifRange.startsWith("\"") || ifRange.startsWith("W/", true)
                    val actualValidator = if (isEntityTag) response.header("ETag") else response.header("Last-Modified")
                    if (actualValidator != ifRange) {
                        response.close()
                        throw IOException("The media source changed while resuming; the saved partial cache was rejected to prevent a corrupted offline file")
                    }
                }
                response
            }
            .build()
        val httpFactory = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(userAgent)

        // Full provider headers are attached only when the DataSpec starts at the
        // portal or resolved stream origin. Never duplicate HTTP-generated headers.
        val upstream = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(app, httpFactory),
            object : ResolvingDataSource.Resolver {
                override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
                    val uri = dataSpec.uri
                    if (!PlaybackNetworkPolicy.isAllowedScheme(uri.scheme, allowInsecureHttp)) {
                        throw IOException("A media segment uses an unapproved URL scheme")
                    }
                    val uriOrigin = origin(uri.toString())
                    val samePortal = uriOrigin == sourceOrigin || uriOrigin == initialOrigin
                    val selectedHeaders = if (samePortal) headers else headers.filterKeys { it.lowercase() in safeCrossOriginHeaders }
                    val allowedExisting = dataSpec.httpRequestHeaders.filterKeys { it.lowercase() !in generatedHttpHeaders }
                    val selected = selectedHeaders.filterKeys { it.lowercase() !in generatedHttpHeaders }
                    val combined = allowedExisting + selected
                    val resumeHeaders = if (dataSpec.position > 0L && !resumeValidator.isNullOrBlank()) {
                        combined + ("If-Range" to resumeValidator)
                    } else combined
                    return dataSpec.buildUpon().setHttpRequestHeaders(resumeHeaders).build()
                }
            }
        )

        // A master HLS playlist does not itself contain ENDLIST. Validate every
        // media playlist referenced by the master before letting HlsDownloader run;
        // otherwise a Live/event snapshot could be mistaken for a complete offline movie.
        when (plan.format) {
            OfflineStreamFormat.HLS -> validateFiniteHlsVod(upstream, Uri.parse(plan.probe.finalUrl))
            OfflineStreamFormat.DASH -> validateFiniteDashVod(upstream, Uri.parse(plan.probe.finalUrl))
            OfflineStreamFormat.SMOOTH_STREAMING -> validateFiniteSmoothVod(upstream, Uri.parse(plan.probe.finalUrl))
            OfflineStreamFormat.PROGRESSIVE -> Unit
        }

        OfflineStorageBudget.checkBeforeStart(app)
        val cache = OfflineMediaCache.get(app)
        val namespace = OfflineMediaCache.namespace(cacheId)
        val existingBytes = cache.keys.asSequence().filter { it.startsWith(namespace) }
            .sumOf { key -> cache.getCachedSpans(key).sumOf { span -> span.length } }
        if (existingBytes >= MAX_DOWNLOAD_BYTES) throw IOException("This download exceeds the 20 GB offline-download limit")
        val cacheDataSource = CacheDataSource.Factory()
            .setCache(cache)
            .setCacheKeyFactory(OfflineMediaCache.cacheKeyFactory(cacheId))
            .setUpstreamDataSourceFactory(upstream)
        val executor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "iptv-offline-download").apply { isDaemon = true }
        }
        val requestBuilder = DownloadRequest.Builder(cacheId, Uri.parse(plan.probe.finalUrl))
        if (plan.mimeType.isNotBlank()) requestBuilder.setMimeType(plan.mimeType)
        val request = requestBuilder.build()
        val downloader: Downloader = if (plan.format == OfflineStreamFormat.PROGRESSIVE) {
            // ProgressiveDownloader receives the same stable custom cache key that
            // MobilePlayerActivity supplies for cache-only offline playback. Without
            // this, the downloader and player can address different cache entries.
            val progressiveItem = MediaItem.Builder()
                .setUri(plan.probe.finalUrl)
                .setCustomCacheKey(cacheId)
                .apply { if (plan.mimeType.isNotBlank()) setMimeType(plan.mimeType) }
                .build()
            ProgressiveDownloader(progressiveItem, cacheDataSource, executor)
        } else {
            DefaultDownloaderFactory(cacheDataSource, executor).createDownloader(request)
        }
        val downloaderRef = AtomicReference<Downloader?>(downloader)
        val sizeExceeded = AtomicBoolean(false)
        val storageLimitError = AtomicReference<IOException?>(null)
        val job = currentCoroutineContext()[Job]
        val cancellationHook = job?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { downloaderRef.get()?.cancel() }
        }
        try {
            runInterruptible {
                downloader.download(object : Downloader.ProgressListener {
                    override fun onProgress(contentLength: Long, bytesDownloaded: Long, percentDownloaded: Float) {
                        if (stopRequested()) { runCatching { downloaderRef.get()?.cancel() }; return }
                        val storageError = runCatching { OfflineStorageBudget.checkDuringTransfer(app) }.exceptionOrNull()
                        if (storageError is IOException) {
                            storageLimitError.compareAndSet(null, storageError)
                            runCatching { downloaderRef.get()?.cancel() }
                            return
                        }
                        // Media3's progress callbacks already include cached bytes from
                        // previous attempts (ProgressiveDownloader reports bytesCached;
                        // SegmentDownloader seeds its notifier from existing spans).
                        // Adding existingBytes again double-counts on resume and makes the
                        // UI jump ahead / trip the per-item limit prematurely.
                        if (bytesDownloaded > MAX_DOWNLOAD_BYTES) {
                            sizeExceeded.set(true)
                            runCatching { downloaderRef.get()?.cancel() }
                            return
                        }
                        onProgress(contentLength, bytesDownloaded, percentDownloaded)
                    }
                })
            }
            storageLimitError.get()?.let { throw it }
            if (sizeExceeded.get()) throw IOException("This download exceeds the 20 GB offline-download limit")
            val bytesAfter = cache.keys.asSequence().filter { it.startsWith(namespace) }
                .sumOf { key -> cache.getCachedSpans(key).sumOf { span -> span.length } }
            if (bytesAfter <= 0L) throw IOException("The provider returned no downloadable media data")
            // ProgressiveDownloader can finish its read loop on an early EOF. Never
            // publish an offline record for a truncated single-file response when
            // the provider supplied a trustworthy content length. Keep its cache
            // spans so the next WorkManager attempt can resume from the same key.
            if (plan.format == OfflineStreamFormat.PROGRESSIVE && plan.probe.contentLength > 0L &&
                bytesAfter < plan.probe.contentLength) {
                throw IOException("The progressive media response ended early. Cached ${bytesAfter} of ${plan.probe.contentLength} bytes; the offline item has not been marked complete.")
            }
            if (bytesAfter > MAX_DOWNLOAD_BYTES) {
                OfflineMediaCache.remove(app, cacheId)
                throw IOException("This download exceeds the 20 GB offline-download limit")
            }
            cache.keys.filter { it.startsWith(namespace) }.forEach { key ->
                if (cache.getCachedSpans(key).isEmpty()) cache.removeResource(key)
            }
            if (stopRequested()) throw CancellationException("Download cancelled by the user")
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: InterruptedException) {
            if (stopRequested()) throw CancellationException("Download cancelled by the user").apply { initCause(error) }
            storageLimitError.get()?.let { throw it }
            if (sizeExceeded.get()) throw IOException("This download exceeds the 20 GB offline-download limit", error)
            if (job?.isActive == false) throw CancellationException("Segmented download paused or cancelled").apply { initCause(error) }
            throw IOException("Segmented download was interrupted", error)
        } finally {
            cancellationHook?.dispose()
            downloaderRef.set(null)
            executor.shutdownNow()
        }
        cache.keys.asSequence().filter { it.startsWith(namespace) }
            .sumOf { key -> cache.getCachedSpans(key).sumOf { span -> span.length } }
    }

    private fun validateFiniteHlsVod(dataSourceFactory: androidx.media3.datasource.DataSource.Factory, manifestUri: Uri) {
        val root = loadHlsPlaylist(dataSourceFactory, manifestUri)
        if (root is HlsMultivariantPlaylist) {
            rejectUnsupportedHlsProtection(root.tags.joinToString("\n").uppercase())
            if (root.sessionKeyDrmInitData.isNotEmpty()) {
                throw IOException("This HLS master declares DRM session keys. An authorized offline DRM licence is required.")
            }
        }
        val mediaUris = when (root) {
            is HlsMediaPlaylist -> listOf(manifestUri)
            is HlsMultivariantPlaylist -> root.mediaPlaylistUrls.distinct().takeIf { it.isNotEmpty() }
                ?: throw IOException("The HLS master playlist contains no media playlists")
            else -> throw IOException("The HLS manifest has an unsupported playlist type")
        }
        if (mediaUris.size > 128) throw IOException("The HLS master references too many media playlists to validate safely")
        var validated = 0
        for (mediaUri in mediaUris) {
            val media = if (root is HlsMediaPlaylist && mediaUri == manifestUri) root
                else loadHlsPlaylist(dataSourceFactory, mediaUri) as? HlsMediaPlaylist
                    ?: throw IOException("An HLS variant did not resolve to a media playlist")
            if (media.playlistType == HlsMediaPlaylist.PLAYLIST_TYPE_EVENT) {
                throw IOException("This HLS presentation is an expanding EVENT playlist, not a finite offline VOD item")
            }
            if (!media.hasEndTag && media.playlistType != HlsMediaPlaylist.PLAYLIST_TYPE_VOD) {
                throw IOException("This HLS media playlist has no ENDLIST/VOD marker. It may be Live or incomplete, so it was not saved as a finished movie.")
            }
            if (media.segments.isEmpty()) throw IOException("The HLS media playlist contains no downloadable segments")
            if (media.protectionSchemes != null) {
                throw IOException("This HLS media playlist declares DRM protection. A provider-authorized offline licence is required.")
            }
            rejectUnsupportedHlsProtection(media.tags.joinToString("\n").uppercase())
            validated++
        }
        if (validated == 0) throw IOException("No finite HLS VOD media playlist was found")
    }

    /** Read and validate the complete bounded DASH MPD, not only the response prefix. */
    private fun validateFiniteDashVod(dataSourceFactory: androidx.media3.datasource.DataSource.Factory, manifestUri: Uri) {
        val text = loadManifestText(dataSourceFactory, manifestUri, "DASH MPD")
        val upper = text.uppercase()
        if (!upper.contains("<MPD")) throw IOException("The provider did not return a valid DASH MPD manifest")
        if (Regex("<CONTENTPROTECTION\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            throw IOException("This DASH presentation declares DRM/content protection. The app cannot save it without a provider-authorized offline licence.")
        }
        if (Regex("\\bTYPE\\s*=\\s*['\"]DYNAMIC['\"]", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            throw IOException("This DASH manifest is a live/dynamic presentation, not a finite VOD download")
        }
        if (!upper.contains("<PERIOD")) throw IOException("The DASH manifest contains no media Period")
    }

    /** SmoothStreaming manifests are also validated beyond the initial sniff window. */
    private fun validateFiniteSmoothVod(dataSourceFactory: androidx.media3.datasource.DataSource.Factory, manifestUri: Uri) {
        val text = loadManifestText(dataSourceFactory, manifestUri, "SmoothStreaming manifest")
        val upper = text.uppercase()
        if (!upper.contains("<SMOOTHSTREAMINGMEDIA")) throw IOException("The provider did not return a valid SmoothStreaming manifest")
        if (Regex("<PROTECTION\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            throw IOException("This SmoothStreaming presentation declares protection. Offline DRM licensing is not configured.")
        }
        if (Regex("\\bISLIVE\\s*=\\s*['\"]TRUE['\"]", RegexOption.IGNORE_CASE).containsMatchIn(text)) {
            throw IOException("This SmoothStreaming manifest is live and cannot be saved as a finite VOD download")
        }
        if (!upper.contains("<STREAMINDEX")) throw IOException("The SmoothStreaming manifest contains no stream indexes")
    }

    private fun loadManifestText(
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory,
        uri: Uri,
        description: String
    ): String {
        val dataSource = dataSourceFactory.createDataSource()
        val bytes = ByteArrayOutputStream()
        try {
            dataSource.open(DataSpec.Builder().setUri(uri).build())
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                if (read <= 0) continue
                total += read
                if (total > 4 * 1024 * 1024) throw IOException("The $description exceeded the 4 MB safety limit")
                bytes.write(buffer, 0, read)
            }
        } finally {
            runCatching { dataSource.close() }
        }
        return bytes.toByteArray().toString(Charsets.UTF_8)
    }

    private fun loadHlsPlaylist(
        dataSourceFactory: androidx.media3.datasource.DataSource.Factory,
        uri: Uri
    ): androidx.media3.exoplayer.hls.playlist.HlsPlaylist {
        val dataSource = dataSourceFactory.createDataSource()
        val bytes = ByteArrayOutputStream()
        val spec = DataSpec.Builder().setUri(uri).build()
        var resolvedUri = uri
        try {
            dataSource.open(spec)
            resolvedUri = dataSource.uri ?: uri
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == androidx.media3.common.C.RESULT_END_OF_INPUT) break
                if (read <= 0) continue
                total += read
                if (total > 4 * 1024 * 1024) throw IOException("An HLS playlist exceeded the 4 MB safety limit")
                bytes.write(buffer, 0, read)
            }
        } finally {
            runCatching { dataSource.close() }
        }
        return HlsPlaylistParser().parse(resolvedUri, ByteArrayInputStream(bytes.toByteArray()))
    }

    fun encryptedPlaybackInfo(url: String, headers: Map<String, String>, mimeType: String): String {
        val headerJson = JSONObject().apply { headers.forEach { (key, value) -> put(key, value) } }
        val payload = JSONObject().put("url", url).put("headers", headerJson).put("mimeType", mimeType).toString()
        return CredentialVault.encrypt(payload)
    }

    fun decryptPlaybackInfo(encrypted: String): OfflinePlaybackInfo {
        val payload = JSONObject(CredentialVault.decrypt(encrypted))
        val headersObject = payload.optJSONObject("headers") ?: JSONObject()
        val headers = buildMap {
            val keys = headersObject.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, headersObject.optString(key))
            }
        }
        val url = payload.optString("url")
        if (url.isBlank()) throw IOException("Offline playback manifest information is missing")
        return OfflinePlaybackInfo(url, headers, payload.optString("mimeType"))
    }

    fun origin(url: String): String = runCatching {
        val uri = URI(url)
        "${uri.scheme?.lowercase()}://${uri.host?.lowercase()}:${if (uri.port >= 0) uri.port else if (uri.scheme.equals("https", true)) 443 else 80}"
    }.getOrDefault("")
}
