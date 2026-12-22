package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

/** The shared provider code with Android's own JSON, XML and Base64 readers (real Android code, via Robolectric). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class AndroidCorePlatformTest {
    private val server = MockWebServer()
    private val provider by lazy {
        XtreamProvider(Source(1, "Test", SourceType.XTREAM, server.url("/").toString().trimEnd('/'), "user", "pass"))
    }

    @Before fun start() { CorePlatform.install(AndroidCorePlatform); server.start() }
    @After fun stop() = server.shutdown()
    private fun reply(body: String) = server.enqueue(MockResponse().setBody(body))

    @Test fun readsAnXtreamList() {
        reply("""["not a film",{"name":"No id"},{"stream_id":42,"name":"Example Film","category_id":"3","container_extension":"mkv",
            "rating":7.5,"is_adult":false,"plot":null,"unknown":{"a":[1,{"b":2}]},
            "cast":["Ann",{"name":"Bob","role":"Lead","photo":"https://img.example/b.jpg"},3],
            "info":{"director":"Cy","movie_image":"https://img.example/big.jpg"}}]""")
        val film = runBlocking { provider.items(Kind.MOVIE) }.single()
        assertEquals(listOf("42", "Example Film", "3", "mkv", "https://img.example/big.jpg"),
            listOf(film.id, film.name, film.categoryId, film.extension, film.artwork))
        assertEquals(
            """{"rating":"7.5","is_adult":false,"cast":["Ann",{"name":"Bob","role":"Lead"},"3"],"director":"Cy","movie_image":"https:\/\/img.example\/big.jpg"}""",
            JSONObject(film.stalkerMeta).toString()
        )
        assertEquals(IptvRequestProfiles.aureaUserAgent(android.os.Build.VERSION.RELEASE), server.takeRequest().getHeader("User-Agent"))
    }

    @Test fun aBrokenListIsAnError() {
        reply("""[{"stream_id":1,"na""")
        assertThrows(IOException::class.java) { runBlocking { provider.items(Kind.MOVIE) } }
        reply("""{"error":"busy"}""")
        assertThrows(IOException::class.java) { runBlocking { provider.items(Kind.MOVIE) } }
    }

    @Test fun readsGuideText() {
        val title = java.util.Base64.getEncoder().encodeToString("Später".toByteArray())
        reply("""{"epg_listings":[{"title":"$title","description":"","start_timestamp":"1000","stop_timestamp":"2000"}]}""")
        assertEquals(listOf(EpgProgram("9", 1_000_000, 2_000_000, "Später", "")), runBlocking { provider.shortEpg("9") })
    }

    @Test fun readsAnXmltvGuide() {
        val now = Instant.parse("2026-01-10T12:00:00Z").toEpochMilli()
        val xml = """<?xml version="1.0" encoding="UTF-8"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>
            <programme channel="news.one" start="20260110130000 +0100" stop="20260110140000 +0100">
            <title>News &amp; Weather</title><desc><![CDATA[Live <update>]]></desc></programme></tv>"""
        val channel = MediaEntry(1, "a", Kind.LIVE, "1", "News", "Example News", epgId = "news.one")
        assertEquals(listOf(EpgProgram("a", now, now + 3600_000, "News & Weather", "Live <update>")),
            XmltvImporter.parse(xml.byteInputStream(), listOf(channel), now))
    }
}
