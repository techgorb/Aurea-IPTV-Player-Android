package com.techgorb.iptv.nativeapp.data

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** On-demand TMDB enrichment guarded by multi-signal provider metadata matching. */
object TmdbClient {
    data class Metadata(
        val tmdbId: Long,
        val mediaType: String,
        val title: String,
        val overview: String,
        val releaseDate: String,
        val rating: Double,
        val voteCount: Int,
        val posterUrl: String,
        val backdropUrl: String,
        val genres: String,
        val cast: String,
        val runtime: String,
        val director: String = "",
        val confidence: Double = 0.0,
        val matchedSignals: String = ""
    )

    private const val BASE = "https://api.themoviedb.org/3"
    /** Last request problem (no key material), shown when a lookup finds nothing. */
    @Volatile var lastError: String? = null
    private const val PREFS = "tmdb_local_metadata_cache"
    private const val TTL_MS = 30L * 24L * 60L * 60L * 1000L
    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    private val episodeMarker = Regex("""(?i)\s*[-|:·]?\s*\bS\d{1,3}\s*E\d{1,5}\b.*$""")

    fun lookup(context: Context, item: MediaEntry): Metadata? = try {
        // An episode ("Show (2024) - S01E01 - The Beginning") is looked up as its series: its own
        // title alone matched unrelated shows, and every episode was a lookup of its own.
        val seriesName = if (item.kind == Kind.SERIES && item.parentId.isNotBlank())
            item.name.replace(episodeMarker, "").trim().takeIf { it.length >= 2 } else null
        if (seriesName != null) lookup(context, item.sourceId, item.kind, item.parentId, seriesName, providerMetadata(item.stalkerMeta))
        else lookup(context, item.sourceId, item.kind, item.uid, item.name, providerMetadata(item.stalkerMeta))
            ?: aiAssistedLookup(context, item)
    } catch (e: Throwable) {
        // Never fail silently: an unexpected error used to look like "TMDB shows nothing".
        lastError = "TMDB lookup failed (${e.javaClass.simpleName})"
        AppLog.record(context, "TMDB", "LOOKUP_FAILED", "error=${e.javaClass.simpleName} kind=${item.kind.name} title=\"${item.name.take(60)}\"")
        null
    }

    /**
     * Second chance for messy provider names: when TMDB finds no confident match and AI
     * help is on, Gemini works out the real title from the name text alone (nothing else
     * is sent), then TMDB is searched again with it. Answers are cached, so each title
     * costs at most one AI request.
     */
    private fun aiAssistedLookup(context: Context, item: MediaEntry): Metadata? {
        if (!GeminiAi.available(context)) return null
        val clean = GeminiAi.cleanTitle(context, item.name) ?: return null
        val parsed = runCatching { TitleCleaner.parse(item.name).title }.getOrDefault(item.name)
        if (clean.title.equals(parsed, ignoreCase = true)) return null // AI saw the same title TMDB already tried
        val hints = providerMetadata(item.stalkerMeta).apply { if (clean.year.isNotBlank() && optString("year").isBlank()) put("year", clean.year) }
        return lookup(context, item.sourceId, item.kind, item.uid, clean.title + if (clean.year.isNotBlank()) " (${clean.year})" else "", hints)
            ?.also { AppLog.record(context, "TMDB", "MATCHED_WITH_AI", "kind=${item.kind.name}") }
    }

    /** Compatibility overload used by callers that have only title/year. */
    fun lookup(context: Context, sourceId: Long, kind: Kind, itemUid: String, title: String, yearHint: String = ""): Metadata? =
        lookup(context, sourceId, kind, itemUid, title, JSONObject().put("year", yearHint))

    private val lookupLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val recentMisses = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** The same title asked for twice at once (poster row and details) was looked up twice: the
     *  second caller now waits for the first and then reads its saved result. */
    private fun lookup(context: Context, sourceId: Long, kind: Kind, itemUid: String, title: String, hintsJson: JSONObject): Metadata? {
        val key = "$sourceId|${kind.name}|$itemUid"
        val lock = lookupLocks.computeIfAbsent(key) { Any() }
        val now = System.currentTimeMillis()
        // No match a moment ago: the same title opened again (row, then details) asked TMDB again.
        recentMisses[key]?.let { if (now - it < 10 * 60_000L) return null else recentMisses.remove(key) }
        return try { synchronized(lock) {
            if (recentMisses[key]?.let { System.currentTimeMillis() - it < 10 * 60_000L } == true) null
            else lookupOnce(context, sourceId, kind, itemUid, title, hintsJson).also { found ->
                if (found == null && TmdbSettings.enabled(context) && TmdbSettings.apiKey(context).isNotBlank()) {
                    if (recentMisses.size > 2000) recentMisses.clear()
                    recentMisses[key] = System.currentTimeMillis()
                }
            }
        } } finally { lookupLocks.remove(key, lock) }
    }

    private fun lookupOnce(context: Context, sourceId: Long, kind: Kind, itemUid: String, title: String, hintsJson: JSONObject): Metadata? {
        if (kind != Kind.MOVIE && kind != Kind.SERIES) return null
        if (!TmdbSettings.enabled(context)) return null
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return null
        if (title.isBlank() || itemUid.isBlank()) return null
        val identityDigest = digest("$sourceId|${kind.name}|$itemUid")
        val cacheKey = "v2_item_$identityDigest"
        readCache(context, cacheKey)?.let { return it }
        // 0.10.51 and earlier cached successful title matches under item_<hash>.
        // Keep those confirmed matches visible after the cache schema was versioned;
        // migrate rather than forcing every previously enriched title back through
        // a stricter, network-dependent lookup.
        readCache(context, "item_$identityDigest")?.takeIf { it.confidence >= 0.64 }?.let { legacy ->
            writeCache(context, cacheKey, legacy)
            return legacy
        }
        val mediaType = if (kind == Kind.SERIES) "tv" else "movie"
        // Clean the provider label (learned per-source labels, separators, year).
        val labels = runCatching { TitleCleaner.labelsFor(CatalogDatabase(context), sourceId, kind) }.getOrDefault(emptySet())
        val parsed = runCatching { TitleCleaner.parse(title, labels) }
            .getOrElse { TitleCleaner.Parsed(title.trim(), emptyList(), "", emptySet()) }
        val rawHints = makeHints(title, hintsJson)
        val hints = rawHints.copy(title = parsed.title.ifBlank { title }, year = rawHints.year.ifBlank { parsed.year })
        val externalId = hints.imdbId.takeIf { it.matches(Regex("(?i)tt\\d{5,12}")) }
        val candidates = LinkedHashMap<Long, JSONObject>()
        hints.tmdbId?.takeIf { it > 0L }?.let { id ->
            runCatching { JSONObject(getJson("$BASE/$mediaType/$id", apiKey, mapOf("language" to "en-US", "append_to_response" to "credits,external_ids"))) }
                .getOrNull()?.let { candidates[id] = it }
        }
        if (candidates.isEmpty() && externalId != null) {
            runCatching { JSONObject(getJson("$BASE/find/$externalId", apiKey, mapOf("external_source" to "imdb_id", "language" to "en-US"))) }
                .getOrNull()?.let { found ->
                    val key = if (mediaType == "tv") "tv_results" else "movie_results"
                    val arr = found.optJSONArray(key)
                    if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { row -> row.optLong("id").takeIf { it > 0L }?.let { candidates[it] = row } }
                }
        }
        // External IDs are useful hints, not infallible truth: IPTV providers can
        // expose stale/mis-mapped IDs. Always search a bounded set of title variants
        // as an independent fallback, then score every candidate against provider
        // metadata before displaying any enrichment.
        val endpoint = if (mediaType == "tv") "search/tv" else "search/movie"
        // Cleaned title first, then the other parts; old word-window guesses last.
        val titleQueries = (listOf(parsed.title) + parsed.alternatives +
            listOfNotNull(hints.originalTitle.takeIf { it.isNotBlank() }) +
            TmdbMatchPolicy.titleQueries(title, hints.originalTitle))
            .map { it.trim() }.filter { it.length >= 2 }.distinct().take(12)
        val yearFilter = Regex("(?:19|20)\\d{2}").find(hints.year)?.value
        var requests = 0
        fun searchTitleVariant(query: String, withYear: Boolean = false) {
            if (requests >= 6) return
            requests++
            val params = mutableMapOf("query" to query, "include_adult" to "false", "language" to "en-US", "page" to "1")
            if (withYear && yearFilter != null) params[if (mediaType == "tv") "first_air_date_year" else "year"] = yearFilter
            runCatching {
                JSONObject(getJson("$BASE/$endpoint", apiKey, params))
            }.getOrNull()?.optJSONArray("results")?.let { results ->
                for (i in 0 until minOf(results.length(), 12)) {
                    val row = results.optJSONObject(i) ?: continue
                    val id = row.optLong("id", 0L)
                    if (id > 0L) candidates.putIfAbsent(id, row)
                }
            }
        }
        // The first tranche includes the strongest centred word windows. If none
        // resembles the supplied name, expand the search before concluding that
        // TMDB has no match. This repairs titles embedded between provider prefix
        // and suffix labels without lowering the final confidence threshold.
        // When the provider supplied a TMDB/IMDb ID whose record already matches the
        // title well, skip the title searches entirely (1 request instead of ~10-25).
        val idMatchIsStrong = candidates.isNotEmpty() && candidates.entries.any { (id, row) ->
            runCatching { TmdbMatchPolicy.score(hints, candidate(row, id, mediaType)).titleSimilarity }.getOrDefault(0.0) >= 0.72
        }
        fun bestSimilarity(): Double = candidates.entries.mapNotNull { (id, row) ->
            runCatching { TmdbMatchPolicy.score(hints, candidate(row, id, mediaType)).titleSimilarity }.getOrNull()
        }.maxOrNull() ?: 0.0
        if (!idMatchIsStrong) {
            // 1) clean title + year, 2) clean title, 3+) other parts until a good hit (max 6 requests).
            if (yearFilter != null) searchTitleVariant(parsed.title, withYear = true)
            if (bestSimilarity() < 0.85) searchTitleVariant(parsed.title)
            for (q in titleQueries.drop(1)) { if (bestSimilarity() >= 0.85 || requests >= 6) break; searchTitleVariant(q) }
        }
        if (candidates.isEmpty()) {
            AppLog.record(context, "TMDB", "NO_RESULTS", "kind=${kind.name} title=\"${title.take(60)}\" searched=\"${parsed.title}\" year=${yearFilter.orEmpty()} requests=$requests" +
                (lastError?.let { " error=\"$it\"" } ?: ""))
            return null
        }

        // Search responses contain enough title/year/overview evidence to shortlist candidates.
        // Fetch full credits/details only for the strongest candidates, avoiding a burst of
        // unnecessary requests and keeping the lookup responsive on mobile networks.
        val shortlist = candidates.entries.map { (id, row) ->
            val preview = candidate(row, id, mediaType)
            val previewScore = TmdbMatchPolicy.score(hints, preview)
            Triple(id, row, previewScore)
        }.sortedByDescending { it.third.confidence }.take(4)
        val evaluated = shortlist.mapNotNull { (id, searchRow, _) ->
            val details = if (searchRow.has("credits") || searchRow.has("external_ids")) searchRow else runCatching {
                JSONObject(getJson("$BASE/$mediaType/$id", apiKey, mapOf(
                    "language" to "en-US", "append_to_response" to "credits,external_ids"
                )))
            }.getOrNull() ?: searchRow
            val candidate = candidate(details, id, mediaType)
            val score = TmdbMatchPolicy.score(hints, candidate)
            Triple(details, candidate, score)
        }.sortedByDescending { it.third.confidence }
            // A different sequel/part number is a different film, never a near match.
            .let { all -> all.filterNot { TitleCleaner.numberConflict(parsed.numbers, it.second.title) }.ifEmpty {
                AppLog.record(context, "TMDB", "NUMBER_MISMATCH", "kind=${kind.name} title=\"${title.take(60)}\" numbers=${parsed.numbers}")
                return null
            } }
        val best = evaluated.firstOrNull() ?: return null
        val runnerUp = evaluated.getOrNull(1)
        val exactExternalMatch = best.third.matchedSignals.any { it == "provider TMDB ID" || it == "provider IMDb ID" }
        val hasProviderEvidence = hints.overview.isNotBlank() || hints.cast.isNotEmpty() ||
            hints.director.isNotBlank() || hints.year.isNotBlank() || hints.genres.isNotEmpty() ||
            hints.runtimeMinutes != null || hints.language.isNotBlank()
        val required = when { exactExternalMatch -> 0.60; hasProviderEvidence -> 0.62; else -> 0.68 }
        val hasEnoughTitleEvidence = best.third.titleSimilarity >= if (hasProviderEvidence) 0.50 else 0.72
        val margin = best.third.confidence - (runnerUp?.third?.confidence ?: 0.0)
        val reinforcedTopMatch = best.third.titleSimilarity >= 0.94 &&
            best.third.matchedSignals.any { it in setOf("year", "description", "cast", "director", "provider TMDB ID", "provider IMDb ID") }
        // Remakes/sequels often score close together; a near-exact title that clears
        // the bar comfortably is still accepted.
        val clearWinner = best.third.titleSimilarity >= 0.9 && best.third.confidence >= required + 0.08
        val hasSeparation = runnerUp == null || margin >= 0.035 || exactExternalMatch || reinforcedTopMatch || clearWinner
        if (best.third.confidence < required || !hasEnoughTitleEvidence || !hasSeparation) {
            AppLog.record(context, "TMDB", "NO_CONFIDENT_MATCH", "kind=${kind.name} title=\"${title.take(60)}\" " +
                "best=${"%.2f".format(best.third.confidence)} need=$required titleSim=${"%.2f".format(best.third.titleSimilarity)} candidates=${evaluated.size}")
            return null
        }

        val metadata = metadataFrom(best.first, mediaType, best.second.tmdbId, best.third.confidence,
            best.third.matchedSignals.joinToString(", "), title)
        writeCache(context, cacheKey, metadata)
        AppLog.record(context, "TMDB", "MATCHED", "kind=${kind.name} title=\"${title.take(60)}\" searched=\"${parsed.title}\" -> \"${metadata.title}\" confidence=${"%.2f".format(metadata.confidence)} requests=$requests")
        return metadata
    }

    private fun metadataFrom(selected: JSONObject, mediaType: String, tmdbId: Long, confidence: Double, signals: String, fallbackTitle: String): Metadata {
        val titleOut = selected.optString(if (mediaType == "tv") "name" else "title").ifBlank { fallbackTitle }
        val date = selected.optString(if (mediaType == "tv") "first_air_date" else "release_date")
        val genresArray = selected.optJSONArray("genres")
        val genres = if (genresArray == null) "" else (0 until genresArray.length()).mapNotNull { genresArray.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }.take(8).joinToString(" · ")
        val credits = selected.optJSONObject("credits")
        val castArray = credits?.optJSONArray("cast")
        val cast = if (castArray == null) "" else (0 until castArray.length()).mapNotNull { castArray.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }.take(10).joinToString(" · ")
        val crew = credits?.optJSONArray("crew")
        val directors = if (crew == null) emptyList() else (0 until crew.length()).mapNotNull { crew.optJSONObject(it) }
            .filter { it.optString("job").equals("Director", true) || (mediaType == "tv" && it.optString("job").equals("Executive Producer", true)) }
            .mapNotNull { it.optString("name").takeIf(String::isNotBlank) }.distinct().take(4)
        val creators = selected.optJSONArray("created_by")
        val directorText = (directors + if (creators == null) emptyList() else (0 until creators.length()).mapNotNull { creators.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) })
            .distinct().take(4).joinToString(" · ")
        val runtimeMinutes = selected.optInt("runtime", 0).takeIf { it > 0 }
            ?: selected.optJSONArray("episode_run_time")?.optInt(0, 0)?.takeIf { it > 0 }
        return Metadata(
            tmdbId = tmdbId, mediaType = mediaType, title = titleOut,
            overview = selected.optString("overview"), releaseDate = date,
            rating = selected.optDouble("vote_average", 0.0), voteCount = selected.optInt("vote_count", 0),
            posterUrl = imageUrl(selected.optString("poster_path"), "w500"),
            backdropUrl = imageUrl(selected.optString("backdrop_path"), "w1280"),
            genres = genres, cast = cast,
            runtime = runtimeMinutes?.let { "${it / 60}h ${it % 60}m" } ?: "",
            director = directorText, confidence = confidence,
            matchedSignals = signals
        )
    }

    /** TMDB search results for the "Fix match" dialog: id, "Title (year)". */
    fun searchForPicker(context: Context, query: String, kind: Kind): List<Pair<Long, String>> {
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return emptyList()
        val tv = kind == Kind.SERIES
        val results = runCatching {
            JSONObject(getJson("$BASE/search/${if (tv) "tv" else "movie"}", apiKey, mapOf("query" to query, "include_adult" to "false", "language" to "en-US", "page" to "1")))
                .optJSONArray("results")
        }.getOrNull() ?: return emptyList()
        return (0 until minOf(results.length(), 20)).mapNotNull { i ->
            val row = results.optJSONObject(i) ?: return@mapNotNull null
            val id = row.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null
            val name = row.optString(if (tv) "name" else "title")
            val year = row.optString(if (tv) "first_air_date" else "release_date").take(4)
            id to (if (year.isNotBlank()) "$name ($year)" else name)
        }
    }

    /** Save the user's own choice for this catalogue item; it wins over automatic matching. */
    fun assignManual(context: Context, item: MediaEntry, tmdbId: Long): Metadata? {
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return null
        val mediaType = if (item.kind == Kind.SERIES) "tv" else "movie"
        val details = runCatching { JSONObject(getJson("$BASE/$mediaType/$tmdbId", apiKey, mapOf("language" to "en-US", "append_to_response" to "credits,external_ids"))) }
            .getOrNull() ?: return null
        val metadata = metadataFrom(details, mediaType, tmdbId, 1.0, "chosen by you", item.name)
        writeCache(context, "v2_item_" + digest("${item.sourceId}|${item.kind.name}|${item.uid}"), metadata)
        AppLog.record(context, "TMDB", "MANUAL_MATCH", "kind=${item.kind.name} -> \"${metadata.title}\"")
        return metadata
    }

    /** Returns null when the saved key works, otherwise a short reason. */
    fun testKey(context: Context): String? {
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return "No key saved"
        return runCatching { getJson("$BASE/configuration", apiKey, emptyMap()); null }
            .getOrElse { lastError ?: (it.message ?: "TMDB check failed") }
            .also { AppLog.record(context, "TMDB", if (it == null) "KEY_OK" else "KEY_CHECK_FAILED", it?.let { r -> "reason=\"$r\"" } ?: "") }
    }

    /** Confirmed match already cached for this catalogue item, if any (no network). */
    fun cachedMatch(context: Context, item: MediaEntry): Metadata? {
        if (item.kind != Kind.MOVIE && item.kind != Kind.SERIES) return null
        val key = digest("${item.sourceId}|${item.kind.name}|${item.uid}")
        return readCache(context, "v2_item_$key") ?: item.parentId.takeIf { item.kind == Kind.SERIES && it.isNotBlank() }?.let {
            readCache(context, "v2_item_" + digest("${item.sourceId}|${item.kind.name}|$it"))
        }
    }

    /** Cached runtime only; no TMDB request is performed from the playback ticker. */
    fun cachedRuntime(context: Context, item: MediaEntry): String? {
        if (item.kind != Kind.MOVIE && item.kind != Kind.SERIES) return null
        val key = digest("${item.sourceId}|${item.kind.name}|${item.uid}")
        return (readCache(context, "v2_item_$key") ?: readCache(context, "item_$key"))
            ?.runtime?.takeIf { it.isNotBlank() }
    }

    /** Cached artwork only; never makes an API call from a scrolling rail. */
    fun cachedArtwork(context: Context, item: MediaEntry): String {
        val key = digest("${item.sourceId}|${item.kind.name}|${item.uid}")
        readCache(context, "v2_item_$key")?.let { return it.posterUrl }
        // Previously confirmed pre-v2 matches remain eligible for artwork fallback.
        val legacy = readCache(context, "item_$key")?.takeIf { it.confidence >= 0.64 } ?: return ""
        writeCache(context, "v2_item_$key", legacy)
        return legacy.posterUrl
    }

    private fun providerMetadata(raw: String): JSONObject {
        val root = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        val nested = root.optJSONObject("info") ?: root.optJSONObject("movie_data")
        val merged = JSONObject()
        val keys = listOf("description", "descr", "plot", "plot_outline", "storyline", "overview", "year", "release_year", "release_date", "released", "releasedate",
            "rating_imdb", "imdb_rating", "rating", "kinopoisk_rating", "genres_str", "genre", "genres", "actors", "cast",
            "stars", "director", "directors", "duration", "time", "runtime", "language", "lang", "original_language",
            "tmdb_id", "tmdb", "tmdbid", "imdb_id", "imdb", "imdbid", "original_title", "original_name")
        keys.forEach { key ->
            val value = root.opt(key)?.takeUnless { it == JSONObject.NULL } ?: nested?.opt(key)
            when (value) {
                is String -> if (value.isNotBlank() && value != "null") merged.put(key, value.take(1800))
                is Number, is Boolean -> merged.put(key, value)
                is JSONArray -> merged.put(key, value)
            }
        }
        return merged
    }

    private fun makeHints(title: String, json: JSONObject): TmdbMatchPolicy.Hints {
        fun text(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
            val value = json.opt(key)
            when (value) {
                is String -> value.trim().takeIf { it.isNotBlank() && it != "null" }
                is Number, is Boolean -> value.toString()
                is JSONArray -> (0 until value.length()).mapNotNull { i ->
                    when (val entry = value.opt(i)) {
                        is JSONObject -> listOf("name", "title", "value", "character", "role")
                            .firstNotNullOfOrNull { key -> entry.optString(key).takeIf { it.isNotBlank() && it != "null" } }
                        null, JSONObject.NULL -> null
                        else -> entry.toString().takeIf(String::isNotBlank)
                    }
                }.joinToString(", ").takeIf(String::isNotBlank)
                else -> null
            }
        }.orEmpty()
        fun names(vararg keys: String): List<String> {
            val raw = text(*keys)
            if (raw.isBlank()) return emptyList()
            return raw.split(Regex("[,;|/]+" )).map { it.trim() }.filter { it.length > 1 }.take(20)
        }
        val duration = text("duration", "runtime", "time").let { raw ->
            Regex("(\\d{1,3})\\s*(?:min|mins|minutes)?", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.toIntOrNull()
                ?: raw.split(':').let { p -> if (p.size == 2) p[0].toIntOrNull()?.times(60)?.plus(p[1].toIntOrNull() ?: 0) else null }
        }
        val tmdbId = text("tmdb_id", "tmdb", "tmdbid").toLongOrNull()
        return TmdbMatchPolicy.Hints(
            title = title, originalTitle = text("original_title", "original_name"),
            year = text("year", "release_date", "released").ifBlank {
                Regex("(?:19|20)\\d{2}").find(title)?.value.orEmpty()
            },
            overview = text("description", "descr", "plot", "plot_outline", "storyline", "overview"),
            cast = names("actors", "cast", "stars"), director = text("director", "directors"),
            genres = names("genres_str", "genre", "genres"), runtimeMinutes = duration,
            language = text("language", "lang", "original_language"), tmdbId = tmdbId,
            imdbId = text("imdb_id", "imdb", "imdbid")
        )
    }

    private fun candidate(details: JSONObject, id: Long, mediaType: String): TmdbMatchPolicy.Candidate {
        val title = details.optString(if (mediaType == "tv") "name" else "title")
        val original = details.optString(if (mediaType == "tv") "original_name" else "original_title")
        val credits = details.optJSONObject("credits")
        val cast = credits?.optJSONArray("cast")?.let { array -> (0 until minOf(array.length(), 20)).mapNotNull { array.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) } }.orEmpty()
        val crew = credits?.optJSONArray("crew")
        val director = crew?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .filter { it.optString("job").equals("Director", true) }
            .mapNotNull { it.optString("name").takeIf(String::isNotBlank) } }.orEmpty()
        val genres = details.optJSONArray("genres")?.let { array -> (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) } }.orEmpty()
        val runtime = details.optInt("runtime", 0).takeIf { it > 0 }
            ?: details.optJSONArray("episode_run_time")?.optInt(0, 0)?.takeIf { it > 0 }
        return TmdbMatchPolicy.Candidate(
            title = title, originalTitle = original, releaseDate = details.optString(if (mediaType == "tv") "first_air_date" else "release_date"),
            overview = details.optString("overview"), cast = cast, directors = director, genres = genres,
            runtimeMinutes = runtime, language = details.optString("original_language"), tmdbId = id,
            imdbId = details.optJSONObject("external_ids")?.optString("imdb_id").orEmpty()
        )
    }

    /** Trailer (YouTube key) and up to 12 recommended titles for a matched item. */
    data class CastMember(val name: String, val character: String, val photoUrl: String, val personId: Long = 0L)
    data class ListItem(val tmdbId: Long, val mediaType: String, val title: String, val year: String, val posterUrl: String)
    data class Extras(
        val trailerKey: String?,
        val trailerName: String,
        val recommendations: List<String>,
        val cast: List<CastMember> = emptyList(),
        val recommendationItems: List<ListItem> = emptyList()
    )
    private val extrasCache = java.util.concurrent.ConcurrentHashMap<String, Extras>()

    /** One request: /{type}/{id}?append_to_response=videos,recommendations. Run on IO. */
    fun extras(context: Context, tmdbId: Long, mediaType: String): Extras? {
        if (tmdbId <= 0L || !TmdbSettings.enabled(context)) return null
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return null
        val type = if (mediaType == "tv") "tv" else "movie"
        extrasCache["$type/$tmdbId"]?.let { return it }
        return runCatching {
            val json = JSONObject(getJson("$BASE/$type/$tmdbId", apiKey, mapOf("language" to "en-US",
                "append_to_response" to "videos,recommendations,credits")))
            val videos = json.optJSONObject("videos")?.optJSONArray("results")
            var key: String? = null; var name = ""
            if (videos != null) {
                val list = (0 until videos.length()).mapNotNull { videos.optJSONObject(it) }
                    .filter { it.optString("site").equals("YouTube", true) && it.optString("key").isNotBlank() }
                val best = list.firstOrNull { it.optString("type") == "Trailer" && it.optBoolean("official") }
                    ?: list.firstOrNull { it.optString("type") == "Trailer" } ?: list.firstOrNull { it.optString("type") == "Teaser" }
                key = best?.optString("key"); name = best?.optString("name").orEmpty()
            }
            val recs = json.optJSONObject("recommendations")?.optJSONArray("results")
            val titles = if (recs == null) emptyList() else (0 until minOf(recs.length(), 12)).mapNotNull { i ->
                recs.optJSONObject(i)?.let { it.optString("title").ifBlank { it.optString("name") } }?.takeIf { it.isNotBlank() }
            }
            val castArr = json.optJSONObject("credits")?.optJSONArray("cast")
            val cast = if (castArr == null) emptyList() else (0 until minOf(castArr.length(), 20)).mapNotNull { i ->
                castArr.optJSONObject(i)?.let { c ->
                    CastMember(c.optString("name"), c.optString("character"), imageUrl(c.optString("profile_path"), "w185"), c.optLong("id"))
                }?.takeIf { it.name.isNotBlank() }
            }
            val recItems = if (recs == null) emptyList() else (0 until minOf(recs.length(), 20)).mapNotNull { i ->
                recs.optJSONObject(i)?.let { listItem(it, type) }
            }
            Extras(key, name, titles, cast, recItems).also { extrasCache["$type/$tmdbId"] = it }
        }.getOrNull()
    }

    private fun listItem(row: JSONObject, fallbackType: String): ListItem? {
        val id = row.optLong("id", 0L).takeIf { it > 0L } ?: return null
        val type = row.optString("media_type").takeIf { it == "movie" || it == "tv" } ?: fallbackType
        val title = row.optString("title").ifBlank { row.optString("name") }.takeIf { it.isNotBlank() } ?: return null
        val year = row.optString("release_date").ifBlank { row.optString("first_air_date") }.take(4)
        return ListItem(id, type, title, year, imageUrl(row.optString("poster_path"), "w342"))
    }

    /**
     * A TMDB list endpoint (trending, discover, top rated…), pages 1..[pages].
     * Network: call from Dispatchers.IO. Returns empty when TMDB is off.
     */
    fun list(context: Context, path: String, mediaType: String, params: Map<String, String> = emptyMap(), pages: Int = 2): List<ListItem> {
        if (!TmdbSettings.enabled(context)) return emptyList()
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return emptyList()
        val out = ArrayList<ListItem>()
        for (page in 1..pages.coerceIn(1, 5)) {
            val json = runCatching { JSONObject(getJson("$BASE/$path", apiKey, params + mapOf("language" to "en-US", "page" to page.toString()))) }.getOrNull() ?: break
            val results = json.optJSONArray("results") ?: break
            for (i in 0 until results.length()) results.optJSONObject(i)?.let { listItem(it, mediaType) }?.let(out::add)
            if (page >= json.optInt("total_pages", 1)) break
        }
        return out.distinctBy { "${it.mediaType}/${it.tmdbId}" }
    }

    /** Any TMDB v3 path as JSON (used by smart search). Network: call from Dispatchers.IO. */
    fun json(context: Context, path: String, params: Map<String, String> = emptyMap()): JSONObject? {
        if (!TmdbSettings.enabled(context)) return null
        val apiKey = TmdbSettings.apiKey(context).takeIf { it.isNotBlank() } ?: return null
        return runCatching { JSONObject(getJson("$BASE/${path.trimStart('/')}", apiKey, params + mapOf("language" to "en-US"))) }.getOrNull()
    }

    fun posterUrl(path: String): String = imageUrl(path, "w342")
    fun profileUrl(path: String): String = imageUrl(path, "h632")

    private fun getJson(baseUrl: String, apiKey: String, parameters: Map<String, String>): String {
        val base = baseUrl.toHttpUrlOrNull() ?: error("Invalid TMDB endpoint")
        // Accept either the v3 "API Key" or the v4 "API Read Access Token" (a JWT that
        // starts with "eyJ"); users frequently paste the latter into the key field.
        val isReadAccessToken = apiKey.startsWith("eyJ") && apiKey.count { it == '.' } == 2
        val url = base.newBuilder()
        if (!isReadAccessToken) url.addQueryParameter("api_key", apiKey)
        parameters.forEach { (key, value) -> url.addQueryParameter(key, value) }
        val requestBuilder = Request.Builder().url(url.build()).header("Accept", "application/json").get()
        if (isReadAccessToken) requestBuilder.header("Authorization", "Bearer $apiKey")
        val request = requestBuilder.build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastError = when (response.code) {
                        401 -> "TMDB rejected the API key. Check it in Settings."
                        404 -> null
                        429 -> "TMDB is rate-limiting requests. Try again shortly."
                        else -> "TMDB error ${response.code}"
                    }
                    error(lastError ?: "TMDB request failed (${response.code})")
                }
                lastError = null
                return response.body?.string()?.takeIf { it.isNotBlank() } ?: error("TMDB returned an empty response")
            }
        } catch (io: java.io.IOException) {
            lastError = "Can’t reach TMDB (${io.javaClass.simpleName})."
            throw io
        }
    }

    private fun imageUrl(path: String, size: String): String =
        path.takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/$size$it" }.orEmpty()

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it.toInt() and 255) }

    // Posters on Home and in lists read their saved match many times a screen: keep the
    // parsed results in memory for a few minutes instead of re-reading and parsing each time.
    private class Memo(val at: Long, val value: Metadata?)
    private val memo = android.util.LruCache<String, Memo>(800)
    private const val MEMO_MS = 5 * 60_000L

    private fun readCache(context: Context, key: String): Metadata? {
        val now = android.os.SystemClock.elapsedRealtime()
        memo.get(key)?.takeIf { now - it.at < MEMO_MS }?.let { return it.value }
        return readCacheFromDisk(context, key).also { memo.put(key, Memo(now, it)) }
    }

    private fun readCacheFromDisk(context: Context, key: String): Metadata? = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val json = JSONObject(prefs.getString(key, "") ?: return null)
        if (System.currentTimeMillis() - json.optLong("cachedAt", 0L) > TTL_MS) return null
        Metadata(
            json.getLong("tmdbId"), json.getString("mediaType"), json.getString("title"), json.optString("overview"),
            json.optString("releaseDate"), json.optDouble("rating"), json.optInt("voteCount"), json.optString("posterUrl"),
            json.optString("backdropUrl"), json.optString("genres"), json.optString("cast"), json.optString("runtime"),
            json.optString("director"), json.optDouble("confidence"), json.optString("matchedSignals")
        )
    }.getOrNull()

    private fun writeCache(context: Context, key: String, value: Metadata) {
        memo.remove(key)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val keys = prefs.all.keys.filter { it.startsWith("v2_item_") }.sortedBy { prefs.getLong("time_$it", 0L) }
        val edit = prefs.edit().putString(key, JSONObject()
            .put("tmdbId", value.tmdbId).put("mediaType", value.mediaType).put("title", value.title)
            .put("overview", value.overview).put("releaseDate", value.releaseDate).put("rating", value.rating)
            .put("voteCount", value.voteCount).put("posterUrl", value.posterUrl).put("backdropUrl", value.backdropUrl)
            .put("genres", value.genres).put("cast", value.cast).put("runtime", value.runtime)
            .put("director", value.director).put("confidence", value.confidence).put("matchedSignals", value.matchedSignals)
            .put("cachedAt", System.currentTimeMillis()).toString())
            .putLong("time_$key", System.currentTimeMillis())
        if (keys.size >= 300) keys.take(keys.size - 299).forEach { edit.remove(it).remove("time_$it") }
        edit.apply()
    }
}
