package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.player.OpenRequest
import com.techgorb.iptv.desktop.player.Phase
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.desktop.player.Playback
import com.techgorb.iptv.desktop.player.VlcEngine
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Real VLC, real files, through the relay. Skipped where VLC or the sample files are missing. */
class VlcEngineTest {
    private val errors = mutableListOf<Throwable>()
    private lateinit var engine: VlcEngine
    private lateinit var server: SampleServer

    @Before fun start() {
        assumeTrue("VLC is not here", VlcEngine.isHere)
        server = SampleServer()
        engine = VlcEngine(listOf("--aout=dummy")) { errors += it }
    }
    @After fun stop() { if (::engine.isInitialized) { engine.close(); server.close(); assertEquals(emptyList<Throwable>(), errors) } }

    private fun open(name: String, startAt: Long = 0, live: Boolean = false) =
        engine.open(OpenRequest(PlayLinks.Link("${server.address}/start/$name", mapOf("User-Agent" to "Aurea test", "Referer" to "http://ref.example/")), live, startAt))
    private fun waitFor(what: String, seconds: Int = 20, test: (Playback) -> Boolean): Playback {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) { engine.playback.value.let { if (test(it)) return it }; Thread.sleep(20) }
        throw AssertionError("$what: ${engine.playback.value} $errors")
    }
    private fun picture(name: String) = engine.frames.screenshot(engine.isHdr)!!.also {
        File("build/screens/player-$name.png").apply { parentFile.mkdirs() }.writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun playsSkipsAndSwitches() {
        val begun = System.nanoTime()
        open("movie.mkv", startAt = 5_000)
        waitFor("starts") { it.started && it.audio.size == 2 && it.subtitles.size == 1 && engine.frames.picture != null }
        println("First picture and sound after ${(System.nanoTime() - begun) / 1_000_000} ms")
        val playing = engine.playback.value
        assertTrue("goes on where it stopped: $playing", playing.position in 4_000..9_000)
        assertTrue(playing.length in 11_000..41_000 && playing.seekable)
        engine.selectSubtitle(playing.subtitles.single().id)
        waitFor("subtitle on") { it.subtitleId == playing.subtitles.single().id }
        engine.selectAudio(playing.audio[1].id)
        waitFor("other sound") { it.audioId == playing.audio[1].id }
        engine.seek(9_000)
        waitFor("skips") { it.phase == Phase.PLAYING && it.position in 9_100..11_500 }
        picture("subtitles").let { assertEquals(1920 to 1080, it.width to it.height) }
        engine.pause(true)
        waitFor("pauses") { it.phase == Phase.PAUSED }
        // The provider saw our headers on every request, after its redirect too.
        assertTrue(server.agents.isNotEmpty() && server.agents.all { it == "Aurea test" })
        val second = System.nanoTime()
        open("sd.ts", live = true)
        waitFor("next title") { it.started && engine.frames.picture?.height == 576 }
        println("Next title after ${(System.nanoTime() - second) / 1_000_000} ms")
        waitFor("wide picture") { kotlin.math.abs(engine.frames.picture!!.aspect - 16f / 9) < 0.02f }
        picture("sd")
        assertTrue("one connection at a time", server.open.get() <= 1)
    }

    @Test fun soundsAndLooksAsChosen() {
        val presets = mutableListOf<com.techgorb.iptv.desktop.player.Preset>()
        engine.presets { presets += it }
        open("chapters.mkv", startAt = 5_000)
        val now = waitFor("starts") { it.started && it.chapters.size == 3 && it.subtitles.size == 1 && engine.frames.picture != null }
        assertEquals(listOf("Beginning" to 0L, "Middle" to 20_000L, "The end" to 40_000L), now.chapters.map { it.name to it.at })
        assertTrue("$presets", presets.size > 10 && presets.all { it.values.size == 11 })
        var details = emptyList<Pair<String, String>>()
        engine.details { details = it }
        engine.selectSubtitle(now.subtitles.single().id); waitFor("subtitle on") { it.subtitleId == now.subtitles.single().id }
        engine.setEffects(com.techgorb.iptv.desktop.player.Effects(equalizer = presets.last().values, stereo = 3, deinterlace = true))
        engine.nextFrame()
        val still = waitFor("a single picture") { it.phase == Phase.PAUSED }.position
        engine.nextFrame(); Thread.sleep(500)
        assertTrue(engine.playback.value.phase == Phase.PAUSED && engine.playback.value.position in still..still + 1_500)
        assertTrue("$details", details.first().let { it.first == "Picture" && "320 × 180" in it.second && "5 pictures" in it.second } && details.any { it.first == "Sound" })
        // White letters, then yellow ones, which are bigger. A line shows a moment after its track was chosen: VLC has read ahead.
        fun letters(yellow: Boolean): Int {
            val ready = waitFor("plays on") { it.started && it.phase == Phase.PLAYING && it.subtitles.size == 1 }
            if (ready.subtitleId < 0) engine.selectSubtitle(ready.subtitles.single().id)
            var most = 0
            for (n in 1..60) {
                Thread.sleep(150)
                val shot = engine.frames.screenshot(false) ?: continue
                val bits = org.jetbrains.skia.Bitmap.makeFromImage(shot)
                val count = (0 until shot.width).sumOf { x -> (0 until shot.height).count { y -> bits.getColor(x, y).let { c ->
                    val (r, g, b) = Triple(c shr 16 and 255, c shr 8 and 255, c and 255); if (yellow) r > 190 && g > 170 && b < 140 else r > 200 && g > 200 && b > 200 } } }
                if (count > most) { most = count; picture(if (yellow) "letters-yellow" else "letters") } else if (most > 0) break
            }
            return most
        }
        engine.setEffects(com.techgorb.iptv.desktop.player.Effects()); open("chapters.mkv", startAt = 22_000); val normal = letters(false)
        engine.setEffects(com.techgorb.iptv.desktop.player.Effects(subtitleSize = 190, subtitleColour = 0xFFE14D, subtitleBox = true)); open("chapters.mkv", startAt = 22_000); val big = letters(true)
        println("LETTERS $normal $big")
        assertTrue("$normal $big", normal > 0 && big > normal * 2)
    }

    /** Ten seconds back, once and three times quickly, in films with and without a length, and going on where a film stopped. */
    @Test fun goesBack() {
        for (name in listOf("slow.mkv", "slow.ts")) {
            open(name, startAt = 45_000)
            waitFor("$name goes on") { it.started && it.phase == Phase.PLAYING && it.position in 39_000..55_000 }
            waitFor("$name has a length") { it.length > 50_000 }
            Thread.sleep(600)
            val from = engine.playback.value.position
            engine.seek(from - 10_000)
            waitFor("$name goes back") { it.phase == Phase.PLAYING && it.position in from - 15_000..from - 3_000 && it.position != from - 10_000 }
            Thread.sleep(600)
            val again = engine.playback.value.position
            repeat(3) { engine.seek(engine.playback.value.position - 10_000); Thread.sleep(120) }
            waitFor("$name goes back three times") { it.phase == Phase.PLAYING && it.position in again - 35_000..again - 22_000 && it.position != again - 30_000 }
        }
    }

    @Test fun saysWhenItCannotPlay() {
        open("missing.mkv")
        assertEquals(404, waitFor("fails") { it.phase == Phase.FAILED || it.phase == Phase.ENDED }.refused)
    }

    @Test fun hdrFilm() {
        open("hdr.mkv")
        waitFor("starts") { it.started && engine.frames.picture?.tenBit == true }
        waitFor("is seen as HDR") { engine.isHdr }
        val begun = System.nanoTime()
        picture("hdr")
        println("Drawing one 4K HDR picture without a graphics card: ${(System.nanoTime() - begun) / 1_000_000} ms")
    }
}
