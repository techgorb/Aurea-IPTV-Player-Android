package com.techgorb.iptv.nativeapp.data

import com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder

/**
 * What to search OpenSubtitles for. A movie uses its cleaned title and year. An episode
 * uses its SERIES name (episode rows are often just "Episode 3") plus its season and
 * episode numbers, from the provider's metadata or the S01E03 / "Season 1" labels.
 */
object SubtitleSearchHint {
    data class Hint(val query: String, val season: Int?, val episode: Int?, val year: Int?) {
        val isEpisode: Boolean get() = season != null || episode != null
    }

    fun forItem(db: CatalogDatabase?, item: MediaEntry): Hint {
        val own = OpenSubtitlesClient.suggestedQuery(item.name)
        if (item.kind != Kind.SERIES) return Hint(own.first, null, null, own.second)
        val series = if (item.parentId.isBlank() || db == null) null
            else runCatching { db.mediaById(item.sourceId, Kind.SERIES, item.parentId) }.getOrNull()
        val seriesQuery = series?.name?.let { OpenSubtitlesClient.suggestedQuery(it) }
        val season = SeasonEpisodeOrder.episodeSeasonNumber(item.name, item.subtitle, item.stalkerMeta, item.categoryId)
            .takeIf { it in 1..999 }
        val episode = SeasonEpisodeOrder.episodeNumberFromMetadata(item.name, item.subtitle, item.stalkerMeta)
            .takeIf { it in 1..9999 }
        return Hint(
            query = seriesQuery?.first?.takeIf { it.isNotBlank() } ?: own.first,
            season = season, // never guessed: a missing season stays empty
            episode = episode,
            // The series' year (when its name carries one) narrows the match.
            year = seriesQuery?.second
        )
    }
}
