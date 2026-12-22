package com.techgorb.iptv.nativeapp.data

import org.junit.Assert.*
import org.junit.Test

class TitleCleanerTest {
    @Test fun removesQualityTagsAndBrackets() {
        val parsed = TitleCleaner.parse("4K-IN | Example Story (2011) [Hindi] 1080p")
        assertEquals("example story", parsed.title)
        assertEquals("2011", parsed.year)
    }

    @Test fun removesSeasonAndEpisode() {
        assertEquals("example show", TitleCleaner.parse("Example Show S01E02").title)
        assertEquals("example show", TitleCleaner.parse("Example Show Season 2").title)
    }

    @Test fun keepsTitlesThatAreAYear() = assertEquals("1917", TitleCleaner.parse("1917").title)

    @Test fun tellsSequelsApart() {
        val second = TitleCleaner.parse("Example Film Part 2 of 2").numbers
        assertEquals(setOf(2), second)
        assertTrue(TitleCleaner.numberConflict(second, "Example Film Part 1"))
        assertTrue(TitleCleaner.numberConflict(second, "Example Film"))
        assertFalse(TitleCleaner.numberConflict(second, "Example Film II"))
    }

    @Test fun learnsAProvidersOwnLabels() {
        var reads = 0
        val words = ('a'..'z').flatMap { a -> listOf("$a${a}lo", "$a${a}mu") }
        val store = object : CatalogStore {
            override fun mediaNames(sourceId: Long, kind: Kind, limit: Int) = words.map { "ZZTV $it film night" }.also { reads++ }
            override fun liveChannels(sourceId: Long, limit: Int, offset: Int) = emptyList<MediaEntry>()
            override fun replaceEpgFeed(sourceId: Long, entries: List<EpgProgram>) = Unit
        }
        val labels = TitleCleaner.labelsFor(store, 99, Kind.MOVIE)
        assertTrue("zztv" in labels)
        assertEquals(labels, TitleCleaner.labelsFor(store, 99, Kind.MOVIE))
        assertEquals("The list is read once, then remembered", 1, reads)
        assertEquals("example story", TitleCleaner.parse("ZZTV Example Story", setOf("zztv")).title)
    }
}
