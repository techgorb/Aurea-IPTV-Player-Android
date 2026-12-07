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
 * the line shows the portal's single VOD total ("movies & series") or, with nothing
 * at all yet, "counting…" instead of a misleading partial number.
 */
object SourceCounts {
    const val COUNTING = "counting…"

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
            else -> COUNTING
        }
        val vod = totals.vod?.takeIf { it > 0 }
        if (vod != null && (movies ?: 0) <= 0 && movieEstimate <= 0 && (series ?: 0) <= 0 && seriesEstimate <= 0) {
            // The portal gave one VOD total and the Movies/Series split isn't known yet:
            // show that number now rather than "counting…".
            return@runCatching "${f.format(live)} live · ${if (totals.vodEstimated) "~" else ""}${f.format(vod)} movies & series"
        }
        "${f.format(live)} live · ${show(movies, movieEstimate)} movies · ${show(series, seriesEstimate)} series"
    }.getOrDefault("")
}
