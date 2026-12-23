package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * A made-up Stalker portal, like the one of the Android TV test: 14 titles a page and links that work for a few seconds.
 * [mixed]: movies and series share the "vod" part, without a part for series.
 */
class PretendPortal(private val mixed: Boolean = false, private val media: File? = null) : AutoCloseable {
    val asked = CopyOnWriteArrayList<Map<String, String>>()
    /** Actions that fail right now. */
    val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile var delay = 0L
    @Volatile var episodes = 1330
    /** Gives the number of pages where the number of titles belongs. */
    @Volatile var countsPages = false
    /** Says nothing about how much there is in total. */
    @Volatile var noTotal = false
    @Volatile var films = 30
    @Volatile var token = "TOKEN1"
    /** Every request is turned away, whatever the MAC address. */
    @Volatile var closed = false
    private val links = ConcurrentHashMap<String, Long>()
    private val number = AtomicInteger()

    private fun rows(vararg rows: Map<String, Any>) = rows.map(::JSONObject)
    private val channels = (1..12).map { JSONObject(mapOf("id" to "${100 + it}", "name" to "Portal Channel $it", "cmd" to "ffrt http://localhost/ch/$it", "tv_genre_id" to if (it <= 6) "1" else "2")) }
    private val movies get() = (1..films).map { JSONObject(mapOf("id" to "${500 + it}", "name" to "Portal Movie $it", "added" to "${java.time.LocalDate.of(2024, 1, 1).plusDays(it * 7L % 31)} 10:00:00", "cmd" to "/media/file_${500 + it}.mpg", "category_id" to if (it <= 28) "10" else "11")) }
    private val shows = rows(mapOf("id" to "7001", "name" to "Long Daily Show", "category_id" to "20", "is_series" to "1"), mapOf("id" to "7002", "name" to "Short Portal Show", "category_id" to "20", "is_series" to "1"))

    private fun paged(rows: List<JSONObject>, page: Int) =
        JSONObject().put("total_items", if (countsPages) (rows.size + PAGE - 1) / PAGE else rows.size).put("max_page_items", PAGE).put("data", JSONArray(rows.drop((page - 1) * PAGE).take(PAGE)))
    private fun season(show: String, n: Int) = JSONObject(mapOf("id" to "$show:$n", "name" to "Season $n", "is_season" to true, "season_number" to n, "series_id" to show, "cmd" to ""))
    private fun episode(season: String, n: Int) = JSONObject(mapOf("id" to "$season:$n", "name" to "Episode $n", "is_episode" to true, "episode_number" to n, "series_number" to n,
        "season_id" to season, "episode_id" to "$n", "cmd" to "/media/file_${season.replace(":", "")}$n.mpg"))

    private fun answer(q: Map<String, String>): Any {
        val type = q["type"]; val action = q["action"].orEmpty(); val page = q["p"]?.toIntOrNull() ?: 1
        if (action in broken || "$type/$action" in broken) return false
        return when {
            type == "stb" && action == "handshake" -> JSONObject().put("token", token)
            type == "stb" -> JSONObject().put("id", "1")
            action == "create_link" -> JSONObject().put("cmd", "ffmpeg ${"http://${server.address.hostString}:${server.address.port}"}/play/${number.incrementAndGet()}.${if (type == "itv") "ts" else "mkv"}".also { links[it.substringAfterLast('/')] = System.currentTimeMillis() })
            type == "itv" && action == "get_genres" -> JSONArray(rows(mapOf("id" to "*", "title" to "All"), mapOf("id" to "1", "title" to "Portal News"), mapOf("id" to "2", "title" to "Portal Sports")))
            type == "itv" && action == "get_all_channels" -> JSONObject().put("data", JSONArray(channels))
            type == "itv" -> paged(channels, page)
            action == "get_categories" || action == "get_genres" -> when (type) {
                "vod" -> JSONArray(rows(mapOf("id" to "10", "title" to "Portal Films"), mapOf("id" to "11", "title" to "Portal Classics")) + if (mixed) rows(mapOf("id" to "20", "title" to "Portal Daily Shows")) else emptyList())
                "series" -> if (mixed) false else JSONArray(rows(mapOf("id" to "20", "title" to "Portal Daily Shows")))
                else -> false
            }
            q["movie_id"] != null -> {
                val show = q.getValue("movie_id"); val season = q["season_id"]
                if (type != (if (mixed) "vod" else "series")) paged(emptyList(), page)
                else if (season == null) paged(if (show == "7001") listOf(season(show, 1)) else listOf(season(show, 1), season(show, 2)), page)
                else { Thread.sleep(delay); paged((1..when (season) { "7001:1" -> episodes; "7002:1" -> 8; else -> 6 }).map { episode(season, it) }, page) }
            }
            else -> {
                val all = if (mixed) (if (type == "vod") movies + shows else return false) else when (type) { "vod" -> movies; "series" -> shows; else -> return false }
                paged(all.filter { q["category"] in setOf(null, "", "0", "*", it.getString("category_id")) && q["search"].orEmpty().lowercase() in it.getString("name").lowercase() }, page).also { if (noTotal && q["category"] in setOf(null, "", "0", "*")) it.put("total_items", 0) }
            }
        }
    }

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val q = exchange.requestURI.rawQuery.orEmpty().split('&').filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val (code, body) = when {
                path.startsWith("/play/") -> if (System.currentTimeMillis() - (links[path.substringAfterLast('/')] ?: 0) < 3000 && media != null) {
                    val file = File(media, if (path.endsWith(".ts")) "slow.ts" else "slow.mkv").readBytes()
                    val from = Regex("bytes=(\\d+)-").find(exchange.requestHeaders.getFirst("Range").orEmpty())?.groupValues?.get(1)?.toInt()
                    if (from != null) exchange.responseHeaders.add("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
                    (if (from != null) 206 else 200) to file.copyOfRange(from ?: 0, file.size)
                } else 403 to ByteArray(0)
                closed -> 403 to ByteArray(0)
                path != "/stalker_portal/server/load.php" -> 404 to ByteArray(0)
                q["action"] != "handshake" && "mac=00:1A:79:00:00:01" !in exchange.requestHeaders.getFirst("Cookie").orEmpty() -> 200 to """{"js":{"error":"Access denied"}}""".toByteArray()
                q["type"] != "stb" && exchange.requestHeaders.getFirst("Authorization") != "Bearer $token" -> 200 to """{"js":false}""".toByteArray()
                else -> { asked += q; 200 to JSONObject().put("js", answer(q)).toString().toByteArray() }
            }
            exchange.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
            runCatching { exchange.responseBody.use { it.write(body) } }
        }
        start()
    }
    val address = "http://${server.address.hostString}:${server.address.port}/stalker_portal/c/"
    override fun close() = server.stop(0)

    companion object { const val PAGE = 14; const val MAC = "00:1A:79:00:00:01" }
}
