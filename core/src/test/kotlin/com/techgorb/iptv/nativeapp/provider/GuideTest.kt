package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.TestServer
import com.techgorb.iptv.nativeapp.data.CatalogStore
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPOutputStream

class GuideTest {
    private val now = Instant.parse("2026-01-10T12:00:00Z").toEpochMilli()
    private val hour = 3600_000L
    private fun channel(id: String, name: String, epgId: String = "") = MediaEntry(1, id, Kind.LIVE, "1", "News", name, epgId = epgId)
    private val channels = listOf(channel("a", "Example News", "news.one"), channel("b", "Example Sport"))

    private val xmltv = """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE tv SYSTEM "xmltv.dtd">
        <tv><channel id="news.one"><display-name>Example News</display-name></channel>
        <programme channel="news.one" start="20260110130000 +0100" stop="20260110140000 +0100">
          <title lang="en">News &amp; Weather</title><desc><![CDATA[Live <update>]]></desc><category>News</category></programme>
        <programme channel="Example Sport" start="20260110123000 +0000" stop="20260110130000 +0000"><title>Match</title></programme>
        <programme channel="unknown" start="20260110120000 +0000" stop="20260110130000 +0000"><title>Other channel</title></programme>
        <programme channel="news.one" start="20260101120000 +0000" stop="20260101130000 +0000"><title>Last week</title></programme>
        <programme channel="news.one" start="soon" stop="later"><title>No time</title></programme>
        <programme channel="news.one" start="20260110140000 +0000" stop="20260110150000 +0000"><title></title></programme>
        </tv>"""

    @Test fun keepsCurrentProgrammesOfKnownChannels() {
        CorePlatform.install(com.techgorb.iptv.desktop.platform.DesktopCorePlatform)
        assertEquals(
            listOf(EpgProgram("a", now, now + hour, "News & Weather", "Live <update>"),
                EpgProgram("b", now + hour / 2, now + hour, "Match", "")),
            XmltvImporter.parse(xmltv.byteInputStream(), channels, now)
        )
    }

    private class Store(val channels: List<MediaEntry>) : CatalogStore {
        var saved: List<EpgProgram>? = null
        override fun mediaNames(sourceId: Long, kind: Kind, limit: Int) = emptyList<String>()
        override fun liveChannels(sourceId: Long, limit: Int, offset: Int) = channels.drop(offset).take(limit)
        override fun replaceEpgFeed(sourceId: Long, entries: List<EpgProgram>) { saved = entries }
    }

    private fun import(status: Int, body: ByteArray, store: Store) = TestServer { _, _ -> status to body }.use { server ->
        runBlocking { XmltvImporter.import(Source(1, "Test", SourceType.M3U, server.url), store, server.url + "/guide.xml.gz") }
    }

    private val today = java.text.SimpleDateFormat("yyyyMMddHHmmss Z").let { format ->
        val start = System.currentTimeMillis()
        """<tv><programme channel="Channel 700" start="${format.format(start)}" stop="${format.format(start + hour)}"><title>Show</title></programme></tv>"""
    }

    @Test fun importsACompressedGuideForChannelsOnEveryPage() {
        val store = Store((1..700).map { channel("c$it", "Channel $it") })
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(today.toByteArray()) } }.toByteArray()
        assertEquals(1, import(200, zipped, store))
        assertEquals("c700", store.saved!!.single().channelId)
    }

    @Test fun aFailedDownloadKeepsTheSavedGuide() {
        val store = Store(channels)
        assertThrows(Exception::class.java) { import(500, ByteArray(0), store) }
        assertThrows(Exception::class.java) { import(200, "<tv><programme".toByteArray(), store) }
        assertNull(store.saved)
    }

    @Test fun readsAPortalsGuideAndSkipsEntriesWithoutATime() {
        val reply = JSONObject("""{"js":{"data":[
            {"name":"Later","start_timestamp":1768053600,"stop_timestamp":1768057200},
            {"name":"Now","start_timestamp":"1768050000","duration":3600,"descr":"Story"},
            {"name":"Unknown","start":"tonight","end":"late"}]}}""")
        val guide = EpgParser.parse("a", reply)
        assertEquals(listOf("Now", "Later"), guide.map { it.title })
        assertEquals(EpgProgram("a", 1768050000000, 1768053600000, "Now", "Story"), guide[0])
    }
}
