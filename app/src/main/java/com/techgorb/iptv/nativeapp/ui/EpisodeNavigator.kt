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

    /** Loads (and caches) a whole provider episode list where the provider has one. */
    private suspend fun loadAll(db: CatalogDatabase, repo: CatalogRepository, source: Source, series: MediaEntry?) {
        if (series == null || source.type == SourceType.STALKER) return
        try {
            val fetched = repo.episodes(source, series)
            if (fetched.isNotEmpty()) db.putMedia(fetched)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { }
    }

    private suspend fun loadStalkerSeason(db: CatalogDatabase, repo: CatalogRepository, source: Source, series: MediaEntry, season: StalkerSeason) {
        try {
            val entries = repo.stalkerEpisodePages(source, series, season) { page -> if (page.entries.isNotEmpty()) db.putMedia(page.entries) }
            if (entries.isNotEmpty()) db.putMedia(entries)
        } catch (c: CancellationException) { throw c } catch (_: Exception) { }
    }

    /** Seasons of the playing episode's series, oldest first. */
    suspend fun seasons(db: CatalogDatabase, source: Source, current: MediaEntry): List<SeasonRef> = withContext(Dispatchers.IO) {
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return@withContext emptyList()
        val repo = CatalogRepository(db)
        val series = db.mediaById(source.id, Kind.SERIES, current.parentId)
        val stalker = stalkerSeasons(repo, source, series)
        if (stalker.isNotEmpty()) return@withContext stalker.map {
            val n = SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number)
            SeasonRef(n, it.title.ifBlank { "Season $n" }, it)
        }
        loadAll(db, repo, source, series)
        positioned(db.episodesForSeries(source.id, current.parentId), current, emptyList())
            .map { it.season }.distinct().sorted().map { SeasonRef(it, "Season $it", null) }
    }

    /** Episodes of one season, in order. Stalker seasons are fetched on demand. */
    suspend fun episodes(db: CatalogDatabase, source: Source, current: MediaEntry, season: SeasonRef): List<Positioned> = withContext(Dispatchers.IO) {
        val repo = CatalogRepository(db)
        val series = db.mediaById(source.id, Kind.SERIES, current.parentId)
        val stalkerAll = if (season.stalker != null) stalkerSeasons(repo, source, series) else emptyList()
        if (season.stalker != null && series != null) loadStalkerSeason(db, repo, source, series, season.stalker)
        positioned(db.episodesForSeries(source.id, current.parentId), current, stalkerAll).filter { it.season == season.number }
    }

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

    fun nowNextText(pair: Pair<EpgProgram?, EpgProgram?>): String {
        val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        val (now, next) = pair
        return listOfNotNull(
            now?.let { "Now: ${it.title}  ${clock.format(java.util.Date(it.startMs))}–${clock.format(java.util.Date(it.endMs))}" },
            next?.let { "Next: ${it.title}  ${clock.format(java.util.Date(it.startMs))}" }
        ).joinToString("\n")
    }

    /**
     * Live channel by number: the user's own channel numbers first, then the
     * channel's position in the current category list (the same order as
     * channel up/down).
     */
    suspend fun channelByNumber(context: android.content.Context, db: CatalogDatabase, source: Source, categoryId: String?, number: Int): MediaEntry? = withContext(Dispatchers.IO) {
        if (number <= 0) return@withContext null
        val custom = runCatching {
            com.techgorb.iptv.nativeapp.data.ChannelCustomizations.numberedChannels(context, db, setOf(source.id))
                .firstOrNull { com.techgorb.iptv.nativeapp.data.ChannelCustomizations.number(context, it) == number }
        }.getOrNull()
        if (custom != null) return@withContext custom
        db.media(source.id, Kind.LIVE, categoryId?.takeIf { it.isNotBlank() }, null, limit = 1, offset = number - 1).firstOrNull()
    }
}
