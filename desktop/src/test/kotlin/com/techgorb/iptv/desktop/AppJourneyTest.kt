package com.techgorb.iptv.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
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
    private val pc = object : PcServices {
        override fun pickPlaylist() = picked
        override fun pickSaveFile(name: String) = File(temp.root, name)
        override fun openFolder(folder: File) = Unit
        override fun copy(text: String) { clipboard = text }
        override fun paste() = clipboard
    }
    private val secrets = object : SecretStore {
        override fun encrypt(plain: String) = plain.reversed()
        override fun decrypt(stored: String) = stored.reversed()
    }
    private val channels = (1..700).joinToString(",", "[", "]") { """{"stream_id":$it,"name":"Example Channel ${"%03d".format(it)}","category_id":"${1 + it % 3}"}""" }
    private val replies = mapOf(
        "login" to """{"user_info":{"auth":1},"server_info":{}}""",
        "get_live_categories" to """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"},{"category_id":"3","category_name":"Music"}]""",
        "get_vod_categories" to """[{"category_id":"2","category_name":"Drama"}]""",
        "get_series_categories" to """[{"category_id":"3","category_name":"Shows"}]""",
        "get_live_streams" to channels,
        "get_vod_streams" to """[{"stream_id":10,"name":"Example Story","category_id":"2","container_extension":"mkv"}]""",
        "get_series" to """[{"series_id":20,"name":"Example Show","category_id":"3"}]""",
    )

    private fun journey(width: Int = 1280, height: Int = 760, test: DesktopComposeUiTest.(AppState, String) -> Unit) {
        CorePlatform.install(DesktopCorePlatform)
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { exchange ->
                val query = exchange.requestURI.rawQuery.orEmpty()
                val action = Regex("action=([^&]+)").find(query)?.groupValues?.get(1) ?: "login"
                val body = (if ("password=wrong" in query) """{"user_info":{"auth":0}}""" else replies.getValue(action)).toByteArray()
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
                val state = AppState("Version 0", folder, settings, log, library, sources, scope, pc)
                runDesktopComposeUiTest(width, height) {
                    setContent { AureaApp(state) }
                    test(state, "http://${server.address.hostString}:${server.address.port}")
                }
                scope.cancel()
            }
        } finally { server.stop(0); settings.close() }
    }

    private fun DesktopComposeUiTest.picture(name: String) {
        waitForIdle()
        val file = File("build/screens/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(captureToImage().toAwtImage(), "png", file)
    }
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
        waitForText("700 live  ·  1 movie  ·  1 series", part = true)
        waitForText("Updated", part = true)
        picture("5-sources")

        onNodeWithContentDescription("Home").performClick()
        onNodeWithText("Live channels").assertIsDisplayed()
        picture("6-home")
        onNodeWithText("Live channels").performClick()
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
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("All channels").fetchSemanticsNodes().size == 2 }
        picture("12-small-live")
        onNodeWithContentDescription("Movies").performClick()
        waitForText("No movies in your sources")
        onNodeWithText("No movies in your sources").assertIsDisplayed()
    }
}
