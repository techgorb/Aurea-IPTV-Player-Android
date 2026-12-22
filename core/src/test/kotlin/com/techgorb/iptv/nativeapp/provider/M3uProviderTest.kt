package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.TestServer
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class M3uProviderTest {
    private val playlist = """
        #EXTM3U url-tvg="https://guide.example/a.xml,https://guide.example/b.xml"
        #EXTINF:-1 tvg-id="news.1" tvg-logo="https://img.example/n.png" group-title="News" catchup="default" catchup-days="3",Example News, Live
        https://tv.example/live/1.ts
        #EXTINF:5400 group-title="Films",Example Film (2020)
        https://tv.example/movie/2.mp4
        #EXTINF:-1 group-title="Shows",Example Show S01E01
        https://tv.example/series/3.mkv
        #EXTINF:-1 group-title="Shows",Example Show S01E02
        https://tv.example/series/4.mkv
        #EXTGRP:Sport
        #EXTVLCOPT:http-user-agent=Test Agent
        #EXTHTTP:{"referer":"https://ref.example"}
        #EXTINF:-1,Example Sport
        https://tv.example/live/5.ts
    """.trimIndent()

    private fun source(server: String = "content://playlist", mode: String = "auto") =
        Source(7, "Test", SourceType.M3U, server, m3uMode = mode)

    private fun read(text: String, source: Source = source()): List<MediaEntry> = runBlocking {
        ArrayList<MediaEntry>().also { all -> M3uProvider.importStream(source, text.byteInputStream()) { all += it } }
    }

    @Test fun readsChannelsFilmsAndSeries() {
        val items = read(playlist)
        assertEquals(
            listOf(Kind.LIVE to "Example News, Live", Kind.MOVIE to "Example Film (2020)", Kind.SERIES to "Example Show",
                Kind.SERIES to "Example Show S01E01", Kind.SERIES to "Example Show S01E02", Kind.LIVE to "Example Sport"),
            items.map { it.kind to it.name }
        )
        val news = items[0]
        assertEquals("news.1", news.epgId)
        assertEquals("News", news.categoryName)
        assertEquals("https://img.example/n.png", news.artwork)
        assertEquals(3, JSONObject(news.stalkerMeta).getInt("catchup_days"))
        assertEquals("Example Show", items[3].parentId)
        assertEquals("https://guide.example/a.xml", M3uProvider.headerGuides.remove(7L))
    }

    @Test fun keepsAChannelsOwnRequestHeaders() {
        val sport = read(playlist).last()
        assertEquals("Sport", sport.categoryName)
        val request = PlaylistUrls.parse(sport.url)
        assertEquals("https://tv.example/live/5.ts", request.url)
        assertEquals(mapOf("User-Agent" to "Test Agent", "Referer" to "https://ref.example"), request.headers)
    }

    @Test fun liveModeLeavesOutFilmsAndSeries() =
        assertTrue(read(playlist, source(mode = "live")).all { it.kind == Kind.LIVE })

    @Test fun refusesAFileWithoutChannels() {
        assertThrows(IOException::class.java) { read("<html>Sign in</html>") }
    }

    @Test fun triesAgainAsAureaWhenThePlainRequestIsRefused() = TestServer { _, agent ->
        if (agent.startsWith("AUREA")) 200 to playlist.toByteArray() else 403 to ByteArray(0)
    }.use { server ->
        val items = ArrayList<MediaEntry>()
        runBlocking { M3uProvider.import(source(server.url + "/list.m3u")) { items += it } }
        assertEquals(6, items.size)
        assertEquals(CorePlatform.current.userAgent, server.userAgents.last())
    }
}
