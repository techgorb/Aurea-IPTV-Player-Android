package com.techgorb.iptv.nativeapp.data

import java.text.NumberFormat
import java.util.Locale

/**
 * One-line catalogue size for a source: "5,120 live · 41,872 movies · 3,105 series".
 *
 * M3U / Xtream: every title is indexed, so these are exact local counts.
 * Stalker (titles load per category, like TiviMate): movies/series come from the
 * portal's own totals — a dedicated Movies/Series module, or the VOD module when the
 * portal has a separate Series module — otherwise the sum of per-category totals from
 * the background category check ("~", categories can overlap). Until either exists
 * the line says "counting…" instead of showing a misleading partial number.
 */
object SourceCounts {
    fun summary(db: CatalogDatabase, source: Source): String = runCatching {
        val f = NumberFormat.getIntegerInstance(Locale.getDefault())
        val live = db.countBrowseTitles(source.id, Kind.LIVE)
        if (source.type != SourceType.STALKER) {
            return@runCatching "${f.format(live)} live · ${f.format(db.countBrowseTitles(source.id, Kind.MOVIE))} movies · " +
                "${f.format(db.countBrowseTitles(source.id, Kind.SERIES))} series"
        }
        val totals = db.providerVodTotals(source.id)
        val hasSeriesModule = db.rawVodDirectory(source.id).any {
            com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(it.id).first == "series"
        }
        val (movieEstimate, seriesEstimate) = db.categoryTotalSummary(source.id)
        val movies = totals.movie ?: totals.vod?.takeIf { hasSeriesModule && !totals.vodEstimated }
        val series = totals.series
        fun show(exact: Long?, estimate: Long) = when {
            exact != null && exact > 0 -> f.format(exact)
            estimate > 0 -> "~" + f.format(estimate)
            else -> "counting…"
        }
        "${f.format(live)} live · ${show(movies, movieEstimate)} movies · ${show(series, seriesEstimate)} series"
    }.getOrDefault("")
}
