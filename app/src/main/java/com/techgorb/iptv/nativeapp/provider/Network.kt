package com.techgorb.iptv.nativeapp.provider

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.io.PushbackInputStream
import java.io.RandomAccessFile
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Shared provider transport. HTTP 30x and common HTML/JS landing-page redirects
 * are supported, with bounded hops, loop detection and HTTPS-downgrade blocking.
 * Provider URLs and headers are sensitive and must never be logged.
 */
object Network {
    private const val MAX_CONTENT_REDIRECTS = 8
    private const val REDIRECT_SNIFF_BYTES = 16 * 1024L
    private val requestDispatcher = okhttp3.Dispatcher().apply {
        // Allow the long-series UI to keep two network slots open for the page
        // currently being scrolled to or selected while six background pages
        // are warming. Other provider operations also need room for concurrency.
        maxRequests = 32
        maxRequestsPerHost = 8
    }
    private val client = OkHttpClient.Builder()
        .dispatcher(requestDispatcher)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
        .build()

    /** After a network switch, pooled sockets belong to the old network; drop them. */
    fun dropIdleConnections() { runCatching { client.connectionPool.evictAll() } }

    fun encode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    /** RFC 3986 path-segment encoding; query parameters continue to use encode(). */
    fun encodePathSegment(value: String): String = XtreamPathSegmentEncoder.encode(value)

    /** Shared URL normalization for the M3U, Xtream and Stalker setup flows. */
    fun normalize(url: String): String = ProviderUrlNormalizer.normalize(url)

    fun validHttp(url: String): Boolean = ProviderUrlNormalizer.isValidHttpEndpoint(url)

    private fun safeHeadersForRedirect(headers: Map<String, String>, from: HttpUrl, to: HttpUrl): Map<String, String> {
        val sameOrigin = from.scheme.equals(to.scheme, true) &&
            from.host.equals(to.host, ignoreCase = true) && from.port == to.port
        if (sameOrigin) return headers
        // Do not forward credentials, cookies, origin or referrer to a different
        // host. These transport headers are safe: User-Agent is commonly required
        // by IPTV CDNs; identity encoding keeps byte counts stable; Range/If-Range
        // allow a redirected single-file download to resume at the CDN.
        val safe = setOf(
            "user-agent", "accept", "accept-language", "x-user-agent",
            "accept-encoding", "icy-metadata", "range", "if-range"
        )
        return headers.filterKeys { it.lowercase() in safe }
    }

    /** Executes on Dispatchers.IO and keeps cancellation connected to the active OkHttp call. */
    private suspend fun <T> withRedirectResponse(
        initialUrl: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false,
        block: suspend (Response) -> T
    ): T = withContext(Dispatchers.IO) {
        var current = initialUrl
        var activeHeaders = headers
        val visited = linkedSetOf<String>()
        var redirectHops = 0
        val redirectClient = client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        while (true) {
            currentCoroutineContext().ensureActive()
            val suppliedUrl = current.toHttpUrlOrNull() ?: throw IOException("Invalid provider URL")
            if (suppliedUrl.scheme == "http" && !allowInsecureHttp) throw IOException("Unencrypted HTTP requires explicit source approval")
            val normalized = suppliedUrl.newBuilder().username("").password("").build()
            if (suppliedUrl.username.isNotEmpty() || suppliedUrl.password.isNotEmpty()) {
                val alreadyAuthorized = activeHeaders.keys.any { it.equals("Authorization", true) }
                if (!alreadyAuthorized) {
                    ProviderBasicAuthPolicy.authorizationHeader(suppliedUrl.username, suppliedUrl.password)?.let { basic ->
                        activeHeaders = activeHeaders + ("Authorization" to basic)
                    }
                }
            }
            current = normalized.toString()
            if (!visited.add(normalized.toString())) throw IOException("Provider redirect loop detected")
            val request = Request.Builder().url(normalized).apply {
                activeHeaders.forEach { (name, value) -> header(name, value) }
            }.build()
            val call = redirectClient.newCall(request)
            val cancellation = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause != null) call.cancel()
            }
            try {
                val response = call.execute()
                val httpTarget = if (followRedirects && response.code in setOf(300, 301, 302, 303, 307, 308)) {
                    response.header("Location")
                        ?: response.header("Refresh")?.let { value ->
                            Regex("""(?is)\burl\s*=\s*['\"]?([^'\";]+)""")
                                .find(value)?.groupValues?.getOrNull(1)?.trim()
                        }
                } else null
                val embeddedTarget = if (followRedirects && httpTarget == null && response.isSuccessful && response.body != null) {
                    runCatching {
                        val preview = response.peekBody(REDIRECT_SNIFF_BYTES).string()
                        val mime = response.body?.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }.orEmpty()
                        val looksLikeHtml = mime in setOf("text/html", "application/xhtml+xml") ||
                            preview.trimStart().let { it.startsWith("<!doctype html", true) || it.startsWith("<html", true) || it.startsWith("<head", true) || it.startsWith("<meta", true) || it.startsWith("<script", true) }
                        if (looksLikeHtml) ContentRedirectParser.findTarget(preview) else null
                    }.getOrNull()
                } else null
                val target = httpTarget ?: embeddedTarget

                if (!target.isNullOrBlank()) {
                    val targetUrl = response.request.url.resolve(target)
                    if (targetUrl == null || targetUrl.scheme !in listOf("http", "https") ||
                        targetUrl.username.isNotEmpty() || targetUrl.password.isNotEmpty()) {
                        response.close()
                        throw IOException("Provider returned an unsupported redirect target")
                    }
                    if (!ContentRedirectParser.isAllowedSchemeTransition(response.request.url.scheme, targetUrl.scheme, allowInsecureHttp)) {
                        response.close()
                        throw IOException("Insecure HTTPS-to-HTTP redirect blocked")
                    }
                    if (++redirectHops > MAX_CONTENT_REDIRECTS) {
                        response.close()
                        throw IOException("Too many provider redirects")
                    }
                    activeHeaders = safeHeadersForRedirect(activeHeaders, response.request.url, targetUrl)
                    response.close()
                    current = targetUrl.toString()
                    continue
                }

                return@withContext response.use { block(it) }
            } finally {
                cancellation?.dispose()
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw IOException("Provider request did not complete")
    }

    data class DownloadResult(val file: java.io.File, val bytes: Long, val mimeType: String)

    /** Signals that Range is unavailable without destroying the user's existing partial file. */
    class RangeResumeRejectedException(message: String) : IOException(message)

    data class DownloadInspection(
        val finalUrl: String,
        val mimeType: String,
        val contentLength: Long,
        val effectiveHeaders: Map<String, String>,
        val preview: String
    )

    /**
     * Resolves provider redirects once and inspects a bounded response prefix so the
     * download worker can choose progressive, HLS, DASH or SmoothStreaming without
     * trusting the provider type or URL extension alone.
     */
    suspend fun inspectDownloadStream(
        url: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        allowInsecureHttp: Boolean
    ): DownloadInspection = withRedirectResponse(url,
        // Ask only for the first 128 KB: enough to detect HLS/DASH/media, without
        // starting a multi-GB transfer that a one-connection account must then drop.
        headers.filterKeys { !it.equals("Range", true) && !it.equals("If-Range", true) } + ("Range" to "bytes=0-131071"),
        followRedirects, allowInsecureHttp) { response ->
        if (!response.isSuccessful) throw IOException("Media server returned HTTP ${response.code}")
        val body = response.body ?: throw IOException("Media server returned an empty response")
        val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase().orEmpty()
        val preview = response.peekBody(128L * 1024L).bytes().toString(Charsets.UTF_8)
        val effectiveHeaders = response.request.headers.names()
            .filterNot { it.equals("Range", true) }
            .associateWith { name -> response.request.header(name).orEmpty() }
        val totalFromRange = if (response.code == 206) Regex("(?i)^bytes\\s+\\d+-\\d+/(\\d+)$")
            .find(response.header("Content-Range").orEmpty())?.groupValues?.getOrNull(1)?.toLongOrNull() else null
        DownloadInspection(
            finalUrl = response.request.url.toString(),
            mimeType = mime,
            contentLength = totalFromRange ?: body.contentLength().takeIf { it >= 0L && response.code == 200 } ?: -1L,
            effectiveHeaders = effectiveHeaders,
            preview = preview
        )
    }

    private fun readExactly(input: InputStream, size: Int): ByteArray? {
        if (size <= 0) return ByteArray(0)
        val result = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(result, offset, size - offset)
            if (read < 0) return null
            if (read == 0) {
                // InputStream implementations are allowed to return zero for a
                // zero-length request; this request is non-empty, but guard against
                // a broken stream spinning forever by falling back to one byte.
                val single = input.read()
                if (single < 0) return null
                result[offset++] = single.toByte()
            } else {
                offset += read
            }
        }
        return result
    }

    private fun readSavedRange(file: java.io.File, offset: Long, size: Int): ByteArray? {
        if (!file.isFile || offset < 0L || size < 0 || offset > file.length() || size.toLong() > file.length() - offset) {
            return null
        }
        return runCatching {
            val bytes = ByteArray(size)
            RandomAccessFile(file, "r").use { handle ->
                handle.seek(offset)
                handle.readFully(bytes)
            }
            bytes
        }.getOrNull()
    }

    /** Downloads a single progressive media file. HLS/DASH manifests are rejected
     * explicitly: saving a manifest alone would create a misleading, unusable
     * "offline" item without its referenced segments.
     */
    suspend fun downloadToFile(
        url: String,
        headers: Map<String, String>,
        followRedirects: Boolean,
        allowInsecureHttp: Boolean,
        destinationWithoutExtension: java.io.File,
        maxBytes: Long = 20L * 1024L * 1024L * 1024L,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
        resumePartial: Boolean = true,
        expectedEtag: String? = null,
        expectedLastModified: String? = null,
        forceFullResponseForResume: Boolean = false,
        onResumeStatus: (previousBytes: Long, responseCode: Int, rangeStart: Long?, rangeTotal: Long?, verifiedOverlapBytes: Long) -> Unit = { _, _, _, _, _ -> },
        onResourceInfo: (etag: String?, lastModified: String?, totalBytes: Long) -> Unit = { _, _, _ -> }
    ): DownloadResult {
        val requestHeaders = headers.toMutableMap()
        val targetParent = destinationWithoutExtension.parentFile
        targetParent?.mkdirs()
        // The final extension is learned from the response MIME/path below. The
        // extension-neutral staging file lets a retry resume before that lookup.
        val staging = java.io.File(targetParent, destinationWithoutExtension.name + ".download.part")
        val previousBytes = if (resumePartial && staging.isFile) staging.length().coerceAtLeast(0L) else 0L
        val strongEtag = expectedEtag?.takeIf { it.isNotBlank() && !it.startsWith("W/", true) }
        val resumeValidator = strongEtag ?: expectedLastModified?.takeIf { it.isNotBlank() }
        val resumePlan = ProgressiveResumePolicy.createPlan(
            previousBytes = previousBytes,
            hasStableValidator = resumeValidator != null,
            forceFullResponse = forceFullResponseForResume
        )
        val rangeResumeRequested = resumePlan != null
        if (resumePlan != null) {
            // A stable entity validator uses a normal If-Range request. When no
            // validator exists, request a bounded overlap so the CDN can prove that
            // the returned bytes continue the saved partial before we append anything.
            // Remove any source-supplied variants first so there is exactly one Range
            // and at most one If-Range header regardless of header-name casing.
            requestHeaders.keys.filter { it.equals("Range", true) || it.equals("If-Range", true) }
                .toList().forEach(requestHeaders::remove)
            requestHeaders["Range"] = "bytes=${resumePlan.rangeStart}-"
            if (resumeValidator != null) requestHeaders["If-Range"] = resumeValidator
        } else {
            requestHeaders.keys.filter { it.equals("Range", true) || it.equals("If-Range", true) }
                .toList().forEach(requestHeaders::remove)
        }
        return withRedirectResponse(url, requestHeaders, followRedirects, allowInsecureHttp) { response ->
            if (response.code == 206 && resumePlan == null) {
                throw RangeResumeRejectedException("The provider returned partial content without a valid range-resume request. No partial file was appended.")
            }
            if (previousBytes > 0L) {
                val rangeHeader = response.header("Content-Range").orEmpty()
                val resumeStart = Regex("(?i)^bytes\\s+(\\d+)-").find(rangeHeader)?.groupValues?.getOrNull(1)?.toLongOrNull()
                val resumeTotal = Regex("(?i)^bytes\\s+\\d+-\\d+/(\\d+)$").find(rangeHeader)?.groupValues?.getOrNull(1)?.toLongOrNull()
                // A 200 response is a full-body fallback, but it does not by itself
                // prove whether Range was ignored or If-Range detected a changed media
                // object. Report it as provisional; the worker updates the final status
                // only after this method compares the complete response prefix.
                // A 206 is not declared accepted here: its start and validator must
                // pass the checks below before the worker records a successful resume.
                if (response.code == 200) {
                    // A full response may mean Range was ignored or If-Range detected
                    // a changed entity. The worker records this as provisional until
                    // the complete response prefix has been compared with the saved
                    // partial; do not classify the server as Range-unsupported yet.
                    onResumeStatus(previousBytes, response.code, null, null, 0L)
                } else if (response.code != 206) {
                    onResumeStatus(previousBytes, response.code, resumeStart, resumeTotal, 0L)
                }
                // Never truncate a saved partial on an unconfirmed response. HTTP 200
                // may mean the provider ignored Range or If-Range detected a changed
                // resource. Do not truncate the saved prefix. The full response is written to a separate
                // candidate file and its first previousBytes are compared byte-for-byte
                // with the saved partial before the candidate is allowed to replace it.
                // This works even for CDNs that omit ETag and Last-Modified.
                if (response.code == 416) {
                    throw RangeResumeRejectedException("The provider/CDN rejected the saved byte-range position (HTTP 416). The saved partial file was preserved; switching download engine is required.")
                }
                if (response.code == 206 && resumePlan == null) {
                    onResumeStatus(previousBytes, response.code, resumeStart, resumeTotal, 0L)
                    throw RangeResumeRejectedException("The provider returned partial content without an active resume request. The saved partial file was preserved.")
                }
                if (response.code != 206 && response.code != 200) {
                    throw RangeResumeRejectedException("The provider/CDN did not confirm the saved byte-range position (HTTP ${response.code}). The saved partial file was preserved.")
                }
            }
            if (!response.isSuccessful) throw IOException("Media server returned HTTP ${response.code}")
            val body = response.body ?: throw IOException("Media server returned an empty response")
            val reconcileFullResponse = previousBytes > 0L && response.code == 200
            val resumeCandidate = if (reconcileFullResponse)
                java.io.File(staging.parentFile, staging.name + ".reconcile") else null
            if (resumeCandidate?.exists() == true) resumeCandidate.delete()
            val responseEtag = response.header("ETag")?.takeIf { it.isNotBlank() }
            val responseLastModified = response.header("Last-Modified")?.takeIf { it.isNotBlank() }
            val responseContentLength = body.contentLength().takeIf { it >= 0L } ?: -1L
            val rangeHeaderForInfo = response.header("Content-Range").orEmpty()
            val rangeTotalForInfo = Regex("(?i)^bytes\\s+\\d+-\\d+/(\\d+)$").find(rangeHeaderForInfo)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
            val resourceTotalForInfo = rangeTotalForInfo.takeIf { it > 0L }
                ?: if (response.code == 200) responseContentLength else -1L
            // If we are rebuilding a complete 200 response to validate an old prefix,
            // do not persist its validator until that full body has been verified. If
            // the worker is stopped halfway through, the old .part and old validator
            // must remain a matched pair for the next attempt.
            if (!reconcileFullResponse && response.code != 206) onResourceInfo(responseEtag, responseLastModified, resourceTotalForInfo)
            val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase().orEmpty()
            val sniff = response.peekBody(64L * 1024L).bytes().toString(Charsets.UTF_8).trimStart()
            val upperSniff = sniff.uppercase()
            val providerErrorText = sniff.isNotBlank() && sniff.take(512).count { it == '\n' || it == '\r' || it == '\t' || it.code in 0x20..0x7e } >= (sniff.take(512).length * 0.85).toInt() &&
                Regex("(?is)^(?:unauthorized|forbidden|access denied|not found|invalid (?:username|password|token|credentials)|authentication failed|session expired|error\\b|failed\\b)").containsMatchIn(sniff.trim())
            val isHlsManifest = upperSniff.startsWith("#EXTM3U") && upperSniff.contains("#EXT-X-")
            val isDashManifest = upperSniff.contains("<MPD") || mime.contains("dash+xml")
            val isSmoothManifest = upperSniff.contains("<SMOOTHSTREAMINGMEDIA") || mime.contains("vnd.ms-sstr+xml")
            if (isHlsManifest || isDashManifest || isSmoothManifest) {
                throw IOException("This item uses an adaptive segmented manifest and must use the segmented offline downloader")
            }
            if (upperSniff.startsWith("#EXTM3U") && !isHlsManifest) {
                throw IOException("The provider returned an IPTV playlist, not a single media file")
            }
            if (mime.startsWith("text/") || mime.contains("html") || mime.contains("json") || providerErrorText) {
                throw IOException("The provider returned a web page, API response or error message instead of a media file")
            }
            // Use the final URL after redirects; the original provider URL may have
            // been a PHP endpoint or short-lived redirect rather than the media file.
            val path = response.request.url.encodedPath.lowercase()
            val pathExtension = path.substringAfterLast('.', "").lowercase()
                .takeIf { it.matches(Regex("[a-z0-9]{2,5}")) }
            val extFromMime = when (mime) {
                "video/mp4" -> "mp4"
                "audio/mp4" -> "m4a"
                "video/x-matroska" -> "mkv"
                "video/webm", "audio/webm" -> "webm"
                "video/x-msvideo" -> "avi"
                "video/mpeg" -> "mpg"
                "video/mp2t" -> "ts"
                "video/quicktime" -> "mov"
                "video/x-flv" -> "flv"
                "video/3gpp" -> "3gp"
                "video/ogg" -> "ogv"
                "video/x-ms-wmv" -> "wmv"
                "audio/mpeg" -> "mp3"
                "audio/aac" -> "aac"
                "audio/flac" -> "flac"
                "audio/ogg", "application/ogg" -> "ogg"
                "audio/wav", "audio/x-wav" -> "wav"
                else -> "media"
            }
            // The CDN path may be a token endpoint or carry a stale/wrong suffix.
            // Trust a known media MIME first; use only a conservative path extension
            // when the server supplies no useful media type.
            val safePathExtensions = setOf("mp4", "m4v", "mkv", "webm", "avi", "mpg", "mpeg", "ts", "mov", "flv", "3gp", "ogv", "wmv", "mp3", "m4a", "aac", "flac", "ogg", "wav", "mp2")
            val ext = if (extFromMime != "media") extFromMime else pathExtension?.takeIf { it in safePathExtensions } ?: "media"
            val target = java.io.File(targetParent, destinationWithoutExtension.name + ".$ext")
            val declaredBodyBytes = body.contentLength()
            val contentRange = response.header("Content-Range").orEmpty()
            val contentRangeMatch = Regex("(?i)^bytes\\s+(\\d+)-(\\d+)/(\\d+)$").matchEntire(contentRange)
            val rangeStart = contentRangeMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
            val rangeEnd = contentRangeMatch?.groupValues?.getOrNull(2)?.toLongOrNull()
            val rangeTotal = contentRangeMatch?.groupValues?.getOrNull(3)?.toLongOrNull()
            val append = previousBytes > 0L && response.code == 206
            if (append && (resumePlan == null || !ProgressiveResumePolicy.isExpectedRangeStart(resumePlan, rangeStart))) {
                onResumeStatus(previousBytes, response.code, rangeStart, rangeTotal, 0L)
                throw RangeResumeRejectedException("The provider/CDN returned a mismatched byte-range start. The saved partial file was preserved.")
            }
            if (append && resumePlan != null && !ProgressiveResumePolicy.isUsableRangeWindow(
                    resumePlan, rangeStart, rangeEnd, rangeTotal, body.contentLength()
                )) {
                onResumeStatus(previousBytes, response.code, rangeStart, rangeTotal, 0L)
                throw RangeResumeRejectedException("The provider/CDN returned an incomplete or inconsistent Content-Range response. The saved partial file was preserved.")
            }
            // Some proxies strip If-Range. When the server does return a validator,
            // require it to match the one associated with the saved byte prefix.
            if (append && resumePlan?.usesValidator == true && strongEtag != null && responseEtag != strongEtag) {
                throw RangeResumeRejectedException("The provider did not confirm the saved strong ETag while resuming. The original partial file was preserved.")
            }
            if (append && resumePlan?.usesValidator == true && strongEtag == null && expectedLastModified != null &&
                responseLastModified != expectedLastModified) {
                throw RangeResumeRejectedException("The provider did not confirm the saved Last-Modified validator while resuming. The original partial file was preserved.")
            }
            if (append && resumePlan != null && resumePlan.overlapBytes > 0 &&
                !ProgressiveResumePolicy.isUsableRangeTotal(resumePlan, rangeTotal)) {
                onResumeStatus(previousBytes, response.code, rangeStart, rangeTotal, 0L)
                throw RangeResumeRejectedException("The provider/CDN did not report a valid total length for the overlapping byte range. The saved partial file was preserved.")
            }
            val baseBytes = if (append) previousBytes else 0L
            val declaredTotal = rangeTotal ?: declaredBodyBytes.takeIf { it >= 0L }?.plus(baseBytes) ?: -1L
            if (declaredTotal > maxBytes || baseBytes > maxBytes) throw IOException("This file exceeds the 20 GB offline-download limit")
            var copied = 0L
            var verifiedPrefixBytes = 0L
            var prefixMatches = true
            val compareBuffer = if (reconcileFullResponse) ByteArray(64 * 1024) else null
            try {
                body.byteStream().use { input ->
                    var verifiedOverlapBytes = 0L
                    if (append && resumePlan != null && resumePlan.overlapBytes > 0) {
                        val overlapCount = resumePlan.overlapBytes
                        val remoteOverlap = readExactly(input, overlapCount)
                            ?: throw RangeResumeRejectedException("The provider/CDN ended before returning the complete resume overlap. The saved partial file was preserved.")
                        val savedOverlap = readSavedRange(staging, resumePlan.rangeStart, overlapCount)
                            ?: throw RangeResumeRejectedException("The saved partial file could not be read for resume verification. The original file was preserved.")
                        if (!ProgressiveResumePolicy.overlapMatches(savedOverlap, remoteOverlap)) {
                            throw RangeResumeRejectedException("The provider/CDN overlap did not match the saved partial. The original file was preserved.")
                        }
                        verifiedOverlapBytes = overlapCount.toLong()
                    }
                    // The 206 is accepted only after its validator or byte overlap is
                    // proven. Report the actual requested range start and how many
                    // overlap bytes were checked; the worker logs this as a real resume.
                    if (append) {
                        // Only persist a newly observed validator after the saved
                        // range has been accepted. A mismatching overlap must not
                        // attach the new resource's validator to the old partial file.
                        onResourceInfo(responseEtag, responseLastModified, resourceTotalForInfo)
                        onResumeStatus(previousBytes, response.code, rangeStart, rangeTotal, verifiedOverlapBytes)
                    }
                    val outputFile = resumeCandidate ?: staging
                    val oldPrefixInput = if (reconcileFullResponse) java.io.BufferedInputStream(java.io.FileInputStream(staging)) else null
                    try {
                        val fileOutput = java.io.FileOutputStream(outputFile, append)
                        java.io.BufferedOutputStream(fileOutput).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var lastProgressBytes = -512L * 1024L
                            try {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    copied += read
                                    val totalCopied = baseBytes + copied
                                    if (totalCopied > maxBytes) throw IOException("This file exceeds the 20 GB offline-download limit")
                                    if (reconcileFullResponse && prefixMatches && verifiedPrefixBytes < previousBytes) {
                                        val compareCount = minOf(read.toLong(), previousBytes - verifiedPrefixBytes).toInt()
                                        if (compareCount > 0) {
                                            val old = compareBuffer!!
                                            var oldRead = 0
                                            while (oldRead < compareCount) {
                                                val count = oldPrefixInput!!.read(old, oldRead, compareCount - oldRead)
                                                if (count < 0) break
                                                oldRead += count
                                            }
                                            if (oldRead != compareCount) {
                                                prefixMatches = false
                                            } else {
                                                for (index in 0 until compareCount) {
                                                    if (buffer[index] != old[index]) {
                                                        prefixMatches = false
                                                        break
                                                    }
                                                }
                                            }
                                            verifiedPrefixBytes += compareCount
                                        }
                                    }
                                    output.write(buffer, 0, read)
                                    val visibleBytes = if (reconcileFullResponse && prefixMatches)
                                        maxOf(previousBytes, copied) else totalCopied
                                    if (visibleBytes - lastProgressBytes >= 512L * 1024L || (declaredTotal > 0L && copied >= declaredTotal)) {
                                        onProgress(visibleBytes, declaredTotal)
                                        lastProgressBytes = visibleBytes
                                    }
                                }
                            } finally {
                                // A user pause, process stop, or transient read failure
                                // must leave a durable resume point. Closing the stream
                                // flushes userspace buffers, but sync before close also
                                // asks the filesystem to persist the bytes written so far.
                                runCatching { output.flush() }
                                runCatching { fileOutput.fd.sync() }
                            }
                        }
                    } finally {
                        runCatching { oldPrefixInput?.close() }
                    }
                }
                if (reconcileFullResponse) {
                    if (verifiedPrefixBytes < previousBytes) prefixMatches = false
                    val candidate = resumeCandidate ?: throw IOException("Could not create a safe resume candidate")
                    check(candidate.isFile && candidate.length() == copied) {
                        "The provider's replacement response could not be saved completely"
                    }
                    if (declaredTotal > 0L && copied < declaredTotal) {
                        throw IOException("The replacement media response ended before the complete file was received")
                    }
                    // The full response has arrived. A matching prefix means this is
                    // the same resource; a mismatch means the provider changed it and
                    // the complete new response replaces the stale partial from byte 0.
                    Files.move(candidate.toPath(), staging.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    onResourceInfo(responseEtag, responseLastModified,
                        resourceTotalForInfo.takeIf { it > 0L } ?: copied)
                    onResumeStatus(previousBytes, 200, if (prefixMatches) previousBytes else -1L,
                        resourceTotalForInfo.takeIf { it > 0L } ?: copied, 0L)
                }
                val totalCopied = baseBytes + copied
                val finalBytes = if (reconcileFullResponse) copied else totalCopied
                val finalDeclaredTotal = declaredTotal
                if (finalBytes <= 0L) throw IOException("The provider returned an empty media file")
                if (finalDeclaredTotal > 0L && finalBytes < finalDeclaredTotal) throw IOException("The download ended before the complete media file was received")
                try {
                    Files.move(staging.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } catch (moveError: Exception) {
                    throw IOException("Could not safely finalize the offline media file", moveError)
                }
                onProgress(finalBytes, finalDeclaredTotal.takeIf { it > 0L } ?: finalBytes)
                DownloadResult(target, finalBytes, mime)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                // On a 200 reconciliation, keep the original verified prefix until the
                // complete candidate is available. An incomplete candidate is discarded.
                resumeCandidate?.delete()
                throw cancel
            } catch (error: IOException) {
                resumeCandidate?.delete()
                // Preserve only potentially resumable transfer failures. Invalid
                // responses and size-limit violations must not leave stale bytes.
                val message = error.message.orEmpty()
                if (!reconcileFullResponse && error !is RangeResumeRejectedException &&
                    (message.contains("HTTP", true) || message.contains("segmented", true) ||
                    message.contains("web page", true) || message.contains("exceeds the 20 GB", true) ||
                    message.contains("offline library storage limit", true) || message.contains("free device storage", true) ||
                    message.contains("device storage is running low", true) || message.contains("empty media", true))) staging.delete()
                throw error
            } catch (error: Exception) {
                resumeCandidate?.delete()
                if (!reconcileFullResponse) staging.delete()
                throw error
            }
        }
    }

    suspend fun text(
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false
    ): String = withRedirectResponse(url, headers, followRedirects, allowInsecureHttp) { response ->
        if (!response.isSuccessful) throw IOException("Provider HTTP ${response.code}")
        response.body?.string() ?: throw IOException("Empty provider response")
    }

    /** Discover the canonical portal URL after HTTP or HTML/JavaScript redirects. */
    suspend fun portalRedirectTargets(
        url: String,
        headers: Map<String, String>,
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false
    ): List<String> = withRedirectResponse(url, headers, followRedirects, allowInsecureHttp) { response ->
        val finalUrl = response.request.url.toString()
        if (response.isSuccessful && finalUrl != url.trim()) listOf(finalUrl) else emptyList()
    }

    suspend fun json(
        url: String,
        headers: Map<String, String> = emptyMap(),
        operation: String = "Provider request",
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false
    ): JSONObject {
        val data = ProviderResponseGuard.requireJsonContainer(text(url, headers, followRedirects, allowInsecureHttp), '{', operation)
        return try { JSONObject(data) } catch (_: JSONException) {
            throw IOException("$operation: malformed JSON object from provider")
        }
    }

    suspend fun array(
        url: String,
        headers: Map<String, String> = emptyMap(),
        operation: String = "Provider request",
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false
    ): JSONArray {
        val data = ProviderResponseGuard.requireJsonContainer(text(url, headers, followRedirects, allowInsecureHttp), '[', operation)
        return try { JSONArray(data) } catch (_: JSONException) {
            throw IOException("$operation: malformed JSON array from provider")
        }
    }

    /** Streams large responses and supports redirected catalogue/EPG endpoints. */
    suspend fun <T> stream(
        url: String,
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        reader: suspend (java.io.InputStream) -> T
    ): T = withRedirectResponse(url, headers, followRedirects, allowInsecureHttp) { response ->
        if (!response.isSuccessful) throw IOException("Provider HTTP ${response.code}")
        val body = response.body ?: throw IOException("Empty provider response")
        val input = body.byteStream()
        try { reader(input) } finally { input.close() }
    }

    /** M3U parser transport. Reads one line at a time; never materializes a large playlist. */
    suspend fun lines(
        url: String,
        headers: Map<String, String> = emptyMap(),
        followRedirects: Boolean = true,
        allowInsecureHttp: Boolean = false,
        onResponseUrl: ((String) -> Unit)? = null,
        onLine: suspend (String) -> Unit
    ) = withRedirectResponse(url, headers, followRedirects, allowInsecureHttp) { response ->
        if (!response.isSuccessful) throw IOException("Playlist HTTP ${response.code}")
        onResponseUrl?.invoke(response.request.url.toString())
        val body = response.body ?: throw IOException("Empty playlist")
        // Providers sometimes return HTTP 200 with a web login page, JSON error,
        // or the bytes of a single .ts movie instead of an M3U export. Detect that
        // before feeding it into the line parser and never include the URL/body in
        // diagnostics because Xtream get.php URLs contain account credentials.
        val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase().orEmpty()
        val preview = runCatching { response.peekBody(4096L).string() }.getOrDefault("")
        // Trust the actual text signature before MIME. Some get.php?output=ts
        // endpoints label an otherwise valid #EXTM3U body as video/mp2t or text/html.
        if (M3uResponsePolicy.isHtmlLoginResponse(mime, preview)) throw IOException(
            "The playlist endpoint returned an HTML/login page (HTTP ${response.code}, Content-Type ${mime.ifBlank { "unknown" }}), not an M3U export; no usable M3U stream entries were found. Check the full get.php URL and provider credentials."
        )
        if (M3uResponsePolicy.isSingleTransportStream(mime, preview)) throw IOException(
            "The address returned a single MPEG-TS media stream (HTTP ${response.code}), not an M3U playlist export. Use the provider's get.php URL with username, password, type=m3u_plus or m3u, and output=ts."
        )
        if (M3uResponsePolicy.isJsonErrorResponse(mime, preview)) throw IOException(
            "The playlist endpoint returned JSON (HTTP ${response.code}, Content-Type ${mime.ifBlank { "unknown" }}), not an M3U export; no usable M3U stream entries were found. Verify the provider's playlist export URL."
        )
        val stream = PushbackInputStream(body.byteStream(), 2)
        val first = stream.read()
        val second = stream.read()
        if (second >= 0) stream.unread(second)
        if (first >= 0) stream.unread(first)
        // Support raw gzip playlists even when the server omitted Content-Encoding.
        val decoded = if (first == 0x1f && second == 0x8b) GZIPInputStream(stream) else stream
        PlaylistTextReader.bufferedReader(decoded).use { reader ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = reader.readLine() ?: break
                onLine(line)
            }
        }
    }
}
