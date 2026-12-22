package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStreamReader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

class XtreamProvider(private val source: Source) {
    private val host = ProviderUrlNormalizer.normalizeXtreamServer(source.server)
    private val api = "$host/player_api.php?username=${Network.encode(source.username)}&password=${Network.encode(source.password)}"
    private val apiHeaders get() = mapOf("User-Agent" to CorePlatform.current.userAgent)

    private data class CachedMediaServer(val base: String, val expiresAtMs: Long)
    private fun serverCacheKey(): String {
        // Cache keys are one-way hashes: never retain or log provider credentials.
        val material = "$host\n${source.username}\n${source.password}".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(material).joinToString("") { "%02x".format(it) }
    }
    private suspend fun mediaServerBase(forceRefresh: Boolean = false): String {
        val key = serverCacheKey()
        val now = System.currentTimeMillis()
        val cached = serverInfoCache[key]
        if (!forceRefresh && cached != null && cached.expiresAtMs > now) return cached.base
        val response = Network.json(
            api, headers = apiHeaders, operation = "Xtream server information",
            followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp
        )
        rememberOutputFormats(response)
        val serverInfo = response.optJSONObject("server_info")
            ?: response.optJSONObject("user_info")?.optJSONObject("server_info")
        fun first(vararg names: String): String? = names.firstNotNullOfOrNull { name ->
            serverInfo?.optString(name)?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", true) }
        }
        val resolved = XtreamServerInfoPolicy.resolve(
            host,
            first("url", "server_url", "domain", "host"),
            first("server_protocol", "protocol", "scheme"),
            first("port", "http_port", "server_port"),
            first("https_port", "ssl_port", "httpsPort"),
            source.allowInsecureHttp
        )
        serverInfoCache[key] = CachedMediaServer(resolved, now + SERVER_INFO_CACHE_TTL_MS)
        return resolved
    }

    /**
     * Resolve the endpoint and provider-owned VOD details before the first play.
     * Relying on a 404 before asking for server_info breaks providers that expose
     * their API on one host and media on another. Missing/unsupported API details
     * fall back to the standard Xtream URL rather than blocking playback.
     */
    suspend fun resolvePlaybackUrl(item: MediaEntry, forceServerRefresh: Boolean = false): String {
        // First attempt: the server address the user typed, exactly like TiviMate
        // (the reference capture shows every /live, /movie and /series request on
        // the configured host; the provider then 302-redirects to its media CDN).
        // server_info.url is only consulted on a recovery attempt, because many
        // panels advertise an internal/stale host there.
        val base = if (!forceServerRefresh) host else try {
            mediaServerBase(true)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            host
        }
        val knownExtension = item.extension.trim().lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,5}")) }
        val location = if (item.kind == Kind.LIVE) {
            val liveExt = liveFormats[serverCacheKey()] ?: item.extension.ifBlank { "ts" }
            XtreamMediaLocationPolicy.resolve(item.id, item.id, liveExt, liveExt, base)
        } else if (!forceServerRefresh && knownExtension != null) {
            // Fast start: the catalogue already gave us the container extension, so
            // skip the extra get_vod_info / get_series_info round-trip (that call can
            // take several seconds on big series). It is still used on a retry.
            XtreamMediaLocationPolicy.resolve(
                if (item.kind == Kind.SERIES && item.parentId.isNotBlank()) item.id.substringAfterLast('/') else item.id,
                null, null, knownExtension, base
            )
        } else {
            try {
                refreshMediaLocation(item, forceServerRefresh, resolvedServerBase = base)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                XtreamMediaLocationPolicy.resolve(
                    if (item.kind == Kind.SERIES && item.parentId.isNotBlank()) item.id.substringAfterLast('/') else item.id,
                    null, null, item.extension, base
                )
            }
        }
        return location?.let { playbackUrl(item, it) } ?: playbackUrl(item)
    }

    companion object {
        private const val SERVER_INFO_CACHE_TTL_MS = 10 * 60 * 1000L
        private val serverInfoCache = ConcurrentHashMap<String, CachedMediaServer>()
        /** Live container per account: "m3u8" when the panel does not allow MPEG-TS. */
        private val liveFormats = ConcurrentHashMap<String, String>()
    }

    /** One guide entry from the provider's archive table (catch-up). */
    data class CatchupProgram(
        val title: String, val description: String, val startMs: Long, val endMs: Long,
        /** Provider-local start "yyyy-MM-dd HH:mm:ss" used verbatim in the timeshift URL. */
        val startLocal: String, val hasArchive: Boolean
    )

    /**
     * Full guide for one channel including past programmes, with the provider's
     * per-programme `has_archive` flag (action=get_simple_data_table).
     */
    suspend fun catchupPrograms(streamId: String): List<CatchupProgram> {
        val response = Network.json("$api&action=get_simple_data_table&stream_id=${Network.encode(streamId)}",
            headers = apiHeaders, operation = "Xtream programme archive",
            followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        val rows = response.optJSONArray("epg_listings") ?: return emptyList()
        fun b64(value: String): String = runCatching {
            String(CorePlatform.current.decodeBase64(value), Charsets.UTF_8)
        }.getOrDefault(value).trim()
        val out = ArrayList<CatchupProgram>(rows.length())
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i) ?: continue
            val start = o.optString("start_timestamp").toLongOrNull()?.times(1000L) ?: continue
            val end = o.optString("stop_timestamp").toLongOrNull()?.times(1000L) ?: continue
            val startLocal = o.optString("start")
            if (startLocal.isBlank()) continue
            out += CatchupProgram(b64(o.optString("title")), b64(o.optString("description")), start, end,
                startLocal, o.optString("has_archive") == "1" || o.optInt("has_archive", 0) == 1)
        }
        return out.sortedBy { it.startMs }
    }

    /** Now and the next programmes for one channel (action=get_short_epg): small and quick, for guide rows. */
    suspend fun shortEpg(streamId: String, limit: Int = 16): List<com.techgorb.iptv.nativeapp.data.EpgProgram> {
        val response = Network.json("$api&action=get_short_epg&stream_id=${Network.encode(streamId)}&limit=${limit.coerceIn(1, 40)}",
            headers = apiHeaders, operation = "Xtream short guide",
            followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        val rows = response.optJSONArray("epg_listings") ?: return emptyList()
        fun b64(value: String): String = runCatching {
            String(CorePlatform.current.decodeBase64(value), Charsets.UTF_8)
        }.getOrDefault(value).trim()
        val out = ArrayList<com.techgorb.iptv.nativeapp.data.EpgProgram>(rows.length())
        for (i in 0 until rows.length()) {
            val o = rows.optJSONObject(i) ?: continue
            val start = o.optString("start_timestamp").toLongOrNull()?.times(1000L) ?: continue
            val end = o.optString("stop_timestamp").toLongOrNull()?.times(1000L) ?: continue
            if (end <= start) continue
            out += com.techgorb.iptv.nativeapp.data.EpgProgram(streamId, start, end, b64(o.optString("title")), b64(o.optString("description")))
        }
        return out.sortedBy { it.startMs }
    }

    /** Xtream timeshift URL: /timeshift/user/pass/minutes/YYYY-MM-DD:HH-MM/streamId.ts */
    fun catchupUrl(streamId: String, startLocal: String, durationMinutes: Int): String {
        val match = Regex("(\\d{4}-\\d{2}-\\d{2})[ T](\\d{2}):(\\d{2})").find(startLocal)
            ?: throw IllegalArgumentException("Unrecognised programme start time")
        val stamp = "${match.groupValues[1]}:${match.groupValues[2]}-${match.groupValues[3]}"
        val minutes = durationMinutes.coerceIn(1, 24 * 60)
        return "$host/timeshift/${Network.encodePathSegment(source.username)}/${Network.encodePathSegment(source.password)}/" +
            "$minutes/$stamp/${Network.encodePathSegment(streamId)}.ts"
    }

    fun playbackUrl(item: MediaEntry): String = buildPlaybackUrl(item, null)

    /** Build a URL from the provider-owned detail response without changing local item identity. */
    fun playbackUrl(item: MediaEntry, location: XtreamMediaLocation): String =
        buildPlaybackUrl(item, location)

    private fun buildPlaybackUrl(item: MediaEntry, location: XtreamMediaLocation?): String {
        // direct_source frequently holds the panel's private upstream URL (only
        // reachable from the panel itself). Prefer the standard Xtream route and
        // use direct_source only when no valid stream ID is available.
        val path = when (item.kind) {
            Kind.LIVE -> "live"
            Kind.MOVIE -> "movie"
            Kind.SERIES -> "series"
        }
        val storedId = if (item.kind == Kind.SERIES && item.parentId.isNotBlank())
            item.id.substringAfterLast('/') else item.id
        val streamId = location?.streamId ?: storedId
        if (streamId.isBlank() || streamId.contains('/') || streamId.contains('\\')) {
            location?.directUrl?.takeIf { it.isNotBlank() }?.let { return it }
            throw IllegalArgumentException("Invalid Xtream stream ID")
        }
        // Xtream Live is MPEG-TS. For movies/episodes, use the provider detail
        // extension when a 404 refresh supplied one; otherwise preserve catalogue value.
        val ext = location?.extension ?: item.extension.ifBlank { if (item.kind == Kind.LIVE) "ts" else "mp4" }
        require(Regex("[A-Za-z0-9]{1,12}").matches(ext)) { "Invalid Xtream extension" }
        val mediaServer = location?.serverBase?.takeIf { it.isNotBlank() } ?: host
        val userSegment = Network.encodePathSegment(source.username)
        val passwordSegment = Network.encodePathSegment(source.password)
        val idSegment = Network.encodePathSegment(streamId)
        return "$mediaServer/$path/$userSegment/$passwordSegment/$idSegment.$ext"
    }
    /** Some panels allow only HLS (allowed_output_formats = ["m3u8"]); TS URLs then fail. */
    private fun rememberOutputFormats(response: org.json.JSONObject) {
        val formats = response.optJSONObject("user_info")?.optJSONArray("allowed_output_formats") ?: return
        val list = (0 until formats.length()).map { formats.optString(it).trim().lowercase() }.filter { it.isNotBlank() }
        val key = serverCacheKey()
        if (list.isNotEmpty() && "ts" !in list && "m3u8" in list) liveFormats[key] = "m3u8" else liveFormats.remove(key)
    }
    /** Account details for "Check source": expiry (epoch ms, 0 = unlimited), connections, status. */
    data class Account(val expiresAt: Long, val maxConnections: Int, val activeConnections: Int, val status: String)

    suspend fun account(): Account {
        val response = Network.json(api, headers = apiHeaders, operation = "Xtream account", followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        val info = response.optJSONObject("user_info") ?: throw ProviderAuthException("Xtream authentication rejected")
        if (info.optInt("auth") != 1) throw ProviderAuthException("Xtream authentication rejected")
        val exp = info.optString("exp_date").toLongOrNull()?.takeIf { it > 0 }?.times(1000L) ?: 0L
        return Account(exp, info.optString("max_connections").toIntOrNull() ?: 0,
            info.optString("active_cons").toIntOrNull() ?: 0, info.optString("status"))
    }

    suspend fun authenticate() {
        val response = Network.json(api, headers = apiHeaders, operation = "Xtream authentication", followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        val info = response.optJSONObject("user_info")
        if (info == null || info.optInt("auth") != 1) throw ProviderAuthException("Xtream authentication rejected")
        rememberOutputFormats(response)
        // Keep the configured API base unchanged. The server_info media endpoint is
        // used only for stream URL construction and is never persisted with credentials.
    }
    suspend fun categories(kind: Kind): List<Category> {
        val action = when(kind) { Kind.LIVE -> "get_live_categories";Kind.MOVIE -> "get_vod_categories";Kind.SERIES -> "get_series_categories" }
        val result = Network.array("$api&action=$action", headers = apiHeaders, operation = "Xtream categories", followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        return (0 until result.length()).mapNotNull { i ->
            val c = result.optJSONObject(i) ?: return@mapNotNull null
            Category(c.optString("category_id"),c.optString("category_name","Other"),kind)
        }
    }
    /** Stream a provider array one object at a time. Xtream providers may return
     * 200,000+ VOD records in a single JSON array. Network.array() and an
     * ArrayList of every MediaEntry can exhaust phone memory. The caller
     * commits each bounded batch to SQLite before reading the next one.
     * No provider URLs, passwords or raw responses are written to logs.
     */
    suspend fun streamItems(
        kind: Kind, category: Category? = null, batchSize: Int = 300,
        searchTerm: String = "", maxRows: Int = Int.MAX_VALUE,
        onBatch: suspend (List<MediaEntry>) -> Unit
    ): Int {
        val action = when(kind) {
            Kind.LIVE -> "get_live_streams"
            Kind.MOVIE -> "get_vod_streams"
            Kind.SERIES -> "get_series"
        }
        val suffix = category?.let { "&category_id=${Network.encode(it.id)}" }.orEmpty()
        // `search` is an optional Xtream extension, not a universal API feature.
        // Even when ignored by a portal, parsing is bounded and only matching rows
        // are emitted; the local SQLite full-text index remains the guaranteed path.
        val remoteSearch = searchTerm.trim()
        val searchSuffix = remoteSearch.takeIf { it.isNotBlank() }?.let { "&search=${Network.encode(it)}" }.orEmpty()
        val rowLimit = maxRows.coerceAtLeast(1)
        val coroutine = currentCoroutineContext()
        val batchLimit = batchSize.coerceIn(50,500)
        return Network.stream("$api&action=$action$suffix$searchSuffix", source.followRedirects, source.allowInsecureHttp, headers = apiHeaders) { input ->
            val batch = ArrayList<MediaEntry>(batchLimit)
            var count = 0
            var examined = 0
            // This reader is forward-only; it does not hold the response string
            // or its array members in memory like org.json.JSONArray does.
            CorePlatform.current.jsonReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                try {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        coroutine.ensureActive()
                        // A provider may ignore the optional search parameter. Cap
                        // the number of inspected rows even when a row has no ID.
                        if (examined >= rowLimit) break
                        if (reader.peek() != JsonStreamToken.BEGIN_OBJECT) {
                            reader.skipValue()
                            continue
                        }
                        var id = ""
                        var genre = category?.id ?: "0"
                        var name = "Untitled"
                        var icon = ""
                        var ext = if (kind == Kind.MOVIE) "mp4" else ""
                        var epg = ""
                        var addedAt = 0L
                        val metadata = JSONObject()
                        val metadataFields = setOf(
                            "plot", "description", "overview", "year", "release_date", "released", "is_adult",
                            "rating", "rating_imdb", "imdb_rating", "genres", "genre", "actors", "cast",
                            "director", "directors", "duration", "time", "runtime", "language", "lang", "original_language",
                            "tmdb_id", "tmdb", "tmdbid", "imdb_id", "imdb", "imdbid", "original_title", "original_name", "title", "backdrop_path", "backdrop", "movie_image", "cover",
                            "cover_big", "stream_icon", "poster", "original_language", "country", "plot_outline"
                        )
                        reader.beginObject()
                        while (reader.hasNext()) {
                            val topField = reader.nextName()
                            when (topField) {
                                "stream_id" -> if(kind != Kind.SERIES)id = reader.scalarOrEmpty() else reader.skipValue()
                                "series_id" -> if(kind == Kind.SERIES)id = reader.scalarOrEmpty() else reader.skipValue()
                                "category_id" -> genre = reader.scalarOrEmpty().ifBlank { genre }
                                "name" -> name = reader.scalarOrEmpty().ifBlank { name }
                                "cover", "cover_big", "movie_image", "stream_icon", "poster" -> {
                                    val candidate = reader.scalarOrEmpty()
                                    if (candidate.startsWith("http://", true) || candidate.startsWith("https://", true)) icon = candidate
                                }
                                "info" -> if (reader.peek() == JsonStreamToken.BEGIN_OBJECT) {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        val field = reader.nextName()
                                        if (field in metadataFields) {
                                            val value = reader.metadataValue()
                                            when (value) {
                                                is String -> if (value.isNotBlank()) {
                                                    metadata.put(field, value.take(1800))
                                                    if (field in setOf("movie_image", "cover", "cover_big", "stream_icon", "poster", "backdrop_path") &&
                                                        (value.startsWith("http://", true) || value.startsWith("https://", true))) icon = value
                                                }
                                                is JSONArray, is JSONObject, is Number, is Boolean -> metadata.put(field, value)
                                            }
                                        } else reader.skipValue()
                                    }
                                    reader.endObject()
                                } else reader.skipValue()
                                "container_extension" -> if(kind == Kind.MOVIE)ext = reader.scalarOrEmpty().ifBlank { "mp4" } else reader.skipValue()
                                "epg_channel_id" -> epg = reader.scalarOrEmpty()
                                "added", "added_at", "created_at" -> addedAt = maxOf(addedAt,
                                    ProviderAddedDate.parse(reader.scalarOrEmpty()))
                                else -> if (topField in metadataFields) {
                                    val value = reader.metadataValue()
                                    when (value) {
                                        is String -> if (value.isNotBlank()) metadata.put(topField, value.take(1800))
                                        is JSONArray, is JSONObject, is Number, is Boolean -> metadata.put(topField, value)
                                    }
                                } else reader.skipValue()
                            }
                        }
                        reader.endObject()
                        examined++
                        if (id.isBlank()) continue
                        if (remoteSearch.isNotBlank() && !name.contains(remoteSearch, ignoreCase = true)) continue
                        // Resolve only at playback time; saved media rows contain IDs, not credentials.
                        val stream=""
                        batch.add(MediaEntry(source.id,id,kind,genre,category?.name ?: genre,
                            name,stream,icon,ext,epgId=epg,stalkerMeta=metadata.toString(),providerAddedAt=addedAt))
                        count++
                        if(batch.size >= batchLimit) {
                            onBatch(batch)
                            batch.clear()
                        }
                    }
                    if (examined < rowLimit) reader.endArray()
                    if(batch.isNotEmpty())onBatch(batch)
                } catch (e: java.io.IOException) {
                    throw java.io.IOException("Xtream items: malformed or interrupted catalogue response", e)
                } catch (e: IllegalStateException) {
                    throw java.io.IOException("Xtream items: invalid JSON catalogue", e)
                }
            }
            count
        }
    }

    private fun JsonStreamReader.scalarOrEmpty(): String = when(peek()) {
        JsonStreamToken.STRING, JsonStreamToken.NUMBER -> nextString()
        JsonStreamToken.BOOLEAN -> nextBoolean().toString()
        JsonStreamToken.NULL -> {nextNull(); ""}
        else -> {skipValue(); ""}
    }

    /** Preserve small provider metadata arrays (actors/genres) without retaining arbitrary JSON. */
    private fun JsonStreamReader.metadataValue(): Any? = when (peek()) {
        JsonStreamToken.STRING, JsonStreamToken.NUMBER -> nextString()
        JsonStreamToken.BOOLEAN -> nextBoolean()
        JsonStreamToken.NULL -> { nextNull(); null }
        JsonStreamToken.BEGIN_ARRAY -> JSONArray().also { array ->
            beginArray()
            var count = 0
            while (hasNext()) {
                if (count++ < 40) {
                    when (peek()) {
                        JsonStreamToken.STRING, JsonStreamToken.NUMBER -> array.put(nextString().take(180))
                        JsonStreamToken.BOOLEAN -> array.put(nextBoolean())
                        JsonStreamToken.BEGIN_OBJECT -> {
                            // Cast/genre metadata may arrive as [{name, role, character}]
                            // rather than a list of strings. Keep only descriptive fields;
                            // never retain URLs, tokens, cookies or arbitrary provider data.
                            val entry = JSONObject()
                            beginObject()
                            var fields = 0
                            while (hasNext()) {
                                val key = nextName()
                                if (key.lowercase() in setOf("name", "title", "value", "role", "character", "id") && fields++ < 8) {
                                    when (peek()) {
                                        JsonStreamToken.STRING, JsonStreamToken.NUMBER -> entry.put(key, nextString().take(180))
                                        JsonStreamToken.BOOLEAN -> entry.put(key, nextBoolean())
                                        else -> skipValue()
                                    }
                                } else skipValue()
                            }
                            endObject()
                            if (entry.length() > 0) array.put(entry)
                        }
                        else -> skipValue()
                    }
                } else skipValue()
            }
            endArray()
        }
        JsonStreamToken.BEGIN_OBJECT -> JSONObject().also { objectValue ->
            beginObject()
            var count = 0
            while (hasNext()) {
                val key = nextName()
                if (count++ < 40) {
                    when (peek()) {
                        JsonStreamToken.STRING, JsonStreamToken.NUMBER -> objectValue.put(key.take(80), nextString().take(180))
                        JsonStreamToken.BOOLEAN -> objectValue.put(key.take(80), nextBoolean())
                        else -> skipValue()
                    }
                } else skipValue()
            }
            endObject()
        }
        else -> { skipValue(); null }
    }

    /** Optional `search=` portal query, capped to avoid a provider that ignores it streaming the entire catalogue. */
    /** Scans the provider's whole list for [query] (streamed, bounded memory). */
    suspend fun searchItems(kind: Kind, query: String, maxRows: Int = Int.MAX_VALUE, maxMatches: Int = 200): List<MediaEntry> {
        val term = query.trim()
        if (term.length < 2) return emptyList()
        val found = ArrayList<MediaEntry>()
        streamItems(kind = kind, category = null, batchSize = 150, searchTerm = term, maxRows = maxRows) { batch ->
            for (entry in batch) {
                if (found.size >= maxMatches) break
                found.add(entry)
            }
        }
        return found
    }

    /** Compatibility helper for small call sites; large-library scans must use
     * streamItems() and never collect every entry in memory. */
    suspend fun items(kind: Kind, category: Category? = null): List<MediaEntry> {
        val result = ArrayList<MediaEntry>()
        streamItems(kind,category) {result.addAll(it)}
        return result
    }
    /**
     * Resolve the authoritative stream ID and container extension after a media HTTP 404.
     * Some Xtream-compatible providers supply both movie_data.stream_id and
     * movie_data.container_extension. AUREA must not assume the list-row ID is always the
     * exact media endpoint ID, and must not cycle through made-up container extensions.
     */
    suspend fun refreshMediaLocation(
        item: MediaEntry,
        forceServerRefresh: Boolean = true,
        resolvedServerBase: String? = null
    ): XtreamMediaLocation? {
        val mediaServerBase = resolvedServerBase ?: mediaServerBase(forceServerRefresh)
        if (item.kind == Kind.LIVE) {
            return XtreamMediaLocationPolicy.resolve(item.id, item.id, "ts", item.extension.ifBlank { "ts" }, mediaServerBase)
        }

        val requestedStreamId: String
        val providerStreamId: String?
        val providerExtension: String?
        val providerDirectUrl: String?
        when (item.kind) {
            Kind.LIVE -> return XtreamMediaLocationPolicy.resolve(item.id, item.id, "ts", "ts", mediaServerBase)
            Kind.MOVIE -> {
                requestedStreamId = item.id
                val detail = try {
                    Network.json(
                        "$api&action=get_vod_info&vod_id=${Network.encode(item.id)}",
                        headers = apiHeaders, operation = "Xtream VOD detail",
                        followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp
                    )
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                val movie = detail?.optJSONObject("movie_data")
                    ?: detail?.optJSONObject("info")
                val info = detail?.optJSONObject("info")
                providerStreamId = XtreamMediaDetailsPolicy.firstNonBlank(
                    movie?.opt("stream_id")?.toString(), info?.opt("stream_id")?.toString()
                )
                providerExtension = XtreamMediaDetailsPolicy.firstNonBlank(
                    movie?.optString("container_extension"), info?.optString("container_extension")
                )
                providerDirectUrl = XtreamMediaDetailsPolicy.firstNonBlank(
                    movie?.optString("direct_source"), info?.optString("direct_source")
                )
            }
            Kind.SERIES -> {
                val episodeId = item.id.substringAfterLast('/')
                val seriesId = item.parentId.ifBlank { item.id.substringBeforeLast('/', "") }
                if (seriesId.isBlank() || episodeId.isBlank()) {
                    return XtreamMediaLocationPolicy.resolve(episodeId, null, null, item.extension, mediaServerBase)
                }
                val detail = try {
                    Network.json(
                        "$api&action=get_series_info&series_id=${Network.encode(seriesId)}",
                        headers = apiHeaders, operation = "Xtream series detail",
                        followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp
                    )
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                val seasons = detail?.optJSONObject("episodes")
                var foundId: String? = null
                var foundExtension: String? = null
                var foundDirectUrl: String? = null
                if (seasons != null) {
                    for (season in seasons.keys()) {
                        val episodes = seasons.optJSONArray(season) ?: continue
                        for (index in 0 until episodes.length()) {
                            val episode = episodes.optJSONObject(index) ?: continue
                            if (episode.opt("id")?.toString() == episodeId) {
                                val episodeInfo = episode.optJSONObject("info")
                                foundId = XtreamMediaDetailsPolicy.firstNonBlank(
                                    episode.opt("id")?.toString(), episodeInfo?.opt("id")?.toString()
                                )
                                foundExtension = XtreamMediaDetailsPolicy.firstNonBlank(
                                    episode.optString("container_extension"), episodeInfo?.optString("container_extension")
                                )
                                foundDirectUrl = XtreamMediaDetailsPolicy.firstNonBlank(
                                    episode.optString("direct_source"), episodeInfo?.optString("direct_source")
                                )
                                break
                            }
                        }
                        if (foundId != null) break
                    }
                }
                providerStreamId = foundId
                providerExtension = foundExtension
                providerDirectUrl = foundDirectUrl
                requestedStreamId = episodeId
            }
        }
        return XtreamMediaLocationPolicy.resolve(
            requestedStreamId, providerStreamId, providerExtension, item.extension,
            mediaServerBase, providerDirectUrl, source.allowInsecureHttp
        )
    }

    /** Compatibility helper for detail-screen extension prefetch and legacy call sites. */
    suspend fun refreshMediaExtension(item: MediaEntry): MediaEntry? {
        val location = refreshMediaLocation(item) ?: return null
        return item.copy(extension = location.extension)
            .takeIf { !it.extension.equals(item.extension, true) }
    }

    suspend fun episodes(series: MediaEntry): List<MediaEntry> {
        val info = Network.json("$api&action=get_series_info&series_id=${Network.encode(series.id)}", headers = apiHeaders, operation = "Xtream series info", followRedirects = source.followRedirects, allowInsecureHttp = source.allowInsecureHttp)
        val all = info.optJSONObject("episodes") ?: return emptyList()
        val results = ArrayList<MediaEntry>()
        for (season in all.keys()) {
            val arr = all.optJSONArray(season) ?: continue
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val id = e.optString("id")
                val ext = e.optString("container_extension","mp4")
                if (id.isBlank()) continue
                val info = e.optJSONObject("info")
                val artwork = listOf(e.optString("movie_image"), info?.optString("movie_image").orEmpty(), info?.optString("cover").orEmpty(), series.artwork)
                    .firstOrNull { it.startsWith("http://", true) || it.startsWith("https://", true) }.orEmpty()
                val stream = "" // resolved at playback; credentials never cached as a media URL
                results.add(MediaEntry(source.id,"${series.id}/$id",Kind.SERIES,series.categoryId,series.categoryName,e.optString("title","Episode ${e.optInt("episode_num")}"),stream,artwork,ext,parentId=series.id,subtitle="Season $season · Episode ${e.optInt("episode_num")}"))
            }
        }
        return results
    }
}
