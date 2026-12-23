package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TitleCleaner
import com.techgorb.iptv.nativeapp.data.TmdbMatchPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Plots, ratings, cast and trailers from TMDB with the user's own key. A port of Android's TmdbClient:
 * the same searches and the same rules for what is certain enough, so both apps show the same film.
 */
class Tmdb(
    private val library: Library, private val settings: KeyValueStore, private val shelf: JsonShelf, private val log: AppLog,
    private val base: String = "https://api.themoviedb.org/3", private val images: String = "https://image.tmdb.org/t/p",
) {
    data class Metadata(
        val tmdbId: Long, val mediaType: String, val title: String, val overview: String, val releaseDate: String, val rating: Double, val voteCount: Int,
        val posterUrl: String, val backdropUrl: String, val genres: String, val cast: String, val runtime: String, val director: String = "",
        val confidence: Double = 0.0, val matchedSignals: String = "",
    )
    data class CastMember(val name: String, val character: String, val photoUrl: String, val personId: Long)
    data class ListItem(val tmdbId: Long, val mediaType: String, val title: String, val year: String, val posterUrl: String) {
        val kind get() = if (mediaType == "tv") Kind.SERIES else Kind.MOVIE
    }
    class Extras(val trailer: String?, val cast: List<CastMember>, val similar: List<ListItem>)
    class Person(val name: String, val photoUrl: String, val facts: String, val biography: String, val titles: List<ListItem>)

    private val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS).build()
    private val changes = MutableStateFlow(0)
    /** Counts up when the key, the switch or a chosen match changed. */
    val changed = changes.asStateFlow()
    /** What went wrong last, in plain words and without the key. */
    @Volatile var problem: String? = null; private set

    // ---- The key ----

    val hasKey get() = settings.getString(KEY).isNotBlank()
    /** On as soon as there is a key, unless it was switched off. */
    var on: Boolean
        get() = hasKey && settings.getBoolean("tmdb.on", true)
        set(value) { settings.put("tmdb.on", value); changes.value++ }
    private fun key() = library.unseal(settings.getString(KEY)).trim()

    /** Saves [typed] only when TMDB accepts it. Returns what is wrong, or null. */
    suspend fun useKey(typed: String): String? {
        val clean = typed.trim()
        if (clean.isBlank()) return "Paste your key first."
        val answer = runCatching { io { request("configuration", emptyMap(), clean) } }
        answer.exceptionOrNull()?.let { if (it is CancellationException) throw it; log.record("TMDB", "KEY_CHECK_FAILED"); return problem ?: "TMDB couldn't be reached. Try again." }
        settings.put(KEY, io { library.seal(clean) }); settings.put("tmdb.on", true)
        log.record("TMDB", "KEY_OK")
        changes.value++
        return null
    }
    fun removeKey() { settings.remove(KEY); problem = null; changes.value++ }

    // ---- Which film is it? ----

    private fun shelfKey(item: MediaEntry) = "item|${item.sourceId}|${item.kind.name}|${item.uid}"

    /** The saved match, without asking. Not for the UI thread. */
    fun saved(item: MediaEntry): Metadata? {
        if (item.kind == Kind.LIVE || !on) return null
        val own = shelf.get(JsonShelf.KEEP + shelfKey(item))
        val saved = own ?: shelf.get(shelfKey(item))?.takeIf { it.has("tmdbId") && fresh(it, 30) }
        return saved?.let(::read)
    }

    suspend fun lookup(item: MediaEntry): Metadata? {
        if (item.kind == Kind.LIVE || !on || item.name.isBlank()) return null
        return try { io { saved(item) ?: match(item) } } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            log.recordError("TMDB", "LOOKUP_FAILED", error); null
        }
    }

    private fun match(item: MediaEntry): Metadata? {
        // Asked today already, and nothing fitted.
        shelf.get(shelfKey(item))?.takeIf { it.has("nothing") && fresh(it, 1) }?.let { problem = null; return null }
        val kind = item.kind; val title = item.name
        val mediaType = if (kind == Kind.SERIES) "tv" else "movie"
        val labels = runCatching { TitleCleaner.labelsFor(library, item.sourceId, kind) }.getOrDefault(emptySet())
        val parsed = runCatching { TitleCleaner.parse(title, labels) }.getOrElse { TitleCleaner.Parsed(title.trim(), emptyList(), "", emptySet()) }
        val raw = makeHints(title, providerMetadata(item.stalkerMeta))
        val hints = raw.copy(title = parsed.title.ifBlank { title }, year = raw.year.ifBlank { parsed.year })
        val candidates = LinkedHashMap<Long, JSONObject>()
        var failed: Exception? = null
        fun ask(path: String, parameters: Map<String, String>): JSONObject? = try { request(path, parameters + ("language" to "en-US")) } catch (error: Exception) { if (error is InterruptedException) throw error; failed = error; null }
        val details = mapOf("append_to_response" to "credits,external_ids")
        hints.tmdbId?.takeIf { it > 0 }?.let { id -> ask("$mediaType/$id", details)?.let { candidates[id] = it } }
        val imdb = hints.imdbId.takeIf { it.matches(Regex("(?i)tt\\d{5,12}")) }
        if (candidates.isEmpty() && imdb != null) ask("find/$imdb", mapOf("external_source" to "imdb_id"))?.optJSONArray("${mediaType}_results").rows().forEach { row -> row.optLong("id").takeIf { it > 0 }?.let { candidates[it] = row } }
        val year = Regex("(?:19|20)\\d{2}").find(hints.year)?.value
        val queries = (listOf(parsed.title) + parsed.alternatives + listOf(hints.originalTitle) + TmdbMatchPolicy.titleQueries(title, hints.originalTitle)).map { it.trim() }.filter { it.length >= 2 }.distinct().take(12)
        var requests = 0
        fun search(query: String, withYear: Boolean = false) {
            if (requests >= 6 || query.isBlank()) return
            requests++
            val parameters = mutableMapOf("query" to query, "include_adult" to "false", "page" to "1")
            if (withYear && year != null) parameters[if (mediaType == "tv") "first_air_date_year" else "year"] = year
            ask("search/$mediaType", parameters)?.optJSONArray("results").rows().take(12).forEach { row -> row.optLong("id").takeIf { it > 0 }?.let { candidates.putIfAbsent(it, row) } }
        }
        fun best() = candidates.entries.maxOfOrNull { (id, row) -> TmdbMatchPolicy.score(hints, candidate(row, id, mediaType)).titleSimilarity } ?: 0.0
        // The provider's own id can be wrong: it only saves the searches when its title fits.
        if (best() < 0.72) {
            if (year != null) search(parsed.title, withYear = true)
            if (best() < 0.85) search(parsed.title)
            for (query in queries.drop(1)) { if (best() >= 0.85 || requests >= 6) break; search(query) }
        }
        fun nothing(why: String): Metadata? {
            // No connection isn't an answer.
            failed?.let { throw it }
            log.record("TMDB", why, "kind=$kind title=\"${title.take(60)}\" searched=\"${parsed.title}\" requests=$requests")
            shelf.put(shelfKey(item), JSONObject().put("nothing", true).put("at", System.currentTimeMillis()))
            return null
        }
        if (candidates.isEmpty()) return nothing("NO_RESULTS")
        val evaluated = candidates.entries.sortedByDescending { (id, row) -> TmdbMatchPolicy.score(hints, candidate(row, id, mediaType)).confidence }.take(4).map { (id, row) ->
            val full = if (row.has("credits")) row else ask("$mediaType/$id", details) ?: row
            val candidate = candidate(full, id, mediaType)
            Triple(full, candidate, TmdbMatchPolicy.score(hints, candidate))
        }.sortedByDescending { it.third.confidence }
            // Another part of a series of films is another film.
            .filterNot { TitleCleaner.numberConflict(parsed.numbers, it.second.title) }
        val first = evaluated.firstOrNull() ?: return nothing("NUMBER_MISMATCH")
        val score = first.third
        val byId = score.matchedSignals.any { it == "provider TMDB ID" || it == "provider IMDb ID" }
        val evidence = hints.overview.isNotBlank() || hints.cast.isNotEmpty() || hints.director.isNotBlank() || hints.year.isNotBlank() || hints.genres.isNotEmpty() || hints.runtimeMinutes != null || hints.language.isNotBlank()
        val required = when { byId -> 0.60; evidence -> 0.62; else -> 0.68 }
        val ahead = score.confidence - (evaluated.getOrNull(1)?.third?.confidence ?: 0.0)
        val reinforced = score.titleSimilarity >= 0.94 && score.matchedSignals.any { it in setOf("year", "description", "cast", "director", "provider TMDB ID", "provider IMDb ID") }
        val clear = score.titleSimilarity >= 0.9 && score.confidence >= required + 0.08
        if (score.confidence < required || score.titleSimilarity < (if (evidence) 0.50 else 0.72) || !(evaluated.size == 1 || ahead >= 0.035 || byId || reinforced || clear)) return nothing("NO_CONFIDENT_MATCH")
        val found = metadataFrom(first.first, mediaType, first.second.tmdbId, score.confidence, score.matchedSignals.joinToString(", "), title)
        shelf.put(shelfKey(item), write(found))
        log.record("TMDB", "MATCHED", "kind=$kind title=\"${title.take(60)}\" -> \"${found.title}\" confidence=${"%.2f".format(java.util.Locale.ROOT, found.confidence)} requests=$requests")
        return found
    }

    /** For "Fix match": what TMDB finds for the typed words. Null when it couldn't be asked. */
    suspend fun search(words: String, kind: Kind): List<ListItem>? = json("search/${if (kind == Kind.SERIES) "tv" else "movie"}", mapOf("query" to words, "include_adult" to "false", "page" to "1"))
        ?.optJSONArray("results").let { it ?: return null }.rows().mapNotNull { listItem(it, if (kind == Kind.SERIES) "tv" else "movie") }.take(20)

    /** The user knows best: their choice stays and wins over every automatic one. */
    suspend fun choose(item: MediaEntry, tmdbId: Long): Boolean {
        val mediaType = if (item.kind == Kind.SERIES) "tv" else "movie"
        val details = json("$mediaType/$tmdbId", mapOf("append_to_response" to "credits,external_ids")) ?: return false
        io { shelf.put(JsonShelf.KEEP + shelfKey(item), write(metadataFrom(details, mediaType, tmdbId, 1.0, "chosen by you", item.name))) }
        log.record("TMDB", "MANUAL_MATCH", "kind=${item.kind}")
        changes.value++
        return true
    }

    // ---- More about a title ----

    suspend fun extras(info: Metadata): Extras? {
        val json = cached("extras|${info.mediaType}/${info.tmdbId}", 7) { request("${info.mediaType}/${info.tmdbId}", mapOf("language" to "en-US", "append_to_response" to "videos,recommendations,credits")) } ?: return null
        val videos = json.optJSONObject("videos")?.optJSONArray("results").rows().filter { it.optString("site").equals("YouTube", true) && it.optString("key").matches(Regex("[A-Za-z0-9_-]{6,20}")) }
        val trailer = videos.firstOrNull { it.optString("type") == "Trailer" && it.optBoolean("official") } ?: videos.firstOrNull { it.optString("type") == "Trailer" } ?: videos.firstOrNull { it.optString("type") == "Teaser" }
        return Extras(trailer?.optString("key"),
            json.optJSONObject("credits")?.optJSONArray("cast").rows().take(20).map { CastMember(it.optString("name"), it.optString("character"), imageUrl(it.optString("profile_path"), "w185"), it.optLong("id")) }.filter { it.name.isNotBlank() },
            json.optJSONObject("recommendations")?.optJSONArray("results").rows().take(20).mapNotNull { listItem(it, info.mediaType) })
    }

    /** An actor or director with the titles that are really theirs, the newest first. */
    suspend fun person(id: Long): Person? {
        val json = cached("person|$id", 7) { request("person/$id", mapOf("language" to "en-US", "append_to_response" to "combined_credits")) } ?: return null
        val department = json.optString("known_for_department")
        val credits = json.optJSONObject("combined_credits")
        val rows = credits?.optJSONArray("cast").rows().filter { com.techgorb.iptv.nativeapp.data.TmdbCredits.isRealRole(it, it.optString("media_type") == "tv") } +
            credits?.optJSONArray("crew").rows().filter { it.optString("job") == "Director" || department == "Directing" && it.optString("department") == "Directing" }
        val born = json.text("birthday").take(4)
        return Person(json.optString("name"), imageUrl(json.optString("profile_path"), "h632"),
            listOf(when (department) { "Acting" -> "Actor"; "Directing" -> "Director"; else -> department }, if (born.length == 4) "Born $born" else "", json.text("place_of_birth")).filter { it.isNotBlank() }.joinToString("  ·  "),
            json.text("biography"), rows.sortedByDescending { it.text("release_date").ifBlank { it.text("first_air_date") } }.mapNotNull { listItem(it, "") }.filter { it.mediaType.isNotEmpty() }.distinctBy { it.mediaType to it.tmdbId }.take(80))
    }

    /** One of TMDB's lists, such as what is trending. */
    suspend fun list(path: String, mediaType: String, parameters: Map<String, String> = emptyMap(), pages: Int): List<ListItem> {
        val all = mutableListOf<ListItem>()
        for (page in 1..pages) {
            val json = json(path, parameters + ("page" to "$page")) ?: break
            all += json.optJSONArray("results").rows().mapNotNull { listItem(it, mediaType) }
            if (page >= json.optInt("total_pages", 1)) break
        }
        return all.distinctBy { it.mediaType to it.tmdbId }
    }

    /** Null when TMDB is off or doesn't answer. */
    suspend fun json(path: String, parameters: Map<String, String> = emptyMap()): JSONObject? = if (!on) null else try { io { request(path, parameters + ("language" to "en-US")) } }
        catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }

    /** An answer that stays true for some [days]; an old one is better than none. */
    internal suspend fun cached(key: String, days: Int, ask: () -> JSONObject): JSONObject? {
        if (!on) return null
        val saved = io { shelf.get(key) }
        if (saved != null && fresh(saved, days)) return saved
        return try { io { ask().put("at", System.currentTimeMillis()).also { shelf.put(key, it) } } } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { saved }
    }

    internal fun request(path: String, parameters: Map<String, String>, key: String = key()): JSONObject {
        // TMDB gives out two kinds of keys and people paste either: the short one, or the long "read access token".
        val token = key.startsWith("eyJ") && key.count { it == '.' } == 2
        val url = "$base/$path".toHttpUrl().newBuilder().apply { if (!token) addQueryParameter("api_key", key); parameters.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
        val request = Request.Builder().url(url).header("Accept", "application/json").apply { if (token) header("Authorization", "Bearer $key") }.build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    problem = when (response.code) { 401 -> "TMDB doesn't accept this key."; 404 -> null; 429 -> "TMDB is busy. Try again in a moment."; else -> "TMDB has a problem (${response.code})." }
                    throw Refused("TMDB answered ${response.code}")
                }
                problem = null
                return JSONObject(response.body!!.string())
            }
        } catch (error: Refused) { throw error } catch (error: IOException) { problem = "TMDB couldn't be reached. Check your connection."; throw error }
    }
    private class Refused(message: String) : IOException(message)

    private suspend fun <T> io(work: () -> T): T = runInterruptible(Dispatchers.IO, work)
    internal fun fresh(json: JSONObject, days: Int) = System.currentTimeMillis() - json.optLong("at") in 0..days * 86_400_000L

    private fun listItem(row: JSONObject, fallback: String): ListItem? {
        val id = row.optLong("id").takeIf { it > 0 } ?: return null
        val title = row.text("title").ifBlank { row.text("name") }.ifBlank { return null }
        return ListItem(id, row.optString("media_type").takeIf { it == "movie" || it == "tv" } ?: fallback, title, row.text("release_date").ifBlank { row.text("first_air_date") }.take(4), imageUrl(row.optString("poster_path"), "w342"))
    }

    private fun write(it: Metadata) = JSONObject().put("tmdbId", it.tmdbId).put("mediaType", it.mediaType).put("title", it.title).put("overview", it.overview).put("releaseDate", it.releaseDate)
        .put("rating", it.rating).put("voteCount", it.voteCount).put("posterUrl", it.posterUrl).put("backdropUrl", it.backdropUrl).put("genres", it.genres).put("cast", it.cast)
        .put("runtime", it.runtime).put("director", it.director).put("confidence", it.confidence).put("matchedSignals", it.matchedSignals).put("at", System.currentTimeMillis())
    private fun read(it: JSONObject) = Metadata(it.getLong("tmdbId"), it.getString("mediaType"), it.getString("title"), it.optString("overview"), it.optString("releaseDate"), it.optDouble("rating"), it.optInt("voteCount"),
        it.optString("posterUrl"), it.optString("backdropUrl"), it.optString("genres"), it.optString("cast"), it.optString("runtime"), it.optString("director"), it.optDouble("confidence"), it.optString("matchedSignals"))

    internal fun imageUrl(path: String, size: String) = path.takeIf { it.startsWith("/") }?.let { "$images/$size$it" }.orEmpty()

    // ---- What the provider tells itself ----

    class Told(val overview: String, val year: String, val rating: String, val genres: String, val minutes: Int?, val cast: String, val director: String)
    /** The provider's own details, for when TMDB is off or doesn't know the title. */
    fun told(item: MediaEntry): Told {
        val json = providerMetadata(item.stalkerMeta)
        val hints = makeHints(item.name, json)
        val rating = listOf("rating_imdb", "imdb_rating", "rating", "kinopoisk_rating").firstNotNullOfOrNull { key -> json.optString(key).trim().takeIf { (it.toDoubleOrNull() ?: 0.0) > 0 } }.orEmpty()
        return Told(hints.overview, Regex("(?:19|20)\\d{2}").find(hints.year)?.value.orEmpty(), rating, hints.genres.joinToString(" · "), hints.runtimeMinutes?.takeIf { it > 0 }, hints.cast.joinToString(" · "), hints.director)
    }

    // ---- As on Android ----

    private fun metadataFrom(selected: JSONObject, mediaType: String, tmdbId: Long, confidence: Double, signals: String, fallbackTitle: String): Metadata {
        val titleOut = selected.optString(if (mediaType == "tv") "name" else "title").ifBlank { fallbackTitle }
        val date = selected.text(if (mediaType == "tv") "first_air_date" else "release_date")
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
            overview = selected.text("overview"), releaseDate = date,
            rating = selected.optDouble("vote_average", 0.0), voteCount = selected.optInt("vote_count", 0),
            posterUrl = imageUrl(selected.optString("poster_path"), "w500"),
            backdropUrl = imageUrl(selected.optString("backdrop_path"), "w1280"),
            genres = genres, cast = cast,
            runtime = runtimeMinutes?.let { "${it / 60}h ${it % 60}m" } ?: "",
            director = directorText, confidence = confidence,
            matchedSignals = signals
        )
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

    companion object {
        const val KEY = "tmdb.key"
        internal fun JSONArray?.rows(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
        /** JSON's null is not the word "null". */
        internal fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key).trim()
    }
}
