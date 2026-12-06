package com.techgorb.iptv.nativeapp.data

import java.text.NumberFormat
import java.util.Locale

/** Count labels keep provider totals, category memberships and locally indexed
 * source/module identity records separate. A module-scoped provider ID is kept
 * distinct across modules to preserve the correct route for playback; local row
 * counts are not claimed as semantic cross-module deduplication.
 */
object CatalogCountPresentation {
    data class CountLine(val value:String, val detail:String)
    data class ProviderCounts(
        val vod:Long?=null, val series:Long?=null, val vodEstimated:Boolean=false,
        val seriesEstimated:Boolean=false, val movie:Long?=null, val movieEstimated:Boolean=false
    )

    fun forKind(
        sourceType:SourceType,
        kind:Kind,
        indexedTitles:Long,
        provider:ProviderCounts?,
        categoryEstimates:Pair<Long,Long>
    ):CountLine {
        val format=NumberFormat.getIntegerInstance(Locale.getDefault())
        fun n(value:Long)=format.format(value.coerceAtLeast(0L))
        if(kind==Kind.LIVE) return CountLine(n(indexedTitles), "Distinct channels indexed locally")
        require(kind==Kind.MOVIE || kind==Kind.SERIES)
        if(sourceType!=SourceType.STALKER) {
            return CountLine(n(indexedTitles), "Distinct titles in the local library")
        }

        val dedicated=provider?.let { totals ->
            if(kind==Kind.MOVIE) totals.movie?.takeIf { !totals.movieEstimated }
            else totals.series?.takeIf { !totals.seriesEstimated }
        }
        if(dedicated!=null) return CountLine(n(dedicated), "Provider-reported ${kind.name.lowercase()} module total · ${n(indexedTitles)} local records indexed")

        val estimate=if(kind==Kind.MOVIE) categoryEstimates.first else categoryEstimates.second
        val moduleEstimate=provider?.let { totals ->
            if(kind==Kind.MOVIE) totals.movie?.takeIf { totals.movieEstimated }
            else totals.series?.takeIf { totals.seriesEstimated }
        }
        val selected=estimate.takeIf {it>0L} ?: moduleEstimate
        if(selected!=null && selected>0L) {
            return CountLine("~${n(selected)}", "Estimated category memberships · ${n(indexedTitles)} local catalogue records indexed; categories may overlap")
        }
        return CountLine(n(indexedTitles), "${n(indexedTitles)} local catalogue records indexed · provider total not yet established")
    }

    fun combinedVod(provider:ProviderCounts?):CountLine? {
        val total=provider?.vod ?: return null
        val format=NumberFormat.getIntegerInstance(Locale.getDefault())
        val detail=if(provider.vodEstimated)
            "Estimated sum of VOD category memberships · overlap is possible"
        else "Provider-reported mixed VOD module total · may include Movies and Series"
        return CountLine(format.format(total),detail)
    }
}
