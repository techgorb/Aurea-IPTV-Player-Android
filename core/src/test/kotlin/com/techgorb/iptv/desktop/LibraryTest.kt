package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.SourceForm
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.data.SourceState
import com.techgorb.iptv.desktop.data.TitleSort
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.platform.FolderSecretStore
import com.techgorb.iptv.desktop.platform.LibraryFile
import com.techgorb.iptv.desktop.platform.LibraryProblem
import com.techgorb.iptv.nativeapp.TestServer
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Not real encryption: shows what goes through the secret store, and what an unreadable one does. */
class FakeSecrets(var readable: Boolean = true) : SecretStore {
    override fun encrypt(plain: String) = if (plain.isEmpty()) "" else "sealed:" + plain.reversed()
    override fun decrypt(stored: String): String {
        check(readable || stored.isEmpty())
        return stored.removePrefix("sealed:").reversed()
    }
}

class LibraryTest {
    @get:Rule val temp = TemporaryFolder()
    private val secrets = FakeSecrets()
    private val folder by lazy { DataFolder(temp.root, true) }
    private val library by lazy { Library(folder.database, secrets, settings) }
    private val settings by lazy { FileSettings(folder.settings) }
    private val log by lazy { AppLog(folder.logs, settings).apply { sources = library::sources } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manager by lazy { SourceManager(library, settings, log, folder, scope) }
    private val replies = ConcurrentHashMap<String, String>()
    private val server = TestServer { action, _ -> replies[action.ifEmpty { "login" }]?.let { 200 to it.toByteArray() } ?: (404 to ByteArray(0)) }

    @Before fun open() = runBlocking { manager.open() }
    @After fun close() { scope.cancel(); server.close(); library.close(); settings.close() }

    private fun fillServer() {
        replies["login"] = """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
        replies["get_live_categories"] = """[{"category_id":"1","category_name":"News"},{"category_id":"9","category_name":"Empty"}]"""
        replies["get_vod_categories"] = """[{"category_id":"2","category_name":"Drama"}]"""
        replies["get_series_categories"] = """[{"category_id":"3","category_name":"Shows"}]"""
        replies["get_live_streams"] = """[{"stream_id":2,"name":"example Sport","category_id":"1"},{"stream_id":1,"name":"Example News","category_id":"1"}]"""
        replies["get_vod_streams"] = """[{"stream_id":10,"name":"Example Story","category_id":"2","container_extension":"mkv"}]"""
        replies["get_series"] = """[{"series_id":20,"name":"Example Show","category_id":"3"}]"""
    }
    private fun done(id: Long): SourceState = runBlocking {
        withTimeout(20_000) { manager.sources.first { list -> list!!.any { it.source.id == id && it.progress == null } }!!.first { it.source.id == id } }
    }
    private fun add(form: SourceForm): SourceState = done(runBlocking { manager.save((form.check() as SourceForm.Ready).source) })
    private val xtream get() = SourceForm(type = SourceType.XTREAM, name = "Home", address = server.url, username = "user-1", password = "pass-1")

    @Test fun saysWhyTheLibraryDoesNotOpenAndStartsEmpty() {
        val other = DataFolder(temp.newFolder(), true)
        other.database.writeText("this is not a library ".repeat(500))
        settings.put("source.1.enabled", false)
        val error = assertThrows(Throwable::class.java) { Library(other.database, secrets, settings) }
        LibraryProblem.of(error, other).let { assertTrue(it.details, it.damaged); assertEquals("The library file is damaged.", it.message); assertFalse(other.root.path in it.details) }
        LibraryProblem.putAside(other, settings)
        Library(other.database, secrets, settings).use { assertEquals(0, it.sources().size) }
        assertTrue(settings.getBoolean("source.1.enabled", true))
        assertTrue(other.root.listFiles()!!.any { it.name.startsWith("library-old-") && it.length() > 5000 })
        fun message(text: String) = LibraryProblem.of(java.sql.SQLException(text), other).let { it.message to it.damaged }
        assertTrue(message("[SQLITE_BUSY] The database file is locked").let { "Another program" in it.first && !it.second })
        assertTrue(message("[SQLITE_FULL] database or disk is full").first.contains("disk is full"))
        assertTrue("load one of its parts" in LibraryProblem.of(UnsatisfiedLinkError("x"), other).message)
    }

    @Test fun getsPastALibraryThatWindowsWillNotWrite() {
        val other = DataFolder(temp.newFolder(), true)
        val source = Source(0, "Mine", SourceType.XTREAM, "http://a.example", "u", "p")
        fun open() = Library(other.database, secrets, settings)
        fun files() = other.root.list()!!.toList()
        open().use { it.save(source) }
        // A program that looks at it for a moment: nothing is copied.
        var asked = 0
        LibraryFile(other, { ++asked > 6 }).use(::open).use { assertEquals(1, it.sources().size) }
        assertFalse(files().any { "locked" in it })
        // It stays closed: a copy takes its place, with everything in it, also what is still in the -wal file.
        val still = open(); still.save(source.copy(name = "Second"))
        assertTrue(File(other.database.path + "-wal").length() > 0)
        val notes = mutableListOf<String>()
        // Windows doesn't let anyone move a file that is open: then nothing may change.
        if (System.getProperty("os.name").startsWith("Windows")) {
            val before = files().toSet()
            val held = assertThrows(java.io.IOException::class.java) { LibraryFile(other, { false }).use(::open) }
            assertTrue(LibraryProblem.of(held, other).message, "Another program" in LibraryProblem.of(held, other).message)
            assertEquals(before, files().toSet()); assertEquals(2, still.sources().size)
        }
        // As after a crash: the files are left behind, and nobody has them open.
        val left = listOf("", "-wal").associateWith { File(other.database.path + it).readBytes() }
        still.close()
        left.forEach { (end, bytes) -> File(other.database.path + end).writeBytes(bytes) }
        LibraryFile(other, { "locked" in it.name }, notes::add).use(::open).use { assertEquals(listOf("Mine", "Second"), it.sources().map { s -> s.name }) }
        assertEquals("copied", notes.last()); assertTrue(files().any { it.startsWith("library-locked-") }); assertFalse(files().any { it.endsWith(".new") })
        // SQLite says so although the files looked fine.
        var tries = 0
        LibraryFile(other).use { if (tries++ == 0) throw java.sql.SQLException("[SQLITE_READONLY] attempt to write a readonly database") else open() }.use { assertEquals(2, it.sources().size) }
        LibraryProblem.of(java.sql.SQLException("[SQLITE_READONLY] x"), other).let { assertTrue(it.message, "still there" in it.message); assertTrue(it.details, "db=ok" in it.details); assertFalse(it.damaged) }
        // Other problems are not hidden behind a copy.
        val before = files().size
        assertThrows(java.sql.SQLException::class.java) { LibraryFile(other).use { throw java.sql.SQLException("[SQLITE_CORRUPT] x") } }
        assertEquals(before, files().size)
    }

    @Test fun loginsMoveWithTheFolder() {
        val here = DataFolder(temp.newFolder(), true)
        FileSettings(here.settings).use { s ->
            val movie = MediaEntry(1, "m", Kind.MOVIE, "1", "All", "Film", "http://a.example/user/pass/1.mkv")
            Library(here.database, secrets, s).use { it.save(Source(0, "Mine", SourceType.XTREAM, "http://a.example", "user", "pass")); it.putPortalTitles(listOf(movie)); s.put("source.1.guide", it.seal("http://a.example/guide")) }
            val store = FolderSecretStore(here.key, secrets)
            Library(here.database, store, s).use { assertEquals(3, it.moveSecrets(s, store::isMine)); assertEquals(0, it.moveSecrets(s, store::isMine)); assertEquals("pass", it.sources().single().password) }
        }
        val there = File(temp.newFolder(), "copy"); here.root.copyRecursively(there)
        val copy = DataFolder(there, true)
        val otherPc = object : SecretStore { override fun encrypt(plain: String) = error("another PC"); override fun decrypt(stored: String) = error("another PC") }
        FileSettings(copy.settings).use { s -> Library(copy.database, FolderSecretStore(copy.key, otherPc), s).use {
            it.sources().single().let { source -> assertEquals(listOf("user", "pass"), listOf(source.username, source.password)); assertFalse(source.credentialRecoveryNeeded) }
            assertEquals("http://a.example/user/pass/1.mkv", it.titles(1, Kind.MOVIE).single().url); assertEquals("http://a.example/guide", it.unseal(s.getString("source.1.guide")))
        } }
        // The library alone is not enough.
        copy.key.delete()
        FileSettings(copy.settings).use { s -> Library(copy.database, FolderSecretStore(copy.key, otherPc), s).use { assertTrue(it.sources().single().credentialRecoveryNeeded) } }
    }

    @Test fun addsAnXtreamSource() {
        fillServer()
        val state = add(xtream)
        assertEquals(listOf(null, 2, 1, 1), listOf(state.error, state.live, state.movies, state.series))
        assertTrue(state.refreshedAt > 0)
        assertEquals(listOf("Example News", "example Sport"), library.titles(state.source.id, Kind.LIVE).map { it.name })
        assertEquals(listOf("News" to 2), library.categories(state.source.id, Kind.LIVE).map { it.first.name to it.second })
        assertEquals(listOf("Example Story"), library.titles(state.source.id, Kind.MOVIE, "2").map { it.name })
        assertEquals(emptyList<MediaEntry>(), library.titles(state.source.id, Kind.MOVIE, "3"))
        // A new start shows the same library.
        Library(folder.database, secrets, settings).use {
            assertEquals(state.source, it.sources().single())
            assertEquals(2, it.count(state.source.id, Kind.LIVE))
        }
    }

    @Test fun editingWhileLoadingStartsAgain() {
        fillServer()
        val id = add(xtream).source.id
        repeat(20) {
            manager.refresh(id)
            runBlocking { manager.save(library.sources().single().copy(name = "Name $it")) }
            assertNotNull(manager.sources.value!!.single().let { s -> s.progress ?: s.refreshedAt.takeIf { it > 0 } })
        }
        done(id).let { assertEquals(listOf("Name 19", null, 2), listOf(it.source.name, it.error, it.live)) }
    }

    @Test fun refreshesByItself() {
        fillServer()
        val first = add(xtream); val id = first.source.id
        val hour = 3_600_000L
        // The last load may still be writing its last line.
        fun due(hours: Double): Long? { Thread.sleep(300); return manager.refreshDue(first.refreshedAt + (hours * hour).toLong()) }
        fun now() = manager.sources.value!!.single { it.source.id == id }
        assertEquals(24, first.refreshHours)
        assertEquals(null, due(23.0))
        manager.inUse = { it == id }; assertEquals(null, due(25.0)); manager.inUse = { false }
        replies["get_vod_streams"] = """[{"stream_id":10,"name":"Example Story","category_id":"2"},{"stream_id":11,"name":"New One","category_id":"2"}]"""
        assertEquals(id, due(25.0)); assertEquals(2, done(id).movies)
        manager.setRefreshHours(id, 6); assertEquals(6, now().refreshHours); assertEquals(null, due(5.0))
        // A failure keeps what is there and isn't repeated every minute.
        replies.remove("login"); replies.keys.filter { it.startsWith("get_") }.forEach(replies::remove)
        assertEquals(id, due(7.0)); done(id).let { assertNotNull(it.error); assertEquals(2, it.movies) }
        assertEquals(id, due(48.0)); done(id)
        manager.setRefreshHours(id, 0); assertEquals(null, due(1000.0))
        manager.setRefreshHours(id, 12); manager.setEnabled(id, false); assertEquals(null, due(1000.0))
        assertEquals("12", settings.getString("source.$id.refresh_hours"))
        // Aurea starts again, long after the last good load, and the provider still doesn't answer.
        settings.put("source.$id.enabled", true); settings.put("source.$id.refreshed_at", System.currentTimeMillis() - 13 * hour)
        val again = SourceManager(library, settings, log, folder, scope, warmUp = false)
        runBlocking { again.open() }
        val start = System.currentTimeMillis()
        assertEquals(id, again.refreshDue(start))
        runBlocking { withTimeout(20_000) { again.sources.first { it!!.single { s -> s.source.id == id }.error != null } } }; Thread.sleep(300)
        assertEquals(null, again.refreshDue(start + 60_000)); assertEquals(id, again.refreshDue(start + hour))
    }

    @Test fun sortsAndSearchesLikeAndroid() {
        fillServer()
        replies["get_vod_streams"] = """[{"stream_id":1,"name":"Pathaan (2023)","category_id":"2","added":"1700000000","rating":"6.1"},{"stream_id":2,"name":"Example 100% Story (1999)","category_id":"2","added":"1800000000","rating":"8.4"},{"stream_id":3,"name":"Zebra","category_id":"2"}]"""
        val id = add(xtream).source.id
        fun names(sort: TitleSort) = library.titles(id, Kind.MOVIE, "2", sort = sort).map { it.name.first() }.joinToString("")
        assertEquals("EPZ", names(TitleSort.NAME)); assertEquals("ZPE", names(TitleSort.NAME_DESC)); assertEquals("EPZ", names(TitleSort.NEWEST)); assertEquals("PEZ", names(TitleSort.OLDEST)); assertEquals("EPZ", names(TitleSort.RATING)); assertEquals("PEZ", names(TitleSort.YEAR))
        fun search(term: String) = library.titles(id, Kind.MOVIE, search = term).map { it.name }
        assertEquals(1, search("story exam").size); assertEquals(1, search("100%").size); assertEquals(0, search("_").size); assertEquals(0, search("pathan").size)
        assertEquals(listOf("Pathaan (2023)"), library.similar(id, Kind.MOVIE, null, "pathan").map { it.name })
        assertEquals(1, library.similar(id, Kind.MOVIE, "2", "pathan").size); assertEquals(0, library.similar(id, Kind.MOVIE, "9", "pathan").size)
    }

    @Test fun anEditThatDoesNotWorkIsUndone() {
        fillServer()
        val source = add(xtream).source
        done(runBlocking { manager.save(source.copy(server = "http://127.0.0.1:1", password = "other")) }).let {
            assertTrue(it.error!!, it.error!!.endsWith("Your earlier details were put back."))
            assertEquals(source, it.source); assertEquals(source, library.sources().single()); assertEquals(2, it.live)
        }
        // One that never worked is kept as typed, to be corrected.
        val wrong = add(xtream.copy(address = "http://127.0.0.1:1"))
        done(runBlocking { manager.save(wrong.source.copy(name = "Again")) }).let { assertEquals("Again", it.source.name); assertNotNull(it.error) }
    }

    @Test fun aFailedRefreshKeepsTheLibrary() {
        fillServer()
        val id = add(xtream).source.id
        replies["login"] = """{"user_info":{"auth":0}}"""
        manager.refresh(id)
        done(id).let {
            assertTrue(it.error!!.startsWith("The provider didn't accept the login"))
            assertEquals(listOf(2, 1, 1), listOf(it.live, it.movies, it.series))
        }
        replies["login"] = """{"user_info":{"auth":1}}"""
        replies.remove("get_live_streams")
        manager.refresh(id)
        assertEquals("The provider sent only part of the list. Try again later.", done(id).error)
        replies.remove("get_live_categories")
        manager.refresh(id)
        done(id).let { assertEquals(listOf("Live TV couldn't be refreshed.", 2), listOf(it.error, it.live)) }
        // Only movies missing: the rest is refreshed and the saved movies stay.
        fillServer(); replies.remove("get_vod_streams"); replies.remove("get_vod_categories")
        replies["get_live_streams"] = """[{"stream_id":5,"name":"New Channel","category_id":"1"}]"""
        manager.refresh(id)
        done(id).let { assertEquals(listOf(null, 1, 1, 1), listOf(it.error, it.live, it.movies, it.series)) }
        // Movies cut off halfway, after some were already received.
        replies["get_vod_streams"] = (1..600).joinToString(",", "[") { """{"stream_id":$it,"name":"Film $it","category_id":"2"}""" } + ",{\"str"
        manager.refresh(id)
        done(id).let { assertEquals(it.error, listOf(null, 1), listOf(it.error, it.movies)) }
    }

    @Test fun addsAPlaylistFileAndRemovesEverything() {
        val list = temp.newFile("My list.m3u").apply {
            writeText("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Example News\nhttp://media.example/live/1.ts\n#EXTINF:-1 group-title=\"Films\",Example Story\nhttp://media.example/movie/2.mp4\n")
        }
        val address = folder.importPlaylist(list)
        list.delete()
        val state = add(SourceForm(name = "File", address = address))
        assertEquals(listOf(null, 1, 1), listOf(state.error, state.live, state.movies))
        manager.setEnabled(state.source.id, false)
        assertFalse(manager.sources.value!!.single().enabled)
        runBlocking { manager.remove(state.source.id) }
        assertEquals(emptyList<SourceState>(), manager.sources.value)
        assertNull(folder.playlist(address)?.takeIf { it.exists() })
        assertEquals(0, library.count(state.source.id, Kind.LIVE))
        assertTrue(settings.getBoolean("source.${state.source.id}.enabled", true))
    }

    @Test fun favouritesFollowAPlaylistEntryWhoseIdChanged() {
        val id = library.save(Source(0, "List", SourceType.M3U, "http://a.example/l.m3u")).id
        fun load(session: String, uid: String) {
            library.putScanMedia(session, listOf(MediaEntry(id, uid, Kind.LIVE, "News", "News", "Example", "http://media.example/1.ts?t=$session")))
            library.commitScan(session, id, setOf(Kind.LIVE))
        }
        load("a", "old")
        java.sql.DriverManager.getConnection("jdbc:sqlite:${folder.database}").use { c ->
            c.createStatement().use { it.execute("INSERT INTO favorites VALUES($id,'old','LIVE')") }
            load("b", "new")
            c.createStatement().use { s -> s.executeQuery("SELECT id FROM favorites").use { it.next(); assertEquals("new", it.getString(1)); assertFalse(it.next()) } }
        }
    }

    @Test fun nothingPrivateIsReadableInTheFiles() {
        fillServer()
        val file = temp.newFile("list.m3u").apply { writeText("#EXTM3U\n#EXTINF:-1,Example News\n${server.url}/live/user-1/pass-1/1.ts\n") }
        val list = add(SourceForm(address = folder.importPlaylist(file)))
        assertEquals("${server.url}/live/user-1/pass-1/1.ts", library.titles(list.source.id, Kind.LIVE).single().url)
        runBlocking { manager.remove(list.source.id) } // the copied playlist file itself
        file.delete()
        add(xtream)
        library.putScanMedia("s", listOf(MediaEntry(1, "x", Kind.LIVE, "1", "News", "Example", "${server.url}/live/user-1/pass-1/2.ts")))
        log.flush(); library.close(); settings.close()
        temp.root.walk().filter { it.isFile && it.name != "aurea.lock" }.forEach { file ->
            val text = file.readBytes().toString(Charsets.ISO_8859_1)
            listOf("user-1", "pass-1", server.url.removePrefix("http://")).forEach { assertFalse("$it is in ${file.name}", it in text) }
        }
    }

    @Test fun asksForTheLoginAgainOnAnotherPc() {
        library.save(Source(0, "Home", SourceType.XTREAM, "http://a.example", "user", "pass"))
        library.close()
        secrets.readable = false
        Library(folder.database, secrets, settings).use {
            val source = it.sources().single()
            assertTrue(source.credentialRecoveryNeeded)
            assertEquals(listOf("Home", "", ""), listOf(source.name, source.username, source.password))
        }
    }

    @Test fun loadsALargePlaylistQuickly() {
        val id = library.save(Source(0, "Big", SourceType.XTREAM, "http://a.example", "u", "p")).id
        val started = System.nanoTime()
        (1..100_000).chunked(500).forEach { part ->
            library.putScanMedia("s", part.map { MediaEntry(id, "$it", Kind.MOVIE, "${it % 50 + 1}", "Category ${it % 50 + 1}", "Film ${it * 7919 % 100_003}") })
        }
        library.commitScan("s", id, setOf(Kind.MOVIE))
        val loaded = System.nanoTime()
        assertEquals(100_000, library.countTitles(id, Kind.MOVIE))
        assertEquals(50, library.categories(id, Kind.MOVIE).size)
        val counted = System.nanoTime()
        assertEquals(300, library.titles(id, Kind.MOVIE, offset = 50_000).size)
        assertEquals(300, library.titles(id, Kind.MOVIE, "7", offset = 1_500).size)
        println("100,000 films: saved in ${(loaded - started) / 1_000_000} ms, counted in ${(counted - loaded) / 1_000_000} ms, two pages in ${(System.nanoTime() - counted) / 1_000_000} ms")
    }

    @Test fun savesTheGuide() {
        val p = EpgProgram("c", 1, 2, "News", "")
        library.replaceEpgFeed(1, listOf(p, p.copy(startMs = 2, endMs = 3)))
        library.replaceEpgFeed(1, listOf(p))
    }

    @Test fun checksTheForm() {
        fun problem(form: SourceForm) = (form.check() as SourceForm.Problem).message
        fun source(form: SourceForm) = (form.check() as SourceForm.Ready).source
        assertEquals("Enter the server address.", problem(SourceForm(type = SourceType.XTREAM)))
        assertEquals("Enter the user name and password.", problem(SourceForm(type = SourceType.XTREAM, address = "a.example")))
        listOf("ftp://a.example", "file:///C:/list.m3u", "http://").forEach { assertTrue(it, problem(SourceForm(address = it)).startsWith("Enter an address")) }
        source(SourceForm(type = SourceType.XTREAM, address = " HTTP://a.example:80/get.php?username=me&password=p%26w&type=m3u ")).let {
            assertEquals(listOf("http://a.example:80", "me", "p&w", "Xtream"), listOf(it.server, it.username, it.password, it.name))
        }
        source(SourceForm(address = "a.example/list.m3u?x=1", content = "live")).let {
            assertEquals(listOf("http://a.example/list.m3u?x=1", "live"), listOf(it.server, it.m3uMode))
        }
    }

    @Test fun aRefusalIsNotAWrongLogin() {
        fun words(code: Int) = com.techgorb.iptv.desktop.data.PlainWords.error(java.io.IOException("Provider HTTP $code"))
        assertTrue(words(403).startsWith("The provider refused the connection")); assertTrue(words(401).startsWith("The provider didn't accept the login"))
    }
}
