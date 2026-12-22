package com.techgorb.iptv.desktop

import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.platform.LastRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class LastRunTest {
    @get:Rule val temp = TemporaryFolder()
    private fun event(app: String, time: String) = "<Event xmlns='http://schemas.microsoft.com/win/2004/08/events/event'><System><Provider Name='Application Error'/><TimeCreated SystemTime='$time'/></System><EventData>" +
        listOf(app, "0.3.0.0", "67000000", "libexample_plugin.dll", "3.0.24.0", "66000000", "c0000005", "0000000000001234", "0x1a", "0x1", "C:\\Users\\Example\\$app", "C:\\Users\\Example\\libexample_plugin.dll")
            .joinToString("") { "<Data>$it</Data>" } + "</EventData></Event>"

    @Test fun readsWindowsNote() {
        val since = Instant.parse("2026-12-22T21:00:00Z").toEpochMilli()
        val old = event("Aurea.exe", "2026-12-22T20:00:00.1234567Z")
        assertNull(LastRun.fromWindows(old + event("Other.exe", "2026-12-22T21:05:00Z"), since))
        assertEquals("file=libexample_plugin.dll version=3.0.24.0 code=c0000005 at=0000000000001234",
            LastRun.fromWindows(event("Other.exe", "2026-12-22T21:06:00Z") + event("Aurea.exe", "2026-12-22T21:05:00.1234567Z") + old, since))
    }

    @Test fun readsJavasNoteOnce() {
        val folder = temp.newFolder()
        FileSettings(File(folder, "settings.json")).use { settings ->
            assertNull(LastRun(settings, listOf(folder)).crash())
            LastRun(settings, listOf(folder)).run { started(); usingCard() }
            val note = File(folder, "hs_err_pid12.log")
            note.writeText("#\n# Problematic frame:\n# C  [example.dll+0x12]\n#\nCommand Line: C:\\Users\\Example\\x\n" +
                "Current thread (0x0000022ae8694970):  JavaThread \"AWT-EventQueue-0\" [_thread_in_native]\nC  [example.dll+0x12]\nJ 3383  org.example.Draw 0x0000022a96a266ec\n")
            val next = LastRun(settings, listOf(folder))
            assertTrue(next.usedCard)
            val what = next.crash()!!
            assertTrue(what, "example.dll+0x12" in what && "AWT-EventQueue-0" in what && "org.example.Draw" in what && "Users" !in what)
            assertFalse(note.exists())
            next.ended()
            assertNull(LastRun(settings, listOf(folder)).crash())
        }
    }
}
