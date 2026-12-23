package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.data.Tmdb.Companion.rows
import com.techgorb.iptv.desktop.data.Tmdb.Companion.text
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs

/**
 * TMDB's titles that the user's own sources have. Saved ones are found at once; a portal, whose library is only
 * partly here, is asked with its own search, gently and not while something plays. The rules are Android's.
 */
class TmdbLists(private val tmdb: Tmdb, private val library: Library, private val portal: Portal, private val shelf: JsonShelf, private val log: AppLog, private val busy: () -> Boolean) {
    private val index = TitleIndex(library)
    private val asking = Mutex()

    /** [searches]: how many times a portal may be asked. [waiting]: the user is looking at the page. */
    suspend fun find(wanted: List<Tmdb.ListItem>, sources: List<Source>, searches: Int, most: Int, waiting: Boolean, person: String = "", allowed: (MediaEntry) -> Boolean, onFound: suspend (Map<Int, MediaEntry>) -> Unit = {}): List<Pair<Tmdb.ListItem, MediaEntry>> = withContext(Dispatchers.IO) {
        val ids = sources.map { it.id }
        val found = TreeMap<Int, MediaEntry>()
        index.update()
        for ((at, item) in wanted.withIndex()) {
            if (found.size >= most) break
            index.find(item.kind, item.title, item.year, ids, person, allowed)?.takeIf { hit -> found.values.none { it.sourceId == hit.sourceId && it.uid == hit.uid } }?.let { found[at] = it }
        }
        val local = found.size
        if (local > 0) onFound(found)
        val portals = sources.filter { it.type == SourceType.STALKER }
        var left = searches
        search@ for ((at, item) in wanted.withIndex()) for (source in portals) {
            if (found.size >= most || left <= 0) break@search
            if (at in found) continue
            if (!waiting && busy()) break@search
            val term = TitleIndex.searchTerm(item.title)
            val key = "missing|${source.id}|${item.kind}|${term.lowercase()}"
            if (term.length < 2 || shelf.get(key)?.let { tmdb.fresh(it, 3) } == true) continue
            var hit: MediaEntry? = null
            // Portals search letter by letter: "Deewana" is also tried as "Diwana".
            for (words in listOf(term, simpler(term)).distinct()) {
                if (left-- <= 0) break
                val answered = asking.withLock {
                    try { portal.search(source, words); true } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { false }
                        .also { delay(if (waiting) 120 else 350) }
                }
                if (!answered) break@search
                index.update()
                hit = index.find(item.kind, item.title, item.year, listOf(source.id), person, allowed)
                if (hit != null) break
            }
            if (hit == null) shelf.put(key, JSONObject().put("at", System.currentTimeMillis()))
            else if (found.values.none { it.sourceId == hit.sourceId && it.uid == hit.uid }) { found[at] = hit; onFound(found) }
        }
        if (portals.isNotEmpty()) log.record("TMDB", "LIBRARY_MATCH", "local=$local portal=${found.size - local} searches=${searches - left}")
        found.map { (at, entry) -> wanted[at] to entry }
    }
    private fun simpler(term: String) = term.lowercase().replace("aa", "a").replace("ee", "i").replace("oo", "u").replace(Regex("([bcdfgjklmnpqrstvwxz])\\1"), "$1")

    // ---- Rows on Home ----

    class Row(val title: String, val items: List<MediaEntry>)
    private val changes = MutableStateFlow(0)
    /** Counts up when a row was added or put in a new order. */
    val changed = changes.asStateFlow()
    private val building = Mutex()

    private class Wish(val title: String, val path: String, val type: String, val pages: Int, val parameters: Map<String, String> = emptyMap())
    private fun wishes(): List<Wish> {
        val today = LocalDate.now(); val from = today.minusDays(150)
        return listOf(
            Wish("Trending movies this week", "trending/movie/week", "movie", 3),
            Wish("Trending series this week", "trending/tv/week", "tv", 3),
            Wish("New releases", "discover/movie", "movie", 4, mapOf("sort_by" to "popularity.desc", "primary_release_date.gte" to "$from", "primary_release_date.lte" to "$today", "vote_count.gte" to "20", "include_adult" to "false")),
            Wish("New series", "discover/tv", "tv", 3, mapOf("sort_by" to "popularity.desc", "first_air_date.gte" to "$from", "first_air_date.lte" to "$today", "vote_count.gte" to "10", "include_adult" to "false")),
            Wish("Top rated movies", "movie/top_rated", "movie", 3),
            Wish("Top rated series", "tv/top_rated", "tv", 2),
        )
    }

    /** The saved rows, with at least three titles each. Not for the UI thread. */
    fun rows(sources: List<Long>, allowed: (MediaEntry) -> Boolean): List<Row> = rows(ROWS, sources, allowed)
    /** "Because you watched …" and "Top picks for you", as last put together. */
    fun picks(sources: List<Long>, allowed: (MediaEntry) -> Boolean): List<Row> = rows(PICKS, sources, allowed)
    private fun rows(key: String, sources: List<Long>, allowed: (MediaEntry) -> Boolean): List<Row> = if (!tmdb.on) emptyList() else saved(key).mapNotNull { (title, keys) ->
        Row(title, keys.filter { it.first in sources }.mapNotNull { (source, kind, uid) -> library.title(source, kind, uid) }.filter(allowed)).takeIf { it.items.size >= 3 }
    }
    private fun saved(key: String = ROWS): List<Pair<String, List<Triple<Long, Kind, String>>>> = shelf.get(key)?.optJSONArray("rows").rows().map { row ->
        row.getString("t") to row.optJSONArray("items").rows().map { Triple(it.getLong("s"), Kind.valueOf(it.getString("k")), it.getString("u")) }
    }

    /**
     * Once a day the rows take TMDB's new order. When only the sources changed, what is there stays in its place
     * and new titles follow at the end, so nothing moves under the mouse.
     */
    suspend fun refresh(sources: List<Source>, version: String) { if (tmdb.on && sources.isNotEmpty() && building.tryLock()) try {
        val old = withContext(Dispatchers.IO) { shelf.get(ROWS) }
        val daily = old == null || !tmdb.fresh(old, 1)
        val retry = old?.optLong("retry") ?: 0L
        if (!daily && old?.optString("for") == version && (retry == 0L || System.currentTimeMillis() < retry)) return
        val before = withContext(Dispatchers.IO) { saved() }
        val rows = LinkedHashMap(before.toMap())
        val fresh = LinkedHashMap<String, List<Triple<Long, Kind, String>>>()
        var searches = 90; var complete = true; var answered = false
        fun keep(done: Boolean, all: Map<String, List<Triple<Long, Kind, String>>>) {
            shelf.put(ROWS, JSONObject().put("at", if (done && daily && answered) System.currentTimeMillis() else old?.optLong("at") ?: 0L).put("for", if (done) version else "")
                .put("retry", if (complete) 0L else System.currentTimeMillis() + 1_800_000)
                .put("rows", written(all)))
            changes.value++
        }
        for (wish in wishes()) {
            val list = tmdb.list(wish.path, wish.type, wish.parameters, wish.pages)
            if (list.isEmpty()) { complete = false; before.firstOrNull { it.first == wish.title }?.let { fresh[wish.title] = it.second }; continue }
            answered = true
            if (busy()) complete = false
            val each = minOf(searches, 15)
            val found = find(list, sources, each, 20, waiting = false, allowed = { true }).map { Triple(it.second.sourceId, it.second.kind, it.second.uid) }
            searches -= each
            val place = rows[wish.title].orEmpty()
            fresh[wish.title] = if (daily) found else (withContext(Dispatchers.IO) { place.filter { (source, kind, uid) -> library.title(source, kind, uid) != null } } + found.filterNot { it in place }).take(30)
            // A row shows up as soon as it is ready; one that is there waits for the end.
            if (wish.title !in rows && found.size >= 3) { rows[wish.title] = fresh.getValue(wish.title); withContext(Dispatchers.IO) { keep(false, rows) } }
        }
        withContext(Dispatchers.IO) { keep(true, fresh) }
        log.record("TMDB", "HOME_ROWS", "rows=${fresh.count { it.value.size >= 3 }} complete=$complete")
    } finally { building.unlock() } }

    private fun written(rows: Map<String, List<Triple<Long, Kind, String>>>) = JSONArray().apply { rows.forEach { (title, items) -> put(JSONObject().put("t", title).put("items", JSONArray().apply { items.forEach { put(JSONObject().put("s", it.first).put("k", it.second.name).put("u", it.third)) } })) } }

    /**
     * What people who liked your last titles also liked, as far as your sources have it and you haven't seen it:
     * a row for each of the last two, and one mixed from up to eight. Put together again after six hours or another title.
     */
    suspend fun refreshPicks(sources: List<Source>, version: String, memory: WatchMemory) { if (tmdb.on && sources.isNotEmpty() && building.tryLock()) try {
        val ids = sources.map { it.id }
        val played = withContext(Dispatchers.IO) { memory.latestTitles().filter { it.kind != Kind.LIVE && it.sourceId in ids }.take(12).mapNotNull { at ->
            if (at.parentId.isBlank()) library.title(at.sourceId, at.kind, at.id) else library.title(at.sourceId, at.kind, at.parentId) ?: library.show(at.sourceId, at.parentId)
        } }
        val stamp = version + "|" + played.take(2).joinToString { "${it.sourceId}:${it.uid}" }
        val old = withContext(Dispatchers.IO) { shelf.get(PICKS) }
        if (old?.optString("for") == stamp && System.currentTimeMillis() - old.optLong("at") in 0..6 * 3_600_000L) return
        val seeds = ArrayList<Pair<MediaEntry, Tmdb.Metadata>>()
        for (title in played) if (seeds.size < 8) tmdb.lookup(title)?.let { match -> if (seeds.none { it.second.tmdbId == match.tmdbId }) seeds += title to match }
        val used = HashSet<String>().apply { played.forEach { add("${it.sourceId}:${it.uid}") } }
        var searches = 40
        suspend fun like(match: Tmdb.Metadata, most: Int): List<MediaEntry> {
            val each = minOf(searches, 10); searches -= each
            return find(tmdb.extras(match)?.similar.orEmpty(), sources, each, most, waiting = false, allowed = { "${it.sourceId}:${it.uid}" !in used && !memory.isWatched(it) }).map { it.second }
        }
        val rows = LinkedHashMap<String, List<Triple<Long, Kind, String>>>()
        fun keep(title: String, items: List<MediaEntry>) { if (items.size >= 3) { rows[title] = items.map { Triple(it.sourceId, it.kind, it.uid) }; items.forEach { used += "${it.sourceId}:${it.uid}" } } }
        seeds.take(2).forEach { (title, match) -> keep("Because you watched ${match.title.ifBlank { title.name }}", like(match, 14)) }
        val mixed = LinkedHashMap<String, MediaEntry>()
        for ((_, match) in seeds.drop(rows.size)) if (mixed.size < 16) like(match, 6).forEach { mixed.putIfAbsent("${it.sourceId}:${it.uid}", it) }
        keep("Top picks for you", mixed.values.take(16))
        withContext(Dispatchers.IO) { shelf.put(PICKS, JSONObject().put("at", System.currentTimeMillis()).put("for", stamp).put("rows", written(rows))) }
        changes.value++
        log.record("TMDB", "HOME_PICKS", "from=${seeds.size} rows=${rows.size}")
    } finally { building.unlock() } }

    // ---- Episodes ----

    class EpisodeInfo(val name: String, val overview: String, val picture: String)

    /**
     * Names and stories for episodes that the provider only numbers, by their season and number. One long list
     * ("Episode 45" is S5E5) only when it has as many episodes as TMDB: one that is missing would shift all names after it.
     */
    suspend fun episodes(show: MediaEntry, list: EpisodeList, seasons: Set<Int>? = null): Map<String, EpisodeInfo> {
        val info = tmdb.lookup(show)?.takeIf { it.mediaType == "tv" } ?: return emptyMap()
        val counts = tmdb.cached("seasons|${info.tmdbId}", 1) { tmdb.request("tv/${info.tmdbId}", mapOf("language" to "en-US")) }?.optJSONArray("seasons").rows()
            .associate { it.optInt("season_number") to it.optInt("episode_count") }.filter { it.key > 0 && it.value > 0 }.toSortedMap()
        if (counts.isEmpty()) return emptyMap()
        val numbered = list.episodes.filter { it.number > 0 }
        val given = maxOf(list.episodes.size, list.slots.values.sumOf { it.size }); val total = counts.values.sum(); val first = counts.getValue(counts.firstKey())
        val single = list.seasons.size == 1 && (list.seasons.single().let { it <= 0 || it == counts.firstKey() })
        val running = single && total > first && numbered.any { it.number > first } && abs(given - total) <= 1 && numbered.maxOf { it.number } <= total + 1
        val places = numbered.mapNotNull { episode ->
            if (!running) return@mapNotNull (if (episode.season > 0) episode.season else 1).let { Triple(episode, it, episode.number) }
            var number = episode.number
            for ((season, count) in counts) { if (number <= count) return@mapNotNull Triple(episode, season, number); number -= count }
            null
        }.filter { seasons == null || running || it.first.season in seasons }
        val out = HashMap<String, EpisodeInfo>()
        for ((season, group) in places.groupBy { it.second }.entries.take(40)) {
            val json = tmdb.cached("season|${info.tmdbId}|$season", 7) { tmdb.request("tv/${info.tmdbId}/season/$season", mapOf("language" to "en-US")) } ?: continue
            val known = json.optJSONArray("episodes").rows().associateBy { it.optInt("episode_number") }
            for ((episode, _, number) in group) known[number]?.let {
                val name = it.text("name").takeUnless { name -> Regex("(?i)^episode\\s*\\d+$").matches(name) }.orEmpty()
                out[episode.entry.uid] = EpisodeInfo(if (isOnlyANumber(episode.entry.name, show.name)) name else "", it.text("overview"), it.optString("still_path").takeIf { path -> path.startsWith("/") }?.let { path -> tmdb.imageUrl(path, "w300") }.orEmpty())
            }
        }
        return out
    }

    companion object {
        private const val ROWS = "home rows"
        private const val PICKS = "home picks"
        private val NUMBERING = listOf(Regex("s\\s*\\d{1,3}\\s*[-.]?\\s*e\\s*\\d{1,6}"), Regex("\\d{1,3}\\s*x\\s*\\d{1,4}"), Regex("\\b(season|episode|series|ep|part|chapter|e|s)\\b\\.?"), Regex("\\d+"))
        /** "Episode 1", "S01E01", "Show Name - S01E01": nothing that tells what happens. */
        internal fun isOnlyANumber(name: String, show: String): Boolean {
            var rest = name.lowercase()
            show.lowercase().trim().takeIf { it.length >= 2 }?.let { rest = rest.replace(it, " ") }
            NUMBERING.forEach { rest = rest.replace(it, " ") }
            return rest.replace(Regex("[\\p{Punct}\\s·–—|]+"), "").isBlank()
        }
    }
}
