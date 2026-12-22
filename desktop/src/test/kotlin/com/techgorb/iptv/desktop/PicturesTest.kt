package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.ui.Pictures
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/** Posters are made small, kept on disk, and a missing one is asked for once. */
class PicturesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun smallKeptAndNotAskedTwice() {
        fun png(w: Int, h: Int, type: Int = BufferedImage.TYPE_INT_RGB) = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, type), "png", it) }.toByteArray()
        val asked = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { e ->
                asked += e.requestURI.path
                val body = when (e.requestURI.path) { "/poster" -> png(1000, 1500); "/logo" -> png(60, 40, BufferedImage.TYPE_INT_ARGB); "/page" -> "<html>".toByteArray(); else -> null }
                e.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1); if (body != null) e.responseBody.write(body); e.close()
            }
            start()
        }
        val at = "http://127.0.0.1:${server.address.port}"
        runBlocking {
            val pictures = Pictures(temp.root)
            pictures.load("$at/poster", 240)!!.let { assertEquals(240 to 360, it.width to it.height) }
            assertNotNull(pictures.ready("$at/poster", 240)); assertNull(pictures.ready("$at/poster", 320))
            assertEquals(60, pictures.load("$at/logo", 80)!!.width)
            repeat(2) { assertNull(pictures.load("$at/missing", 240)); assertNull(pictures.load("$at/page", 240)); assertNull(pictures.load("not a link", 240)) }
            assertEquals(listOf("/poster", "/logo", "/missing", "/page"), asked.toList())
            // Another start of the app: from the disk.
            asked.clear()
            assertEquals(240, Pictures(temp.root).load("$at/poster", 240)!!.width)
            assertTrue(asked.isEmpty())
            assertEquals(2, temp.root.listFiles()!!.size)
            assertEquals(40, (1..40).map { i -> async { pictures.load("$at/poster?$i", 160) } }.awaitAll().filterNotNull().size)
        }
        server.stop(0)
    }
}
