package com.techgorb.iptv.nativeapp.ui

fun main() {
    for(screen in listOf(800f,960f,1280f,1920f)) {
        val rail=if(screen<850)54 else 62
        val card=PosterSizing.widthForScreen(screen,rail)
        val art=PosterSizing.artHeightDp(card)
        check(art.toFloat() / (card-PosterSizing.POSTER_INSET_DP) in 1.49f..1.51f)
        check(card in PosterSizing.MIN_CARD_WIDTH_DP..PosterSizing.MAX_CARD_WIDTH_DP)
        val full=(screen-rail-30f).toInt()
        val open=full-190
        val wide=PosterSizing.columnsForViewport(full,card)
        val narrow=PosterSizing.columnsForViewport(open,card)
        check(narrow < wide) {"Category pane did not reduce the visible column count"}
        check(PosterSizing.widthForScreen(screen,rail)==card) {"Poster geometry changed with pane"}
        println("$screen dp: fixed poster ${card}x${PosterSizing.cardHeightDp(card)}, art ${card-10}x$art, $wide columns closed, $narrow open")
    }
}
