package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.CatalogRepository
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.EpgRepository
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.StalkerSeason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Player-side series navigation shared by both players: previous episode, the
 * season list and each season's episodes. Next episode stays with
 * [AutoNextEpisodeResolver], which is careful never to skip unseen episodes.
 * Works for Stalker (season pages), Xtream and M3U (provider episode lists).
 */
object EpisodeNavigator {
    data class Positioned(val entry: MediaEntry, val season: Int, val episode: Int)
    data class SeasonRef(val number: Int, val label: String, val stalker: StalkerSeason?)

    private suspend fun stalkerSeasons(repo: CatalogRepository, source: Source, series: MediaEntry?): List<StalkerSeason> =
        if (source.type != SourceType.STALKER || series == null) emptyList() else try {
            repo.stalkerSeasons(source, series).sortedBy { SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number) }.take(100)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }

    private fun positioned(list: List<MediaEntry>, current: MediaEntry, seasons: List<StalkerSeason>): List<Positioned> =
        list.asSequence().filter { it.parentId == current.parentId }.mapNotNull { e ->
            val s = AutoNextEpisodeResolver.resolveSeason(e, seasons).takeIf { it != Int.MAX_VALUE } ?: return@mapNotNull null
            val ep = SeasonEpisodeOrder.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).takeIf { it != Int.MAX_VALUE }
                ?: return@mapNotNull null
            Positioned(e, s, ep)
        }.distinctBy { it.entry.uid }.sortedWith(compareBy({ it.season }, { it.episode })).toList()

    // In-memory cache for the player's episode list (a 1000+ episode daily show must not be
    // re-downloaded, re-read and re-sorted each time the list opens). The database copy is
    // shown straight away; a fresh provider list is fetched in the background at most every
    // CACHE_MS and used from the next opening.
    private const val CACHE_MS = 30 * 60_000L
    private class Memo(val at: Long, val value: Any)
    private val memo = java.util.concurrent.ConcurrentHashMap<String, Memo>()
    private val refreshing = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val background = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + kotlinx.coroutines.SupervisorJob())

    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String): T? = memo[key]?.takeIf { System.currentTimeMillis() - it.at < CACHE_MS }?.value as? T
    private fun put(key: String, value: Any) { memo[key] = Memo(System.currentTimeMillis(), value) }
    private fun stale(key: String) = memo[key]?.let { System.currentTimeMillis() - it.at >= CACHE_MS } ?: true

    private suspend fun cachedStalkerSeasons(repo: CatalogRepository, source: Source, series: MediaEntry?): List<StalkerSeason> {
        if (source.type != SourceType.STALKER || series == null) return emptyList()
        val key = "ss|${source.id}|${series.id}"
        cached<List<StalkerSeason>>(key)?.let { return it }
        return stalkerSeasons(repo, source, series).also { if (it.isNotEmpty()) put(key, it) }
    }

    /** Loads (and caches) a whole provider episode list where the provider has one. */
    private suspend fun loadAll(db: CatalogDatabase, repo: CatalogRepository, source: Source, series: MediaEntry?) {
        if (series == null || source.type == SourceType.STALKER) return
        try {
            val fetched = repo.episodes(source, series)
            if (fetched.isNotEmpty()) db.putMedia(fetched)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { }
    }

    /** Xtream / M3U: every episode of the series, positioned and sorted once. */
    private suspend fun allPositioned(db: CatalogDatabase, source: Source, current: MediaEntry): List<Positioned> {
        val key = "all|${source.id}|${current.parentId}"
        cached<List<Positioned>>(key)?.let { return it }
        val repo = CatalogRepository(db)
        val series = db.mediaById(source.id, Kind.SERIES, current.parentId)
        var stored = db.episodesForSeries(source.id, current.parentId)
        if (stored.isEmpty()) {
            loadAll(db, repo, source, series)          // nothing saved yet: this one has to wait
            stored = db.episodesForSeries(source.id, current.parentId)
        } else if (series != null && stale(key) && refreshing.add(key)) {
            // Saved list shown now; the provider's newest list is fetched behind it.
            background.launch {
                try {
                    loadAll(db, repo, source, series)
                    put(key, positioned(db.episodesForSeries(source.id, current.parentId), current, emptyList()))
                } finally { refreshing.remove(key) }
            }
        }
        return positioned(stored, current, emptyList()).also { if (it.isNotEmpty() && memo[key] == null) put(key, it) }
    }

    /** The season from the portal. Saved in the background: the row shows these at once
     *  instead of waiting for the save (which waits behind a running library refresh). */
    private suspend fun loadStalkerSeason(db: CatalogDatabase, repo: CatalogRepository, source: Source, series: MediaEntry, season: StalkerSeason): List<MediaEntry> =
        try {
            repo.stalkerEpisodePages(source, series, season) { }.also { if (it.isNotEmpty()) repo.saveLater(it) }
        } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }

    /** Seasons of the playing episode's series, oldest first. */
    suspend fun seasons(db: CatalogDatabase, source: Source, current: MediaEntry): List<SeasonRef> = withContext(Dispatchers.IO) {
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return@withContext emptyList()
        if (source.type == SourceType.STALKER) {
            val repo = CatalogRepository(db)
            val series = db.mediaById(source.id, Kind.SERIES, current.parentId)
            val stalker = cachedStalkerSeasons(repo, source, series)
            if (stalker.isNotEmpty()) return@withContext stalker.map {
                val n = SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number)
                SeasonRef(n, it.title.ifBlank { "Season $n" }, it)
            }
        }
        allPositioned(db, source, current).map { it.season }.distinct().sorted().map { SeasonRef(it, "Season $it", null) }
    }

    /** Episodes of one season, in order. Stalker seasons are fetched on demand (once per half hour). */
    suspend fun episodes(db: CatalogDatabase, source: Source, current: MediaEntry, season: SeasonRef): List<Positioned> = withContext(Dispatchers.IO) {
        if (season.stalker == null) return@withContext allPositioned(db, source, current).filter { it.season == season.number }
        val key = "se|${source.id}|${current.parentId}|${season.number}"
        cached<List<Positioned>>(key)?.let { return@withContext it }
        val repo = CatalogRepository(db)
        val series = db.mediaById(source.id, Kind.SERIES, current.parentId)
        val stalkerAll = cachedStalkerSeasons(repo, source, series)
        fun read(fetched: List<MediaEntry> = emptyList()) = positioned((db.episodesForSeries(source.id, current.parentId) + fetched).distinctBy { it.uid },
            current, stalkerAll).filter { it.season == season.number }
        // Episodes saved by the series page show at once; the full season is fetched behind
        // them (a 1000+ episode season is many provider pages) and used from the next opening.
        val saved = read()
        if (saved.isNotEmpty()) {
            if (series != null && refreshing.add(key)) background.launch {
                try { val fetched = loadStalkerSeason(db, repo, source, series, season.stalker); put(key, read(fetched)) } finally { refreshing.remove(key) }
            }
            return@withContext saved
        }
        val fetched = if (series != null) loadStalkerSeason(db, repo, source, series, season.stalker) else emptyList()
        read(fetched).also { if (it.isNotEmpty()) put(key, it) }
    }

    /** Long seasons (daily shows) are listed 100 at a time, so the list opens at once. */
    const val PAGE = 100
    fun pageStart(episodes: List<Positioned>, currentUid: String): Int =
        (episodes.indexOfFirst { it.entry.uid == currentUid }.coerceAtLeast(0) / PAGE) * PAGE

    /** The season the playing episode belongs to, or null when it cannot be told. */
    fun seasonOf(current: MediaEntry, seasons: List<SeasonRef>): SeasonRef? {
        val stalker = seasons.mapNotNull { it.stalker }
        val n = AutoNextEpisodeResolver.resolveSeason(current, stalker)
        return seasons.firstOrNull { it.number == n }
    }

    /** The episode before the playing one: earlier in this season, else the last of the previous season. */
    suspend fun previous(db: CatalogDatabase, source: Source, current: MediaEntry): MediaEntry? = withContext(Dispatchers.IO) {
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return@withContext null
        val seasons = seasons(db, source, current)
        val here = seasonOf(current, seasons) ?: return@withContext null
        val episodeNo = SeasonEpisodeOrder.episodeNumberFromMetadata(current.name, current.subtitle, current.stalkerMeta)
        if (episodeNo == Int.MAX_VALUE) return@withContext null
        episodes(db, source, current, here).lastOrNull { it.episode < episodeNo && it.entry.uid != current.uid }?.let { return@withContext it.entry }
        val earlier = seasons.lastOrNull { it.number < here.number } ?: return@withContext null
        episodes(db, source, current, earlier).lastOrNull()?.entry
    }

    /** Now and next programme for a live channel, from the source's guide. */
    suspend fun nowNext(db: CatalogDatabase, source: Source, channel: MediaEntry): Pair<EpgProgram?, EpgProgram?> = withContext(Dispatchers.IO) {
        val programmes = try {
            if (source.type == SourceType.STALKER) EpgRepository(db).schedule(source, channel) else db.epg(source.id, channel.id)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
        val now = System.currentTimeMillis()
        val sorted = programmes.sortedBy { it.startMs }
        val current = sorted.lastOrNull { it.startMs <= now && it.endMs > now }
        val next = sorted.firstOrNull { it.startMs >= (current?.endMs ?: now) }
        current to next
    }

    fun nowNextText(pair: Pair<EpgProgram?, EpgProgram?>, context: android.content.Context): String {
        val clock = UiTime.format(context)
        val (now, next) = pair
        return listOfNotNull(
            now?.let { "Now: ${it.title}  ${clock.format(java.util.Date(it.startMs))}–${clock.format(java.util.Date(it.endMs))}" },
            next?.let { "Next: ${it.title}  ${clock.format(java.util.Date(it.startMs))}" }
        ).joinToString("\n")
    }

    /** Live channel by number: its place (1, 2, 3 … from the top) in the current category list. */
    suspend fun channelByNumber(context: android.content.Context, db: CatalogDatabase, source: Source, categoryId: String?, number: Int): MediaEntry? = withContext(Dispatchers.IO) {
        if (number <= 0) return@withContext null
        val cat = categoryId?.takeIf { it.isNotBlank() }
        // The category's own titles (Stalker portals list channels only there), then the extra-category list.
        (if (cat != null) db.mediaInCategories(source.id, Kind.LIVE, setOf(cat), null, 1, number - 1).firstOrNull() else null)
            ?: db.media(source.id, Kind.LIVE, cat, null, limit = 1, offset = number - 1).firstOrNull()
    }
}
