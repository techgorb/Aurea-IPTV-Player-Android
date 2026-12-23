package com.techgorb.iptv.desktop

import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.player.*
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.Updates
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.ui.AppState
import com.techgorb.iptv.desktop.ui.AureaApp
import com.techgorb.iptv.desktop.ui.PcServices
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import javax.imageio.ImageIO

/** The real screens with a made-up provider: first start, adding sources, browsing, settings and the log. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class AppJourneyTest {
    @get:Rule val temp = TemporaryFolder()
    private var clipboard = ""
    private var picked: File? = null
    private var page = ""
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val pc = object : PcServices {
        override fun pickPlaylist() = picked
        override fun openPage(address: String) { page = address }
        override fun pickSaveFile(name: String) = File(temp.root, name)
        override fun openFolder(folder: File) = Unit
        override fun copy(text: String) { clipboard = text }
        override fun paste() = clipboard
        override fun pickSubtitle(): File? = null
        override val pictures get() = File(temp.root, "Pictures")
    }
    private val secrets = object : SecretStore {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(stored: String) = stored.reversed()
    }
    private val channels = (1..700).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Example Channel ${"%03d".format(it)}","category_id":"${1 + it % 3}"}""" }
    private val replies = mapOf(
        "releases" to """[{"tag_name":"windows-v0.0.2","body":"- **Something new.** It works like this.\n- Something else is better too.","assets":[{"name":"Aurea-Windows-0.0.2.zip","size":9,"digest":"sha256:${"0".repeat(64)}","browser_download_url":"https://example/a.zip"}]}]""",
        "login" to """{"user_info":{"auth":1},"server_info":{}}""",
        "get_live_categories" to """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"},{"category_id":"3","category_name":"Music"}]""",
        "get_vod_categories" to """[{"category_id":"2","category_name":"Drama"}]""",
        "get_series_categories" to """[{"category_id":"3","category_name":"Shows"}]""",
        "get_live_streams" to channels,
        "get_vod_streams" to """[{"stream_id":10,"name":"Example Story","category_id":"2","container_extension":"mkv","added":"1700000000","stream_icon":"HOST/pic/0"}${(1..60).joinToString("") { """,{"stream_id":${100 + it},"name":"Made-up Film $it with a rather long title","category_id":"2","container_extension":"mkv","added":"${1600000000 + it}","stream_icon":"HOST/pic/$it"}""" }}]""",
        "get_short_epg" to guide(-1..8), "get_simple_data_table" to guide(-30..8),
        "get_series_info" to """{"episodes":{"1":[${(1..12).joinToString(",") { """{"id":"${100 + it}","title":"Example Show - S01E${"%02d".format(it)}","season":1,"episode_num":$it,"container_extension":"mkv"}""" }}],"2":[{"id":"201","title":"Example Show - S02E01","season":2,"episode_num":1,"container_extension":"mkv"}]}}""",
        "get_series" to """[{"series_id":20,"name":"Example Show","category_id":"3","cover":"HOST/pic/7"}]""",
    )

    private fun guide(hours: IntRange): String {
        val start = System.currentTimeMillis() / 3_600_000 * 3600
        fun b64(text: String) = java.util.Base64.getEncoder().encodeToString(text.toByteArray())
        return hours.joinToString(",", """{"epg_listings":[""", "]}") { """{"title":"${b64("Programme ${it + 31}")}","description":"${b64("What happens in it.")}","start_timestamp":"${start + it * 3600}","stop_timestamp":"${start + (it + 1) * 3600}","start":"2026-01-02 03:00:00","has_archive":${if (it < 0) 1 else 0}}""" }
    }

    private fun madeUpPicture(number: Int): ByteArray {
        val image = java.awt.image.BufferedImage(600, 900, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.createGraphics().run {
            paint = java.awt.GradientPaint(0f, 0f, java.awt.Color.getHSBColor(number * 0.13f, 0.6f, 0.7f), 600f, 900f, java.awt.Color.getHSBColor(number * 0.13f + 0.2f, 0.8f, 0.25f))
            fillRect(0, 0, 600, 900); color = java.awt.Color(255, 255, 255, 60); fillOval(150, 250, 300, 300); dispose()
        }
        return java.io.ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray()
    }

    private fun journey(width: Int = 1280, height: Int = 760, engine: PlaybackEngine = FakeEngine(), tmdb: PretendTmdb? = null, test: DesktopComposeUiTest.(AppState, String) -> Unit) {
        CorePlatform.install(DesktopCorePlatform)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                val query = exchange.requestURI.rawQuery.orEmpty()
                val action = Regex("action=([^&]+)").find(query)?.groupValues?.get(1) ?: "login"
                val body = (if ("password=wrong" in query) """{"user_info":{"auth":0}}""" else replies[action].orEmpty().replace("HOST", "http://" + exchange.requestHeaders.getFirst("Host"))).toByteArray()
                // Films, episodes and channels are real files. Two pictures a second: a test waits until the screen is still.
                val path = exchange.requestURI.path; asked += path
                if (path.startsWith("/pic/")) {
                    val number = path.substringAfterLast('/').toInt()
                    // Every fifth one is missing, as with real providers.
                    val picture = if (number % 5 == 4) null else madeUpPicture(number)
                    exchange.sendResponseHeaders(if (picture == null) 404 else 200, picture?.size?.toLong() ?: -1)
                    runCatching { exchange.responseBody.use { if (picture != null) it.write(picture) } }
                    return@createContext
                }
                if (path.startsWith("/movie/") || path.startsWith("/series/") || path.startsWith("/live/") || path.startsWith("/timeshift/")) {
                    val file = File("src/test/resources/samples", if (path.startsWith("/live/")) "slow.ts" else "slow.mkv").readBytes()
                    val from = exchange.requestHeaders.getFirst("Range")?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
                    if (from > 0) exchange.responseHeaders.add("Content-Range", "bytes $from-${file.size - 1}/${file.size}")
                    exchange.responseHeaders.add("Accept-Ranges", "bytes")
                    exchange.sendResponseHeaders(if (from > 0) 206 else 200, (file.size - from).toLong())
                    runCatching { exchange.responseBody.use { it.write(file, from, file.size - from) } }
                    return@createContext
                }
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        val folder = DataFolder(temp.newFolder(), true)
        val settings = FileSettings(folder.settings)
        val log = AppLog(folder.logs, settings)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            Library(folder.database, secrets, settings).use { library ->
                log.sources = library::sources
                val sources = SourceManager(library, settings, log, folder, scope)
                runBlocking { sources.open() }
                val links = PlayLinks(settings)
                val episodes = Episodes(library, links)
                val downloads = com.techgorb.iptv.desktop.data.Downloads(library, links, settings, folder, folder.downloads, log, scope)
                val player = Player(engine, library, links, episodes, WatchMemory(FileSettings(folder.history)), settings, log, scope, downloads)
                val state = AppState("Version 0", folder, settings, log, library, sources, scope, pc, player, episodes, downloads,
                    Updates("0.0.1", temp.newFolder(), folder, settings, log, "http://${server.address.hostString}:${server.address.port}/releases?action=releases", "https://example/"), tmdb?.address ?: "http://127.0.0.1:9", tmdb?.images ?: "http://127.0.0.1:9")
                val slow = whenSlow { "${player.item?.name} ${player.view} ${player.status} ${player.error} ${engine.playback.value.copy(audio = emptyList(), subtitles = emptyList())} pictures=${engine.frames.count}" }
                runDesktopComposeUiTest(width, height) {
                    setContent { AureaApp(state) }
                    test(state, "http://${server.address.hostString}:${server.address.port}")
                }
                slow.interrupt()
                player.close(); engine.close(); downloads.close()
                scope.cancel()
            }
        } finally { server.stop(0); settings.close() }
    }

    /** Says where a test is that takes unusually long: the test itself only says that its minute is over. */
    private fun whenSlow(about: () -> String): Thread {
        val test = Thread.currentThread()
        return Thread {
            try {
                Thread.sleep(45_000)
                repeat(4) {
                    println("Slow: ${about()}")
                    Thread.getAllStackTraces().filterKeys { it === test || it.name.startsWith("AWT-EventQueue") || it.name.startsWith("aurea") || it.name.startsWith("vlc") }.forEach { (thread, stack) ->
                        println("  ${thread.name} ${thread.state}"); stack.filter { "techgorb" in it.className || "compose" in it.className || "jna" in it.className }.take(14).forEach { println("    $it") }
                    }
                    Thread.sleep(3_000)
                }
            } catch (_: InterruptedException) { }
        }.apply { isDaemon = true; start() }
    }

    private fun DesktopComposeUiTest.picture(name: String) {
        waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(captureToImage().toAwtImage(), "png", file)
    }
    /** The app itself: a tooltip is a second layer, and one can open wherever the last click left the mouse. */
    private fun DesktopComposeUiTest.screen() = onAllNodes(isRoot()).onFirst()
    private fun DesktopComposeUiTest.waitForText(text: String, part: Boolean = false) =
        waitUntil("'$text' is shown", 15_000) { onAllNodesWithText(text, substring = part).fetchSemanticsNodes().isNotEmpty() }
    private fun DesktopComposeUiTest.type(field: String, text: String) =
        onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription(field)).performTextInput(text)

    @Test fun firstStartToBrowsing() = journey { state, address ->
        onNodeWithText("Media player only").assertIsDisplayed()
        picture("1-first-start")
        onNodeWithText("I understand").performClick()
        picture("2-welcome")
        onNodeWithText("Add your first source").performClick()
        onNodeWithText("Xtream Codes").performClick()
        onNodeWithText("Save and load").performClick()
        onNodeWithText("Enter the server address.").assertIsDisplayed()
        // A pasted provider link brings its own login.
        clipboard = "$address/get.php?username=me&password=wrong&type=m3u_plus\nsecond line"
        onNodeWithText("Paste").performClick()
        type("Name", "Living room")
        picture("3-add-source")
        onNodeWithText("Save and load").performClick()
        waitForText("The provider didn't accept the login", part = true)
        picture("4-wrong-login")
        onNodeWithContentDescription("Edit").performClick()
        type("Password", "x") // now "x" + the saved one: any other password is accepted
        onNodeWithText("Save and load").performClick()
        waitForText("700 live  ·  61 movies  ·  1 series", part = true)
        waitForText("Updated", part = true)
        picture("5-sources")

        onNodeWithContentDescription("Home").performClick()
        waitForText("Recently added movies"); waitForText("Recently added series")
        // Sources are in Settings once there is something to watch.
        onNodeWithText("Living room").assertDoesNotExist(); onNodeWithText("Add source").assertDoesNotExist()
        // The spotlight starts with the newest, and follows the mouse.
        onNodeWithText("Details").assertIsDisplayed(); picture("6-home")
        onAllNodesWithText("Example Show").onFirst().performMouseInput { moveTo(center) }
        waitForText("Episodes"); picture("6-home-pointed")
        onNodeWithContentDescription("Live").performClick()
        waitForText("Example Channel 001")
        val clicked = System.nanoTime()
        onAllNodesWithText("Sports")[0].performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Example Channel 003").fetchSemanticsNodes().isEmpty() }
        println("Category shown after ${(System.nanoTime() - clicked) / 1_000_000} ms")
        waitForText("Example Channel 001")
        picture("7-live")

        // Ctrl+3 is Movies, from anywhere.
        onNodeWithContentDescription("Home").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Three) } }
        waitForText("Example Story")
        assertEquals("Movies", state.screen.label)

        onNodeWithContentDescription("Settings").performClick()
        onNodeWithText("App log").performClick()
        waitForText("REFRESH_FINISHED", part = true)
        onNodeWithText("Copy").performClick()
        picture("8-log")
        listOf(address.removePrefix("http://"), "wrong", "username").forEach { assertFalse(it, it in clipboard) }
        assertTrue("REFRESH_FAILED" in clipboard && "Living room" in clipboard)
        onNodeWithText("About & disclaimer").performClick()
        picture("9-about")
        onNodeWithText("Check for updates").performClick()
        waitForText("Aurea 0.0.2 is available"); picture("9-update")
        onNodeWithText("Skip this version").performClick()
        onNodeWithText("Sources").performClick()
        onNodeWithContentDescription("Remove").performClick()
        picture("10-remove")
        onAllNodesWithText("Remove")[0].performClick()
        waitForText("You haven't added a source yet.")
    }

    @Test fun playlistFileInASmallWindow() = journey(1024, 640) { state, _ ->
        onNodeWithText("I understand").performClick()
        onNodeWithContentDescription("Live").performClick()
        onNodeWithText("Add your first source").performClick()
        picked = temp.newFile("My channels.m3u").apply { writeText("#EXTM3U\n#EXTINF:-1 group-title=\"News\",Example News\nhttp://media.example/live/1.ts\n") }
        onNodeWithText("Import playlist file…").performClick()
        waitForText("My channels.m3u")
        picture("11-small-file")
        onNodeWithText("Save and load").performClick()
        waitForText("1 live  ·  0 movies", part = true)
        assertEquals("My channels", state.sources.sources.value!!.single().source.name)
        waitForText("Updated", part = true)
        onNodeWithContentDescription("Live, selected").assertDoesNotExist()
        onNodeWithContentDescription("Live").performClick()
        waitForText("Example News")
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("All channels").fetchSemanticsNodes().size == 1 }
        picture("12-small-live")
        onNodeWithContentDescription("Movies").performClick()
        waitForText("No movies in your sources")
        onNodeWithText("No movies in your sources").assertIsDisplayed()
    }

    /** With real VLC where it is installed: a film, going on where it stopped, a series and channels. */
    @Test fun playing() {
        assumeTrue("VLC is not here", VlcEngine.isHere)
        val problems = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        journey(engine = VlcEngine(listOf("--aout=dummy")) { problems += it }) { state, address ->
            val player = state.player
            fun playing(what: String) = waitUntil(what, 20_000) { player.engine.playback.value.let { it.started && it.phase == Phase.PLAYING } && player.engine.frames.picture != null && player.status == null }
            fun key(key: Key) = screen().performKeyInput { pressKey(key) }
            onNodeWithText("I understand").performClick()
            runBlocking { state.sources.save(com.techgorb.iptv.nativeapp.data.Source(0, "Home", com.techgorb.iptv.nativeapp.data.SourceType.XTREAM, address, "me", "pw")) }
            waitForText("Movies")
            waitUntil("loaded", 20_000) { state.sources.sources.value?.singleOrNull()?.let { it.progress == null && it.movies == 61 } == true }
            onNodeWithContentDescription("Movies").performClick()
            waitForText("Example Story")
            waitUntil("the posters are there", 10_000) { listOf(0, 1, 10, 11, 12, 13).all { state.pictures.ready("$address/pic/$it", 240) != null } }
            picture("40-posters")
            type("Search", "film 60"); waitForText("Made-up Film 60", part = true)
            waitUntil("only that one", 5_000) { onAllNodesWithText("Example Story").fetchSemanticsNodes().isEmpty() }
            onNodeWithContentDescription("Clear search").performClick()
            waitForText("Example Story")
            onNodeWithText("A–Z", substring = true).performClick(); waitForText("Top rated"); picture("42-sort")
            onNodeWithText("Oldest added").performClick(); waitForText("Made-up Film 1 ", part = true); picture("42-oldest")
            onNodeWithText("Oldest added", substring = true).performClick(); onNodeWithText("Newly added").performClick(); waitForText("Example Story")
            onNodeWithText("Example Story").performClick(); waitForText("Play"); picture("43-movie")
            onNodeWithText("Play").performClick()
            playing("the film plays")
            picture("20-film")
            key(Key.DirectionRight)
            waitUntil("skips", 10_000) { player.engine.playback.value.position > 9_000 }
            key(Key.Spacebar)
            waitUntil("pauses", 5_000) {  player.engine.playback.value.phase == Phase.PAUSED }
            onNodeWithContentDescription("Sound and subtitles").performClick()
            waitForText("Hindi", part = true)
            picture("21-tracks")
            key(Key.Escape)
            onNodeWithContentDescription("Speed and volume").performClick()
            picture("22-picture")
            key(Key.Escape)
            onNodeWithContentDescription("More").performClick(); waitForText("Sleep timer"); picture("28-more")
            onNodeWithText("Equalizer").performClick(); waitForText("Rock"); onNodeWithText("Rock").performScrollTo().performClick(); picture("28-equalizer")
            assertEquals(11, player.effects.equalizer?.size); onNodeWithText("Off").performScrollTo().performClick(); assertEquals(null, player.effects.equalizer)
            key(Key.Escape); onNodeWithContentDescription("More").performClick(); onNodeWithText("Picture and colours").performClick()
            onNodeWithContentDescription("Colour").performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(1f, height / 2f)); press(); release() }; onNodeWithText("Turn to the right").performClick(); picture("28-look")
            assertTrue(player.look.colour < 0.1f && player.turns == 1); onNodeWithText("As it was made").performClick(); player.turns = 0; mainClock.advanceTimeBy(100)
            key(Key.Escape)
            screen().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.T) } }
            type("Time", "0:40"); picture("28-jump"); onNodeWithText("Go there").performClick()
            waitUntil("goes there", 10_000) { player.engine.playback.value.position in 39_000..45_000 }
            key(Key.F1); waitForText("This list"); picture("28-keys"); key(Key.Escape)
            screen().performMouseInput { rightClick(center) }; waitForText("Go to a time…"); picture("28-menu"); key(Key.Escape); waitForIdle()
            key(Key.RightBracket); assertEquals(1.1f, player.rate); key(Key.Equals); assertEquals(1f, player.rate)
            // The keys go on working after a button was clicked and has faded away.
            key(Key.Spacebar); playing("goes on"); onNodeWithContentDescription("10 seconds forward (→)").performClick()
            mainClock.advanceTimeBy(4_000); waitUntil("the buttons fade", 10_000) { onAllNodesWithContentDescription("10 seconds forward (→)").fetchSemanticsNodes().isEmpty() }
            val at = player.engine.playback.value.position
            onNode(androidx.compose.ui.test.isFocused()).performKeyInput { pressKey(Key.DirectionLeft) }
            waitUntil("the arrow goes back", 10_000) { player.engine.playback.value.let { it.phase == Phase.PLAYING && it.position < at - 4_000 } }
            key(Key.S)
            waitUntil("screenshot", 10_000) { pc.pictures.listFiles()?.size == 1 }
            key(Key.Escape)
            assertEquals(PlayerView.CLOSED, player.view)
            onNodeWithText("Resume at", substring = true).assertIsDisplayed()
            key(Key.Escape)
            waitUntil("the bar is shown", 15_000) { onAllNodes(androidx.compose.ui.test.hasContentDescription("min left", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("Example Story").performClick(); waitForText("Resume at", part = true)
            onNodeWithText("Resume at", substring = true).performClick()
            playing("the film goes on")
            assertTrue("${player.engine.playback.value.position}", player.engine.playback.value.position > 8_000)
            waitForText("Resumed at", part = true)
            picture("23-resumed")
            key(Key.Escape)

            onNodeWithContentDescription("Series").performClick()
            waitForText("Example Show")
            onNodeWithText("Example Show").performClick()
            waitForText("Season 2")
            waitUntil("the poster is there", 10_000) { state.pictures.ready("$address/pic/7", 160) != null }
            picture("41-series")
            waitForText("Season 2")
            picture("24-series")
            onNodeWithText("Play").performClick()
            playing("the episode plays")
            waitUntil("knows the next", 10_000) { player.next != null }
            key(Key.N)
            waitUntil("next episode", 10_000) { player.item?.name?.endsWith("E02") == true }
            playing("the next episode plays")
            key(Key.M) // any key brings the buttons back
            onNodeWithContentDescription("Episodes").performClick()
            waitForText("Season 1")
            picture("25-episodes")
            key(Key.Escape); key(Key.Escape)
            waitForIdle()

            onNodeWithContentDescription("Live").performClick()
            waitForText("Example Channel 001")
            onNodeWithText("Example Channel 001").performClick()
            playing("the channel plays")
            assertEquals(PlayerView.PREVIEW, player.view)
            waitUntil("the whole list is there", 10_000) { player.channels.size == 700 }
            waitForText("min left", part = true); waitForText("Programme 32")
            onNodeWithContentDescription("Add this channel to favourites").performClick()
            picture("50-live")
            // The same channel again: full screen, and back to the list.
            onAllNodesWithText("Example Channel 001").onFirst().performClick()
            assertEquals(PlayerView.FULL, player.view)
            playing("the same picture goes on")
            waitForText("until", part = true)
            onNodeWithContentDescription("Picture size").performClick(); assertEquals(PictureFit.FILL, player.fit)
            waitForText("Fill screen"); picture("51-size")
            repeat(5) { key(Key.Z) }; assertEquals(PictureFit.FIT, player.fit)
            val zapped = System.nanoTime()
            key(Key.DirectionDown)
            waitUntil("zaps", 10_000) { player.item?.name == "Example Channel 002" }
            playing("the next channel plays")
            println("Next channel plays after ${(System.nanoTime() - zapped) / 1_000_000} ms")
            key(Key.Backspace); waitUntil("the one before", 5_000) { player.item?.name == "Example Channel 001" }
            key(Key.One); key(Key.Five); waitForText("15")
            waitUntil("goes to the number", 5_000) { player.item?.name == "Example Channel 015" }
            playing("channel 15 plays")
            key(Key.M); key(Key.M) // any key brings the buttons back
            onNodeWithContentDescription("Channels").performClick()
            waitForText("Programme 32"); picture("26-channels")
            key(Key.Escape); key(Key.Escape)
            assertEquals(PlayerView.PREVIEW, player.view)
            onNodeWithText("Favourites").performClick()
            waitUntil("only the favourite", 5_000) { onAllNodesWithText("Example Channel 002").fetchSemanticsNodes().isEmpty() }
            waitForText("Example Channel 001")
            onAllNodesWithText("Sports").onFirst().performClick(); waitForText("Example Channel 001")
            onNodeWithContentDescription("TV guide (G)").performClick()
            waitForText("Programme 33")
            waitUntil("every row is filled", 10_000) { onAllNodesWithText("Programme 31").fetchSemanticsNodes().size >= 10 }
            picture("52-guide")
            onNodeWithText("2 h ›").performClick(); onNodeWithText("2 h ›").performClick(); waitForText("Programme 36"); onNodeWithText("Now").performClick(); waitForText("Programme 33")
            onAllNodesWithText("Programme 33").onFirst().performClick()
            waitForText("What happens in it."); picture("53-programme")
            onNodeWithText("Remind me").performClick()
            assertEquals("Programme 33", state.reminders.single().title)
            state.guideOpen = false
            // Something from the past plays like a film.
            waitForText("Programme 32")
            val list = hasScrollToIndexAction() and hasAnyDescendant(hasText("Programme 32")) and hasAnyDescendant(hasText("Programme 34"))
            waitUntil("the channel's programmes", 10_000) { onAllNodes(list).fetchSemanticsNodes().size == 1 }
            onNode(list).performScrollToIndex(28)
            waitForText("Programme 30"); onNodeWithText("Programme 30").performClick()
            onNodeWithText("Watch").performClick()
            waitUntil("the past opens", 10_000) { player.item?.name?.endsWith("Programme 30") == true }
            playing("the past plays"); assertEquals(PlayerView.FULL, player.view)
            key(Key.Escape)
            assertEquals(PlayerView.CLOSED, player.view)
            // Leaving Live TV stops the preview.
            onAllNodesWithText("Example Channel 004").onFirst().performClick()
            playing("plays beside the list")
            onNodeWithContentDescription("Home").performClick()
            waitUntil("stops", 5_000) { player.view == PlayerView.CLOSED }
            // One search for everything.
            type("Search", "example"); waitForText("Series  ·", part = true); picture("54-search")
            onNodeWithText("Series  ·", substring = true).performMouseInput { moveTo(center); scroll(10f) }
            waitForText("Channels  ·", part = true)
            onNodeWithText("Channels  ·", substring = true).performMouseInput { moveTo(center); scroll(-20f) }
            waitForText("Series  ·", part = true)
            waitUntil("remembered", 5_000) { state.recentSearches == listOf("example") }
            onNodeWithText("Example Show").performClick(); waitForText("Season 2")
            onNodeWithContentDescription("Back").performClick(); waitForText("Series  ·", part = true)
            onNodeWithContentDescription("Clear search").performClick()
            onNodeWithContentDescription("Search").performClick(); waitForText("example"); picture("55-recent")
            assertEquals(emptyList<Throwable>(), problems.toList())
        }
    }

    @Test fun aStalkerPortal() {
        assumeTrue("VLC is not here", VlcEngine.isHere)
        PretendPortal(media = File("src/test/resources/samples")).use { portal ->
            journey(engine = VlcEngine(listOf("--aout=dummy")) { throw it }) { state, _ ->
                val player = state.player
                fun playing(what: String) = waitUntil(what, 20_000) { player.engine.playback.value.let { it.started && it.phase == Phase.PLAYING } && player.engine.frames.picture != null && player.status == null }
                onNodeWithText("I understand").performClick()
                onNodeWithText("Add your first source").performClick()
                onNodeWithText("Stalker").performClick()
                type("Portal address", portal.address)
                onNodeWithText("Save and load").performClick()
                onNodeWithText("Enter the MAC address, such as 00:1A:79:12:34:56.").assertIsDisplayed()
                type("MAC address", PretendPortal.MAC)
                picture("30-stalker-form")
                onNodeWithText("Save and load").performClick()
                waitForText("12 live", part = true); waitForText("Updated", part = true)
                picture("31-stalker-source")
                onNodeWithContentDescription("Movies").performClick()
                waitForText("Portal Classics"); waitForText("Portal Movie 1")
                picture("32-stalker-movies")
                // Every order is there for a portal too: the newest film is not on its first page, nor the last one it has.
                fun first() = onAllNodesWithText("Portal Movie", substring = true).fetchSemanticsNodes().minByOrNull { it.boundsInRoot.top * 10_000 + it.boundsInRoot.left }?.config?.get(androidx.compose.ui.semantics.SemanticsProperties.Text)?.last()?.text
                onNodeWithText("A–Z", substring = true).performClick(); waitForText("Release year"); picture("32-stalker-sort")
                onNodeWithText("Newly added").performClick()
                waitUntil("the newest first", 20_000) { first() == "Portal Movie 22" }
                waitUntil("all of them", 20_000) { onAllNodesWithText("Sorted:", substring = true).fetchSemanticsNodes().isEmpty() }; picture("32-stalker-latest")
                onNodeWithText("Newly added", substring = true).performClick(); onNodeWithText("Oldest added").performClick()
                waitUntil("the oldest first", 20_000) { first() == "Portal Movie 9" }
                onNodeWithText("Oldest added", substring = true).performClick(); onNodeWithText("A–Z").performClick(); waitForText("Portal Movie 1")
                onNodeWithText("Portal Classics").performClick()
                waitForText("Portal Movie 30")
                onNodeWithText("Portal Movie 30").performClick(); waitForText("Play"); onNodeWithText("Play").performClick()
                playing("the film plays")
                // By now its link has run out.
                Thread.sleep(3500)
                val far = player.engine.playback.value.length * 2 / 3
                player.seekTo(far)
                waitUntil("goes on further ahead", 20_000) { player.engine.playback.value.let { it.phase == Phase.PLAYING && it.position >= far - 1000 } && player.error == null }
                screen().performKeyInput { pressKey(Key.Escape) }
                onNodeWithContentDescription("Series").performClick()
                waitForText("Short Portal Show")
                onNodeWithText("Short Portal Show").performClick()
                waitForText("Season 2"); picture("33-stalker-series")
                onNodeWithContentDescription("Back").performClick()
                portal.delay = 600
                onNodeWithText("Long Daily Show").performClick()
                waitForText("Newest → Oldest"); waitForText("Episode 1330"); picture("35-newest-first")
                onNodeWithText("Newest → Oldest").performClick()
                waitForText("Episode 3")
                onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("Episode 3"))).performScrollToIndex(1195)
                val asked = System.currentTimeMillis()
                waitForText("Episode 1200")
                assertTrue("waited ${System.currentTimeMillis() - asked} ms", System.currentTimeMillis() - asked < 4000)
                picture("34-stalker-long")
                portal.delay = 0
                onNodeWithContentDescription("Back").performClick()
                onNodeWithText("Short Portal Show").performClick()
                waitForText("Season 2")
                onNodeWithText("Play").performClick()
                playing("the episode plays")
                waitUntil("knows the next", 10_000) { player.next != null }
                screen().performKeyInput { pressKey(Key.Escape) }
                onNodeWithContentDescription("Live").performClick()
                waitForText("Portal Channel 1")
                onNodeWithText("Portal Channel 1").performClick()
                playing("the channel plays")
                onAllNodesWithText("Portal Channel 1").onFirst().performClick()
                screen().performKeyInput { pressKey(Key.DirectionDown) }
                waitUntil("zaps", 10_000) { player.item?.name == "Portal Channel 10" }
                playing("the next channel plays")
                screen().performKeyInput { pressKey(Key.Escape) }
            }
        }
    }

    /** The right mouse button: favourites, Watch later, watched and hidden, and the rows on Home that come from them. */
    @Test fun menusAndHomeRows() = journey { state, address ->
        fun menu(on: String, item: String, picture: String? = null) {
            onAllNodesWithText(on).onFirst().performMouseInput { rightClick() }
            waitForText(item); if (picture != null) picture(picture)
            onNodeWithText(item).performClick(); waitForIdle()
        }
        fun gone(text: String) = waitUntil("'$text' is gone", 10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
        onNodeWithText("I understand").performClick()
        runBlocking { state.sources.save(com.techgorb.iptv.nativeapp.data.Source(0, "Home", com.techgorb.iptv.nativeapp.data.SourceType.XTREAM, address, "me", "pw")) }
        waitUntil("loaded", 20_000) { state.sources.sources.value?.singleOrNull()?.let { it.progress == null && it.live == 700 } == true }
        state.screen = com.techgorb.iptv.desktop.ui.Screen.MOVIES
        waitForText("Example Story")
        menu("Example Story", "Add to Watch later", "50-menu")
        waitForText("Added to Watch later."); assertEquals(1, state.later.size)
        menu("Example Story", "Add to favourites")
        onNodeWithText("Watch later").performClick(); gone("Made-up Film 1 with a rather long title"); waitForText("Example Story")
        onNodeWithText("All movies").performClick(); waitForText("Made-up Film 1 with a rather long title")
        val film = "Made-up Film 1 with a rather long title"
        menu(film, "Hide this title"); gone(film)
        onNodeWithText("Undo").performClick(); waitForText(film)
        menu(film, "Hide this title"); gone(film)

        state.screen = com.techgorb.iptv.desktop.ui.Screen.SERIES
        waitForText("Example Show"); menu("Example Show", "Mark as watched")
        val show = state.library.titles(state.sources.sources.value!!.single().source.id, com.techgorb.iptv.nativeapp.data.Kind.SERIES).single()
        assertTrue(state.player.memory.isWatched(show))
        val third = runBlocking { state.episodes.refresh(state.source(show.sourceId)!!, show) }!!.episodes[2].entry
        state.player.edit { save(third, 600_000, 2_400_000) }

        state.screen = com.techgorb.iptv.desktop.ui.Screen.LIVE
        waitForText("Example Channel 001")
        menu("Sports", "Hide this category"); waitForText("Hide Sports?")
        onNodeWithText("Hide").performClick(); gone("Example Channel 001"); gone("Sports")
        waitForText("Example Channel 002")

        state.screen = com.techgorb.iptv.desktop.ui.Screen.HOME
        waitForText("Continue watching"); waitForText("S01E03  ·  30 min left"); waitForText("Recently played")
        assertTrue("later and favourite", onAllNodesWithText("Example Story").fetchSemanticsNodes().size >= 2)
        waitForText("Favourites"); waitForText("Watch later")
        picture("51-home-rows")
        type("Search", "channel 00"); waitForText("Example Channel 002")
        onNodeWithText("Example Channel 001").assertDoesNotExist()
        state.homeSearch = ""
        waitForText("Continue watching")
        onAllNodesWithText("Example Show").onFirst().performMouseInput { rightClick() }
        waitForText("Remove from Recently played"); onNodeWithText("Remove from Recently played").performClick(); gone("Continue watching")

        state.settingsPage = com.techgorb.iptv.desktop.ui.SettingsPage.HIDDEN; state.screen = com.techgorb.iptv.desktop.ui.Screen.SETTINGS
        waitForText("Category in Live TV  ·  Home"); picture("52-hidden")
        onNodeWithText("Show everything again").performClick()
        state.screen = com.techgorb.iptv.desktop.ui.Screen.LIVE; waitForText("Example Channel 001"); waitForText("Sports")
    }

    /** The key, a movie's page, an actor's, a wrong match put right, rows on Home and names of episodes. */
    @Test fun movieInfo() = PretendTmdb(::madeUpPicture).use { tmdb -> journey(tmdb = tmdb) { state, address ->
        tmdb.lists["trending/movie/week"] = (103..112).toList(); tmdb.lists["movie/top_rated"] = listOf(120, 119, 118, 117)
        fun shown(picture: String, width: Int) = waitUntil("$picture is there", 10_000) { (1..40).any { state.pictures.ready("${tmdb.images}/$picture", it * 80) != null } }
        onNodeWithText("I understand").performClick()
        runBlocking { state.sources.save(com.techgorb.iptv.nativeapp.data.Source(0, "Home", com.techgorb.iptv.nativeapp.data.SourceType.XTREAM, address, "me", "pw")) }
        waitUntil("loaded", 20_000) { state.sources.sources.value?.singleOrNull()?.let { it.progress == null && it.live == 700 } == true }
        onNodeWithContentDescription("Movies").performClick(); waitForText("Example Story")
        onNodeWithText("Example Story").performClick()
        waitForText("Add your free TMDB key", part = true); picture("60-no-key")
        onNodeWithText("Open settings").performClick()
        type("Your TMDB key", "wrong"); onNodeWithText("Save and test").performClick(); waitForText("TMDB doesn't accept this key.")
        onNodeWithContentDescription("Your TMDB key").performTextReplacement(PretendTmdb.KEY)
        onNodeWithText("Save and test").performClick(); waitForText("The key works. TMDB is on."); picture("61-key")

        onNodeWithContentDescription("Home").performClick()
        waitForText("Trending movies this week"); waitForText("Top rated movies"); picture("62-home")
        onNodeWithContentDescription("Movies").performClick(); waitForText("Example Story")
        onNodeWithText("Example Story").performClick()
        waitForText("★ 7.8", part = true); waitForText("Mira Example"); waitForText("More like this"); shown("w1280/b1.jpg", 1100); shown("w185/p1.jpg", 92)
        picture("63-movie")
        onNodeWithText("Watch trailer").performClick(); assertEquals("https://www.youtube.com/watch?v=trailer1234", page)
        onNodeWithText("Mira Example").performClick()
        waitForText("Movies in your sources", part = true); waitForText("Series in your sources", part = true); shown("h632/p1.jpg", 120); picture("64-person")
        onNodeWithContentDescription("Back").performClick()
        waitForText("Wrong? Fix match"); onNodeWithText("Wrong? Fix match").performScrollTo().performClick()
        waitForText("Another Example Story"); waitForText("1984"); picture("65-fix")
        onNodeWithText("Another Example Story").performClick()
        waitForText("TMDB: Another Example Story (1984)")
        screen().performKeyInput { pressKey(Key.Escape) }
        assertTrue(state.pages.isEmpty())

        onNodeWithContentDescription("Series").performClick(); waitForText("Example Show"); onNodeWithText("Example Show").performClick()
        waitForText("The Chapter of 3"); shown("w300/s3.jpg", 112); picture("66-series")
        onNodeWithText("Cast & more").performClick(); waitForText("Mira Example"); picture("67-series-more")
        assertFalse(PretendTmdb.KEY in state.log.run { flush(); read() })
    } }

    /** A movie, an episode and a season for later: the buttons, the screen with the queue, playing without the provider, deleting. */
    @Test fun downloads() {
        assumeTrue("VLC is not here", VlcEngine.isHere)
        journey(engine = VlcEngine(listOf("--aout=dummy")) { throw it }) { state, address ->
            fun done(count: Int) = waitUntil("$count are done", 30_000) { state.downloads.list.value.count { it.state == com.techgorb.iptv.desktop.data.Download.State.DONE } == count }
            fun playing(what: String) = waitUntil(what, 20_000) { state.player.engine.playback.value.let { it.started && it.phase == Phase.PLAYING } && state.player.engine.frames.picture != null && state.player.status == null }
            onNodeWithText("I understand").performClick()
            onNodeWithContentDescription("Downloads").performClick()
            waitForText("Nothing is being downloaded", part = true); picture("70-no-downloads")
            runBlocking { state.sources.save(com.techgorb.iptv.nativeapp.data.Source(0, "Home", com.techgorb.iptv.nativeapp.data.SourceType.XTREAM, address, "me", "pw")) }
            waitUntil("loaded", 20_000) { state.sources.sources.value?.singleOrNull()?.let { it.progress == null && it.live == 700 } == true }
            onNodeWithContentDescription("Movies").performClick(); waitForText("Example Story")
            onNodeWithText("Example Story").performClick(); waitForText("Download")
            onNodeWithText("Download").performClick(); waitForText("Downloaded  ✓"); picture("71-movie-saved")
            onNodeWithContentDescription("Series").performClick(); waitForText("Example Show"); onNodeWithText("Example Show").performClick()
            waitForText("Download season…"); waitForText("Example Show - S01E03")
            onAllNodesWithContentDescription("Download").onFirst().performClick(); done(2)
            state.downloads.pauseWhileWatching = true; state.downloads.watching(true)
            onNodeWithText("Download season…").performClick(); waitForText("All seasons  (13)"); picture("72-season")
            onNodeWithText("Season 1  (12)").performClick(); waitForText("11 episodes added", part = true); picture("73-series")
            onNodeWithText("View").performClick(); waitForText("Starts when you stop watching", part = true)
            onAllNodesWithContentDescription("Pause").onFirst().performClick(); waitForText("Paused"); picture("74-queue")
            onAllNodesWithContentDescription("Cancel download").onFirst().performClick(); waitForText("Cancel this download?")
            onAllNodesWithText("Cancel download").onFirst().performClick(); waitForText("IN PROGRESS  ·  10")
            state.downloads.watching(false); done(12); waitForText("READY TO WATCH OFFLINE  ·  12"); picture("75-ready")
            onNodeWithText("Downloaded series").performClick(); waitForText("Example Show"); picture("76-downloaded")
            onAllNodesWithText("Example Show").onFirst().performClick(); waitForText("Show all episodes"); picture("77-offline-series")
            // From here on nothing comes from the provider.
            val before = asked.size
            onNodeWithText("Example Show - S01E03").performClick(); playing("the saved episode plays"); assertTrue(state.player.offline)
            screen().performKeyInput { pressKey(Key.Spacebar) }
            waitForText("Plays from this PC", part = true); picture("78-playing"); screen().performKeyInput { pressKey(Key.Spacebar) }
            state.player.seekTo(8_000); waitUntil("skips", 10_000) { state.player.engine.playback.value.let { it.position > 8_000 && it.phase == Phase.PLAYING } }
            assertEquals(emptyList<String>(), asked.drop(before).filter { "/series/" in it || "/movie/" in it })
            screen().performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Home").performClick(); waitForText("Downloaded"); picture("79-home")
            onNodeWithContentDescription("Settings").performClick(); onAllNodesWithText("Downloads")[1].performClick(); waitForText("Encrypt downloads")
            onNodeWithContentDescription("Download only in a time slot").performClick(); waitForText("From"); picture("80-settings")
            onNodeWithContentDescription("Downloads").performClick(); waitForText("READY TO WATCH OFFLINE  ·  12")
            onAllNodesWithContentDescription("Delete").onFirst().performClick(); waitForText("The file is deleted from this PC", part = true); picture("81-delete")
            onNodeWithText("Delete").performClick(); done(11)
        }
    }

    /** Opening a list often and quickly: the categories must be there every time. */
    @Test fun categoriesAreAlwaysThere() = journey { state, address ->
        onNodeWithText("I understand").performClick()
        runBlocking { state.sources.save(com.techgorb.iptv.nativeapp.data.Source(0, "Home", com.techgorb.iptv.nativeapp.data.SourceType.XTREAM, address, "me", "pw")) }
        waitUntil("loaded", 20_000) { state.sources.sources.value?.singleOrNull()?.let { it.progress == null && it.live == 700 } == true }
        var missing = 0
        repeat(40) {
            state.screen = com.techgorb.iptv.desktop.ui.Screen.HOME
            waitForText("Recently added movies")
            state.screen = com.techgorb.iptv.desktop.ui.Screen.LIVE
            waitForText("Example Channel 001")
            if (runCatching { waitUntil(timeoutMillis = 1_000) { onAllNodesWithText("All channels").fetchSemanticsNodes().size == 1 } }.isFailure) missing++
        }
        assertEquals("times the categories were missing", 0, missing)
    }
}
