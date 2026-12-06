package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.LibraryMatch
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.TvDatabase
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
    private const val TTL_MS = 12 * 60 * 60 * 1000L

    /** True while the saved rows are less than 12 hours old (and for these sources). */
    fun isFresh(context: Context, sourceIds: List<Long>): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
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
    fun cached(context: Context, db: TvDatabase, sourceIds: List<Long>): List<Rail>? {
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
    suspend fun build(context: Context, db: TvDatabase, sourceIds: List<Long>,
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
        // Stalker sources are checked with portal searches: at most ~90 per rebuild.
        val budget = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.Budget(90, label = "home_rows")
        // Each row appears as soon as it's ready (titles already in your library are
        // matched first; portal searches only fill the gaps), rather than all at the end.
        val rails = ArrayList<Rail>()
        for ((title, kind, fetch) in specs) {
            val list = runCatching { fetch() }.getOrDefault(emptyList())
            val at = java.util.TreeMap<Int, MediaEntry>()
            com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.findEach(context, db, sources,
                list.map { Triple(kind, it.title, it.year) }, budget, 15) { i, hit -> at[i] = hit }
            val rail = Rail(title, HiddenContentStore.visible(context, at.values.toList())).takeIf { it.entries.size >= 3 } ?: continue
            rails += rail
            savePartial(context, sourceIds, rail)
            runCatching { onRail() }
        }
        budget.report(context)
        // Stalker searches had to wait (mobile data / playing): try again in 30 minutes, not 12 hours.
        save(context, sourceIds, rails, retrySoon = budget.skipped.isNotBlank())
        return rails
    }

    private fun save(context: Context, sourceIds: List<Long>, rails: List<Rail>, retrySoon: Boolean = false) {
        val arr = JSONArray()
        rails.forEach { rail ->
            val items = JSONArray()
            rail.entries.forEach { e -> items.put(JSONObject().put("s", e.sourceId).put("k", e.kind.name).put("u", e.uid)) }
            arr.put(JSONObject().put("t", rail.title).put("items", items))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("for", key(sourceIds))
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
