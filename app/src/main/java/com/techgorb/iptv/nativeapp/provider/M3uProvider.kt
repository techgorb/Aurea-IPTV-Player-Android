package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.*
import android.os.Build
import org.json.JSONObject
import java.security.MessageDigest
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.io.InputStream

/** Streaming parser; never loads the full playlist text into a giant String. */
object M3uProvider {
    /** Guide URL found in the last parsed #EXTM3U header, per source id. */
    val headerGuides = java.util.concurrent.ConcurrentHashMap<Long, String>()

    private val attr = Regex("([\\w-]+)\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s]+))")
    private val episode = Regex("(?i)(?:\\bS(\\d{1,2})E(\\d{1,3})\\b|\\b(\\d{1,2})x(\\d{1,3})\\b|\\bseason\\s*(\\d+)\\s*episode\\s*(\\d+)\\b)")
    fun classify(url: String, attrs: Map<String,String>, duration: Int, name: String, mode: String): Kind {
        val normalizedMode = mode.trim().lowercase()
        val explicit = (attrs["media-type"] ?: attrs["content-type"] ?: attrs["tvg-type"] ?: attrs["type"] ?: "").trim().lowercase()
        if (explicit in listOf("live","tv","channel")) return Kind.LIVE
        if (explicit in listOf("series","episode","tvshow","tv-show")) return Kind.SERIES
        if (explicit in listOf("vod","movie","video","film")) return if (episode.containsMatchIn(name)) Kind.SERIES else Kind.MOVIE
        val path = StableM3uIdentity.mediaPath(url).lowercase()
        if (path.startsWith("/series/") || path.contains("/series/")) return Kind.SERIES
        if (path.startsWith("/movie/") || path.contains("/movie/")) return Kind.MOVIE
        // A provider's explicit /live/ route is stronger evidence than a file
        // suffix or EXTINF duration: some live channels are served as .mp4/.mkv
        // and some playlists attach non-negative durations to live entries.
        if (Regex("(?i)(?:^|/)(?:live|tv|channels?)(?:/|$)").containsMatchIn(path)) return Kind.LIVE

        // A live streaming manifest (.m3u8 / .mpd / .ts) is a channel even when its
        // group is called "Movies" or "Series" (e.g. iptv-org's movie *channels*).
        // TiviMate classifies the same way: only real video files count as VOD.
        val streamPath = runCatching { java.net.URI(url.substringBefore('|')).path.orEmpty() }.getOrDefault(url.substringBefore('?'))
        val streamExt = streamPath.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (streamExt in setOf("m3u8", "m3u", "mpd", "ts", "isml")) return Kind.LIVE

        // Plenty of valid M3U exports omit tvg-type and duration=0. Use the
        // category label and a real file extension before falling back to Live.
        val group = (attrs["group-title"] ?: attrs["group"] ?: attrs["category"] ?: "")
            .lowercase().replace('_', ' ').replace('-', ' ')
        val seriesGroup = Regex("\\b(series|tv shows?|episodes?|season|anime series)\\b").containsMatchIn(group)
        val movieGroup = Regex("\\b(movies?|films?|cinema|vod|video on demand)\\b").containsMatchIn(group)
        if (seriesGroup || episode.containsMatchIn(name)) return Kind.SERIES
        if (movieGroup) return Kind.MOVIE

        val filePath = runCatching { java.net.URI(url.substringBefore('|')).path.orEmpty() }.getOrDefault(url.substringBefore('?'))
        val extension = filePath.substringAfterLast('.', "").lowercase()
        val videoFiles = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "webm", "flv", "mpeg", "mpg", "ogv")
        if (extension in videoFiles) return if (episode.containsMatchIn(name)) Kind.SERIES else Kind.MOVIE
        if (duration > 0) return if (episode.containsMatchIn(name)) Kind.SERIES else Kind.MOVIE
        // In VOD-only mode, an otherwise unclassified entry is a VOD fallback;
        // explicit live metadata and the usual /live/ path above still win.
        if (normalizedMode == "vod") return if (episode.containsMatchIn(name)) Kind.SERIES else Kind.MOVIE
        return Kind.LIVE
    }
    /** M3U line data can contain provider URLs and credentials; do not log them. */
    suspend fun import(source: Source, emit: suspend (List<MediaEntry>) -> Unit): Int {
        val request = PlaylistUrls.parse(PlaylistUrls.normalizeM3uEndpoint(source.server))
        var emitted = 0
        // GPTv50 used an ordinary fetch(m3uUrl) request: don't force a player
        // User-Agent on playlist exports unless the provider rejects the default.
        val baseHeaders = mapOf("Accept" to "*/*") + request.headers

        suspend fun attempt(url: String, headers: Map<String, String>): Int = parse(
            source,
            { batch -> emitted += batch.size; emit(batch) },
            url
        ) { updateBase, consume ->
            Network.lines(
                url, headers, source.followRedirects, source.allowInsecureHttp,
                onResponseUrl = updateBase
            ) { line -> consume(line) }
        }

        val firstError = try {
            return attempt(request.url, baseHeaders)
        } catch (error: IOException) {
            if (emitted > 0) throw error
            error
        }

        // Playlist-export servers vary in accepted get.php query dialect and
        // User-Agent. If the plain request is rejected, test bounded AUREA,
        // VLC/browser and alternate query profiles without a delay.
        // Keep retries bounded; do not expose the credential-bearing URL.
        if (!isExportRetryable(firstError)) throw firstError
        val explicitUserAgent = request.headers.keys.any { it.equals("User-Agent", true) }
        val vlcHeaders = mapOf(
            "Accept" to "application/x-mpegURL, audio/x-mpegurl, text/plain, */*",
            "User-Agent" to VLC_USER_AGENT
        ) + request.headers
        val browserHeaders = mapOf(
            "Accept" to "application/x-mpegURL, audio/x-mpegurl, */*",
            "User-Agent" to BROWSER_USER_AGENT
        ) + request.headers
        val alternateHeaders = mapOf("Accept" to "*/*", "User-Agent" to ALTERNATE_USER_AGENT) + request.headers
        val aureaHeaders = mapOf("Accept" to "*/*") +
            IptvRequestProfiles.m3uHeaders(Build.VERSION.RELEASE) + request.headers
        val headerProfiles = if (explicitUserAgent) listOf(baseHeaders) else
            listOf(baseHeaders, aureaHeaders, vlcHeaders, browserHeaders, alternateHeaders).distinct()
        val candidates = (listOf(request.url) + getPhpExportVariants(request.url)).distinct()
        var lastError: IOException = firstError
        var attempts = 0
        for (candidate in candidates) {
            if (emitted > 0 || attempts >= 8) break
            // The initial plain request already failed. For that same URL, try
            // AUREA and alternate client profiles. For alternate query dialects,
            // try at most two profiles to keep retries bounded.
            val profiles = if (candidate == request.url) headerProfiles else headerProfiles.take(2)
            for (headers in profiles) {
                if (attempts >= 8 || emitted > 0) break
                if (candidate == request.url && headers == baseHeaders) continue
                attempts++
                try {
                    return attempt(candidate, headers)
                } catch (error: IOException) {
                    lastError = error
                    if (emitted > 0) throw error
                    if (!isExportRetryable(error)) throw error
                }
            }
        }
        throw lastError.takeIf { it.message?.isNotBlank() == true } ?: IOException(
            "The server response contained no M3U channel entries. Verify that the address is a playlist export, not a single stream or login page."
        )
    }

    private fun isExportRetryable(error: IOException): Boolean {
        if (isNoEntries(error)) return true
        val status = Regex("(?i)Playlist HTTP (\\d{3})").find(error.message.orEmpty())
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
        return status in setOf(400, 401, 403, 404, 406, 415, 422)
    }

    private fun isNoEntries(error: IOException): Boolean {
        val message = error.message.orEmpty()
        // Keep this aligned with the parser's empty-playlist errors. A mismatch here
        // silently disables the documented get.php dialect fallback for HTTP 200
        // responses that contain a login page or an empty export.
        return message.contains("no M3U channel entries", ignoreCase = true) ||
            message.contains("no usable M3U stream entries", ignoreCase = true) ||
            message.contains("no usable media entries", ignoreCase = true) ||
            message.contains("no usable entries were found in its first 500 lines", ignoreCase = true) ||
            message.contains("single MPEG-TS media stream", ignoreCase = true)
    }

    private fun getPhpExportVariants(url: String): List<String> =
        XtreamM3uExportVariants.candidates(url)


    private fun headerNameFromM3uOption(key: String): String? = when (key.trim().lowercase()) {
        "http-user-agent", "user-agent" -> "User-Agent"
        "http-x-user-agent", "x-user-agent" -> "X-User-Agent"
        "http-referrer", "http-referer", "referer", "referrer" -> "Referer"
        "http-origin", "origin" -> "Origin"
        "http-cookie", "cookie" -> "Cookie"
        "http-authorization", "authorization" -> "Authorization"
        else -> null
    }

    private fun safeHeaderValue(value: String): String? = value.trim().trim('"', '\'')
        .takeIf { it.isNotBlank() && it.length <= 2048 && '\r' !in it && '\n' !in it }

    private fun attachHeaders(urlWithPossibleHeaders: String, extraHeaders: Map<String, String>): String {
        val parsed = PlaylistUrls.parse(urlWithPossibleHeaders)
        val merged = (parsed.headers + extraHeaders).filterValues { safeHeaderValue(it) != null }
        if (merged.isEmpty()) return parsed.url
        val suffix = merged.entries.joinToString("&") { (key, value) ->
            key + "=" + java.net.URLEncoder.encode(safeHeaderValue(value).orEmpty(), "UTF-8")
        }
        return parsed.url + "|" + suffix
    }

    private fun defaultNameFromUrl(value: String, ordinal: Int): String {
        val parsed = runCatching { URI(value.substringBefore('|')) }.getOrNull()
        val rawPath = parsed?.path.orEmpty().substringAfterLast('/').substringBefore('?')
        val decoded = runCatching { URLDecoder.decode(rawPath, "UTF-8") }.getOrDefault(rawPath)
        val clean = decoded.substringBeforeLast('.', decoded).replace(Regex("[_+.-]+"), " ").trim()
        return clean.takeIf { it.length >= 2 }?.take(100) ?: parsed?.host?.takeIf { it.isNotBlank() }
            ?: "Channel $ordinal"
    }

    private const val VLC_USER_AGENT = "VLC/3.0.20 LibVLC/3.0.20"
    private const val BROWSER_USER_AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36"
    private const val ALTERNATE_USER_AGENT = "AureaTV/3.3.5"

    /**
     * Lightweight source-health probe that follows the same accepted playlist
     * shapes and Xtream get.php export fallbacks as the full importer, without
     * downloading or persisting the entire catalogue.
     */
    suspend fun probe(source: Source): String {
        val request = PlaylistUrls.parse(PlaylistUrls.normalizeM3uEndpoint(source.server))
        // GPTv50 used an ordinary fetch(m3uUrl) request: don't force a player
        // User-Agent on playlist exports unless the provider rejects the default.
        val baseHeaders = mapOf("Accept" to "*/*") + request.headers

        class ProbeFound(val result: String) : Exception()

        suspend fun attempt(url: String, headers: Map<String, String>): String {
            var pendingEntry = false
            var inspected = 0
            try {
                Network.lines(url, headers, source.followRedirects, source.allowInsecureHttp) { raw ->
                    inspected++
                    val line = raw.trim().trimStart('\uFEFF')
                    when {
                        line.startsWith("#EXT-X-", true) -> throw ProbeFound("Direct HLS manifest is reachable")
                        line.startsWith("#EXTINF", true) -> pendingEntry = true
                        isMediaEntryLine(line, pendingEntry) -> throw ProbeFound("M3U playlist is reachable and contains media entries")
                    }
                    if (inspected >= 500) throw IOException(
                        "The playlist responded, but no usable entries were found in its first 500 lines"
                    )
                }
            } catch (found: ProbeFound) {
                return found.result
            }
            throw IOException("The server response contained no M3U channel entries")
        }

        val firstError = try {
            return attempt(request.url, baseHeaders)
        } catch (error: IOException) {
            error
        }
        if (!isExportRetryable(firstError)) throw firstError
        var lastError = firstError
        val explicitUserAgent = request.headers.keys.any { it.equals("User-Agent", true) }
        val profiles = if (explicitUserAgent) listOf(baseHeaders) else listOf(
            baseHeaders,
            mapOf("Accept" to "*/*") + IptvRequestProfiles.m3uHeaders(Build.VERSION.RELEASE) + request.headers,
            mapOf("Accept" to "application/x-mpegURL, audio/x-mpegurl, text/plain, */*", "User-Agent" to VLC_USER_AGENT) + request.headers,
            mapOf("Accept" to "application/x-mpegURL, audio/x-mpegurl, */*", "User-Agent" to BROWSER_USER_AGENT) + request.headers,
            mapOf("Accept" to "*/*", "User-Agent" to ALTERNATE_USER_AGENT) + request.headers
        )
        val candidates = (listOf(request.url) + getPhpExportVariants(request.url)).distinct()
        var attempts = 0
        for (candidate in candidates) {
            for (headers in profiles) {
                if (attempts++ >= 6) break
                if (candidate == request.url && headers == baseHeaders) continue
                try {
                    return attempt(candidate, headers)
                } catch (error: IOException) {
                    lastError = error
                    if (!isExportRetryable(error)) throw error
                }
            }
            if (attempts >= 6) break
        }
        throw lastError
    }

    private fun isMediaEntryLine(line: String, hasPendingExtinf: Boolean): Boolean =
        line.isNotEmpty() && !line.startsWith('#') && (
            hasPendingExtinf || line.startsWith("http://", true) || line.startsWith("https://", true) ||
                line.startsWith('/') || line.startsWith("./") || line.startsWith("../") ||
                Regex("(?i)^[^\\s]+\\.(?:m3u8?|ts|mp4|m4v|mkv|avi|mov|webm|mpg|mpeg)(?:[?#].*)?$").matches(line)
        )

    /**
     * Validates a user-selected local playlist without importing the full catalogue.
     * Local SAF document URIs do not identify a parent folder, so relative stream
     * references cannot be resolved safely; detect those before the user starts a scan.
     */
    fun probeStream(input: InputStream): String {
        var pendingExtinf = false
        var sawHeader = false
        var inspected = 0
        PlaylistTextReader.bufferedReader(input).use { reader ->
            while (true) {
                val raw = reader.readLine() ?: break
                inspected++
                val line = raw.trim().trimStart('\uFEFF')
                if (inspected == 1 && line.equals("#EXTM3U", true)) sawHeader = true
                if (line.startsWith("#EXT-X-", true)) {
                    return "The selected local HLS manifest is readable"
                }
                if (line.startsWith("#EXTINF", true)) {
                    pendingExtinf = true
                    continue
                }
                if (isMediaEntryLine(line, pendingExtinf)) {
                    if (!hasAbsoluteStreamScheme(line)) {
                        return "This local playlist uses relative stream paths. Choose a playlist with absolute stream URLs; a single document selection cannot grant access to neighbouring files."
                    }
                    return "The selected local M3U playlist is readable and contains media entries"
                }
                if (inspected >= 500) break
            }
        }
        return if (sawHeader) {
            "The selected local M3U file has a playlist header but no playable media entries in its first 500 lines"
        } else {
            "The selected file does not appear to be an M3U playlist"
        }
    }

    private fun hasAbsoluteStreamScheme(value: String): Boolean =
        Regex("(?i)^(?:https?|rtsp|rtmp|udp|file|content)://").containsMatchIn(value.substringBefore('|').trim())

    /** Imports a user-selected local M3U document without adding Android APIs to the parser. */
    suspend fun importStream(source: Source, input: InputStream, emit: suspend (List<MediaEntry>) -> Unit): Int =
        parse(source, emit, source.server) { _, consume ->
            PlaylistTextReader.bufferedReader(input).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    consume(line)
                }
            }
        }

    private suspend fun parse(
        source: Source,
        emit: suspend (List<MediaEntry>) -> Unit,
        initialBaseUrl: String,
        readLines: suspend (updateBase: (String) -> Unit, consume: suspend (String) -> Unit) -> Unit
    ): Int {
        var count = 0
        var liveNumber = 0
        val duplicateIds=HashMap<String,Int>()
        val batch = ArrayList<MediaEntry>(200)
        val seenSeries=HashSet<String>()
        var meta: Triple<String,Map<String,String>,Int>? = null
        var playlistBaseUrl = initialBaseUrl
        var directHlsManifest = false
        var pendingGroup = ""
        val pendingHeaders = linkedMapOf<String, String>()
        val consumeLine: suspend (String) -> Unit = { raw ->
            val line = raw.trim().trimStart('\uFEFF')
            if (line.startsWith("#EXT-X-", true)) {
                // HLS tags describe one media presentation and its segments, not an IPTV
                // channel list. Treat any EXT-X directive as a direct HLS manifest.
                directHlsManifest = true
                meta = null
            }
            if (directHlsManifest) {
                meta = null
            } else if (line.startsWith("#EXTM3U", true)) {
                // Playlist-declared programme guide: url-tvg / x-tvg-url (first URL wins).
                Regex("(?i)(?:url-tvg|x-tvg-url|tvg-url)\\s*=\\s*\"([^\"]+)\"").find(line)?.groupValues?.get(1)
                    ?.split(',')?.map { it.trim() }?.firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }
                    ?.let { headerGuides[source.id] = it }
            } else if (line.startsWith("#EXTGRP:", true)) {
                pendingGroup = line.substringAfter(':').trim().take(120)
            } else if (line.startsWith("#EXTVLCOPT:", true)) {
                val option = line.substringAfter(':')
                val key = option.substringBefore('=', "").trim()
                val value = safeHeaderValue(option.substringAfter('=', ""))
                val header = headerNameFromM3uOption(key)
                if (header != null && value != null) pendingHeaders[header] = value
            } else if (line.startsWith("#EXTHTTP:", true)) {
                val jsonText = line.substringAfter(':').trim()
                runCatching { JSONObject(jsonText) }.getOrNull()?.let { json ->
                    val keys = json.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val header = headerNameFromM3uOption(key) ?: continue
                        val value = safeHeaderValue(json.optString(key)) ?: continue
                        pendingHeaders[header] = value
                    }
                }
            } else if (line.startsWith("#EXTINF",true)) {
                val text = line.substringAfter(':',"")
                var quote: Char? = null; var comma = -1
                for (i in text.indices) {
                    val c = text[i]
                    if (quote != null) { if (c == quote) quote = null }
                    else if (c == '\'' || c == '"') quote = c
                    else if (c == ',') { comma = i; break }
                }
                val props = if (comma >= 0) text.substring(0,comma) else text
                val attrs = attr.findAll(props).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3].ifEmpty { it.groupValues[4] } }) }
                val duration = props.trim().substringBefore(' ').toDoubleOrNull()?.toInt() ?: -1
                meta = Triple(if (comma >= 0) text.substring(comma+1).trim() else "Untitled",attrs,duration)
            } else if (isMediaEntryLine(line, meta != null)) {
                // Several valid but minimal provider exports are just a list of URLs
                // with no EXTINF metadata. Import them as usable entries rather than
                // rejecting the entire source. HLS segment URLs are already excluded.
                val itemMeta = meta
                val (name,attrs,duration) = itemMeta ?: Triple(defaultNameFromUrl(line, count + 1), emptyMap(), -1)
                val genre = listOf("group-title", "group", "category")
                    .firstNotNullOfOrNull { key -> attrs[key]?.trim()?.takeIf { it.isNotEmpty() } }
                    ?: pendingGroup.takeIf { it.isNotBlank() } ?: "General"
                if (PlaylistUrls.isLocalFile(initialBaseUrl) && !hasAbsoluteStreamScheme(line)) {
                    throw IOException("The selected local M3U contains relative stream paths. Choose a playlist with absolute stream URLs; relative files cannot be resolved from a single document permission.")
                }
                val resolved = PlaylistUrls.resolve(playlistBaseUrl,line)
                val streamUrl = attachHeaders(resolved, pendingHeaders)
                // EXTGRP is a real category directive; feed it into classification
                // just like group-title so Movies/Series groups are not lost.
                val classificationAttrs = if (attrs.keys.any { it in setOf("group-title", "group", "category") }) attrs
                    else attrs + ("group-title" to genre)
                val kind = classify(streamUrl,classificationAttrs,duration,name,source.m3uMode)
                val modeAllowsEntry = when (source.m3uMode.trim().lowercase()) {
                    "live" -> kind == Kind.LIVE
                    "vod" -> kind != Kind.LIVE
                    else -> true
                }
                if (!modeAllowsEntry) {
                    // An explicit mode is a filter, not a command to relabel every
                    // item as Live. Do not leak a skipped EXTINF's metadata to next URL.
                    meta = null; pendingGroup = ""; pendingHeaders.clear()
                } else {
                // Stable across unrelated playlist insertions, deletions and reordering.
                // Never expose a credential-bearing URL as a stored identifier.
                val base=StableM3uIdentity.base(kind.name,name,attrs["tvg-id"].orEmpty(),streamUrl)
                val ordinal=duplicateIds[base] ?: 0
                duplicateIds[base]=ordinal+1
                val id=if(ordinal==0)base else "$base:$ordinal"
                val ep = episode.find(name)
                val seriesName = if (kind == Kind.SERIES && ep != null) name.substring(0,ep.range.first).trimEnd(' ','-','|') else ""
                val providerAddedAt=ProviderAddedDate.parse(
                    attrs["tvg-added"] ?: attrs["added"] ?: attrs["date-added"] ?: attrs["created-at"])
                val providerMetadata = JSONObject().put("name", name).put("genre", genre)
                if (duration > 0) providerMetadata.put("duration", duration)
                val metadataAliases = mapOf(
                    "description" to listOf("description", "plot", "plot-outline", "plot_outline", "overview", "descr", "storyline"),
                    "year" to listOf("year", "release-year", "release_year", "release_date", "releasedate"),
                    "rating" to listOf("rating", "imdb-rating"),
                    "cast" to listOf("cast", "actors", "stars"),
                    "director" to listOf("director"),
                    "language" to listOf("language", "lang", "original-language", "original_language"),
                    "tmdb_id" to listOf("tmdb-id", "tmdb_id", "tmdb"),
                    "imdb_id" to listOf("imdb-id", "imdb_id", "imdb"),
                    "duration" to listOf("duration", "runtime"),
                    "original_title" to listOf("original-title", "original_title")
                )
                metadataAliases.forEach { (target, keys) ->
                    keys.firstNotNullOfOrNull { key -> attrs[key]?.trim()?.takeIf(String::isNotBlank) }
                        ?.take(1800)?.let { providerMetadata.put(target, it) }
                }
                // Catch-up (archive) support declared by the playlist.
                (attrs["catchup"] ?: attrs["catchup-type"] ?: attrs["timeshift"]?.let { "default" })?.trim()?.takeIf { it.isNotBlank() }?.let { type ->
                    providerMetadata.put("catchup", type.lowercase())
                    attrs["catchup-source"]?.trim()?.takeIf { it.isNotBlank() }?.let { providerMetadata.put("catchup_source", it.take(1000)) }
                    (attrs["catchup-days"] ?: attrs["timeshift"])?.trim()?.toIntOrNull()?.let { providerMetadata.put("catchup_days", it) }
                }
                if(seriesName.isNotBlank()) {
                    val digest=MessageDigest.getInstance("SHA-256").digest(seriesName.trim().lowercase().toByteArray(Charsets.UTF_8))
                    val stable="m3u-show:"+digest.take(16).joinToString("") {"%02x".format(it.toInt() and 255)}
                    if(seenSeries.add(stable)) {
                        val seriesMetadata = JSONObject(providerMetadata.toString()).put("name", seriesName)
                        batch.add(MediaEntry(source.id,stable,Kind.SERIES,genre,genre,
                            seriesName,artwork=attrs["tvg-logo"].orEmpty(),stalkerMeta=seriesMetadata.toString()))
                    }
                }
                // Channel number: the playlist's tvg-chno, else its place among the playlist's channels.
                val channelNumber = if (kind == Kind.LIVE) {
                    liveNumber++
                    (attrs["tvg-chno"] ?: attrs["channel-number"] ?: attrs["tvg-num"])?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.toString()
                        ?: liveNumber.toString()
                } else ""
                batch.add(MediaEntry(source.id,id,kind,genre,genre,name,streamUrl,attrs["tvg-logo"].orEmpty(),
                    parentId=seriesName,subtitle=channelNumber,epgId=attrs["tvg-id"].orEmpty(),stalkerMeta=providerMetadata.toString(),providerAddedAt=providerAddedAt))
                count++;meta = null; pendingGroup = ""; pendingHeaders.clear()
                if (batch.size >= 200) { emit(batch.toList());batch.clear() }
                }
            }
        }
        readLines({ resolved -> playlistBaseUrl = resolved }, consumeLine)
        if (count == 0 && directHlsManifest) {
            val url = playlistBaseUrl
            val id = StableM3uIdentity.base(Kind.LIVE.name, source.name, "", url)
            batch.add(MediaEntry(source.id, id, Kind.LIVE, "Live TV", "Live TV", source.name, url))
            count = 1
        }
        if(count==0) {
            val endpoint=PlaylistUrls.normalizeM3uEndpoint(initialBaseUrl)
            val output=Regex("(?i)(?:[?&])output=([^&#]+)").find(endpoint)?.groupValues?.getOrNull(1)
            val hint=if(output.equals("ts",true))
                " The address requests transport-stream output; make sure it is the provider's M3U export URL (commonly get.php with type=m3u or type=m3u_plus), not an individual /live/.../stream.ts channel URL."
            else " Verify that the address returns a playlist export, not a single video stream or a web login page."
            throw IOException("The server response contained no usable M3U stream entries. The playlist may be an authentication page, a single stream URL, or an unsupported export.$hint")
        }
        if (batch.isNotEmpty()) emit(batch)
        return count
    }
}
