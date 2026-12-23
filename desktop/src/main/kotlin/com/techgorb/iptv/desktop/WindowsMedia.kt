package com.techgorb.iptv.desktop

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinUser
import javax.swing.SwingUtilities

/** Windows features around playing: no screen saver, and the keyboard's media keys. */
object WindowsMedia {
    /** Tells Windows someone is watching. Lasts as long as one idle moment, so it's repeated while playing. */
    fun keepAwake() { if (Platform.isWindows()) runCatching { Kernel32.INSTANCE.SetThreadExecutionState(SYSTEM_REQUIRED or DISPLAY_REQUIRED) } }

    /** The PC doesn't go to sleep during a download; the screen may switch off. */
    fun keepWorking() { if (Platform.isWindows()) runCatching { Kernel32.INSTANCE.SetThreadExecutionState(SYSTEM_REQUIRED) } }

    enum class MediaKey(val code: Int) { NEXT(0xB0), PREVIOUS(0xB1), STOP(0xB2), PLAY_PAUSE(0xB3) }

    /** The media keys work from any program while something is open in Aurea; closing this gives them back. */
    class MediaKeys(private val pressed: (MediaKey) -> Unit) : AutoCloseable {
        @Volatile private var thread = 0
        @Volatile private var closed = false

        init {
            if (Platform.isWindows()) Thread({ runCatching(::listen) }, "aurea-media-keys").apply { isDaemon = true; start() }
        }

        private fun listen() {
            thread = Kernel32.INSTANCE.GetCurrentThreadId()
            // A key that another program already uses stays with that program.
            val mine = MediaKey.entries.filter { User32.INSTANCE.RegisterHotKey(null, it.ordinal + 1, NO_REPEAT, it.code) }
            try {
                val message = WinUser.MSG()
                while (!closed && User32.INSTANCE.GetMessage(message, null, 0, 0) > 0) if (message.message == WinUser.WM_HOTKEY) {
                    val key = MediaKey.entries.getOrNull(message.wParam.toInt() - 1) ?: continue
                    SwingUtilities.invokeLater { pressed(key) }
                }
            } finally { mine.forEach { User32.INSTANCE.UnregisterHotKey(null, it.ordinal + 1) } }
        }

        override fun close() {
            closed = true
            if (thread != 0) runCatching { User32.INSTANCE.PostThreadMessage(thread, WinUser.WM_QUIT, null, null) }
        }
    }

    private const val SYSTEM_REQUIRED = 1
    private const val DISPLAY_REQUIRED = 2
    private const val NO_REPEAT = 0x4000
}
