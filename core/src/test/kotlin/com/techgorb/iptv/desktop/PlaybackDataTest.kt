package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.data.TrackChoice
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.player.StreamRelay
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/** What stands behind the player: the relay to the provider, where you stopped, and the order of episodes. */
class PlaybackDataTest {
    @get:Rule val temp = TemporaryFolder()
    private val seen = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()

    private fun site(answer: (HttpExchange) -> Unit) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { e ->
            seen += e.requestURI.toString() to e.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
            answer(e); e.close()
        }
        start()
    }
    private fun HttpExchange.send(text: String, code: Int = 200) { val b = text.toByteArray(); sendResponseHeaders(code, b.size.toLong()); responseBody.write(b) }
    private fun get(address: String, range: String? = null) = (URI(address).toURL().openConnection() as HttpURLConnection).run {
        if (range != null) setRequestProperty("Range", range)
        Triple(responseCode, (if (responseCode < 400) inputStream else errorStream)?.readBytes()?.let(::String).orEmpty(), headerFields.toMap())
    }

    @Test fun usesTheProvidersHeadersAndAnotherServerGetsNoLogin() {
        val media = site { e -> e.responseHeaders.add("Content-Range", "bytes 2-4/10"); e.send("abc", 206) }
        val provider = site { e -> e.responseHeaders.add("Location", "http://localhost:${media.address.port}/film.mkv?t=${seen.size}"); e.sendResponseHeaders(302, -1) }
        StreamRelay().use { relay ->
            val stream = relay.open("http://127.0.0.1:${provider.address.port}/movie/me/secret/1.mkv", mapOf("User-Agent" to "Box", "Cookie" to "mac=1", "Authorization" to "Bearer 1"))
            assertFalse("secret" in stream.address)
            val (code, body, headers) = get(stream.address, "bytes=2-4")
            assertEquals(206 to "abc", code to body)
            assertEquals("bytes 2-4/10", headers["Content-Range"]!!.single())
            get(stream.address)
            assertEquals("Box", seen[1].second["user-agent"]); assertEquals("bytes=2-4", seen[1].second["range"])
            assertEquals("mac=1", seen[0].second["cookie"])
            assertNull(seen[1].second["cookie"]); assertNull(seen[1].second["authorization"])
            // Every request starts at the provider's own address, so a link that works once is no problem.
            assertNotEquals(seen[1].first, seen[3].first)
            stream.close()
            assertEquals(404, get(stream.address).first)
        }
        media.stop(0); provider.stop(0)
    }

    @Test fun sendsThePartsOfAnHlsChannelThroughTheRelayToo() {
        val provider = site { e -> when (e.requestURI.path) {
            "/live/1.m3u8" -> e.send("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:6,\nseg/1.ts?a=b\n#EXTINF:6,\n/abs/2.ts\n")
            else -> e.send(e.requestURI.toString())
        } }
        StreamRelay().use { relay ->
            val stream = relay.open("http://127.0.0.1:${provider.address.port}/live/1.m3u8", mapOf("User-Agent" to "Box"))
            val text = get(stream.address).second
            assertFalse(text, provider.address.port.toString() in text)
            val home = stream.address.substringBefore("/s/")
            val parts = text.lines().filter { it.startsWith("/") } + Regex("URI=\"([^\"]+)\"").find(text)!!.groupValues[1]
            assertEquals(listOf("/live/seg/1.ts?a=b", "/abs/2.ts", "/live/key.bin"), parts.map { get(home + it).second })
            assertTrue(seen.all { it.second["user-agent"] == "Box" })
        }
        provider.stop(0)
    }

    @Test fun waitsWhenTheAccountIsStillBusyAndTellsWhenItStays() {
        var busy = 1
        val provider = site { e -> if (busy-- > 0) e.sendResponseHeaders(403, -1) else e.send("ok") }
        StreamRelay().use { relay ->
            val stream = relay.open("http://127.0.0.1:${provider.address.port}/1.ts", emptyMap())
            assertEquals("ok", get(stream.address).second)
            assertEquals(0, stream.refused)
        }
        StreamRelay().use { relay ->
            busy = 0
            provider.removeContext("/"); provider.createContext("/") { it.sendResponseHeaders(404, -1); it.close() }
            val stream = relay.open("http://127.0.0.1:${provider.address.port}/1.ts", emptyMap())
            assertEquals(404, get(stream.address).first)
            assertEquals(404, stream.refused)
        }
        provider.stop(0)
    }

    private fun title(id: String, kind: Kind = Kind.MOVIE, name: String = id, parent: String = "", season: String = "", source: Long = 1) =
        MediaEntry(source, id, kind, season, "", name, parentId = parent)
    private val minute = 60_000L

    @Test fun remembersWhereYouStopped() {
        val file = File(temp.root, "history.json")
        FileSettings(file).use { store -> WatchMemory(store).run {
            save(title("film"), 2_000, 100 * minute) // only looked in
            assertEquals(0, resume(title("film")))
            save(title("film"), 30 * minute, 100 * minute)
            save(title("seen"), 91 * minute, 100 * minute)
            save(title("done"), 99 * minute, 100 * minute)
            save(title("e1", Kind.SERIES, parent = "show"), 10 * minute, 40 * minute)
            save(title("news", Kind.LIVE), 50 * minute, 0)
            save(title("film", source = 2), 5 * minute, 100 * minute)
            setTracks(title("e1", Kind.SERIES, parent = "show"), TrackChoice("Hindi", "", true))
        } }
        FileSettings(file).use { store -> WatchMemory(store).run {
            assertEquals(30 * minute, resume(title("film")))
            assertEquals(listOf(true, true, false), listOf("seen", "done", "film").map { isWatched(title(it)) })
            assertEquals(0, resume(title("done"))); assertEquals(0, resume(title("news", Kind.LIVE)))
            assertEquals("e1", lastEpisode(1, "show")!!.id)
            assertEquals("the whole show keeps the language", TrackChoice("Hindi", "", true), tracks(title("e2", Kind.SERIES, parent = "show")))
            assertNull(tracks(title("film")))
            listOf(title("film"), title("seen"), title("e", Kind.SERIES)).forEach { setLater(it, true) }
            assertEquals("a watched film leaves by itself", listOf("e", "film"), tidyLater().map { it.id })
            setWatched(listOf(title("film")), true)
            assertNull(entry(title("film"))); assertEquals(listOf("e"), tidyLater().map { it.id })
            setLater(title("e", Kind.SERIES), false); assertTrue(later().isEmpty())
            assertEquals("e1", latestTitles().single { it.kind == Kind.SERIES }.id)
            removeTitle(1, Kind.SERIES, "show"); assertNull(lastEpisode(1, "show"))
            removeSource(1)
            assertEquals(listOf(2L), history().map { it.sourceId }); assertFalse(isWatched(title("seen")))
        } }
    }

    @Test fun ordersEpisodesAcrossSeasons() {
        fun e(season: Int, number: Int) = title("s${season}e$number", Kind.SERIES, "Show S%02dE%02d".format(season, number), "show", "$season")
        val list = Episodes.order(listOf(e(2, 1), e(1, 10), e(1, 2), e(1, 1)), complete = true)
        assertEquals(listOf("s1e1", "s1e2", "s1e10", "s2e1"), list.episodes.map { it.entry.uid })
        assertEquals(listOf(1, 2), list.seasons)
        assertEquals("s2e1", list.next("s1e10")!!.entry.uid); assertEquals("s1e10", list.previous("s2e1")!!.entry.uid)
        assertNull(list.next("s2e1")); assertNull(list.previous("s1e1"))
        // Only part of the list is known: it doesn't jump over episodes that may exist.
        val part = list.copy(complete = false)
        assertEquals("s1e2", part.next("s1e1")!!.entry.uid); assertNull(part.next("s1e2"))
    }

    /** A provider that refuses everything isn't asked over and over, and works at once when it answers again. */
    @Test fun aRefusingProviderIsLeftAlone() {
        val asked = java.util.concurrent.atomic.AtomicInteger(); var code = 403
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { asked.incrementAndGet(); it.sendResponseHeaders(code, -1); it.close() }; start()
        }
        val relay = StreamRelay()
        fun opened(): Pair<Int, Int> { val before = asked.get(); return relay.open("http://127.0.0.1:${server.address.port}/a.mkv", emptyMap()).use { stream ->
            (java.net.URI(stream.address).toURL().openConnection() as java.net.HttpURLConnection).responseCode to asked.get() - before } }
        try {
            assertEquals(403 to 5, opened()); assertEquals(403 to 2, opened()); assertEquals(403 to 2, opened())
            code = 204; assertEquals(204 to 1, opened())
            code = 403; assertEquals(403 to 5, opened())
        } finally { relay.close(); server.stop(0) }
    }
}
