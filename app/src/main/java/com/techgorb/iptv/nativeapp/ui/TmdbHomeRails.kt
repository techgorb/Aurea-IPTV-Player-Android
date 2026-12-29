package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Home rails built from TMDB lists (trending, new releases, top rated), keeping only
 * titles your own sources actually have. Built in the background, saved for 12 hours
 * so Home opens instantly with them.
 */
object TmdbHomeRails {
    data class Rail(val title: String, val entries: List<MediaEntry>)

    private const val PREFS = "aurea_tmdb_home_rails"
    private const val TTL_MS = 24 * 60 * 60 * 1000L
    /** How often a row's order is refreshed from TMDB (newest first); in between, rows only grow at the end. */
    private const val ORDER_MS = 24 * 60 * 60 * 1000L

    /** True while the saved rows are less than 24 hours old (and for these sources). */
    fun isFresh(context: Context, sourceIds: List<Long>): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Languages changed in Settings: rebuild.
        if (prefs.getString("langs", "") != com.techgorb.iptv.nativeapp.data.ContentLanguages.signature(context)) return false
        // Built for these sources or more (one was only switched off): still fresh.
        return savedIds(prefs).containsAll(sourceIds) && System.currentTimeMillis() - prefs.getLong("at", 0L) <= TTL_MS
    }

    private fun savedIds(prefs: android.content.SharedPreferences): Set<Long> =
        prefs.getString("for", "").orEmpty().split(",").mapNotNull { it.trim().toLongOrNull() }.toSet()

    /**
     * Saved rails (possibly old; check [isFresh]), showing only titles from the
     * enabled sources — so switching a source off and on never wipes the rows.
     * Fast: DB lookups only.
     */
    fun cached(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val allowed = sourceIds.toSet()
        if (allowed.isEmpty()) return null
        return runCatching {
            val arr = JSONArray(prefs.getString("rails", "[]"))
            (0 until arr.length()).mapNotNull { i ->
                val r = arr.getJSONObject(i)
                val items = r.getJSONArray("items")
                val entries = (0 until items.length()).mapNotNull { j ->
                    val o = items.getJSONObject(j)
                    val kind = runCatching { Kind.valueOf(o.getString("k")) }.getOrNull() ?: return@mapNotNull null
                    if (o.getLong("s") !in allowed) return@mapNotNull null
                    db.mediaById(o.getLong("s"), kind, o.getString("u"))
                }
                Rail(r.getString("t"), HiddenContentStore.visible(context, entries)).takeIf { it.entries.size >= 3 }
            }
        }.getOrNull()
    }

    /** Network + DB: call from Dispatchers.IO. */
    suspend fun build(context: Context, db: CatalogDatabase, sourceIds: List<Long>,
                      onRail: suspend () -> Unit = {}): List<Rail> {
        if (!TmdbSettings.enabled(context) || TmdbSettings.apiKey(context).isBlank() || sourceIds.isEmpty()) return emptyList()
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val today = Calendar.getInstance()
        val since = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -150) }
        val from = day.format(since.time); val to = day.format(today.time)
        val specs = listOf(
            Triple("Trending movies this week", Kind.MOVIE) { TmdbClient.list(context, "trending/movie/week", "movie", pages = 3) },
            Triple("Trending series this week", Kind.SERIES) { TmdbClient.list(context, "trending/tv/week", "tv", pages = 3) },
            Triple("New releases", Kind.MOVIE) {
                TmdbClient.list(context, "discover/movie", "movie", mapOf(
                    "sort_by" to "popularity.desc", "primary_release_date.gte" to from, "primary_release_date.lte" to to,
                    "vote_count.gte" to "20", "include_adult" to "false"), pages = 4)
            },
            Triple("New series", Kind.SERIES) {
                TmdbClient.list(context, "discover/tv", "tv", mapOf(
                    "sort_by" to "popularity.desc", "first_air_date.gte" to from, "first_air_date.lte" to to,
                    "vote_count.gte" to "10", "include_adult" to "false"), pages = 3)
            },
            Triple("Top rated movies", Kind.MOVIE) { TmdbClient.list(context, "movie/top_rated", "movie", pages = 3) },
            Triple("Top rated series", Kind.SERIES) { TmdbClient.list(context, "tv/top_rated", "tv", pages = 2) }
        )
        val sources = db.sources().filter { it.id in sourceIds }
        // Once a day the rows take TMDB's current order (new titles first). Any other rebuild
        // (a catalogue refresh, a retry) keeps every row's order and only adds titles at the end,
        // so posters never swap places on screen.
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = savedOrder(prefs)
        val reorder = previous.isEmpty() || System.currentTimeMillis() - prefs.getLong("order_at", 0L) >= ORDER_MS ||
            prefs.getString("langs", "") != com.techgorb.iptv.nativeapp.data.ContentLanguages.signature(context)
        // Stalker sources are checked with portal searches: at most ~90 per rebuild.
        val languages = com.techgorb.iptv.nativeapp.data.ContentLanguages.selected(context)
        val budget = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.Budget(90 + 25 * languages.size, label = "home_rows")
        // Each row appears as soon as it's ready (titles already in your library are
        // matched first; portal searches only fill the gaps), rather than all at the end.
        val rails = ArrayList<Rail>()
        for ((title, kind, fetch) in specs) {
            val list = runCatching { fetch() }.getOrDefault(emptyList())
            val at = java.util.TreeMap<Int, MediaEntry>()
            com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.findEach(context, db, sources,
                list.map { Triple(kind, it.title, it.year) }, budget, 15) { i, hit -> at[i] = hit }
            val found = HiddenContentStore.visible(context, at.values.toList())
            val ordered = if (reorder) found else keepOrder(previous[title].orEmpty(), found)
            val rail = Rail(title, ordered).takeIf { it.entries.size >= 3 } ?: continue
            rails += rail
            // Rows appear one by one only the first time; a daily reorder is saved in one go at the end.
            if (!reorder || previous[title] == null) { savePartial(context, sourceIds, rail); runCatching { onRail() } }
        }
        // "Top rated Hindi movies", "Top rated English movies"…: one row per language chosen in
        // Settings. Hindi also takes in South Indian films your provider has in Hindi.
        for (language in languages) {
            val title = "Top rated ${language.name} movies"
            val found = runCatching { topRatedIn(context, db, sources, language, budget) }.getOrDefault(emptyList())
            val ordered = if (reorder) found else keepOrder(previous[title].orEmpty(), found)
            val rail = Rail(title, HiddenContentStore.visible(context, ordered)).takeIf { it.entries.size >= 6 } ?: continue
            rails += rail
            if (!reorder || previous[title] == null) { savePartial(context, sourceIds, rail); runCatching { onRail() } }
        }
        budget.report(context)
        // Stalker searches had to wait (mobile data / playing): try again in 30 minutes, not 12 hours.
        // A stable rebuild keeps rows it couldn't rebuild this time (and their place).
        val finalRails = if (reorder) rails else {
            val byTitle = rails.associateBy { it.title }
            val kept = previous.keys.mapNotNull { t -> byTitle[t] ?: cachedRail(context, db, sourceIds, t) }
            kept + rails.filter { it.title !in previous.keys }
        }
        save(context, sourceIds, finalRails, retrySoon = budget.skipped.isNotBlank())
        if (reorder) prefs.edit().putLong("order_at", System.currentTimeMillis()).apply()
        return finalRails
    }

    private fun topRatedList(context: Context, codes: String, minVotes: Int): List<TmdbClient.ListItem> =
        TmdbClient.list(context, "discover/movie", "movie", mapOf(
            "with_original_language" to codes, "sort_by" to "vote_average.desc",
            "vote_count.gte" to minVotes.toString(), "include_adult" to "false"), pages = 3)

    private suspend fun topRatedIn(context: Context, db: CatalogDatabase, sources: List<com.techgorb.iptv.nativeapp.data.Source>,
                                   language: com.techgorb.iptv.nativeapp.data.ContentLanguages.Language,
                                   budget: com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.Budget): List<MediaEntry> {
        val originals = topRatedList(context, language.code, language.minVotes)
        val at = java.util.TreeMap<Int, MediaEntry>()
        com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.findEach(context, db, sources,
            originals.map { Triple(Kind.MOVIE, it.title, it.year) }, budget, 20) { i, hit -> at[i] = hit }
        val main = at.values.toList()
        // English: an "English movies" category also holds foreign films with subtitles, so only originals.
        if (language.code == "en") return main
        // Dubbed into this language, from any other language (Hollywood, South Indian, Korean…):
        // TMDB's top rated films overall plus the top South Indian ones, kept when the provider's
        // copy says it is in this language (title or category, e.g. "(Hindi)", "Hindi Dubbed").
        val dubbedFrom = (TmdbClient.list(context, "movie/top_rated", "movie", pages = 5) +
            topRatedList(context, com.techgorb.iptv.nativeapp.data.ContentLanguages.HINDI_DUB_FROM.joinToString("|"), 150))
            .distinctBy { it.tmdbId }
            .filter { o -> originals.none { it.tmdbId == o.tmdbId } }
        val ids = sources.map { it.id }
        val ok = HiddenContentStore.visibleFilter(context)
        val hindi: (MediaEntry) -> Boolean = { ok(it) && ParentalControls.visibleMedia(context, it) &&
            com.techgorb.iptv.nativeapp.data.ContentLanguages.saysLanguage(it, language) }
        val dubbed = ArrayList<MediaEntry>()
        val seen = main.map { "${it.sourceId}:${it.uid}" }.toMutableSet()
        for (rec in dubbedFrom) {
            if (dubbed.size >= 15) break
            var hit = com.techgorb.iptv.nativeapp.data.LibraryMatch.find(db, ids, Kind.MOVIE, rec.title, rec.year, "", hindi)
            if (hit == null && budget.remaining > 0 && sources.any { it.type == com.techgorb.iptv.nativeapp.data.SourceType.STALKER }) {
                // A portal search brings the title (and its Hindi copy) into the library first.
                com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.find(context, db, sources, Kind.MOVIE, rec.title, rec.year, budget, local = false)
                hit = com.techgorb.iptv.nativeapp.data.LibraryMatch.find(db, ids, Kind.MOVIE, rec.title, rec.year, "", hindi)
            }
            if (hit != null && seen.add("${hit.sourceId}:${hit.uid}")) dubbed += hit
        }
        // Both lists are best first: two Hindi originals, then one dubbed film, and so on.
        val out = ArrayList<MediaEntry>()
        var a = 0; var b = 0
        while (a < main.size || b < dubbed.size) {
            repeat(2) { if (a < main.size) out += main[a++] }
            if (b < dubbed.size) out += dubbed[b++]
        }
        return out
    }

    /** Titles already in the row stay where they are; newly found ones are added at the end. */
    private fun keepOrder(old: List<String>, found: List<MediaEntry>): List<MediaEntry> {
        val byKey = found.associateBy { "${it.sourceId}:${it.uid}" }
        val first = old.mapNotNull { byKey[it] }
        val placed = first.map { "${it.sourceId}:${it.uid}" }.toSet()
        return first + found.filter { "${it.sourceId}:${it.uid}" !in placed }
    }

    /** Saved order of each row: title → "source:uid" keys. */
    private fun savedOrder(prefs: android.content.SharedPreferences): LinkedHashMap<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        runCatching {
            val arr = JSONArray(prefs.getString("rails", "[]"))
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i); val items = r.getJSONArray("items")
                out[r.getString("t")] = (0 until items.length()).map { j -> items.getJSONObject(j).let { "${it.getLong("s")}:${it.getString("u")}" } }
            }
        }
        return out
    }

    private fun cachedRail(context: Context, db: CatalogDatabase, sourceIds: List<Long>, title: String): Rail? =
        cached(context, db, sourceIds)?.firstOrNull { it.title == title }

    private fun save(context: Context, sourceIds: List<Long>, rails: List<Rail>, retrySoon: Boolean = false) {
        val arr = JSONArray()
        rails.forEach { rail ->
            val items = JSONArray()
            rail.entries.forEach { e -> items.put(JSONObject().put("s", e.sourceId).put("k", e.kind.name).put("u", e.uid)) }
            arr.put(JSONObject().put("t", rail.title).put("items", items))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("for", key(sourceIds))
            .putString("langs", com.techgorb.iptv.nativeapp.data.ContentLanguages.signature(context))
            .putLong("at", System.currentTimeMillis() - if (retrySoon) TTL_MS - 30 * 60 * 1000L else 0L)
            .putString("rails", arr.toString()).apply()
    }

    /** Put one freshly built row into the saved set (replacing its old version), kept stale until the build finishes. */
    private fun savePartial(context: Context, sourceIds: List<Long>, rail: Rail) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = runCatching { JSONArray(prefs.getString("rails", "[]")) }.getOrDefault(JSONArray())
        val items = JSONArray()
        rail.entries.forEach { e -> items.put(JSONObject().put("s", e.sourceId).put("k", e.kind.name).put("u", e.uid)) }
        val merged = JSONArray(); var replaced = false
        for (i in 0 until old.length()) {
            val r = old.optJSONObject(i) ?: continue
            if (r.optString("t") == rail.title) { merged.put(JSONObject().put("t", rail.title).put("items", items)); replaced = true }
            else merged.put(r)
        }
        if (!replaced) merged.put(JSONObject().put("t", rail.title).put("items", items))
        // Keep the union of source ids so older rows from other sources still show.
        val ids = (savedIds(prefs) + sourceIds).toList()
        prefs.edit().putString("rails", merged.toString()).putString("for", key(ids)).putLong("at", 0L).apply()
    }

    private fun key(sourceIds: List<Long>) = sourceIds.sorted().joinToString(",")

    /** Keep the saved rows on screen but rebuild them at the next opportunity. */
    fun markStale(context: Context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("at", 0L).apply() }

    fun clear(context: Context) { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
}
