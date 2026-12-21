package com.techgorb.iptv.nativeapp.data

import android.content.Context
import com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Episode names, summaries and stills from TMDB for providers that only send
 * "Episode 1". Never changes the provider's own list or order: it only returns extra
 * text for episodes it can pair with certainty.
 *
 * Pairing:
 * - by season and episode number (S05E05, or the season being viewed);
 * - by running number (one long list, "Episode 45" → S5E5) only when the provider's
 *   episode count matches TMDB's total, so a skipped or merged episode can't shift
 *   every name after it.
 *
 * Each season is fetched once and kept on the device.
 */
object TmdbEpisodes {
    data class Info(val name: String, val overview: String, val still: String)

    private const val PREFS = "aurea_tmdb_episodes"
    private const val KEEP_MS = 14L * 24 * 60 * 60 * 1000
    private const val RECHECK_MS = 24L * 60 * 60 * 1000

    /** True when TMDB is set up (otherwise the series page keeps no room for TMDB lines). */
    fun available(context: Context): Boolean = TmdbSettings.enabled(context) && TmdbSettings.apiKey(context).isNotBlank()

    /**
     * Network and database: call from Dispatchers.IO. [seasonHint] is the season being
     * viewed (its number), [providerCount] how many episodes the provider says it has.
     * Returns uid → info for the episodes it could pair.
     */
    fun match(context: Context, series: MediaEntry, seasonHint: Int?, providerCount: Int,
              episodes: List<MediaEntry>): Map<String, Info> {
        if (!available(context) || episodes.isEmpty()) return emptyMap()
        val meta = TmdbClient.cachedMatch(context, series) ?: TmdbClient.lookup(context, series) ?: return emptyMap()
        if (meta.mediaType != "tv" || meta.tmdbId <= 0) return emptyMap()
        val id = meta.tmdbId
        data class Pos(val entry: MediaEntry, val season: Int?, val episode: Int)
        val positions = episodes.mapNotNull { e ->
            val ep = SeasonEpisodeOrder.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).takeIf { it != Int.MAX_VALUE }
                ?: return@mapNotNull null
            val season = SeasonEpisodeOrder.episodeSeasonNumber(e.name, e.subtitle, e.stalkerMeta).takeIf { it != Int.MAX_VALUE }
            Pos(e, season, ep)
        }
        if (positions.isEmpty()) return emptyMap()
        val counts = counts(context, id) ?: return emptyMap()
        val hint = seasonHint?.takeIf { it in 1..999 } ?: 1
        val out = HashMap<String, Info>()

        // One long list with running numbers: only when the totals agree.
        val noSeasons = positions.all { it.season == null || it.season == hint }
        val firstCount = counts[hint] ?: 0
        val total = counts.values.sum()
        val running = noSeasons && hint == counts.keys.minOrNull() && firstCount > 0 &&
            positions.any { it.episode > firstCount } && total > firstCount &&
            kotlin.math.abs(maxOf(providerCount, positions.size) - total) <= 1 &&
            positions.maxOf { it.episode } <= total + 1
        val wanted = HashMap<Int, MutableList<Pair<MediaEntry, Int>>>()
        for (p in positions) {
            if (running) {
                var n = p.episode
                for ((s, c) in counts.entries.sortedBy { it.key }) {
                    if (n <= c) { wanted.getOrPut(s) { ArrayList() } += p.entry to n; break }
                    n -= c
                }
            } else {
                val s = p.season ?: hint
                if (p.episode <= (counts[s] ?: 0) || counts[s] == null) wanted.getOrPut(s) { ArrayList() } += p.entry to p.episode
            }
        }
        for ((season, items) in wanted.entries.take(30)) {
            val info = season(context, id, season, items.maxOf { it.second }) ?: continue
            for ((entry, ep) in items) info[ep]?.let { out[entry.uid] = it }
        }
        return out
    }

    /** Season number → episode count (no specials), from the series details. */
    private fun counts(context: Context, id: Long): Map<Int, Int>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "c:$id"
        val saved = prefs.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (saved != null && System.currentTimeMillis() - saved.optLong("at") < RECHECK_MS) return readCounts(saved)
        val json = TmdbClient.json(context, "tv/$id") ?: return saved?.let { readCounts(it) }
        val seasons = json.optJSONArray("seasons") ?: return null
        val obj = JSONObject()
        for (i in 0 until seasons.length()) {
            val s = seasons.optJSONObject(i) ?: continue
            val n = s.optInt("season_number", 0); val c = s.optInt("episode_count", 0)
            if (n > 0 && c > 0) obj.put(n.toString(), c)
        }
        prefs.edit().putString(key, JSONObject().put("at", System.currentTimeMillis()).put("s", obj).toString()).apply()
        return readCounts(JSONObject().put("s", obj))
    }

    private fun readCounts(saved: JSONObject): Map<Int, Int> {
        val s = saved.optJSONObject("s") ?: return emptyMap()
        return s.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to s.optInt(k) } }.toMap()
    }

    /** Episode number → info for one season. Fetched again only when it's old or misses [needUpTo]. */
    private fun season(context: Context, id: Long, season: Int, needUpTo: Int): Map<Int, Info>? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "s:$id:$season"
        val saved = prefs.getString(key, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
        val savedMap = saved?.let { readSeason(it) }
        if (saved != null && savedMap != null) {
            val age = System.currentTimeMillis() - saved.optLong("at")
            val complete = (savedMap.keys.maxOrNull() ?: 0) >= needUpTo
            if (age < KEEP_MS && (complete || age < RECHECK_MS)) return savedMap
        }
        val json = TmdbClient.json(context, "tv/$id/season/$season") ?: return savedMap
        val eps = json.optJSONArray("episodes") ?: return savedMap
        val arr = JSONArray()
        for (i in 0 until eps.length()) {
            val e = eps.optJSONObject(i) ?: continue
            val n = e.optInt("episode_number", 0).takeIf { it > 0 } ?: continue
            arr.put(JSONObject().put("n", n).put("t", e.optString("name").trim())
                .put("o", e.optString("overview").trim()).put("p", e.optString("still_path")))
        }
        prefs.edit().putString(key, JSONObject().put("at", System.currentTimeMillis()).put("e", arr).toString()).apply()
        return readSeason(JSONObject().put("e", arr))
    }

    private fun readSeason(saved: JSONObject): Map<Int, Info> {
        val arr = saved.optJSONArray("e") ?: return emptyMap()
        val out = HashMap<Int, Info>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val name = e.optString("t")
            // TMDB's own placeholder names ("Episode 5") add nothing.
            val useful = name.takeUnless { Regex("(?i)^episode\\s*\\d+$").matches(it) }.orEmpty()
            val still = e.optString("p").takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w300$it" }.orEmpty()
            out[e.optInt("n")] = Info(useful, e.optString("o"), still)
        }
        return out
    }

    /** "Episode 1", "E01", "S01E01", "Show Name - S01E01", "1": nothing but a number. */
    private val codeSE = Regex("""s\s*\d{1,3}\s*[-.]?\s*e\s*\d{1,6}""")
    private val codeX = Regex("""\d{1,3}\s*x\s*\d{1,4}""")
    private val words = Regex("""\b(season|episode|series|ep|part|chapter|e|s)\b\.?""")
    private val digits = Regex("""\d+""")
    private val filler = Regex("""[\p{Punct}\s·–—|]+""")

    fun isGenericName(name: String, seriesName: String): Boolean {
        var rest = name.lowercase()
        seriesName.lowercase().trim().takeIf { it.length >= 2 }?.let { rest = rest.replace(it, " ") }
        rest = rest.replace(codeSE, " ").replace(codeX, " ").replace(words, " ").replace(digits, " ").replace(filler, "")
        return rest.isBlank()
    }
}
