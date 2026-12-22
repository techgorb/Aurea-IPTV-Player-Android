package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.TestServer
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.Base64

class XtreamProviderTest {
    private fun b64(text: String) = Base64.getEncoder().encodeToString(text.toByteArray())

    private fun <T> withServer(vararg replies: Pair<String, String>, test: suspend (XtreamProvider) -> T): T =
        TestServer { action, _ -> replies.toMap()[action]?.let { 200 to it.toByteArray() } ?: (404 to ByteArray(0)) }.use { server ->
            runBlocking { test(XtreamProvider(Source(1, "Test", SourceType.XTREAM, server.url, "user", "pass"))) }
                .also { assertTrue(server.userAgents.all { it == CorePlatform.current.userAgent }) }
        }

    @Test fun readsCategories() = withServer(
        "get_live_categories" to """[{"category_id":"5","category_name":"News"},{"category_id":6}]"""
    ) { assertEquals(listOf(Category("5", "News", Kind.LIVE), Category("6", "Other", Kind.LIVE)), it.categories(Kind.LIVE)) }

    @Test fun readsFilmsWhateverShapeTheProviderSends() = withServer("get_vod_streams" to """[
        "not a film",
        {"name":"No id"},
        {"stream_id":42,"name":"Example Film","category_id":"3","stream_icon":"https://img.example/42.jpg","container_extension":"mkv",
         "added":"1700000000","rating":7.5,"is_adult":false,"plot":null,"unknown":{"a":[1,{"b":2}]},
         "cast":["Ann",{"name":"Bob","role":"Lead","photo":"https://img.example/b.jpg"},3],
         "info":{"director":"Cy","movie_image":"https://img.example/big.jpg","genres":{"main":"Drama"}}},
        {"stream_id":"43","name":null,"category_id":null,"stream_icon":"","container_extension":""}
    ]""") { provider ->
        val films = provider.items(Kind.MOVIE)
        assertEquals(listOf("42", "43"), films.map { it.id })
        val film = films[0]
        assertEquals(listOf("Example Film", "3", "mkv", "https://img.example/big.jpg"),
            listOf(film.name, film.categoryId, film.extension, film.artwork))
        assertEquals(1700000000L, film.providerAddedAt)
        val info = JSONObject(film.stalkerMeta)
        assertEquals("7.5", info.getString("rating"))
        assertFalse(info.getBoolean("is_adult"))
        assertFalse(info.has("plot"))
        assertEquals("Cy", info.getString("director"))
        assertEquals("Drama", info.getJSONObject("genres").getString("main"))
        val cast = info.getJSONArray("cast")
        assertEquals(listOf("Ann", "3"), listOf(cast.getString(0), cast.getString(2)))
        assertEquals("""{"name":"Bob","role":"Lead"}""", cast.getJSONObject(1).toString())
        assertEquals(listOf("Untitled", "0", "mp4", ""), films[1].run { listOf(name, categoryId, extension, artwork) })
    }

    @Test fun handsOverLargeListsInBatches() = withServer(
        "get_live_streams" to (1..1200).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Channel $it"}""" }
    ) { provider ->
        val sizes = ArrayList<Int>()
        assertEquals(1200, provider.streamItems(Kind.LIVE, batchSize = 500) { sizes += it.size })
        assertEquals(listOf(500, 500, 200), sizes)
        assertEquals(10, provider.streamItems(Kind.LIVE, maxRows = 10) { })
        assertEquals(listOf("Channel 1200"), provider.searchItems(Kind.LIVE, "channel 1200").map { it.name })
    }

    @Test fun brokenListsAreReportedAsAnError() {
        for (body in listOf("""[{"stream_id":1,"na""", """{"error":"busy"}""")) withServer("get_vod_streams" to body) { provider ->
            assertThrows(IOException::class.java) { runBlocking { provider.items(Kind.MOVIE) } }
        }
    }

    @Test fun readsTheGuide() = withServer("get_short_epg" to """{"epg_listings":[
        {"title":"${b64("Später")}","description":"${b64("Second")}","start_timestamp":"2000","stop_timestamp":"3000"},
        {"title":"${b64("Now")}","description":"","start_timestamp":"1000","stop_timestamp":"2000"},
        {"title":"${b64("Ends before it starts")}","start_timestamp":"3000","stop_timestamp":"2000"}
    ]}""") { provider ->
        val guide = provider.shortEpg("9")
        assertEquals(listOf("Now", "Später"), guide.map { it.title })
        assertEquals("Second", guide[1].description)
        assertEquals(2_000_000L, guide[1].startMs)
    }

    @Test fun readsEpisodesInTheProvidersOrder() = withServer("get_series_info" to """{"episodes":{
        "10":[{"id":"1001","episode_num":1}],
        "2":[{"id":"201","episode_num":1}],
        "1":[{"id":"101","title":"One","episode_num":1,"container_extension":"mkv"}]}}"""
    ) { provider ->
        val episodes = provider.episodes(MediaEntry(1, "8", Kind.SERIES, "2", "Drama", "Example Show"))
        assertEquals(listOf("8/1001" to "Season 10 · Episode 1", "8/201" to "Season 2 · Episode 1", "8/101" to "Season 1 · Episode 1"),
            episodes.map { it.id to it.subtitle })
    }

    @Test fun refusedLoginIsAnAccountProblem() = withServer("" to """{"user_info":{"auth":0}}""") { provider ->
        assertThrows(ProviderAuthException::class.java) { runBlocking { provider.authenticate() } }
        Unit
    }
}
