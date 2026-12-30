package com.techgorb.iptv.nativeapp.provider

import android.net.Uri
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Loopback HTTP relay used in front of LibVLC for progressive IPTV media.
 *
 * Why: Xtream-style panels answer `/movie/u/p/id.mkv` with a 302 to a CDN URL that
 * carries a short-lived, per-request token (see the reference capture: every Range
 * request from the reference player re-requests the ORIGINAL panel URL and receives a
 * NEW token). LibVLC instead caches the redirected URL and re-uses it for every seek,
 * which fails once the token expires or is single-use. LibVLC also cannot send
 * custom headers on every request.
 *
 * The relay gives LibVLC a stable `http://127.0.0.1:<port>/s/<id>/media.<ext>` URL.
 * Every request (including each seek's Range request) is replayed against the
 * original provider URL through OkHttp, which follows the provider redirect afresh,
 * applies the configured headers, and forces identity encoding so byte offsets are
 * exact. Only one upstream transfer per registration is kept open at a time, which
 * protects single-connection (max_connections=1) accounts during rapid seeking.
 */
object LocalStreamProxy {
    private data class Target(
        val url: String,
        val headers: Map<String, String>,
        val createdAt: Long,
        val lan: Boolean = false,
        /** Fetches a fresh provider link (Stalker one-time links). Blocking; may return null. */
        val refresh: (() -> String?)? = null
    )

    private val EXPIRED_CODES = setOf(401, 403, 404, 410)
    private val RETRY_CODES = EXPIRED_CODES + setOf(429, 458, 502, 503, 509)

    private const val MAX_TARGETS = 48
    private val targets: MutableMap<String, Target> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Target>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Target>?): Boolean = size > MAX_TARGETS
        }
    )
    /** Latest upstream call per registration; older ones are cancelled on a new request. */
    private val activeCalls = ConcurrentHashMap<String, Call>()

    @Volatile private var serverSocket: ServerSocket? = null
    /** For the app log only (what the provider answered to each player request). */
    @Volatile private var appContext: android.content.Context? = null
    private val loggedPerTarget = ConcurrentHashMap<String, Int>()
    fun attach(context: android.content.Context) { appContext = context.applicationContext }

    private fun note(id: String, lan: Boolean, details: String) {
        val ctx = appContext ?: return
        val n = loggedPerTarget.merge(id, 1, Int::plus) ?: 1
        if (n > 30) return
        com.techgorb.iptv.nativeapp.data.AppLog.record(ctx, "RELAY", if (lan) "CAST_RELAY_REQUEST" else "PLAYER_RELAY_REQUEST", details)
    }
    /** Second listener on the Wi-Fi address, used only for Chromecast hand-off. */
    @Volatile private var lanSocket: ServerSocket? = null
    private val acceptExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "aurea-proxy-accept").apply { isDaemon = true } }
    private val workerExecutor = Executors.newCachedThreadPool { r -> Thread(r, "aurea-proxy-io").apply { isDaemon = true } }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(2, 15, TimeUnit.SECONDS))
            .build()
    }

    private val progressiveExtensions = setOf(
        "mkv", "mp4", "m4v", "avi", "mov", "ts", "mts", "m2ts", "mpg", "mpeg", "flv", "webm", "wmv", "3gp", "divx", "ogv", "vob"
    )

    /**
     * True for plain progressive HTTP(S) media (Xtream/M3U movies, episodes and MPEG-TS
     * live). HLS/DASH manifests stay direct because their child URLs are relative.
     */
    fun shouldProxy(url: String): Boolean {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        if (uri.host.isNullOrBlank()) return false
        val path = uri.path.orEmpty().lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".m3u") || path.endsWith(".mpd") || path.endsWith(".ism") || path.contains(".ism/")) return false
        val ext = path.substringAfterLast('/', "").substringAfterLast('.', "")
        if (ext in progressiveExtensions) return true
        // Xtream routes without an extension (some panels) are still progressive.
        return Regex("/(live|movie|series|timeshift)/").containsMatchIn(path) || ext.isEmpty()
    }

    /** Register a provider URL and return the loopback URL LibVLC should open. */
    @Synchronized
    fun register(url: String, headers: Map<String, String>): String {
        val port = ensureStarted()
        val id = UUID.randomUUID().toString().replace("-", "")
        targets[id] = Target(url, headers.filterKeys { it.isNotBlank() }, System.currentTimeMillis())
        val ext = runCatching { Uri.parse(url).path.orEmpty().substringAfterLast('/').substringAfterLast('.', "") }
            .getOrDefault("").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "ts"
        return "http://127.0.0.1:$port/s/$id/media.$ext"
    }

    /**
     * Chromecast relay: the TV fetches from the phone over Wi-Fi and the phone fetches
     * from the provider with the source's headers (User-Agent, MAG headers, tokens).
     * Credentials never leave the phone. HLS playlists are rewritten so every child
     * playlist/segment also goes through the relay; CORS headers are added because
     * the Cast web receiver loads HLS with XHR. Xtream live `.ts` is switched to the
     * panel's `.m3u8` output because Cast cannot play a raw MPEG-TS stream.
     */
    @Synchronized
    /** [smartTv]: for a DLNA smart TV, whose own player plays MPEG-TS live streams better than HLS. */
    fun registerForCast(rawUrl: String, extraHeaders: Map<String, String> = emptyMap(), refresh: (() -> String?)? = null,
                        smartTv: Boolean = false): String {
        val parsed = PlaylistUrls.parse(rawUrl)
        var url = parsed.url
        val live = Regex("/live/[^/]+/[^/]+/[^/]+\\.ts(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)
        if (live && !smartTv) url = url.replace(Regex("\\.ts(\\?|$)", RegexOption.IGNORE_CASE)) { ".m3u8" + it.groupValues[1] }
        val (host, port) = ensureLanStarted()
        val id = UUID.randomUUID().toString().replace("-", "")
        targets[id] = Target(url, (parsed.headers + extraHeaders).filterKeys { it.isNotBlank() }, System.currentTimeMillis(), lan = true, refresh = refresh)
        val ext = castExtension(url).let { if (smartTv && castExtension(url) == "m3u8" && !hasExtension(url)) "ts" else it }
        return "http://$host:$port/s/$id/media.$ext"
    }

    /** Content type the Cast receiver should be told for a relay URL. The default
     * receiver refuses "video/x-matroska" outright; told "video/mp4" it opens an MKV
     * with its normal player, which reads the file itself (works for H.264/AAC MKVs). */
    fun castContentType(relayUrl: String): String = when (relayUrl.substringAfterLast('.').lowercase()) {
        "m3u8" -> "application/x-mpegURL"
        "mpd" -> "application/dash+xml"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/mp4"
        "mp3" -> "audio/mpeg"
        else -> "video/mp2t"
    }

    private fun hasExtension(url: String): Boolean =
        runCatching { Uri.parse(url).path.orEmpty().substringAfterLast('/').contains('.') }.getOrDefault(false)

    private fun castExtension(url: String): String {
        val path = runCatching { Uri.parse(url).path.orEmpty().lowercase() }.getOrDefault("")
        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        return when {
            ext == "m3u8" || ext == "m3u" -> "m3u8"
            ext.matches(Regex("[a-z0-9]{1,5}")) -> ext
            // Stalker play links often have no extension and answer with HLS.
            else -> "m3u8"
        }
    }

    /** Subtitles served to the TV (WebVTT), newest last; a few kept so a reload can overlap. */
    private val castSubtitles = object : LinkedHashMap<String, ByteArray>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?) = size > 4
    }

    /** Serves [vtt] on the Wi-Fi relay and returns the address the TV loads it from. */
    @Synchronized
    fun registerCastSubtitle(vtt: ByteArray): String {
        val (host, port) = ensureLanStarted()
        val id = UUID.randomUUID().toString().replace("-", "")
        synchronized(castSubtitles) { castSubtitles[id] = vtt }
        return "http://$host:$port/t/$id/subtitles.vtt"
    }

    /** `/t/<id>/…`: a subtitle file for the TV (CORS needed: the receiver is a web page). */
    private fun serveCastSubtitle(path: String, method: String, out: java.io.OutputStream): Boolean {
        val id = Regex("^/t/([a-f0-9]{32})/").find(path)?.groupValues?.get(1) ?: return false
        if (method == "OPTIONS") {
            out.write(("HTTP/1.1 204 No Content\r\n$CORS\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
                "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
            out.flush(); return true
        }
        val body = synchronized(castSubtitles) { castSubtitles[id] }
        if (body == null || (method != "GET" && method != "HEAD")) { writeSimple(out, 404, "Not Found"); return true }
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/vtt; charset=utf-8\r\nContent-Length: ${body.size}\r\n$CORS\r\n" +
            "Cache-Control: no-cache\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
        if (method == "GET") out.write(body)
        out.flush()
        return true
    }

    fun stopCastRelay() {
        synchronized(castSubtitles) { castSubtitles.clear() }
        targets.entries.removeIf { it.value.lan }
        runCatching { lanSocket?.close() }
        lanSocket = null
    }

    private fun ensureLanStarted(): Pair<String, Int> {
        lanSocket?.takeIf { !it.isClosed }?.let { return (it.inetAddress.hostAddress ?: "") to it.localPort }
        val address = preferredLanAddress()
        val socket = ServerSocket(0, 16, address)
        lanSocket = socket
        Thread({
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                workerExecutor.execute { handle(client, lan = true) }
            }
        }, "aurea-cast-accept").apply { isDaemon = true }.start()
        return (address.hostAddress ?: "") to socket.localPort
    }

    private fun preferredLanAddress(): java.net.Inet4Address {
        val candidates = runCatching { java.net.NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
            .asSequence()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { n ->
                val priority = when {
                    n.name.contains("wlan", true) || n.name.contains("wifi", true) -> 0
                    n.name.startsWith("eth", true) || n.name.startsWith("en", true) -> 1
                    n.name.contains("tun", true) || n.name.contains("wg", true) || n.name.contains("ppp", true) -> 3
                    else -> 2
                }
                n.inetAddresses.toList().asSequence().filterIsInstance<java.net.Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress }
                    .map { priority to it }
            }
            .sortedBy { it.first }.map { it.second }.toList()
        return candidates.firstOrNull() ?: throw SocketException("Phone is not on Wi-Fi. Connect the phone and TV to the same Wi-Fi network.")
    }

    fun release(proxyUrl: String) {
        val id = idFromPath(Uri.parse(proxyUrl).path.orEmpty()) ?: return
        targets.remove(id)
        loggedPerTarget.remove(id)
        activeCalls.remove(id)?.cancel()
    }

    private fun ensureStarted(): Int {
        serverSocket?.takeIf { !it.isClosed }?.let { return it.localPort }
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        serverSocket = socket
        acceptExecutor.execute {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: IOException) { break }
                workerExecutor.execute { handle(client, lan = false) }
            }
        }
        return socket.localPort
    }

    private fun idFromPath(path: String): String? =
        Regex("^/[sc]/([a-f0-9]{32})/").find(path)?.groupValues?.get(1)

    /** `/c/<id>/<base64url(child url)>.<ext>`: an HLS child fetched with the parent's headers. */
    private fun childUrlFromPath(path: String): String? {
        val m = Regex("^/c/[a-f0-9]{32}/([A-Za-z0-9_-]+)").find(path) ?: return null
        return runCatching {
            String(android.util.Base64.decode(m.groupValues[1], android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)
        }.getOrNull()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
    }

    private fun childPath(id: String, absoluteUrl: String): String {
        val b64 = android.util.Base64.encodeToString(absoluteUrl.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        val ext = castExtension(absoluteUrl).let { if (it == "m3u8") "m3u8" else it }
        return "/c/$id/$b64.$ext"
    }

    /** Rewrites every URI in an HLS playlist to a relay child URL. */
    private fun rewriteHls(text: String, baseUrl: String, id: String): String {
        val base = runCatching { java.net.URI(baseUrl) }.getOrNull()
        fun abs(ref: String): String = runCatching { base?.resolve(ref.trim())?.toString() }.getOrNull() ?: ref.trim()
        return text.lineSequence().joinToString("\n") { line ->
            val t = line.trim()
            when {
                t.isEmpty() -> line
                t.startsWith("#") -> Regex("URI=\"([^\"]+)\"").replace(line) { "URI=\"${childPath(id, abs(it.groupValues[1]))}\"" }
                else -> childPath(id, abs(t))
            }
        }
    }

    private fun readHead(input: InputStream): List<String>? {
        val lines = ArrayList<String>()
        val line = StringBuilder()
        var total = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            total++
            if (total > 32 * 1024) return null
            if (b == '\n'.code) {
                val text = line.toString().trimEnd('\r')
                if (text.isEmpty()) return lines
                lines += text
                line.setLength(0)
            } else line.append(b.toChar())
        }
    }

    private fun handle(socket: Socket, lan: Boolean) {
        socket.use { s ->
            s.soTimeout = 60_000
            s.tcpNoDelay = true
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val head = readHead(input) ?: return
            val requestLine = head.firstOrNull()?.split(' ') ?: return
            if (requestLine.size < 2) return
            val method = requestLine[0].uppercase()
            if (lan && serveCastSubtitle(requestLine[1], method, out)) return
            val id = idFromPath(requestLine[1])
            val parent = id?.let { targets[it] }?.takeIf { it.lan == lan }
            if (lan && method == "OPTIONS" && parent != null) {
                out.write(("HTTP/1.1 204 No Content\r\n$CORS\r\nAccess-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(Charsets.ISO_8859_1))
                out.flush(); return
            }
            val childUrl = if (lan) childUrlFromPath(requestLine[1]) else null
            val target = when {
                parent == null -> null
                childUrl != null -> parent.copy(url = childUrl)
                else -> parent
            }
            if (id == null || target == null || (method != "GET" && method != "HEAD")) {
                writeSimple(out, 404, "Not Found")
                return
            }
            val clientHeaders = head.drop(1).mapNotNull { h ->
                val i = h.indexOf(':'); if (i <= 0) null else h.substring(0, i).trim().lowercase() to h.substring(i + 1).trim()
            }.toMap()

            val builder = Request.Builder().url(target.url)
            target.headers.forEach { (k, v) ->
                if (!k.equals("Accept-Encoding", true) && !k.equals("Range", true) && !k.equals("Host", true)) builder.header(k, v)
            }
            builder.header("Accept-Encoding", "identity")
            clientHeaders["range"]?.let { builder.header("Range", it) }
            if (method == "HEAD") builder.head()
            var call = client.newCall(builder.build())
            // Keep at most one upstream transfer per item (single-connection accounts).
            // HLS children on the Cast relay are separate small requests: no cancelling.
            if (childUrl == null) activeCalls.put(id, call)?.cancel()
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val range = clientHeaders["range"]?.removePrefix("bytes=").orEmpty().ifBlank { "all" }
            var upstreamCode = 0
            var tries = 0
            var headersMs = -1L
            val sent = longArrayOf(0L)
            var outcome = "done"
            try {
                // A seek opens a new request. Providers may refuse it briefly (the
                // previous connection is still closing on 1-connection accounts) or
                // because a Stalker link was single-use: wait and retry, and fetch a
                // fresh link once, instead of leaving the TV/player loading forever.
                var first = call.execute()
                var attempt = 0
                var refreshed = false
                while (childUrl == null && attempt < 5 && first.code in RETRY_CODES) {
                    val failed = first.code
                    first.close()
                    attempt++
                    val refresher = targets[id]?.refresh
                    if (failed in EXPIRED_CODES && !refreshed && refresher != null) {
                        refreshed = true
                        val fresh = runCatching { refresher.invoke() }.getOrNull()
                        if (!fresh.isNullOrBlank()) {
                            val parsedFresh = PlaylistUrls.parse(fresh)
                            targets[id]?.let { targets[id] = it.copy(url = parsedFresh.url, headers = it.headers + parsedFresh.headers) }
                            builder.url(parsedFresh.url)
                            parsedFresh.headers.forEach { (k, v) -> if (!k.equals("Range", true)) builder.header(k, v) }
                        }
                    } else {
                        Thread.sleep(600L * attempt)
                    }
                    call = client.newCall(builder.build())
                    activeCalls.put(id, call)
                    first = call.execute()
                }
                tries = attempt
                headersMs = android.os.SystemClock.elapsedRealtime() - startedAt
                first.use { response ->
                    val body = response.body
                    val code = response.code
                    upstreamCode = code
                    val upstreamType = response.header("Content-Type").orEmpty().lowercase()
                    val finalUrl = response.request.url.toString()
                    val looksHls = "mpegurl" in upstreamType ||
                        finalUrl.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".m3u") }
                    if (lan && code in 200..299 && body != null && looksHls && method == "GET") {
                        // Small text playlist: rewrite every URI through this relay.
                        val bytes = body.byteStream().readBytesLimited(4 * 1024 * 1024)
                        val text = String(bytes, Charsets.UTF_8)
                        val payload = if (text.trimStart().startsWith("#EXTM3U")) rewriteHls(text, finalUrl, id).toByteArray(Charsets.UTF_8) else bytes
                        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\n" +
                            "Content-Length: ${payload.size}\r\n$CORS\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.ISO_8859_1))
                        out.write(payload); out.flush()
                        return
                    }
                    val sb = StringBuilder()
                    sb.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n")
                    val contentType = response.header("Content-Type")?.takeIf { it.isNotBlank() }
                        ?: guessContentType(target.url)
                    sb.append("Content-Type: ").append(contentType).append("\r\n")
                    val contentRange = response.header("Content-Range")
                    val length = body?.contentLength() ?: -1L
                    if (length >= 0) sb.append("Content-Length: ").append(length).append("\r\n")
                    if (contentRange != null && code == 206) sb.append("Content-Range: ").append(contentRange).append("\r\n")
                    // Some panels send a non-standard "Accept-Ranges: 0-N". Advertise
                    // byte ranges whenever the upstream evidently supports them.
                    val acceptRanges = response.header("Accept-Ranges")
                    if (code == 206 || contentRange != null || (acceptRanges != null && !acceptRanges.equals("none", true))) {
                        sb.append("Accept-Ranges: bytes\r\n")
                    }
                    if (lan) sb.append(CORS).append("\r\n")
                    // DLNA smart TVs (Samsung, LG…) ask for these before they play a stream.
                    if (lan && clientHeaders.containsKey("getcontentfeatures.dlna.org")) {
                        sb.append("transferMode.dlna.org: Streaming\r\n")
                        sb.append("contentFeatures.dlna.org: ").append(if (contentRange != null || acceptRanges != null) "DLNA.ORG_OP=01" else "DLNA.ORG_OP=00")
                            .append(";DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\r\n")
                    }
                    sb.append("Cache-Control: no-cache\r\nConnection: close\r\n\r\n")
                    out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                    out.flush()
                    if (method == "HEAD" || body == null) return
                    pipe(body.byteStream(), out, sent)
                }
            } catch (_: SocketException) {
                // LibVLC closed the connection (seek/stop): normal.
                outcome = "player_closed"
            } catch (error: IOException) {
                outcome = if (call.isCanceled()) "replaced_or_stopped" else "upstream_error:${error.javaClass.simpleName}"
                runCatching { writeSimple(out, 502, "Bad Gateway") }
            } finally {
                call.cancel()
                activeCalls.remove(id, call)
                if (childUrl == null) note(id, lan, "range=$range upstream=$upstreamCode retries=$tries headersMs=$headersMs " +
                    "sentKb=${sent[0] / 1024} tookMs=${android.os.SystemClock.elapsedRealtime() - startedAt} end=$outcome")
            }
        }
    }

    private const val CORS = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: Range, Content-Type\r\n" +
        "Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges"

    private fun InputStream.readBytesLimited(max: Int): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (buffer.size() < max) {
            val n = read(chunk); if (n < 0) break
            buffer.write(chunk, 0, n)
        }
        return buffer.toByteArray()
    }

    private fun pipe(input: InputStream, out: OutputStream, sent: LongArray) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            sent[0] += read
        }
        out.flush()
    }

    private fun writeSimple(out: OutputStream, code: Int, text: String) {
        out.write("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.flush()
    }

    private fun guessContentType(url: String): String = when (url.substringBefore('?').substringAfterLast('.', "").lowercase()) {
        "mkv" -> "video/x-matroska"
        "mp4", "m4v" -> "video/mp4"
        "avi" -> "video/x-msvideo"
        "webm" -> "video/webm"
        "flv" -> "video/x-flv"
        else -> "video/mp2t"
    }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"; 206 -> "Partial Content"; 301 -> "Moved Permanently"; 302 -> "Found"
        400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
        416 -> "Range Not Satisfiable"; 429 -> "Too Many Requests"; 458, 509 -> "Connection Limit"
        500 -> "Internal Server Error"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"
        else -> "Status"
    }
}
