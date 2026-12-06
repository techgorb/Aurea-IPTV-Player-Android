package com.techgorb.iptv.nativeapp.ui

fun main() {
    check(SeasonEpisodeOrder.episodeSeasonNumber("S01E02", "", "") == 1)
    check(SeasonEpisodeOrder.episodeNumber("S01E02", "", "", "ep:2") == 2)
    check(SeasonEpisodeOrder.episodeSeasonNumber("Episode 3", "Season 1 · Episode 3", "") == 1)
    check(SeasonEpisodeOrder.episodeNumber("Episode 3", "Season 1 · Episode 3", "", "id:3") == 3)
    check(SeasonEpisodeOrder.episodeNumberFromMetadata("Episode 3", "Season 1 · Episode 3", "") == 3)
    check(SeasonEpisodeOrder.episodeNumberFromMetadata("Untitled", "", "") == Int.MAX_VALUE) {
        "auto-next must not infer order from an arbitrary numeric stream ID"
    }
    check(SeasonEpisodeOrder.seasonNumber("Season 2", "58721", 2) == 2) {
        "provider season database IDs must not be mistaken for season ordinals"
    }
    check(SeasonEpisodeOrder.seasonNumber("Specials", "specials-1", 0) == Int.MAX_VALUE) {
        "unknown season order must remain unknown rather than be guessed"
    }
    check(SeasonEpisodeOrder.episodeSeasonNumber("Finale", "", "{\"season_number\":2,\"episode_number\":1}") == 2)
    check(SeasonEpisodeOrder.isAfter(1, 10, 2, 1)) { "S01E10 must advance to S02E01" }
    check(SeasonEpisodeOrder.isAfter(2, 9, 3, 1)) { "S02E09 must advance to S03E01" }
    check(!SeasonEpisodeOrder.isAfter(2, 9, 2, 9)) { "the same episode is not a next episode" }
    check(!SeasonEpisodeOrder.isAfter(2, 9, 2, 8)) { "earlier episode in the same season is not next" }
    check(SeasonEpisodeOrder.compare(1, 10, 2, 1) < 0) { "season order must outrank a reset episode number" }
    check(SeasonEpisodeOrder.compare(2, 1, 2, 2) < 0)
    val incompleteCache = listOf(
        Triple("S02E01", 2, 1),
        Triple("S01E03", 1, 3),
        Triple("S01E10", 1, 10)
    )
    check(SeasonEpisodeOrder.nextAfter(1, 2, incompleteCache) == "S01E03") {
        "an already-indexed later season must not leapfrog remaining current-season episodes"
    }
    check(SeasonEpisodeOrder.nextAfter(1, 10, incompleteCache) == "S02E01") {
        "after the current season is exhausted, the next season must start at its first episode"
    }
    check(SeasonEpisodeOrder.firstInSeason(2, incompleteCache) == "S02E01")
    val partialSeasonWithGap = listOf(Triple("S01E03", 1, 3), Triple("S02E01", 2, 1))
    check(SeasonEpisodeOrder.nextConsecutiveAfter(1, 1, partialSeasonWithGap) == null) {
        "cached-only fallback must not skip an unindexed episode within the season"
    }
    check(SeasonEpisodeOrder.nextConsecutiveAfter(1, 2, incompleteCache) == "S01E03")
    println("PASS: season/episode parsing, numeric order and safe cross-season selection (20 assertions)")
}
