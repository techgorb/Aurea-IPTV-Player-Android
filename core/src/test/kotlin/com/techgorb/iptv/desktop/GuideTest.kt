package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.data.*
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.TestServer
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.Kind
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class GuideTest {
    @get:Rule val temp = TemporaryFolder()
    private val folder by lazy { DataFolder(temp.root, true) }
    private val settings by lazy { FileSettings(folder.settings) }
    private val library by lazy { Library(folder.database, FakeSecrets(), settings) }
    private val log by lazy { AppLog(folder.logs, settings).apply { sources = library::sources } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manager by lazy { SourceManager(library, settings, log, folder, scope, warmUp = false) }
    private val links by lazy { PlayLinks(settings) }
    private val guide by lazy { Guide(library, links, log) }
    private val replies = ConcurrentHashMap<String, String>()
    private val asked = CopyOnWriteArrayList<String>()
    private val server = TestServer { action, _ -> asked += action; replies[action.ifEmpty { "login" }]?.let { 200 to it.toByteArray() } ?: (404 to ByteArray(0)) }
    private val now = System.currentTimeMillis() / 60_000 * 60_000
    private val hour = 3_600_000L

    @After fun close() { scope.cancel(); server.close(); library.close(); settings.close() }

    private fun add(form: SourceForm, link: String? = null): SourceState = runBlocking {
        if (manager.sources.value == null) manager.open()
        val id = manager.save((form.check() as SourceForm.Ready).source, link)
        withTimeout(20_000) { manager.sources.first { l -> l!!.any { it.source.id == id && it.progress == null } }!!.first { it.source.id == id } }
    }
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())
    private fun listing(title: String, from: Long, archive: Int = 0) = """{"title":"${b64(title)}","description":"${b64("About $title")}","start_timestamp":"${from / 1000}","stop_timestamp":"${(from + hour) / 1000}","start":"2026-01-02 03:04:00","has_archive":$archive}"""
    private fun fill() {
        replies["login"] = """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
        replies["get_live_categories"] = """[{"category_id":"1","category_name":"News"}]"""
        replies["get_live_streams"] = """[{"stream_id":1,"name":"Example News","category_id":"1"},{"stream_id":2,"name":"Example Sport","category_id":"1"}]"""
        replies["get_short_epg"] = """{"epg_listings":[${listing("On now", now - hour / 2)},${listing("Later", now + hour / 2)}]}"""
        replies["get_simple_data_table"] = """{"epg_listings":[${listing("Yesterday", now - 24 * hour, 1)},${listing("Too old", now - 24 * 20 * hour)},${listing("On now", now - hour / 2, 1)},${listing("Later", now + hour / 2)}]}"""
    }
    private val xtream get() = SourceForm(type = SourceType.XTREAM, name = "Home", address = server.url, username = "user-1", password = "pass-1")

    @Test fun asksAnXtreamProviderOnceAndPlaysThePast() {
        fill()
        val source = add(xtream).source
        val channel = library.titles(source.id, Kind.LIVE).first()
        repeat(2) { assertEquals(listOf("On now", "Later"), runBlocking { guide.between(source, channel, now, now + 12 * hour) }.map { it.title }) }
        assertEquals(1, asked.count { it == "get_short_epg" })
        val day = runBlocking { guide.around(source, channel) }
        assertEquals(listOf("Yesterday" to true, "On now" to true, "Later" to false), day.map { it.title to it.archive })
        val again = guide.again(source, channel, day.first())
        assertEquals("Example News · Yesterday", again.name)
        val link = runBlocking { links.find(source, again) }.single().url
        assertTrue(link, link.endsWith("/timeshift/user-1/pass-1/60/2026-01-02:03-04/1.ts"))
        // A provider without a guide is asked again only after a while, and doesn't erase anything.
        replies["get_short_epg"] = "{}"
        val other = library.titles(source.id, Kind.LIVE)[1]
        repeat(2) { assertEquals(0, runBlocking { guide.between(source, other, now, now + hour) }.size) }
        assertEquals(2, asked.count { it == "get_short_epg" })
        library.putGuide(source.id, "1", emptyList())
        assertEquals(2, guide.saved(channel, now, now + hour).size)
    }

    @Test fun usesThePlaylistsOwnGuideAndATypedOne() {
        val format = SimpleDateFormat("yyyyMMddHHmmss Z")
        fun xml(title: String) = """<tv><programme channel="news.tv" start="${format.format(Date(now - hour / 2))}" stop="${format.format(Date(now + hour))}"><title>$title</title></programme></tv>"""
        val files = ConcurrentHashMap(mapOf("/own.xml" to xml("From the playlist"), "/typed.xml" to xml("From my link")))
        com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { x ->
                val address = "http://127.0.0.1:${this.address.port}"
                val body = (files[x.requestURI.path] ?: "#EXTM3U url-tvg=\"$address/own.xml\"\n#EXTINF:-1 tvg-id=\"news.tv\" catchup=\"shift\" catchup-days=\"3\",Example News\nhttp://media.example/news\n").toByteArray()
                x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) }
            }
            start()
        }.let { web -> try {
            val address = "http://127.0.0.1:${web.address.port}"
            val source = add(SourceForm(name = "List", address = "$address/list.m3u")).source
            fun waitFor(version: Int) = runBlocking { withTimeout(10_000) { manager.guideVersion.first { it == version } } }
            waitFor(1)
            val channel = library.titles(source.id, Kind.LIVE).single()
            assertEquals("From the playlist", guide.saved(channel, now, now + hour).single().title)
            settings.getString("source.${source.id}.guide_found").let { assertTrue("a guide's address is private", it.isNotEmpty() && address !in it) }
            val on = runBlocking { guide.around(source, channel) }.single()
            assertTrue(on.archive)
            assertTrue(runBlocking { links.find(source, guide.again(source, channel, on)) }.first().url.startsWith("http://media.example/news?utc=${on.start / 1000}&lutc="))
            runBlocking { manager.save(source, "$address/typed.xml") }
            waitFor(2)
            assertEquals("From my link", guide.saved(channel, now, now + hour).single().title)
            files["/typed.xml"] = "<tv><broken"
            runBlocking { manager.importGuide(source) }
            assertEquals("The TV guide couldn't be loaded", manager.sources.value!!.single().guide)
            assertEquals("From my link", guide.saved(channel, now, now + hour).single().title)
        } finally { web.stop(0) } }
    }

    @Test fun remembersFavouritesAndReminders() {
        fill()
        val id = add(xtream).source.id
        val (news, sport) = library.titles(id, Kind.LIVE)
        library.setFavourite(sport, true); library.setFavourite(news, true); library.setFavourite(news, false)
        assertEquals(listOf(sport), library.favourites(Kind.LIVE, listOf(id)))
        assertEquals(setOf(Library.favouriteKey(id, Kind.LIVE, "2")), library.favourites())
        assertEquals(0, library.favourites(Kind.LIVE, listOf(99)).size)

        val soon = Programme("Soon", "", now + 5 * 60_000, now + hour); val old = Programme("Old", "", now - hour, now)
        Reminders(settings).run { toggle(news, soon); toggle(news, old); toggle(sport, soon); toggle(sport, soon) }
        val reminders = Reminders(settings) // after a restart
        assertTrue(reminders.has(news, soon.start)); assertFalse(reminders.has(sport, soon.start))
        assertEquals("missed ones are dropped", 0, reminders.due(now).size)
        assertEquals(listOf("Soon"), reminders.due(now + 4 * 60_000).map { it.title })
        assertEquals(0, Reminders(settings).list.size)
    }
}
