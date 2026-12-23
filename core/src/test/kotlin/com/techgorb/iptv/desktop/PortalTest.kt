package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.data.*
import com.techgorb.iptv.desktop.platform.*
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

/** A Stalker portal from adding it to playing: what is loaded when, long series, and links that work once. */
class PortalTest {
    @get:Rule val temp = TemporaryFolder()
    private val secrets = object : SecretStore {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(stored: String) = stored.reversed()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var folder: DataFolder
    private lateinit var settings: FileSettings
    private lateinit var library: Library
    private lateinit var manager: SourceManager
    private lateinit var log: AppLog
    private lateinit var links: PlayLinks
    private lateinit var episodes: Episodes

    @Before fun open() {
        CorePlatform.install(DesktopCorePlatform)
        folder = DataFolder(temp.newFolder(), true); settings = FileSettings(folder.settings)
        library = Library(folder.database, secrets, settings); log = AppLog(folder.logs, settings).also { it.sources = library::sources }
        manager = SourceManager(library, settings, log, folder, scope, warmUp = false); links = PlayLinks(settings); episodes = Episodes(library, links)
        runBlocking { manager.open() }
    }
    @After fun close() { scope.cancel(); library.close(); settings.close(); (1L..4L).forEach(StalkerProvider::forget) }

    private fun done(id: Long) = runBlocking { withTimeout(20_000) { manager.sources.first { l -> l!!.any { it.source.id == id && it.progress == null } }!!.first { it.source.id == id } } }
    private fun add(portal: PretendPortal, mac: String = "001a79000001"): SourceState {
        val form = SourceForm(type = SourceType.STALKER, name = "Box", address = portal.address, mac = mac)
        return done(runBlocking { manager.save((form.check() as SourceForm.Ready).source) })
    }
    private fun all(source: Source, kind: Kind, category: String?) = runBlocking {
        var turns = 0
        while (manager.portal.more(source, kind, category ?: Portal.ALL)) check(++turns < 20)
        library.titles(source.id, kind, category, 1000, asLoaded = true).map { it.name }
    }

    @Test fun checksTheForm() {
        val form = SourceForm(type = SourceType.STALKER, address = "http://portal.example/c/")
        assertTrue(form.check() is SourceForm.Problem); assertTrue(form.copy(mac = "00:1A:79:12").check() is SourceForm.Problem)
        for (mac in listOf("00:1a:79:12:34:56", " 00-1A-79-12-34-56 ", "001a79123456", "001a.7912.3456")) assertEquals("00:1A:79:12:34:56", (form.copy(mac = mac).check() as SourceForm.Ready).source.mac)
        assertNotNull(SourceForm.normalMac(SourceForm.newMac()))
    }

    @Test fun loadsCategoriesFirstAndTitlesWhileScrolling() = PretendPortal().use { portal ->
        val state = add(portal); val source = state.source
        assertEquals(state.error, listOf(null, 12, 30, 2), listOf(state.error, state.live, state.movies, state.series))
        assertEquals(listOf("Portal News" to 6, "Portal Sports" to 6), library.categories(source.id, Kind.LIVE).map { it.first.name to it.second })
        assertEquals(listOf("Portal Films", "Portal Classics"), library.portalCategories(source.id, Kind.MOVIE).map { it.first.name })
        assertEquals(emptyList<MediaEntry>(), library.titles(source.id, Kind.MOVIE))
        val films = library.portalCategories(source.id, Kind.MOVIE).first().first.id
        portal.asked.clear()
        assertTrue(runBlocking { manager.portal.more(source, Kind.MOVIE, films) })
        assertEquals((1..14).map { "Portal Movie $it" }, library.titles(source.id, Kind.MOVIE, films, asLoaded = true).map { it.name })
        assertEquals(28, library.portalCategories(source.id, Kind.MOVIE).first().second)
        assertEquals((1..28).map { "Portal Movie $it" }, all(source, Kind.MOVIE, films))
        assertEquals((1..30).map { "Portal Movie $it" }, all(source, Kind.MOVIE, null))
        assertEquals(listOf("Long Daily Show", "Short Portal Show"), all(source, Kind.SERIES, null))
        assertTrue(portal.asked.none { it["action"] == "create_link" })
        // A refresh keeps what was seen and reads the pages again.
        manager.refresh(source.id); done(source.id)
        assertEquals(30, library.titles(source.id, Kind.MOVIE).size)
        assertEquals((1..30).map { "Portal Movie $it" }, all(source, Kind.MOVIE, null))
        log.flush()
        assertFalse("1A:79" in log.read() || portal.address in log.read())
    }

    @Test fun sortsAPortalWithoutASeriesPart() = PretendPortal(mixed = true).use { portal ->
        val source = add(portal).also { assertNull(it.error); assertTrue(it.has(Kind.SERIES)) }.source
        assertEquals(listOf("Portal Films", "Portal Classics"), library.portalCategories(source.id, Kind.MOVIE).map { it.first.name })
        assertEquals(listOf("Portal Daily Shows"), library.portalCategories(source.id, Kind.SERIES).map { it.first.name })
        assertEquals((1..28).map { "Portal Movie $it" }, all(source, Kind.MOVIE, library.portalCategories(source.id, Kind.MOVIE).first().first.id))
        assertEquals(2, all(source, Kind.SERIES, null).size)
        val list = runBlocking { episodes.refresh(source, library.show(source.id, "7002")!!) }!!
        assertEquals(14, list.episodes.size)
    }

    @Test fun aRefusedBoxAndABrokenPart() = PretendPortal().use { portal ->
        val refused = add(portal, "00:1A:79:00:00:02").error!!
        assertTrue(refused, refused.startsWith("The portal was found, but it doesn't accept this MAC"))
        portal.closed = true
        val closed = add(portal).error!!
        assertTrue(closed, closed.startsWith("The server refused the connection"))
        portal.closed = false
        log.flush()
        log.read().let { assertTrue(it, "typed:/server/load.php=200/token profile=200/refused" in it && "typed:/portal.php=403/empty" in it); assertFalse("1A:79" in it || "127.0.0.1" in it) }
        val source = add(portal).source
        portal.broken += listOf("itv/get_all_channels", "itv/get_ordered_list")
        manager.refresh(source.id)
        done(source.id).let { assertEquals(listOf(null, 12, 30), listOf(it.error, it.live, it.movies)) }
        portal.broken.clear()
        portal.broken += "vod/get_ordered_list"
        manager.refresh(source.id); done(source.id)
        assertThrows(Exception::class.java) { runBlocking { manager.portal.more(source, Kind.MOVIE, Portal.ALL) } }
        portal.broken.clear()
        assertTrue(runBlocking { manager.portal.more(source, Kind.MOVIE, Portal.ALL) })
    }

    @Test fun searchesThePortalAndCountsTheCategories() = PretendPortal().use { portal ->
        val source = add(portal).source
        assertEquals(listOf("Portal Movie 27"), runBlocking { manager.portal.search(source, Kind.MOVIE, "movie 27") }.map { it.name })
        assertEquals(listOf("Long Daily Show"), runBlocking { manager.portal.search(source, Kind.SERIES, "daily") }.map { it.name })
        // The search itself gives only the number of a category.
        fun category() = library.titles(source.id, Kind.MOVIE, search = "27 portal").single().categoryName
        assertEquals("Portal Films", category()); assertEquals("Portal Films", runBlocking { manager.portal.search(source, Kind.MOVIE, "movie 27") }.single().categoryName)
        val film = library.titles(source.id, Kind.MOVIE, search = "27 portal").single()
        assertEquals("", library.withCategoryNames(listOf(film.copy(categoryId = "vod::93", categoryName = "Group 93"))).single().categoryName)
        java.sql.DriverManager.getConnection("jdbc:sqlite:${folder.database.path}").use { it.createStatement().use { s -> s.executeUpdate("UPDATE media SET category_name='Group 10' WHERE uid='${film.uid}'") } }
        assertEquals("Group 10", category()); library.repairCategoryNames(source.id); assertEquals("Portal Films", category())
        assertEquals(listOf("Portal Movie 27"), library.titles(source.id, Kind.MOVIE, search = "27 portal").map { it.name })
        runBlocking { manager.portal.warmUp(source) }
        assertEquals(listOf(28, 2), library.portalCategories(source.id, Kind.MOVIE).map { it.second })
    }

    @Test fun countsLikeThePortalMeansIt() {
        // 400 movies on 29 pages: more than a page and than the categories, so it looks like a number of titles.
        PretendPortal().use { portal ->
            portal.films = 400; portal.countsPages = true
            val state = add(portal)
            assertEquals(listOf(400, 2), listOf(state.movies, state.series)); assertEquals("400", state.words(Kind.MOVIE))
            runBlocking { manager.portal.warmUp(state.source) }
            assertEquals(28, library.portalCategories(state.source.id, Kind.MOVIE).first().second)
        }
        PretendPortal().use { portal ->
            portal.films = 400
            assertEquals(400, add(portal).movies)
            // No total: nothing is claimed until the categories were counted.
            portal.noTotal = true
            val state = add(portal)
            assertEquals("counting…", state.words(Kind.MOVIE)); assertTrue(state.has(Kind.MOVIE))
            runBlocking { assertTrue(manager.portal.warmUp(state.source)) }
            manager.sources.value!!.let { assertEquals(400, library.portalEstimate(state.source.id, Kind.MOVIE)) }
            portal.broken += "vod/get_ordered_list"
            manager.refresh(state.source.id); done(state.source.id)
            assertFalse(runBlocking { manager.portal.warmUp(state.source) })
        }
    }

    @Test fun ordersTheEpisodes() {
        fun episode(uid: String, number: Int) = Episode(MediaEntry(1, uid, Kind.SERIES, "", "", uid), 1, number)
        val list = EpisodeList(listOf(episode("a", 1), episode("b", 2), episode("c", 3), episode("x", 0)), true)
        assertEquals(listOf("a", "b", "c", "x"), list.of(1, false).map { it.entry.name }); assertEquals(listOf("c", "b", "a", "x"), list.of(1, true).map { it.entry.name })
    }

    @Test fun aVeryLongSeries() = PretendPortal().use { portal ->
        val source = add(portal).source
        all(source, Kind.SERIES, null)
        portal.delay = 60
        val show = library.show(source.id, "7001")!!
        val parts = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val started = System.nanoTime()
        val list = runBlocking { episodes.refresh(source, show) { parts += it.episodes.size; assertEquals((1..1330).toList(), it.slots.getValue(1).map { s -> s.number }) } }!!
        println("1,330 episodes after ${(System.nanoTime() - started) / 1_000_000} ms, first shown: ${parts.firstOrNull()}")
        assertTrue(list.complete); assertEquals((1..1330).toList(), list.episodes.map { it.number }); assertEquals(listOf(1), list.seasons)
        assertTrue("$parts", parts.first() < 200)
        assertEquals(1330, runBlocking { episodes.saved(source, show) }.episodes.size)
        // The part someone scrolled to comes before the rest.
        PretendPortal().use { other ->
            val slow = add(other).source; all(slow, Kind.SERIES, null); other.delay = 60; other.asked.clear()
            runBlocking { episodes.refresh(slow, library.show(slow.id, "7001")!!, wanted = { listOf(80, 81) }) }
            val order = other.asked.filter { it["season_id"] == "7001:1" }.map { it["p"] }
            assertTrue("$order", order.take(7).containsAll(listOf("80", "81")))
        }
        // Opened again: one page is enough to see that nothing changed, and a new episode is noticed.
        StalkerProvider.forget(source.id); portal.asked.clear()
        assertNull(runBlocking { episodes.refresh(source, show) })
        assertTrue("${portal.asked.size}", portal.asked.size < 8)
        StalkerProvider.forget(source.id); portal.episodes = 1331; portal.delay = 0
        assertEquals(1331, runBlocking { episodes.refresh(source, show) }!!.episodes.size)
    }

    @Test fun seasonsAndTheNextEpisode() = PretendPortal().use { portal ->
        val source = add(portal).source
        all(source, Kind.SERIES, null)
        val show = library.show(source.id, "7002")!!
        val list = runBlocking { episodes.refresh(source, show) }!!
        assertEquals(listOf(1, 2), list.seasons)
        val last = list.episodes.last { it.season == 1 }
        assertEquals(2 to 1, runBlocking { episodes.around(source, last.entry) }.next(last.entry.uid)!!.let { it.season to it.number })
        // Links are made when something plays, each time a new one; an old session signs in again by itself.
        val first = runBlocking { links.find(source, last.entry) }.single()
        assertTrue(first.headers.getValue("User-Agent").contains("MAG200")); assertNull(first.headers["Cookie"]); assertNull(first.headers["Authorization"])
        portal.token = "TOKEN2"
        assertNotEquals(first.url, runBlocking { links.find(source, last.entry) }.single().url)
        assertTrue(runBlocking { links.find(source, library.titles(source.id, Kind.LIVE).first(), refresh = true) }.single().url.endsWith(".ts"))
    }
}
