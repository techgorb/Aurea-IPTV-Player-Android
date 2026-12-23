package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.data.Episode
import com.techgorb.iptv.desktop.data.EpisodeList
import com.techgorb.iptv.desktop.data.JsonShelf
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.Portal
import com.techgorb.iptv.desktop.data.Tmdb
import com.techgorb.iptv.desktop.data.TmdbLists
import com.techgorb.iptv.desktop.data.TitleIndex
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** TMDB with a made-up server: the key, which film it is, and what of TMDB's lists the user's sources have. */
class TmdbTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = PretendTmdb()
    private lateinit var folder: DataFolder
    private lateinit var settings: FileSettings
    private lateinit var library: Library
    private lateinit var log: AppLog
    private lateinit var shelf: JsonShelf
    private lateinit var tmdb: Tmdb
    private lateinit var lists: TmdbLists
    private var source = Source(0, "Home", SourceType.XTREAM, "http://a.example", "u", "p")

    @Before fun open() {
        CorePlatform.install(DesktopCorePlatform)
        folder = DataFolder(temp.newFolder(), true); settings = FileSettings(folder.settings)
        library = Library(folder.database, FakeSecrets(), settings); log = AppLog(folder.logs, settings)
        source = library.save(source)
        shelf = JsonShelf(folder.titles); start()
    }
    private fun start() { tmdb = Tmdb(library, settings, shelf, log, server.address, server.images); lists = TmdbLists(tmdb, library, Portal(library, log), shelf, log) { false } }
    @After fun close() { library.close(); settings.close(); server.close(); (1L..4L).forEach(StalkerProvider::forget) }

    private fun title(id: Int, name: String, kind: Kind = Kind.MOVIE, meta: String = "") = MediaEntry(source.id, "$id", kind, "2", "Drama", name, stalkerMeta = meta)
    private fun add(vararg items: MediaEntry) { library.putPortalTitles(items.toList()) }
    private fun useKey() = assertNull(runBlocking { tmdb.useKey(PretendTmdb.KEY) })

    @Test fun keepsOnlyAKeyThatWorksAndNeverShowsIt() = runBlocking {
        assertFalse(tmdb.on)
        assertNull(tmdb.lookup(title(1, "Example Story")))
        assertEquals("TMDB doesn't accept this key.", tmdb.useKey("wrongwrongwrong")); assertFalse(tmdb.hasKey)
        useKey(); assertTrue(tmdb.on)
        // The long kind of key works too.
        assertNull(tmdb.useKey(" ${PretendTmdb.TOKEN} "))
        tmdb.lookup(title(1, "Example Story"))
        log.flush(); Thread.sleep(600) // settings are written a moment later
        val written = folder.settings.readText() + log.read() + folder.titles.listFiles()!!.joinToString { it.readText() }
        assertFalse(PretendTmdb.TOKEN in written); assertFalse(PretendTmdb.KEY in written)
        tmdb.on = false; assertNull(tmdb.lookup(title(1, "Example Story"))); assertTrue(tmdb.hasKey)
        tmdb.removeKey(); assertFalse(tmdb.hasKey)
    }

    @Test fun findsTheRightFilmOnceAndLetsTheUserPutItRight() = runBlocking<Unit> {
        useKey()
        val film = title(1, "EN | Example Story (2019) 4K")
        val found = tmdb.lookup(film)!!
        assertEquals(1L, found.tmdbId); assertEquals("2h 4m", found.runtime); assertEquals("Dee Rector", found.director)
        val asked = server.asked.size
        // Saved: nothing is asked again, also after a new start.
        shelf = JsonShelf(folder.titles); start()
        assertEquals(1L, tmdb.lookup(film)!!.tmdbId); assertEquals(asked, server.asked.size)
        // Something else with that name, and nothing at all.
        assertNull(tmdb.lookup(title(2, "Completely Unknown Thing")))
        val after = server.asked.size
        assertNull(tmdb.lookup(title(2, "Completely Unknown Thing"))); assertEquals(after, server.asked.size)
        // The user's choice wins and stays.
        assertEquals(listOf("Example Story", "Another Example Story"), tmdb.search("example story", Kind.MOVIE)!!.map { it.title })
        assertTrue(tmdb.choose(film, 2)); assertEquals(2L, tmdb.lookup(film)!!.tmdbId)
        shelf.tidy(0); shelf = JsonShelf(folder.titles); start(); assertEquals(2L, tmdb.saved(film)!!.tmdbId)
        val extras = tmdb.extras(found)!!
        assertEquals("trailer1234", extras.trailer); assertEquals(listOf("Mira Example", "Jon Sample"), extras.cast.map { it.name })
    }

    @Test fun aLostConnectionIsNotAnAnswer() = runBlocking<Unit> {
        useKey(); server.down = true
        assertNull(tmdb.lookup(title(1, "Example Story"))); assertNotNull(tmdb.problem)
        server.down = false
        assertEquals(1L, tmdb.lookup(title(1, "Example Story"))!!.tmdbId)
    }

    @Test fun findsTitlesInTheLibraryAsAndroidDoes() {
        add(title(1, "EN | The Matrix (1999) 4K"), title(2, "Zamana Diwana (1995)"), title(3, "Door (2004)"), title(4, "Thunivu", meta = """{"actors":"Ajith Kumar, Manju Warrier"}"""),
            title(5, "Dune (1984)"), title(6, "Dune (2021)"), title(7, "The Matrix", Kind.SERIES))
        val index = TitleIndex(library).apply { update() }
        fun find(name: String, year: String = "", person: String = "", kind: Kind = Kind.MOVIE) = index.find(kind, name, year, listOf(source.id), person)?.id
        assertEquals("1", find("The Matrix", "1999")); assertEquals("7", find("Matrix", kind = Kind.SERIES))
        assertEquals("2", find("Zamaana Deewana", "1995")); assertNull(find("Darr", "1993"))
        assertEquals("6", find("Dune", "2021")); assertEquals("5", find("Dune", "1984")); assertNull(find("Dune", "2000"))
        assertEquals("4", find("Thunivu", "2023", "Ajith Kumar")); assertNull(find("Thunivu", "2023", "Someone Else"))
        assertNull(index.find(Kind.MOVIE, "Dune", "2021", listOf(99L)))
        // What comes later is found as well, and a source that is gone isn't.
        add(title(8, "Arrival")); index.update(); assertEquals("8", find("Arrival", "2016"))
        library.remove(source.id); index.update(); assertNull(find("Arrival"))
    }

    @Test fun rowsOnHomeStayInTheirPlace() = runBlocking {
        useKey()
        add(*(1..6).map { title(100 + it, "Made-up Film $it with a rather long title") }.toTypedArray(), title(20, "Example Show", Kind.SERIES))
        server.lists["trending/movie/week"] = listOf(104, 102, 101, 150); server.lists["movie/top_rated"] = listOf(101, 102); server.lists["trending/tv/week"] = listOf(20)
        fun rows() = lists.rows(listOf(source.id)) { true }.associate { row -> row.title to row.items.map { it.id } }
        assertEquals(emptyMap<String, Any>(), rows())
        lists.refresh(listOf(source), "a")
        // Fewer than three isn't a row.
        assertEquals(mapOf("Trending movies this week" to listOf("104", "102", "101")), rows())
        val asked = server.asked.size
        lists.refresh(listOf(source), "a"); assertEquals(asked, server.asked.size)
        // Another order and a new title on the same day: only the new title comes, at the end.
        server.lists["trending/movie/week"] = listOf(103, 101, 102, 104)
        lists.refresh(listOf(source), "b"); assertEquals(listOf("104", "102", "101", "103"), rows().values.single())
        assertEquals(listOf("104", "102", "103"), lists.rows(listOf(source.id)) { it.id != "101" }.single().items.map { it.id })
        assertEquals(0, lists.rows(listOf(99L)) { true }.size)
        tmdb.on = false; assertEquals(emptyMap<String, Any>(), rows())
    }

    @Test fun picksFromWhatYouWatched() = runBlocking {
        useKey()
        val films = (1..6).map { title(100 + it, "Made-up Film $it with a rather long title") }.toTypedArray()
        val seen = title(1, "Example Story"); add(*films, seen)
        val memory = com.techgorb.iptv.desktop.data.WatchMemory(com.techgorb.iptv.desktop.platform.FileSettings(java.io.File(temp.root, "memory.json")))
        fun rows() = lists.picks(listOf(source.id)) { true }.associate { row -> row.title to row.items.map { it.id }.toSet() }
        lists.refreshPicks(listOf(source), "a", memory); assertEquals(emptyMap<String, Any>(), rows())
        memory.save(seen, 600_000, 6_000_000); memory.setWatched(films[1], true)
        lists.refreshPicks(listOf(source), "a", memory)
        // Neither the film itself nor one that was watched.
        assertEquals(mapOf("Because you watched Example Story" to setOf("101", "103", "104", "105", "106")), rows())
        val asked = server.asked.size
        lists.refreshPicks(listOf(source), "a", memory); assertEquals(asked, server.asked.size)
    }

    @Test fun asksAPortalForWhatIsNotHereYet() = PretendPortal().use { portal -> runBlocking {
        useKey()
        val box = library.save(Source(0, "Box", SourceType.STALKER, portal.address, mac = PretendPortal.MAC))
        val wanted = listOf(Tmdb.ListItem(1, "movie", "Portal Movie 3", "", ""), Tmdb.ListItem(2, "movie", "Not There At All", "", ""))
        val found = lists.find(wanted, listOf(box), 10, 10, waiting = true, allowed = { true })
        assertEquals(listOf("Portal Movie 3"), found.map { it.second.name })
        // What it doesn't have isn't asked for again.
        log.flush(); val searches = Regex("PROVIDER_SEARCH").findAll(log.read()).count()
        lists.find(wanted, listOf(box), 10, 10, waiting = true, allowed = { true })
        log.flush(); assertEquals(searches, Regex("PROVIDER_SEARCH").findAll(log.read()).count())
        library.remove(box.id)
    } }

    @Test fun givesNumberedEpisodesTheirNames() = runBlocking {
        useKey()
        val show = title(20, "Example Show", Kind.SERIES)
        fun list(count: Int, name: (Int) -> String) = EpisodeList((1..count).map { Episode(MediaEntry(source.id, "e$it", Kind.SERIES, "", "", name(it), parentId = "20"), 1, it) }, true)
        val short = lists.episodes(show, list(12) { "Example Show - S01E%02d".format(it) })
        assertEquals("The Chapter of 3", short["e3"]!!.name); assertEquals("", short["e12"]!!.name); assertTrue(short["e12"]!!.overview.isNotEmpty())
        // A name of its own stays.
        assertEquals("", lists.episodes(show, list(12) { "The Beginning" })["e1"]!!.name)
        // One long list of all 24 goes on in season 2; one with a hole in it doesn't.
        assertEquals("The Chapter of 1", lists.episodes(show, list(24) { "Episode $it" })["e13"]!!.name)
        assertNull(lists.episodes(show, list(20) { "Episode $it" })["e13"])
    }
}
