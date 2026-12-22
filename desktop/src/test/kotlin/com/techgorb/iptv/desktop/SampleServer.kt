package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A made-up provider: /start/x sends VLC on to /file/x with a new token each time, like real ones do. */
class SampleServer(private val folder: File = File("src/test/resources/samples")) : AutoCloseable {
    val agents = ConcurrentLinkedQueue<String>()
    /** Downloads running right now. */
    val open = AtomicInteger()
    private val tokens = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        createContext("/start/") { exchange ->
            exchange.responseHeaders.add("Location", "/file/${exchange.requestURI.path.substringAfterLast('/')}?token=${tokens.incrementAndGet()}")
            exchange.sendResponseHeaders(302, -1); exchange.close()
        }
        createContext("/file/") { exchange ->
            agents += exchange.requestHeaders.getFirst("User-Agent").orEmpty()
            val file = File(folder, exchange.requestURI.path.substringAfterLast('/'))
            // A used link is refused, like the single-use ones.
            if (!file.isFile || exchange.requestURI.query != "token=${tokens.get()}") { exchange.sendResponseHeaders(if (file.isFile) 403 else 404, -1); exchange.close(); return@createContext }
            val from = exchange.requestHeaders.getFirst("Range")?.substringAfter('=')?.substringBefore('-')?.toLongOrNull()
            val length = file.length() - (from ?: 0)
            exchange.responseHeaders.add("Accept-Ranges", "0-${file.length()}")
            if (from != null) exchange.responseHeaders.add("Content-Range", "bytes $from-${file.length() - 1}/${file.length()}")
            open.incrementAndGet()
            try {
                exchange.sendResponseHeaders(if (from == null) 200 else 206, length)
                RandomAccessFile(file, "r").use { input ->
                    input.seek(from ?: 0)
                    val buffer = ByteArray(32 * 1024)
                    while (true) { val n = input.read(buffer); if (n < 0) break; exchange.responseBody.write(buffer, 0, n) }
                }
            } catch (_: java.io.IOException) { } finally { open.decrementAndGet(); exchange.close() }
        }
        start()
    }
    val address = "http://${server.address.hostString}:${server.address.port}"
    override fun close() = server.stop(0)
}
