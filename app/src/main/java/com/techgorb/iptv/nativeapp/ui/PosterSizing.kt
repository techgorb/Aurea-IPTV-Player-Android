package com.techgorb.iptv.nativeapp.ui

/** TV poster geometry is independent of which side pane is open.
 * A narrow viewport clips/shows fewer cards; it must never scale their art.
 * Kept free of Android dependencies so sizing is testable without the SDK.
 */
object PosterSizing {
    const val POSTER_INSET_DP = 10
    const val TITLE_AREA_DP = 42
    const val OUTER_VERTICAL_PADDING_DP = 8
    const val MIN_CARD_WIDTH_DP = 96
    const val MAX_CARD_WIDTH_DP = 140

    /** Fit approximately seven cards in the collapsed-navigation viewport. */
    fun widthForScreen(screenWidthDp:Float, collapsedRailWidthDp:Int):Int =
        ((screenWidthDp - collapsedRailWidthDp - 30f)/7f).toInt()
            .coerceIn(MIN_CARD_WIDTH_DP,MAX_CARD_WIDTH_DP)

    // Portrait 2:3 artwork everywhere; independent of category-pane state.
    const val POSTER_ASPECT_WIDTH = 2
    const val POSTER_ASPECT_HEIGHT = 3
    fun artHeightDp(cardWidthDp:Int):Int =
        ((cardWidthDp - POSTER_INSET_DP) * POSTER_ASPECT_HEIGHT) / POSTER_ASPECT_WIDTH

    fun cardHeightDp(cardWidthDp:Int):Int =
        artHeightDp(cardWidthDp) + TITLE_AREA_DP + OUTER_VERTICAL_PADDING_DP

    /** Span count changes only when the viewport itself changes. Poster width stays fixed. */
    fun columnsForViewport(viewportWidthDp:Int,cardWidthDp:Int):Int =
        (viewportWidthDp / cardWidthDp.coerceAtLeast(1)).coerceIn(1,12)
}
