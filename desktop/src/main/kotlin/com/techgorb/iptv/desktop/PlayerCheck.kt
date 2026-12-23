package com.techgorb.iptv.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.techgorb.iptv.desktop.player.Effects
import com.techgorb.iptv.desktop.player.OpenRequest
import com.techgorb.iptv.desktop.player.PictureFit
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.desktop.player.VlcEngine
import com.techgorb.iptv.desktop.ui.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import java.awt.Robot
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** The build's test of the packaged player: real files in a real window, and a look at the colours on the screen. */
object PlayerCheck {
    fun of(samples: File?): List<Pair<String, () -> String>> = if (samples == null) emptyList() else listOf("full screen" to { FullScreen.check() }, "player" to { play(samples) })

    private fun play(samples: File): String {
        val lines = mutableListOf<String>()
        var problem: Throwable? = null
        var arrows = 0
        val engine = VlcEngine { problem = problem ?: it }
        val begun = System.nanoTime()
        engine.prepare()
        val server = serve(samples)
        application(exitProcessOnExit = false) {
            Window(::exitApplication, rememberWindowState(position = WindowPosition(40.dp, 40.dp), size = DpSize(800.dp, 480.dp)), title = "Aurea player check", undecorated = true, alwaysOnTop = true,
                onPreviewKeyEvent = { if (it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft) arrows++; false }) {
                Video(engine.frames, PictureFit.FIT, { engine.isHdr }, Modifier.fillMaxSize())
                LaunchedEffect(Unit) {
                    try {
                        lines += "VLC ${withContext(Dispatchers.IO) { engine.version }} drawing=${window.renderApi} graphics=${withContext(Dispatchers.IO) { engine.graphics }} ready after ${ms(begun)} ms"
                        delay(1500)
                        for (name in listOf("movie.mkv", "sd.ts", "tv.ts", "hdr.mkv")) for (hardware in listOf(true, false)) {
                            val opened = System.nanoTime()
                            engine.open(OpenRequest(PlayLinks.Link("http://127.0.0.1:${server.localPort}/$name", emptyMap()), false, hardware = hardware))
                            while (engine.frames.picture == null || !engine.playback.value.started) { check(ms(opened) < 20_000) { "$name doesn't start: ${engine.playback.value}" }; delay(10) }
                            val start = ms(opened)
                            val before = engine.frames.count
                            delay(2000)
                            val rate = (engine.frames.count - before) / 2
                            // The green bar is in the middle of every sample.
                            val at = window.locationOnScreen
                            fun look() = Robot().getPixelColor(((at.x + window.width / 2)), at.y + window.height * 3 / 10)
                            fun java.awt.Color.isGreen() = green > 150 && red < 70 && blue < 70
                            var color = look(); val first = color; val looked = System.nanoTime()
                            // A busy build machine can paint late, or have something in front for a moment.
                            while (!color.isGreen() && ms(looked) < 8000) { delay(200); color = look() }
                            lines += "$name hardware=$hardware first picture ${start} ms, $rate pictures/s, green bar ${color.red},${color.green},${color.blue}" +
                                if (first == color) "" else " after ${ms(looked)} ms, before that ${first.red},${first.green},${first.blue}"
                            check(color.isGreen()) { lines.joinToString("\n") }
                            engine.stop()
                            while (engine.frames.picture != null) delay(10)
                        }
                        // How subtitles look and the equalizer: both need parts of VLC that are easily left out.
                        var presets = 0
                        engine.presets { presets = it.size; engine.setEffects(Effects(equalizer = it.last().values, subtitleSize = 190, subtitleColour = 0xFFE14D, subtitleBox = true)) }
                        engine.soundDevices { }
                        delay(500)
                        engine.open(OpenRequest(PlayLinks.Link("http://127.0.0.1:${server.localPort}/chapters.mkv", emptyMap()), false, startAt = 10_000, hardware = false))
                        fun yellow() = engine.frames.screenshot(false)?.let { shot -> Bitmap.makeFromImage(shot).let { bits -> (0 until shot.width).sumOf { x -> (0 until shot.height).count { y ->
                            bits.getColor(x, y).let { c -> (c shr 16 and 255) > 190 && (c shr 8 and 255) > 170 && (c and 255) < 140 } } } } } ?: 0
                        val asked = System.nanoTime(); var letters = 0
                        while (letters < 60 && ms(asked) < 20_000) {
                            delay(200)
                            engine.playback.value.let { if (it.subtitleId < 0) it.subtitles.firstOrNull()?.let { track -> engine.selectSubtitle(track.id) } }
                            letters = yellow()
                        }
                        lines += "subtitles: $letters yellow points, chapters=${engine.playback.value.chapters.size} presets=$presets"
                        check(letters >= 60 && presets > 10 && engine.playback.value.chapters.size == 3) { "how it should look and sound: ${engine.playback.value}" }
                        engine.stop()
                        // The arrow keys arrive in the window, in full screen and after it.
                        val full = FullScreen(window)
                        window.toFront(); window.requestFocus(); delay(300)
                        Robot().run { mouseMove(window.x + 60, window.y + 60); mousePress(InputEvent.BUTTON1_DOWN_MASK); mouseRelease(InputEvent.BUTTON1_DOWN_MASK) }
                        for (where in listOf("window", "full screen", "window again")) {
                            if (where == "full screen") full.enter() else if (full.on) full.leave()
                            delay(500)
                            val had = arrows
                            Robot().run { keyPress(KeyEvent.VK_LEFT); keyRelease(KeyEvent.VK_LEFT) }
                            delay(500)
                            lines += "arrow key in the $where: ${arrows > had}"
                            check(arrows > had) { "the arrow key doesn't arrive in the $where" }
                        }
                        // As people really use it: closed while still connecting, or in the middle, again and again, with the media keys on.
                        val names = listOf("stall/tv.ts", "tv.ts", "stall/movie.mkv", "sd.ts", "missing.ts")
                        repeat(30) { round ->
                            val keys = WindowsMedia.MediaKeys { }
                            engine.open(OpenRequest(PlayLinks.Link("http://127.0.0.1:${server.localPort}/${names[round % names.size]}", emptyMap()), true, hardware = true))
                            WindowsMedia.keepAwake()
                            delay(listOf(20L, 150, 400, 900, 60, 1300)[round % 6])
                            if (round % 3 != 0) engine.stop() // otherwise straight to the next one
                            keys.close()
                        }
                        engine.stop()
                        delay(1500)
                        lines += "opened and closed quickly 30 times"
                    } catch (error: Throwable) { problem = problem ?: error }
                    exitApplication()
                }
            }
        }
        engine.close(); server.close()
        problem?.let { throw IllegalStateException(lines.joinToString("\n") + "\n" + it.stackTraceToString().take(1500)) }
        return "ok\n" + lines.joinToString("\n") { "  $it" }
    }

    private fun ms(since: Long) = (System.nanoTime() - since) / 1_000_000

    /** The smallest web server that VLC is happy with. */
    private fun serve(folder: File): ServerSocket {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                thread(isDaemon = true) { runCatching { socket.use {
                    val input = it.getInputStream().bufferedReader()
                    val name = input.readLine().split(' ')[1].removePrefix("/")
                    val from = generateSequence { input.readLine().takeIf { line -> !line.isNullOrEmpty() } }.toList()
                        .firstOrNull { line -> line.startsWith("range:", true) }?.substringAfter('=')?.substringBefore('-')?.toInt()
                    val file = File(folder, name.removePrefix("stall/"))
                    if (!file.isFile) { it.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return@use }
                    val data = file.readBytes()
                    it.getOutputStream().run {
                        write(("HTTP/1.1 ${if (from == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $from-${data.size - 1}/${data.size}"}\r\n" +
                            "Accept-Ranges: bytes\r\nContent-Length: ${data.size - (from ?: 0)}\r\nConnection: close\r\n\r\n").toByteArray())
                        // A provider that stops sending after the start.
                        if (name.startsWith("stall/")) { write(data, from ?: 0, minOf(60_000, data.size - (from ?: 0))); flush(); Thread.sleep(20_000) }
                        else { write(data, from ?: 0, data.size - (from ?: 0)); flush() }
                    }
                } } }
            }
        }
        return server
    }
}
