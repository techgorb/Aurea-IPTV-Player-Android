package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.data.CatalogRepository
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.StalkerSeason
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A process-wide one-shot guard shared by the foreground player and background service. */
object AutoNextEpisodeGuard {
    private var attemptedKey: String? = null

    @Synchronized
    fun activate(sourceId: Long, itemUid: String) {
        val key = "$sourceId:$itemUid"
        if (attemptedKey == key) attemptedKey = null
    }

    @Synchronized
    fun claim(sourceId: Long, itemUid: String): Boolean {
        val key = "$sourceId:$itemUid"
        if (attemptedKey == key) return false
        attemptedKey = key
        return true
    }
}

/**
 * Resolves the next episode using provider identity and numeric season/episode
 * order. It checks all locally indexed seasons first, then expands the provider
 * catalogue where supported. No stream URL or episode ID is fabricated.
 */
object AutoNextEpisodeResolver {
    suspend fun findNext(
        database: CatalogDatabase,
        source: Source,
        current: MediaEntry
    ): MediaEntry? = withContext(Dispatchers.IO) {
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return@withContext null
        val series = database.mediaById(source.id, Kind.SERIES, current.parentId)
        val cached = database.episodesForSeries(source.id, current.parentId)
        val repository = CatalogRepository(database)

        val seasons: List<StalkerSeason> = if (source.type == SourceType.STALKER && series != null) {
            try {
                repository.stalkerSeasons(source, series)
                    .sortedBy { SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number) }
                    .take(100)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
        } else emptyList()

        val currentSeason = resolveSeason(current, seasons)
        val currentEpisode = SeasonEpisodeOrder.episodeNumberFromMetadata(
            current.name, current.subtitle, current.stalkerMeta
        )
        if (currentEpisode == Int.MAX_VALUE) return@withContext null

        // Never select a cached episode from a later season until the current
        // season's provider pages/catalogue have been loaded. A partial local
        // index can otherwise make S02E01 appear to be the next item while
        // S01E03 is still missing locally.
        when (source.type) {
            SourceType.XTREAM -> {
                if (series == null) return@withContext findCachedSameSeason(
                    cached, current, seasons, currentSeason, currentEpisode
                )
                try {
                    val fetched = repository.episodes(source, series)
                    if (!isCompleteSequenceSet(fetched, current, seasons, currentSeason, currentEpisode)) {
                        return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                    }
                    database.putMedia(fetched)
                    val complete = database.episodesForSeries(source.id, current.parentId)
                    return@withContext findAfterPosition(complete, current, seasons, currentSeason, currentEpisode)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // If the provider is unavailable, stay in the known current
                    // season only. Do not jump over unseen episodes to a later season.
                    return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                }
            }
            SourceType.M3U -> {
                if (series == null) return@withContext findCachedSameSeason(
                    cached, current, seasons, currentSeason, currentEpisode
                )
                val companion = runCatching {
                    XtreamM3uApiCapability.providerSource(database.applicationContext(), source)
                }.getOrNull()
                if (companion != null) {
                    try {
                        val fetched = repository.episodes(source, series)
                        if (!isCompleteSequenceSet(fetched, current, seasons, currentSeason, currentEpisode)) {
                            return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                        }
                        database.putMedia(fetched)
                        return@withContext findAfterPosition(
                            database.episodesForSeries(source.id, current.parentId), current,
                            seasons, currentSeason, currentEpisode
                        )
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                    }
                }
                // Plain M3U sources have no reliable all-season endpoint. Their
                // cached records may be previews, so auto-next remains within the
                // current season unless a provider-backed complete list exists.
                return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
            }
            SourceType.STALKER -> {
                if (series == null || seasons.isEmpty() || currentSeason == Int.MAX_VALUE) {
                    return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                }
                val currentSeasonIndex = seasons.indexOfFirst {
                    SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number) == currentSeason ||
                        runCatching { JSONObject(current.stalkerMeta).optString("season_id") == it.id }.getOrDefault(false)
                }
                if (currentSeasonIndex < 0) {
                    return@withContext findCachedSameSeason(cached, current, seasons, currentSeason, currentEpisode)
                }
                for ((index, season) in seasons.withIndex()) {
                    if (index < currentSeasonIndex) continue
                    val targetSeason = SeasonEpisodeOrder.seasonNumber(season.title, season.id, season.number)
                    val loaded = try {
                        val entries = repository.stalkerEpisodePages(source, series, season) { page ->
                            if (page.entries.isNotEmpty()) database.putMedia(page.entries)
                        }
                        if (entries.isNotEmpty()) database.putMedia(entries)
                        isCompleteStalkerSeason(entries, current, seasons, targetSeason, currentEpisode)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        false
                    }
                    if (!loaded) {
                        // A failed earlier season makes it unsafe to advance to a
                        // later season, because unseen episodes may still exist.
                        return@withContext if (index == currentSeasonIndex) {
                            findCachedSameSeason(
                                database.episodesForSeries(source.id, current.parentId), current,
                                seasons, currentSeason, currentEpisode
                            )
                        } else null
                    }
                    val allEpisodes = database.episodesForSeries(source.id, current.parentId)
                    val next = if (index == currentSeasonIndex) {
                        findCachedSameSeason(allEpisodes, current, seasons, currentSeason, currentEpisode, allowEpisodeGap = true)
                    } else {
                        firstEpisodeInSeason(allEpisodes, current, seasons, targetSeason)
                    }
                    if (next != null) return@withContext next
                }
                null
            }
        }
    }

    private fun isCompleteSequenceSet(
        fetched: List<MediaEntry>,
        current: MediaEntry,
        seasons: List<StalkerSeason>,
        currentSeason: Int,
        currentEpisode: Int
    ): Boolean {
        if (currentSeason == Int.MAX_VALUE || currentEpisode == Int.MAX_VALUE) return false
        val seriesRows = fetched.filter {
            it.sourceId == current.sourceId && it.kind == Kind.SERIES && it.parentId == current.parentId
        }
        if (seriesRows.isEmpty()) return false
        // Reject empty/partial/mismatched provider responses rather than treating
        // an old preview index as the complete episode order for cross-season play.
        if (seriesRows.any {
                resolveSeason(it, seasons) == Int.MAX_VALUE ||
                    SeasonEpisodeOrder.episodeNumberFromMetadata(it.name, it.subtitle, it.stalkerMeta) == Int.MAX_VALUE
            }) return false
        return seriesRows.any {
            resolveSeason(it, seasons) == currentSeason &&
                SeasonEpisodeOrder.episodeNumberFromMetadata(it.name, it.subtitle, it.stalkerMeta) == currentEpisode
        }
    }

    private fun isCompleteStalkerSeason(
        fetched: List<MediaEntry>,
        current: MediaEntry,
        seasons: List<StalkerSeason>,
        targetSeason: Int,
        currentEpisode: Int
    ): Boolean {
        val seasonRows = fetched.filter {
            it.sourceId == current.sourceId && it.kind == Kind.SERIES && it.parentId == current.parentId &&
                resolveSeason(it, seasons) == targetSeason
        }
        if (seasonRows.isEmpty()) return false
        if (seasonRows.any {
                SeasonEpisodeOrder.episodeNumberFromMetadata(it.name, it.subtitle, it.stalkerMeta) == Int.MAX_VALUE
            }) return false
        return seasonRows.any {
            SeasonEpisodeOrder.episodeNumberFromMetadata(it.name, it.subtitle, it.stalkerMeta) == currentEpisode
        }
    }

    private fun findAfterPosition(
        candidates: List<MediaEntry>,
        current: MediaEntry,
        seasons: List<StalkerSeason>,
        currentSeason: Int,
        currentEpisode: Int
    ): MediaEntry? {
        val positioned = candidates.asSequence()
            .filter { it.uid != current.uid && it.parentId == current.parentId }
            .mapNotNull { entry ->
                val season = resolveSeason(entry, seasons)
                    .takeIf { it != Int.MAX_VALUE }
                    ?: return@mapNotNull null
                val episode = SeasonEpisodeOrder.episodeNumberFromMetadata(
                    entry.name, entry.subtitle, entry.stalkerMeta
                )
                if (episode == Int.MAX_VALUE) null else Triple(entry, season, episode)
            }
            .toList()
        return SeasonEpisodeOrder.nextAfter(currentSeason, currentEpisode, positioned)
    }

    private fun findCachedSameSeason(
        candidates: List<MediaEntry>,
        current: MediaEntry,
        seasons: List<StalkerSeason>,
        currentSeason: Int,
        currentEpisode: Int,
        allowEpisodeGap: Boolean = false
    ): MediaEntry? {
        if (currentSeason == Int.MAX_VALUE) return null
        val positioned = candidates.asSequence()
            .filter { it.uid != current.uid && it.parentId == current.parentId }
            .mapNotNull { entry ->
                val season = resolveSeason(entry, seasons)
                    .takeIf { it != Int.MAX_VALUE } ?: return@mapNotNull null
                val episode = SeasonEpisodeOrder.episodeNumberFromMetadata(
                    entry.name, entry.subtitle, entry.stalkerMeta
                )
                if (season == currentSeason && episode > 0 && episode != Int.MAX_VALUE) {
                    Triple(entry, season, episode)
                } else null
            }.toList()
        return if (allowEpisodeGap) {
            SeasonEpisodeOrder.nextAfter(currentSeason, currentEpisode, positioned)
        } else {
            SeasonEpisodeOrder.nextConsecutiveAfter(currentSeason, currentEpisode, positioned)
        }
    }

    private fun firstEpisodeInSeason(
        candidates: List<MediaEntry>,
        current: MediaEntry,
        seasons: List<StalkerSeason>,
        targetSeason: Int
    ): MediaEntry? {
        val positioned = candidates.asSequence()
            .filter { it.uid != current.uid && it.parentId == current.parentId }
            .mapNotNull { entry ->
                val season = resolveSeason(entry, seasons)
                val episode = SeasonEpisodeOrder.episodeNumberFromMetadata(
                    entry.name, entry.subtitle, entry.stalkerMeta
                )
                if (season == targetSeason && episode != Int.MAX_VALUE) Triple(entry, season, episode) else null
            }.toList()
        return SeasonEpisodeOrder.firstInSeason(targetSeason, positioned)
    }

    internal fun resolveSeason(item: MediaEntry, seasons: List<StalkerSeason>): Int {
        if (seasons.isNotEmpty()) {
            val seasonId = runCatching { JSONObject(item.stalkerMeta).optString("season_id") }.getOrDefault("")
            if (seasonId.isNotBlank()) {
                seasons.firstOrNull { it.id == seasonId }?.let {
                    return SeasonEpisodeOrder.seasonNumber(it.title, it.id, it.number)
                }
            }
        }
        return SeasonEpisodeOrder.episodeSeasonNumber(
            item.name, item.subtitle, item.stalkerMeta, item.categoryId
        )
    }
}
