package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.techgorb.iptv.nativeapp.data.OfflineContentStore
import com.techgorb.iptv.nativeapp.data.OfflineMediaCache
import com.techgorb.iptv.nativeapp.data.OfflineRecord
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Short-lived LAN bridge for Cast receivers. Android's private file/content URIs
 * are not reachable by a Chromecast, so a random-token HTTP endpoint exposes only
 * the selected completed offline VOD while its Cast session is active.
 *
 * FILE downloads and Media3 progressive-cache downloads are supported. Adaptive
 * CACHE records (HLS/DASH/SmoothStreaming) are intentionally rejected rather than
 * falsely exposing a manifest whose segments cannot be mapped to cached bytes yet.
 */
@OptIn(UnstableApi::class)
object AureaOfflineCastServer {
    private data class Active(
        val context: Context,
        val record: OfflineRecord,
        val token: String,
        val socket: ServerSocket,
        val length: Long,
        val file: File?,
        val cacheKey: String?,
        val mimeType: String,
        val executor: ExecutorService
    )

    @Volatile private var active: Active? = null

    @Synchronized
    fun start(context: Context, record: OfflineRecord): String {
        stop()
        require(record.kind.name != "LIVE") { "Live TV cannot be cast from offline storage" }
        val app = context.applicationContext
        val file: File?
        val cacheKey: String?
        val length: Long
        when (record.storageKind) {
            "FILE" -> {
                file = OfflineContentStore.file(app, record)
                require(file.isFile && file.length() > 0L) { "The downloaded file is missing or empty" }
                length = file.length()
                cacheKey = null
            }
            "CACHE" -> {
                require(record.cacheKeyMode == "custom") {
                    "This offline download uses segmented HLS/DASH storage. Cast for segmented downloads is not available yet."
                }
                val key = OfflineMediaCache.progressiveCacheKey(record.cacheId)
                val spans = OfflineMediaCache.get(app).getCachedSpans(key)
                val cachedBytes = spans.sumOf { it.length.coerceAtLeast(0L) }
                require(record.bytes > 0L && cachedBytes >= record.bytes) {
                    "The progressive offline cache is incomplete and cannot be cast yet"
                }
                file = null
                cacheKey = key
                length = record.bytes
            }
            else -> throw IOException("This offline storage format cannot be cast")
        }
        val lanAddress = preferredLanAddress()
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress("0.0.0.0", 0), 16)
        val tokenBytes = ByteArray(24).also(SecureRandom()::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val executor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "AureaOfflineCastClient").apply { isDaemon = true }
        }
        val state = Active(app, record, token, server, length, file, cacheKey, mimeType(record), executor)
        active = state
        thread(name = "AureaOfflineCastHttp", isDaemon = true) {
            while (!server.isClosed) {
                try {
                    val client = server.accept()
                    client.tcpNoDelay = true
                    executor.execute { serve(state, client) }
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    if (server.isClosed) break
                } catch (_: RuntimeException) {
                    if (server.isClosed) break
                }
            }
        }
        return "http://${lanAddress.hostAddress}:${server.localPort}/media/$token"
    }

    @Synchronized
    fun stop() {
        val old = active ?: return
        active = null
        runCatching { old.socket.close() }
        old.executor.shutdownNow()
    }

    fun isActive(): Boolean = active?.socket?.isClosed == false

    private fun serve(state: Active, socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15_000
            val input = BufferedInputStream(client.getInputStream())
            val output = BufferedOutputStream(client.getOutputStream())
            try {
                val requestLine = readAsciiLine(input, 4096) ?: return
                val parts = requestLine.trim().split(Regex("\\s+"))
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.ROOT)
                if (method != "GET" && method != "HEAD") {
                    writeResponse(output, 405, "Method Not Allowed", "text/plain", 0L, emptyMap())
                    return
                }
                val headers = LinkedHashMap<String, String>()
                while (true) {
                    val line = readAsciiLine(input, 8192) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] = line.substring(colon + 1).trim()
                }
                val path = parts[1].substringBefore('?')
                if (path != "/media/${state.token}" || active !== state || state.socket.isClosed) {
                    writeResponse(output, 404, "Not Found", "text/plain", 0L, emptyMap())
                    return
                }
                val range = parseRange(headers["range"], state.length)
                if (range == null) {
                    writeResponse(output, 416, "Range Not Satisfiable", state.mimeType, 0L,
                        mapOf("Content-Range" to "bytes */${state.length}", "Accept-Ranges" to "bytes"))
                    return
                }
                val (start, end, partial) = range
                val bodyLength = (end - start + 1L).coerceAtLeast(0L)
                val extra = linkedMapOf("Accept-Ranges" to "bytes", "Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
                if (partial) extra["Content-Range"] = "bytes $start-$end/${state.length}"
                writeResponse(output, if (partial) 206 else 200, if (partial) "Partial Content" else "OK",
                    state.mimeType, bodyLength, extra, flush = false)
                if (method == "HEAD") {
                    output.flush()
                    return
                }
                if (state.file != null) copyFileRange(state.file, start, bodyLength, output)
                else copyCacheRange(state, start, bodyLength, output)
                output.flush()
            } catch (_: Exception) {
                // Cast receivers may abandon a request when seeking or disconnecting.
                // The endpoint contains no provider credentials and is discarded with the session.
                runCatching { output.flush() }
            }
        }
    }

    private fun copyFileRange(file: File, start: Long, count: Long, output: BufferedOutputStream) {
        RandomAccessFile(file, "r").use { random ->
            random.seek(start)
            copyExactly(random, count, output)
        }
    }

    private fun copyCacheRange(state: Active, start: Long, count: Long, output: BufferedOutputStream) {
        val key = state.cacheKey ?: throw IOException("Offline cache identity is missing")
        val cache = OfflineMediaCache.get(state.context)
        val spans = cache.getCachedSpans(key).filter { it.isCached && it.file != null }.sortedBy { it.position }
        var position = start
        var remaining = count
        val buffer = ByteArray(128 * 1024)
        while (remaining > 0L) {
            val span = spans.firstOrNull { position >= it.position && position < it.position + it.length }
                ?: throw EOFException("The requested offline cache range is not present")
            val available = minOf(remaining, span.position + span.length - position)
            RandomAccessFile(span.file!!, "r").use { random ->
                random.seek(position - span.position)
                var spanRemaining = available
                while (spanRemaining > 0L) {
                    val read = random.read(buffer, 0, minOf(buffer.size.toLong(), spanRemaining).toInt())
                    if (read < 0) throw EOFException("The offline cache span ended unexpectedly")
                    output.write(buffer, 0, read)
                    spanRemaining -= read.toLong()
                }
            }
            position += available
            remaining -= available
        }
    }

    private fun copyExactly(input: RandomAccessFile, count: Long, output: BufferedOutputStream) {
        val buffer = ByteArray(128 * 1024)
        var remaining = count
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read < 0) throw EOFException("The offline file ended unexpectedly")
            output.write(buffer, 0, read)
            remaining -= read.toLong()
        }
    }

    private fun parseRange(raw: String?, length: Long): Triple<Long, Long, Boolean>? {
        if (length <= 0L) return null
        if (raw.isNullOrBlank()) return Triple(0L, length - 1L, false)
        val match = Regex("(?i)^bytes=(\\d*)-(\\d*)$").matchEntire(raw.trim()) ?: return null
        val left = match.groupValues[1]
        val right = match.groupValues[2]
        if (left.isBlank() && right.isBlank()) return null
        val start: Long
        val end: Long
        if (left.isBlank()) {
            val suffix = right.toLongOrNull()?.takeIf { it > 0L } ?: return null
            start = (length - suffix).coerceAtLeast(0L)
            end = length - 1L
        } else {
            start = left.toLongOrNull()?.takeIf { it in 0 until length } ?: return null
            end = if (right.isBlank()) length - 1L else right.toLongOrNull()?.takeIf { it >= start }?.coerceAtMost(length - 1L) ?: return null
        }
        return Triple(start, end, true)
    }

    private fun writeResponse(
        output: BufferedOutputStream,
        status: Int,
        reason: String,
        mime: String,
        length: Long,
        extra: Map<String, String>,
        flush: Boolean = true
    ) {
        val builder = StringBuilder()
            .append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            .append("Content-Type: ").append(mime).append("\r\n")
            .append("Content-Length: ").append(length).append("\r\n")
            .append("Connection: close\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
        extra.forEach { (key, value) -> builder.append(key).append(": ").append(value).append("\r\n") }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.US_ASCII))
        if (flush) output.flush()
    }

    private fun readAsciiLine(input: BufferedInputStream, maximum: Int): String? {
        val bytes = java.io.ByteArrayOutputStream()
        while (bytes.size() < maximum) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.US_ASCII.name())
            if (value == 10) break
            if (value != 13) bytes.write(value)
        }
        return bytes.toString(Charsets.US_ASCII.name())
    }

    private fun preferredLanAddress(): Inet4Address {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
        val candidates = interfaces.asSequence()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { network ->
                val priority = when {
                    network.name.contains("wlan", true) || network.name.contains("wifi", true) -> 0
                    network.name.startsWith("eth", true) || network.name.startsWith("en", true) -> 1
                    network.name.contains("tun", true) || network.name.contains("wg", true) || network.name.contains("ppp", true) -> 3
                    else -> 2
                }
                network.inetAddresses.toList().asSequence().filterIsInstance<Inet4Address>()
                    .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress }
                    .map { priority to it }
            }
            .sortedBy { it.first }
            .map { it.second }
            .toList()
        return candidates.firstOrNull() ?: throw SocketException("No reachable Wi-Fi/LAN address was found. Check that the phone and TV are on the same network and local connections are allowed by the VPN.")
    }

    private fun mimeType(record: OfflineRecord): String {
        record.mimeType.takeIf { it.isNotBlank() }?.let { return it }
        return when (record.extension.lowercase(Locale.ROOT)) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/mp4" // the Cast receiver refuses video/x-matroska
            "webm" -> "video/webm"
            "ts", "m2ts" -> "video/mp2t"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            else -> "application/octet-stream"
        }
    }
}
