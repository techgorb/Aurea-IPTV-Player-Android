package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.platform.*
import com.techgorb.iptv.desktop.platform.Updates.State
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UpdatesTest {
    @get:Rule val temp = TemporaryFolder()
    private val app by lazy { temp.newFolder("My Apps", "Aurea").apply { write("Aurea.exe", "old"); write("app/a.jar", "old"); write("app/gone.jar", "old"); write("runtime/java", "old"); write("data/library.db", "mine"); write("portable.txt", "") } }
    private val folder by lazy { DataFolder(File(app, "data"), true) }
    private val settings by lazy { FileSettings(folder.settings) }
    private var releases = JSONArray()
    private var zip = ByteArray(0)
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x -> val body = if (x.requestURI.path == "/api") releases.toString().toByteArray() else zip; x.sendResponseHeaders(200, body.size.toLong()); x.responseBody.use { it.write(body) } }
        start()
    }
    private val address = "http://127.0.0.1:${server.address.port}"
    private val updates by lazy { Updates("0.6.9", app, folder, settings, AppLog(folder.logs, settings), "$address/api", "$address/get/") }
    @After fun close() { server.stop(0); settings.close() }

    private fun File.write(name: String, text: String) = File(this, name).apply { parentFile.mkdirs() }.writeText(text)
    private fun zipOf(vararg files: String) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> files.forEach { z.putNextEntry(ZipEntry(it)); z.write("new".toByteArray()) } } }.toByteArray()
    private fun release(tag: String, sum: String = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }, from: String = address) =
        JSONObject().put("tag_name", tag).put("prerelease", true).put("body", "- **New thing.** It is\n  nice.\n- Other").put("assets", JSONArray().put(JSONObject().put("name", "Aurea-Windows-x.zip").put("size", zip.size).put("digest", "sha256:$sum").put("browser_download_url", "$from/get/x.zip")))
    private fun check(asked: Boolean = true) = runBlocking { updates.check(asked); updates.state.value }

    @Test fun findsTheNewestWindowsVersion() {
        assertEquals(State.Newest, check())
        releases = JSONArray(listOf(release("v0.99.0-build9"), release("windows-v0.6.9"), release("windows-v0.6.10"), release("windows-v0.6.8"), release("windows-v0.7.0", sum = ""), release("windows-v0.8.0", from = "http://elsewhere.example")))
        val found = (check(asked = false) as State.Found).release
        assertEquals("0.6.10", found.version); assertEquals("• New thing. It is nice.\n• Other", found.notes)
        updates.skip(found)
        assertEquals(State.Nothing, check(asked = false)); assertTrue(check() is State.Found)
        server.stop(0)
        updates.later(); assertEquals(State.Nothing, check(asked = false)); assertTrue(check() is State.Problem)
    }

    @Test fun downloadsAndTakesThePlaceOfTheOldVersion() {
        zip = zipOf("Aurea/Aurea.exe", "Aurea/app/a.jar", "Aurea/runtime/java", "Aurea/README.txt", "Aurea/data/library.db")
        releases = JSONArray(listOf(release("windows-v0.7.0")))
        runBlocking { updates.download((check() as State.Found).release) }
        assertTrue(updates.state.value is State.Ready)
        assertEquals("nothing changes yet", "old", File(app, "Aurea.exe").readText())
        assertTrue(UpdateInstall.replace(File(folder.root, "update/new/Aurea"), app, 500))
        for (name in listOf("Aurea.exe", "app/a.jar", "runtime/java", "README.txt")) assertEquals("new", File(app, name).readText())
        assertFalse(File(app, "app/gone.jar").exists()); assertEquals("mine", folder.database.readText()); assertTrue(File(app, "portable.txt").exists())
        val after = Updates("0.7.0", app, folder, settings, AppLog(folder.logs, settings), "$address/api", "$address/get/")
        runBlocking { after.tidy() }; assertFalse(File(folder.root, "update").exists())
    }

    @Test fun aBadDownloadOrAFailedSwapChangesNothing() {
        zip = zipOf("Aurea/Aurea.exe")
        fun download() = runBlocking { updates.later(); updates.download((check() as State.Found).release); updates.state.value }
        releases = JSONArray(listOf(release("windows-v0.7.0", sum = "0".repeat(64)))); assertTrue(download() is State.Problem)
        zip = zipOf("Aurea/Aurea.exe", "../../outside.txt"); releases = JSONArray(listOf(release("windows-v0.7.0"))); assertTrue(download() is State.Problem)
        assertFalse(File(folder.root, "outside.txt").exists() || File(folder.root, "update").exists())
        // The last part can't be put in place: everything goes back.
        val new = temp.newFolder("new").apply { write("Aurea.exe", "new"); write("app/a.jar", "new"); write("runtime/java", "new") }
        assertFalse(UpdateInstall.replace(new.apply { File(this, "Aurea.exe").delete() }, app, 100))
        new.write("Aurea.exe", "new")
        if (System.getProperty("os.name").startsWith("Windows")) File(app, "app/a.jar").inputStream().use { assertFalse(UpdateInstall.replace(new, app, 700)) }
        for (name in listOf("Aurea.exe", "app/a.jar", "app/gone.jar", "runtime/java")) assertEquals("old", File(app, name).readText())
        assertTrue(UpdateInstall.replace(new, app, 100)); assertEquals("new", File(app, "app/a.jar").readText())
    }
}
