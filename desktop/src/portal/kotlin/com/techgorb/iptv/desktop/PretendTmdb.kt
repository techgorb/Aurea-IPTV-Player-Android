package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** A made-up TMDB for tests: a few films and one series, with the shape of the real answers. */
class PretendTmdb(private val picture: (Int) -> ByteArray = { ByteArray(0) }) : AutoCloseable {
    class Title(val id: Int, val type: String, val name: String, val date: String, val cast: List<String> = listOf("Mira Example", "Jon Sample"))
    val titles = CopyOnWriteArrayList((listOf(
        Title(1, "movie", "Example Story", "2019-05-01"), Title(2, "movie", "Another Example Story", "1984-01-01"), Title(20, "tv", "Example Show", "2021-02-03"),
    ) + (1..60).map { Title(100 + it, "movie", "Made-up Film $it with a rather long title", "2020-01-01") }))
    /** The lists for Home, by path. */
    val lists = HashMap<String, List<Int>>()
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var down = false
    private val pool = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = pool
        createContext("/") { exchange ->
            val path = exchange.requestURI.path.removePrefix("/3/")
            val query = exchange.requestURI.query.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val allowed = query["api_key"] == KEY || exchange.requestHeaders.getFirst("Authorization") == "Bearer $TOKEN"
            val (code, body) = when {
                path.startsWith("/img/") -> 200 to picture(path.filter { it.isDigit() }.takeLast(2).toIntOrNull() ?: 0)
                down -> 503 to ByteArray(0)
                !allowed -> 401 to """{"status_code":7}""".toByteArray()
                else -> { asked += path + (query["query"]?.let { "?$it" } ?: ""); answer(path, query)?.let { 200 to it.toString().toByteArray() } ?: (404 to """{"status_code":34}""".toByteArray()) }
            }
            exchange.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            runCatching { exchange.responseBody.use { if (body.isNotEmpty()) it.write(body) } }
        }
        start()
    }
    val address = "http://${server.address.hostString}:${server.address.port}/3"
    val images = "http://${server.address.hostString}:${server.address.port}/img"

    private fun answer(path: String, query: Map<String, String>): JSONObject? {
        val parts = path.split('/')
        fun results(all: List<Title>) = JSONObject().put("total_pages", 1).put("results", JSONArray(all.map(::short)))
        lists[path]?.let { ids -> return results(ids.map { id -> titles.first { it.id == id } }) }
        return when {
            path == "configuration" -> JSONObject().put("images", JSONObject())
            parts[0] == "search" -> results(titles.filter { t -> t.type == parts[1] && query.getValue("query").lowercase().split(' ').all { it in t.name.lowercase() } })
            parts[0] == "trending" || parts[0] == "discover" || parts.getOrNull(1) == "top_rated" -> results(emptyList())
            parts[0] == "person" -> JSONObject().put("name", "Mira Example").put("known_for_department", "Acting").put("birthday", "1980-02-03").put("place_of_birth", "Sampletown")
                .put("biography", "A made-up actor who only plays in made-up films. ".repeat(14)).put("profile_path", "/p1.jpg")
                .put("combined_credits", JSONObject().put("cast", JSONArray(titles.take(12).map { short(it).put("media_type", it.type).put("character", "The Lead").put("order", 1).put("episode_count", 12).put("popularity", 9.0).put("vote_count", 900) })).put("crew", JSONArray()))
            parts.size == 4 && parts[2] == "season" -> JSONObject().put("episodes", JSONArray((1..12).map { JSONObject().put("episode_number", it).put("name", if (it == 12) "Episode 12" else "The Chapter of $it").put("overview", "In part $it something happens that nobody expected.").put("still_path", "/s$it.jpg") }))
            else -> titles.firstOrNull { it.type == parts[0] && it.id == parts[1].toIntOrNull() }?.let { long(it) }
        }
    }
    private fun short(t: Title) = JSONObject().put("id", t.id).put(if (t.type == "tv") "name" else "title", t.name).put(if (t.type == "tv") "first_air_date" else "release_date", t.date).put("poster_path", "/t${t.id}.jpg").put("overview", "A story about ${t.name}, told slowly. ".repeat(6)).put("vote_average", 7.8).put("vote_count", 1234)
    private fun long(t: Title) = short(t).put("backdrop_path", "/b${t.id}.jpg").put("runtime", 124).put("genres", JSONArray(listOf(JSONObject().put("name", "Drama"), JSONObject().put("name", "Mystery"))))
        .put("seasons", JSONArray(listOf(1, 2).map { JSONObject().put("season_number", it).put("episode_count", 12) }))
        .put("credits", JSONObject().put("cast", JSONArray(t.cast.mapIndexed { i, name -> JSONObject().put("id", i + 1).put("name", name).put("character", "Role ${i + 1}").put("profile_path", "/p${i + 1}.jpg") }))
            .put("crew", JSONArray(listOf(JSONObject().put("job", "Director").put("name", "Dee Rector")))))
        .put("videos", JSONObject().put("results", JSONArray(listOf(JSONObject().put("site", "YouTube").put("type", "Teaser").put("key", "teaser123"), JSONObject().put("site", "YouTube").put("type", "Trailer").put("key", "trailer1234").put("official", true)))))
        .put("recommendations", JSONObject().put("results", JSONArray(titles.filter { it.id in 101..110 }.map(::short) + short(titles.first()))))

    override fun close() { server.stop(0); pool.shutdownNow() }
    companion object { const val KEY = "0123456789abcdef0123456789abcdef"; const val TOKEN = "eyJhead.body.sign" }
}
