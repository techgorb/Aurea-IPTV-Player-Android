package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.platform.SingleInstance
import com.techgorb.iptv.desktop.platform.WindowsSecretStore
import com.techgorb.iptv.nativeapp.data.LogCleaner
import com.techgorb.iptv.nativeapp.data.LogReport
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.UnknownHostException

class StorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun dataGoesToTheUsersFolderOrBesideAPortableApp() {
        val app = temp.newFolder("My Apps", "Aurea"); val exe = File(app, "Aurea.exe"); val local = temp.newFolder("Local")
        val normal = DataFolder.choose(exe, local.path, "home")
        assertEquals(File(local, "Aurea"), normal.root)
        assertFalse(normal.portable)
        File(app, "portable.txt").writeText("")
        val portable = DataFolder.choose(exe, local.path, "home")
        assertEquals(File(app, "data"), portable.root)
        assertTrue(portable.portable && portable.root.isDirectory)
    }

    @Test fun keepsItsOwnCopyOfAPlaylistFile() {
        val folder = DataFolder(temp.newFolder("a"), true)
        val address = folder.importPlaylist(temp.newFile("list.m3u").apply { writeText("#EXTM3U") })
        assertEquals("#EXTM3U", folder.playlist(address)!!.readText())
        folder.removeUnusedPlaylists(listOf(address)); assertTrue(folder.playlist(address)!!.exists())
        folder.removeUnusedPlaylists(emptyList()); assertFalse(folder.playlist(address)!!.exists())
        assertThrows(java.io.IOException::class.java) { folder.importPlaylist(temp.newFile("empty.m3u")) }
        listOf("file:///C:/secret.txt", DataFolder.PLAYLIST_PREFIX + "../settings.json", DataFolder.PLAYLIST_PREFIX + "..\\x", DataFolder.PLAYLIST_PREFIX)
            .forEach { assertNull(it, folder.playlist(it)) }
    }

    @Test fun settingsSurviveARestart() {
        val file = File(temp.root, "settings.json")
        FileSettings(file).use { it.put("name", "Zoë"); it.put("on", true); it.put("time", 5L); it.put("big", 1L shl 40); it.put("gone", "x"); it.remove("gone") }
        FileSettings(file).use {
            assertEquals(listOf<Any>("Zoë", true, 5L, 1L shl 40, "none"),
                listOf(it.getString("name"), it.getBoolean("on"), it.getLong("time"), it.getLong("big"), it.getString("gone", "none")))
        }
        file.writeText("{ broken")
        FileSettings(file).use { assertEquals("", it.getString("name")); it.put("name", "new") }
        FileSettings(file).use { assertEquals("new", it.getString("name")) }
        assertEquals("{ broken", File(temp.root, "settings.json.unreadable").readText())
    }

    @Test fun logHoldsNoPrivateDetails() {
        val settings = FileSettings(File(temp.root, "s.json"))
        val source = Source(1, "Home TV", SourceType.XTREAM, "http://tv.provider.example:8080", "ann-login", "s3cret-pass")
        val log = AppLog(temp.root, settings, home = "C:\\Users\\Ann").apply { sources = { listOf(source) } }
        log.record("SOURCE", "TEST_ONE", "server=${source.server}/live/ann-login/s3cret-pass/1.ts title=\"A Film\" file=C:\\Users\\Ann\\x.m3u")
        log.recordError("SOURCE", "TEST_TWO", UnknownHostException("cdn.other.example: No such host is known"), "mac=00:1A:79:00:00:01 token=abcdef ip 10.1.2.3")
        log.recordError("SOURCE", "TEST_THREE", java.io.IOException("Failed to connect to tv.provider.example/203.0.113.9:8080 for ann-login"))
        log.recordCrash("Home", "main", IllegalStateException("http://tv.provider.example/ann-login"))
        log.flush()
        val text = log.read()
        listOf("ann-login", "s3cret", "provider.example", "other.example", "A Film", "Users\\Ann", "00:1A", "abcdef", "10.1.2.3", "203.0.113")
            .forEach { assertFalse("$it is in the log:\n$text", text.contains(it, true)) }
        listOf("TEST_ONE", "TEST_TWO", "TEST_THREE", "[source: Home TV]", "UnknownHostException", "title=<title>", "%USERPROFILE%",
            "APP_CRASHED", "screen=Home", "error=IllegalStateException", "logHoldsNoPrivateDetails").forEach { assertTrue("$it is missing:\n$text", it in text) }
        assertEquals(4, text.trim().lines().size)
        log.includeTitles = true
        log.record("SOURCE", "TEST_FOUR", "title=\"A Film\"")
        log.flush()
        assertTrue("A Film" in log.read())
        log.clear()
        assertEquals("", log.read())
    }

    @Test fun shortReportShowsTheCrashAndTheNewestLines() {
        val log = (1..200).joinToString("\n") { "2026-01-10 10:00:00  APP       LINE_$it" } + "\n2026-01-10 11:00:00  CRASH     APP_CRASHED  ·  at=x"
        val report = LogReport.short("Aurea\n", log, 600)
        assertTrue(report.length <= 600 && "LAST CRASH: 2026-01-10 11:00:00" in report && report.trim().endsWith("LINE_200") && "LINE_1\n" !in report)
    }

    @Test fun cleansLikeAndroid() {
        assertEquals("a http://h.example/… Bearer <hidden> token=<hidden> <mac> <email> <token>",
            LogCleaner.redact("a HTTP://u:p@h.example/u/p/1.ts?x=1 bearer abc.def token=1234 00:1A:79:AA:BB:CC me@mail.example ${"x1".repeat(20)}") { emptyList() })
        assertEquals("http://[server hidden]/… https://api.github.com/…",
            LogCleaner.forSharing("http://unknown.example/… https://api.github.com/…", emptyList()))
    }

    @Test fun secondCopyAsksTheFirstToShow() {
        val folder = temp.newFolder("run")
        val first = SingleInstance(folder)
        assertTrue(first.isFirst)
        assertFalse(first.takeShowRequest())
        first.askFirstToShow()
        assertTrue(first.takeShowRequest())
        assertFalse(first.takeShowRequest())
    }

    @Test fun windowsEncryptsLogins() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val hidden = WindowsSecretStore.encrypt("pässword")
        assertFalse("ssword" in hidden)
        assertNotEquals(hidden, WindowsSecretStore.encrypt("pässword"))
        assertEquals("pässword", WindowsSecretStore.decrypt(hidden))
        assertThrows(Exception::class.java) { WindowsSecretStore.decrypt("plain") }
        assertThrows(Exception::class.java) { WindowsSecretStore.decrypt("dpapi:v1:AAAA") }
        assertEquals("", WindowsSecretStore.encrypt(""))
    }
}
