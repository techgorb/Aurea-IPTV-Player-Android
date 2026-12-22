package com.techgorb.iptv.nativeapp

import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/** A made-up provider on this computer. [reply] gets the query's `action` and returns status and body. */
class TestServer(private val reply: (action: String, userAgent: String) -> Pair<Int, ByteArray>) : AutoCloseable {
    val userAgents = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            val agent = exchange.requestHeaders.getFirst("User-Agent").orEmpty()
            userAgents += agent
            val action = Regex("action=([^&]+)").find(exchange.requestURI.rawQuery.orEmpty())?.groupValues?.get(1).orEmpty()
            val (status, body) = reply(action, agent)
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }
    val url = "http://${server.address.hostString}:${server.address.port}"
    init { CorePlatform.install(DesktopCorePlatform) }
    override fun close() = server.stop(0)
}
