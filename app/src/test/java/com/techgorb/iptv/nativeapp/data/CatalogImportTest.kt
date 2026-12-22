package com.techgorb.iptv.nativeapp.data

import com.techgorb.iptv.nativeapp.provider.AndroidCorePlatform
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Loading a source into the real Android database: what is saved, and what is kept when a refresh fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class CatalogImportTest {
    private val server = MockWebServer()
    /** The provider's answer per action (or path); anything missing is a 404. */
    private val replies = ConcurrentHashMap<String, String>()
    private val context get() = RuntimeEnvironment.getApplication()
    private val db by lazy { CatalogDatabase(context) }
    private val address get() = server.url("/").toString().trimEnd('/')

    @Before fun start() {
        CorePlatform.install(AndroidCorePlatform)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                val key = url.queryParameter("action")
                    ?: if (url.encodedPath.endsWith("player_api.php")) "login" else url.encodedPath
                return replies[key]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
            }
        }
        server.start()
        // The app log reads the sources in the background: let only one of the two create the tables.
        db.readableDatabase
    }
    @After fun stop() { db.close(); server.shutdown() }

    private fun scan(source: Source): Pair<Int, List<String>> {
        val messages = mutableListOf<String>()
        return runBlocking { CatalogRepository(db).scan(source) { synchronized(messages) { messages.add(it) } } } to messages
    }
    private fun names(sourceId: Long, kind: Kind) = db.media(sourceId, kind).map { it.name }
    private fun xtreamReplies() {
        replies["login"] = """{"user_info":{"auth":1,"status":"Active"},"server_info":{}}"""
        replies["get_live_categories"] = """[{"category_id":"1","category_name":"News"}]"""
        replies["get_vod_categories"] = """[{"category_id":"2","category_name":"Drama"}]"""
        replies["get_series_categories"] = """[{"category_id":"3","category_name":"Shows"}]"""
        replies["get_live_streams"] = """[{"stream_id":1,"name":"Example News","category_id":"1"},{"stream_id":2,"name":"Example Sport","category_id":"1"}]"""
        replies["get_vod_streams"] = """[{"stream_id":10,"name":"Example Story","category_id":"2","container_extension":"mkv"}]"""
        replies["get_series"] = """[{"series_id":20,"name":"Example Show","category_id":"3"}]"""
    }

    @Test fun loadsAnXtreamLibrary() {
        xtreamReplies()
        val (count, messages) = scan(Source(1, "Test", SourceType.XTREAM, address, "user", "pass"))
        assertEquals(4, count)
        assertEquals(listOf("Example News", "Example Sport"), names(1, Kind.LIVE))
        assertEquals(listOf("Example Story"), names(1, Kind.MOVIE))
        assertEquals(listOf("Example Show"), names(1, Kind.SERIES))
        assertEquals("Drama", db.media(1, Kind.MOVIE).single().categoryName)
        assertEquals(listOf("Drama"), db.vodCategories(1, Kind.MOVIE).map { it.name })
        assertTrue(db.vodPageProgress(1, Kind.MOVIE, "*")!!.finished)
        assertEquals(listOf("Authenticating Xtream", "Indexing Live, Movies and Series concurrently",
            "Indexed 2 Live · 1 Movies · 1 Series", "Imported 4 items"), messages)
    }

    @Test fun keepsSavedChannelsWhenLiveFails() {
        xtreamReplies()
        val source = Source(2, "Test", SourceType.XTREAM, address, "user", "pass")
        scan(source)
        replies.remove("get_live_streams")
        replies["get_vod_streams"] = """[{"stream_id":11,"name":"Another Story","category_id":"2"}]"""
        assertThrows(IOException::class.java) { scan(source) }
        assertEquals(listOf("Example News", "Example Sport"), names(2, Kind.LIVE))
        assertEquals(listOf("Example Story"), names(2, Kind.MOVIE))
    }

    @Test fun keepsSavedMoviesWhenOnlyMoviesFail() {
        xtreamReplies()
        val source = Source(3, "Test", SourceType.XTREAM, address, "user", "pass")
        scan(source)
        replies.remove("get_vod_streams"); replies.remove("get_vod_categories")
        replies["get_live_streams"] = """[{"stream_id":5,"name":"New Channel","category_id":"1"}]"""
        assertEquals(2, scan(source).first)
        assertEquals(listOf("New Channel"), names(3, Kind.LIVE))
        assertEquals(listOf("Example Story"), names(3, Kind.MOVIE))
    }

    private val playlist = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Example News\nhttp://media.example/live/1.ts\n" +
        "#EXTINF:-1 group-title=\"Films\",Example Story (2020)\nhttp://media.example/movie/2.mp4\n"

    @Test fun loadsAPlaylistLinkAndKeepsItWhenTheNextOneIsEmpty() {
        replies["/list.m3u"] = playlist
        val source = Source(4, "Test", SourceType.M3U, "$address/list.m3u")
        val (count, messages) = scan(source)
        assertEquals(2, count)
        assertEquals(listOf("Example News"), names(4, Kind.LIVE))
        assertEquals(1, names(4, Kind.MOVIE).size)
        assertEquals(listOf("Downloading M3U playlist", "Imported 2 items"), messages)
        assertFalse(XtreamM3uApiCapability.isApiEnabled(context, source))
        replies["/list.m3u"] = "#EXTM3U\n"
        assertThrows(IOException::class.java) { scan(source) }
        assertEquals(listOf("Example News"), names(4, Kind.LIVE))
    }

    @Test fun loadsAPlaylistFile() {
        val file = File.createTempFile("list", ".m3u").apply { writeText(playlist) }
        assertEquals(2, scan(Source(5, "Test", SourceType.M3U, android.net.Uri.fromFile(file).toString())).first)
        assertEquals(listOf("Example News"), names(5, Kind.LIVE))
    }

    @Test fun usesTheApiBehindAPlaylistLink() {
        xtreamReplies()
        val source = Source(6, "Test", SourceType.M3U, "$address/get.php?username=user&password=pass&type=m3u_plus")
        val (count, messages) = scan(source)
        assertEquals(4, count)
        assertEquals("Verifying Xtream API access for the selected get.php catalogue", messages.first())
        assertEquals("", db.media(6, Kind.LIVE).first().url)
        assertTrue(XtreamM3uApiCapability.isApiEnabled(context, source))
        // Every part must load: a missing one keeps the whole saved library.
        replies.remove("get_series"); replies.remove("get_series_categories")
        assertTrue(assertThrows(IOException::class.java) { scan(source) }.message!!.contains("series"))
        assertEquals(listOf("Example Show"), names(6, Kind.SERIES))
    }
}
