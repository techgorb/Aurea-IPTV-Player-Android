package com.techgorb.iptv.desktop.player

import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Stands between VLC and the provider, on this PC only (127.0.0.1). It does what Android's
 * LocalStreamProxy does: every request goes to the provider's own address again with the provider's
 * headers, so expiring links keep working while skipping, and only one download per title is open at
 * a time. HLS playlists are rewritten so their parts take the same way. VLC never sees the provider's
 * address, so it can't end up in one of VLC's own messages.
 */
class StreamRelay : AutoCloseable {
    /** What VLC opens instead of the provider's address. */
    inner class Stream internal constructor(internal val id: String, internal val url: String, internal val headers: Map<String, String>) : AutoCloseable {
        val address = "http://127.0.0.1:${server.localPort}/s/$id/media.${extension(url)}"
        /** Whether the file says it is an HDR film; VLC doesn't tell. */
        @Volatile var isHdr = false; internal set
        /** The provider's last refusal (such as 403), or 0. */
        @Volatile var refused = 0; internal set
        internal val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
        @Volatile internal var main: Call? = null
        @Volatile internal var closed = false
        @Volatile internal var worked = false

        /** Ends the provider's connection at once, so the next title can use it. */
        override fun close() {
            closed = true
            streams.remove(id)
            calls.forEach { it.cancel() }
        }
    }

    private val streams = ConcurrentHashMap<String, Stream>()
    private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newCachedThreadPool { Thread(it, "aurea-relay").apply { isDaemon = true } }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(2, 15, TimeUnit.SECONDS))
        // A redirect to another server must not take the login headers along.
        .addNetworkInterceptor { chain ->
            val home = chain.call().request().tag(Home::class.java)
            val request = chain.request()
            chain.proceed(if (home == null || home.host.equals(request.url.host, true)) request
                else request.newBuilder().removeHeader("Cookie").removeHeader("Authorization").build())
        }
        .build()

    private class Home(val host: String)

    init {
        workers.execute {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                workers.execute { runCatching { socket.use(::answer) } }
            }
        }
    }

    fun open(url: String, headers: Map<String, String>) =
        Stream(UUID.randomUUID().toString().replace("-", ""), url, headers).also { streams[it.id] = it }

    override fun close() {
        streams.values.toList().forEach { it.close() }
        server.close()
        workers.shutdownNow()
    }

    private fun answer(socket: Socket) {
        socket.soTimeout = 60_000
        socket.tcpNoDelay = true
        val out = socket.getOutputStream()
        val head = readHead(BufferedInputStream(socket.getInputStream())) ?: return
        val (method, path) = head.first().split(' ').takeIf { it.size >= 2 } ?: return
        val (_, type, id, part) = pathPattern.find(path)?.groupValues ?: return out.reply(404)
        val stream = streams[id]
        if (stream == null || method != "GET" && method != "HEAD") return out.reply(404)
        val child = type == "c"
        val url = if (child) String(Base64.getUrlDecoder().decode(part)) else stream.url
        val range = head.drop(1).firstOrNull { it.startsWith("range:", true) }?.substringAfter(':')?.trim()
        try {
            fetch(stream, url, method, range, child).use { response -> pass(stream, url, method, range, response, out) }
        } catch (_: IOException) {
            // VLC went away, or the provider did. If nothing was sent yet, this says so.
            if (!stream.closed) runCatching { out.reply(502) }
        }
    }

    private fun fetch(stream: Stream, url: String, method: String, range: String?, child: Boolean): Response {
        val sameServer = !child || host(url).equals(host(stream.url), true)
        val request = Request.Builder().url(url).tag(Home::class.java, Home(host(stream.url)))
        stream.headers.forEach { (name, value) ->
            if (sameServer || !name.equals("Cookie", true) && !name.equals("Authorization", true)) request.header(name, value)
        }
        request.header("Accept-Encoding", "identity")
        if (range != null) request.header("Range", range)
        if (method == "HEAD") request.head()
        var attempt = 0
        while (true) {
            val call = client.newCall(request.build())
            stream.calls += call
            if (stream.closed) call.cancel()
            // The parts of an HLS playlist are small separate downloads; anything else replaces the one before.
            if (!child) { stream.main?.cancel(); stream.main = call }
            val response = try { call.execute() } catch (error: IOException) { stream.calls -= call; throw error }
            // Right after skipping, a one-connection account can still count the connection that was just closed.
            val tries = if (child || response.code in MISSING && !stream.worked) 1 else 4
            if (response.code !in BUSY || attempt >= tries || stream.closed) {
                if (response.isSuccessful) stream.worked = true
                stream.refused = if (response.isSuccessful) 0 else response.code
                return response
            }
            response.close()
            stream.calls -= call
            Thread.sleep(600L * ++attempt)
        }
    }

    private fun pass(stream: Stream, url: String, method: String, range: String?, response: Response, out: OutputStream) {
        val body = response.body ?: return out.reply(502)
        val type = response.header("Content-Type").orEmpty()
        val finalUrl = response.request.url.toString()
        val input = body.byteStream()
        if (response.isSuccessful && method == "GET" && (type.contains("mpegurl", true) || extension(finalUrl).startsWith("m3u") || extension(url).startsWith("m3u"))) {
            val bytes = input.readNBytes(MAX_PLAYLIST)
            val text = String(bytes)
            val playlist = if (text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) rewrite(text, finalUrl, stream.id).toByteArray() else bytes
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${playlist.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(playlist)
            return out.flush()
        }
        val length = body.contentLength()
        out.write(buildString {
            append("HTTP/1.1 ${response.code} ${response.message.ifBlank { "Status" }}\r\nContent-Type: ${type.ifBlank { "application/octet-stream" }}\r\n")
            if (length >= 0) append("Content-Length: $length\r\n")
            val contentRange = response.header("Content-Range")
            if (contentRange != null) append("Content-Range: $contentRange\r\n")
            // Some providers write this header in a way VLC doesn't understand.
            if (contentRange != null || response.header("Accept-Ranges").let { it != null && !it.equals("none", true) }) append("Accept-Ranges: bytes\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.ISO_8859_1))
        out.flush()
        if (method == "HEAD") return
        val buffer = ByteArray(64 * 1024)
        var look = if (response.isSuccessful && (range == null || range.replace(" ", "") == "bytes=0-")) HDR_SEARCH else 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (look > 0) { look -= read; if (Hdr.isMarked(buffer, read)) { stream.isHdr = true; look = 0 } }
            out.write(buffer, 0, read)
        }
        out.flush()
    }

    /** Sends every address in an HLS playlist through the relay. */
    private fun rewrite(text: String, base: String, id: String): String {
        val home = runCatching { URI(base) }.getOrNull()
        fun child(address: String): String {
            val full = runCatching { home!!.resolve(address.trim()).toString() }.getOrDefault(address.trim())
            if (!full.startsWith("http", true)) return address
            return "/c/$id/${Base64.getUrlEncoder().withoutPadding().encodeToString(full.toByteArray())}/part.${extension(full)}"
        }
        return text.lines().joinToString("\n") { line ->
            if (line.isBlank()) line
            else if (line.startsWith("#")) uriPattern.replace(line) { "URI=\"${child(it.groupValues[1])}\"" }
            else child(line)
        }
    }

    private fun readHead(input: InputStream): List<String>? {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) {
            val next = input.read()
            if (next < 0 || text.length > 32 * 1024) return null
            text.append(next.toChar())
        }
        return text.trimEnd().split("\r\n")
    }

    private fun OutputStream.reply(code: Int) { write("HTTP/1.1 $code Status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); flush() }

    private companion object {
        val BUSY = setOf(401, 403, 404, 410, 429, 458, 502, 503, 509)
        val MISSING = setOf(404, 410)
        const val MAX_PLAYLIST = 4 * 1024 * 1024
        const val HDR_SEARCH = 4 * 1024 * 1024
        val pathPattern = Regex("^/([sc])/([a-f0-9]{32})/([A-Za-z0-9_-]+)")
        val uriPattern = Regex("URI=\"([^\"]+)\"")

        fun host(url: String) = url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':')
        /** The file type in the address, which VLC uses as a hint; "ts" when there is none. */
        fun extension(url: String): String = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "").substringAfterLast('/')
            .substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "ts"
    }
}

/** Finds the note "these colours are HDR10" that MKV and MP4 files carry near their start. */
internal object Hdr {
    private val mkv = byteArrayOf(0x55, 0xBA.toByte(), 0x81.toByte(), 16)
    private val mp4 = "colrnclx".toByteArray()

    fun isMarked(data: ByteArray, length: Int): Boolean {
        for (i in 0 until length - 3) {
            if (data[i] == mkv[0] && data[i + 1] == mkv[1] && data[i + 2] == mkv[2] && data[i + 3] == mkv[3]) return true
            if (data[i] == mp4[0] && i + 12 <= length && mp4.indices.all { data[i + it] == mp4[it] }) return data[i + 10].toInt() == 0 && data[i + 11].toInt() == 16
        }
        return false
    }
}
