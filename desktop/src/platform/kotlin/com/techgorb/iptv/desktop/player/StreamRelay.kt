package com.techgorb.iptv.desktop.player

import com.techgorb.iptv.desktop.data.SavedMedia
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
    inner class Stream internal constructor(internal val id: String, internal val url: String, internal val headers: Map<String, String>, internal val saved: SavedMedia? = null) : AutoCloseable {
        val address = "http://127.0.0.1:${server.localPort}/s/$id/media.${if (saved == null) extension(url) else if (saved.parts != null) "m3u8" else saved.type}"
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
    private val client = MediaHttp.client

    init {
        workers.execute {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                workers.execute { runCatching { socket.use(::answer) } }
            }
        }
    }

    /** Providers whose last title was refused every time. */
    private val refusing: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun open(url: String, headers: Map<String, String>, saved: SavedMedia? = null) =
        Stream(UUID.randomUUID().toString().replace("-", ""), url, headers, saved).also { streams[it.id] = it }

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
        if (stream.saved != null) return try { give(stream, stream.saved, if (child) String(Base64.getUrlDecoder().decode(part)) else "", method, head.drop(1).firstOrNull { it.startsWith("range:", true) }?.substringAfter('=')?.trim(), out) } catch (_: IOException) { }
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
        val request = MediaHttp.request(url, stream.url, stream.headers, range)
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
            // A provider that refused the title before as well is left alone: asking on and on can make a block last longer.
            val host = stream.url.substringAfter("://").substringBefore('/')
            val tries = if (child || response.code in MISSING && !stream.worked || !stream.worked && host in refusing) 1 else 4
            if (response.code !in BUSY || attempt >= tries || stream.closed) {
                if (response.isSuccessful) { stream.worked = true; refusing -= host } else if (!child && !stream.worked && !stream.closed && response.code in REFUSED) refusing += host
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
        send(stream, input, out, Long.MAX_VALUE, response.isSuccessful && (range == null || range.replace(" ", "") == "bytes=0-"))
    }

    /** A downloaded title: the bytes come from this PC, decrypted on the way. [wanted] is one of its parts or playlists. */
    private fun give(stream: Stream, saved: SavedMedia, wanted: String, method: String, range: String?, out: OutputStream) {
        val parts = saved.parts
        val number = wanted.substringAfter(':', "0").substringBefore('.').toIntOrNull() ?: return out.reply(404)
        if (parts != null && !wanted.startsWith("part:")) {
            val list = (parts.playlists.getOrNull(number) ?: return out.reply(404)).replace(Regex("(?m)(part|list):\\d+(\\.[a-z0-9]+)?")) {
                "/c/${stream.id}/${Base64.getUrlEncoder().withoutPadding().encodeToString(it.value.toByteArray())}/part${it.groupValues[2].ifEmpty { ".m3u8" }}"
            }.toByteArray()
            out.write("HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${list.size}\r\nConnection: close\r\n\r\n".toByteArray())
            if (method != "HEAD") out.write(list)
            return out.flush()
        }
        if (!saved.file.isFile) { stream.refused = 404; return out.reply(404) }
        val begin = if (parts == null) 0 else parts.start(number.takeIf { it in parts.lengths.indices } ?: return out.reply(404))
        val size = if (parts == null) saved.length else parts.lengths[number]
        val first = range?.substringBefore('-')?.toLongOrNull() ?: range?.substringAfter('-')?.toLongOrNull()?.let { (size - it).coerceAtLeast(0) } ?: 0
        val last = range?.takeIf { !it.startsWith("-") }?.substringAfter('-', "")?.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
        if (first > last) return out.reply(416)
        out.write(("HTTP/1.1 ${if (range == null) "200 OK" else "206 Partial Content"}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${last - first + 1}\r\nAccept-Ranges: bytes\r\n" +
            (if (range == null) "" else "Content-Range: bytes $first-$last/$size\r\n") + "Connection: close\r\n\r\n").toByteArray())
        if (method == "HEAD") return out.flush()
        saved.read(begin + first).use { input -> send(stream, input, out, last - first + 1, first == 0L) }
    }

    private fun send(stream: Stream, input: InputStream, out: OutputStream, count: Long, fromStart: Boolean) {
        val buffer = ByteArray(64 * 1024)
        var look = if (fromStart) HDR_SEARCH else 0
        var left = count
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) break
            left -= read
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
        val REFUSED = setOf(401, 403)
        const val MAX_PLAYLIST = 4 * 1024 * 1024
        const val HDR_SEARCH = 4 * 1024 * 1024
        val pathPattern = Regex("^/([sc])/([a-f0-9]{32})/([A-Za-z0-9_-]+)")
        val uriPattern = Regex("URI=\"([^\"]+)\"")

        /** The file type in the address, which VLC uses as a hint; "ts" when there is none. */
        fun extension(url: String): String = url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', "").substringAfterLast('/')
            .substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "ts"
    }
}

/** Connections for films and channels, for playing and for downloading. */
internal object MediaHttp {
    private class Home(val host: String)

    val client: OkHttpClient = OkHttpClient.Builder()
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

    /** [url] can be a part of the title at [home]; another server gets no login. */
    fun request(url: String, home: String, headers: Map<String, String>, range: String?): Request.Builder {
        val sameServer = host(url).equals(host(home), true)
        val request = Request.Builder().url(url).tag(Home::class.java, Home(host(home)))
        headers.forEach { (name, value) -> if (sameServer || !name.equals("Cookie", true) && !name.equals("Authorization", true)) request.header(name, value) }
        // The exact bytes of the file, so that places in it can be counted.
        request.header("Accept-Encoding", "identity")
        if (range != null) request.header("Range", range)
        return request
    }

    private fun host(url: String) = url.substringAfter("://").substringBefore('/').substringAfterLast('@').substringBefore(':')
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
