package com.techgorb.iptv.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WatchHistoryGroupingTest {
    private fun entry(id: String, kind: String, at: Long, parent: String = "", source: Long = 1L) =
        WatchHistory.Entry(source, id, kind, id, 60_000L, 1_000_000L, at, parentId = parent)

    @Test fun episodesOfOneSeriesCollapseToTheLatest() {
        val rows = listOf(
            entry("s1e1", "SERIES", 100, "show"),
            entry("s1e2", "SERIES", 300, "show"),
            entry("movie", "MOVIE", 200),
            entry("other-e1", "SERIES", 150, "other")
        )
        val result = WatchHistory.latestPerTitle(rows).map { it.id }
        assertEquals(listOf("s1e2", "movie", "other-e1"), result)
    }

    @Test fun sameSeriesIdOnDifferentSourcesStaysSeparate() {
        val rows = listOf(entry("e1", "SERIES", 100, "show", source = 1L), entry("e1", "SERIES", 90, "show", source = 2L))
        assertEquals(2, WatchHistory.latestPerTitle(rows).size)
    }

    @Test fun moviesAreNotGrouped() {
        val rows = listOf(entry("a", "MOVIE", 1), entry("b", "MOVIE", 2))
        assertEquals(listOf("b", "a"), WatchHistory.latestPerTitle(rows).map { it.id })
    }
}
