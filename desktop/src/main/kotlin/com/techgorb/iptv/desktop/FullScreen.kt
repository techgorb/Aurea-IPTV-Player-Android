package com.techgorb.iptv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.platform.win32.WinUser
import kotlinx.coroutines.delay
import java.awt.Robot

/**
 * The whole screen for the film. Compose's own full screen leaves the title bar and the taskbar of a maximized window
 * where they are, so this does what browsers do: no frame, exactly as large as the screen it is on. Windows then hides the taskbar.
 */
class FullScreen(private val window: ComposeWindow) {
    private class Before(val style: Int, val extended: Int, val place: WinUser.WINDOWPLACEMENT)
    private var before: Before? = null
    val on get() = before != null
    private val user get() = User32.INSTANCE
    private val handle get() = HWND(Pointer(window.windowHandle))

    fun enter() {
        if (on) return
        val place = WinUser.WINDOWPLACEMENT().also { check(user.GetWindowPlacement(handle, it).booleanValue()) }
        val style = user.GetWindowLong(handle, WinUser.GWL_STYLE); val extended = user.GetWindowLong(handle, WinUser.GWL_EXSTYLE)
        val screen = screen()
        before = Before(style, extended, place)
        // The taskbar stays in front of a maximized window, even of one without a frame.
        if (place.showCmd == WinUser.SW_SHOWMAXIMIZED) user.ShowWindow(handle, WinUser.SW_RESTORE)
        user.SetWindowLong(handle, WinUser.GWL_STYLE, user.GetWindowLong(handle, WinUser.GWL_STYLE) and FRAME.inv())
        user.SetWindowLong(handle, WinUser.GWL_EXSTYLE, extended and EDGES.inv())
        user.SetWindowPos(handle, null, screen.left, screen.top, screen.right - screen.left, screen.bottom - screen.top, CHANGED)
        keepKeys()
    }

    fun leave() {
        val was = before ?: return
        val minimized = user.GetWindowLong(handle, WinUser.GWL_STYLE) and WinUser.WS_MINIMIZE != 0
        user.SetWindowLong(handle, WinUser.GWL_STYLE, was.style and (WinUser.WS_MAXIMIZE or WinUser.WS_MINIMIZE).inv())
        user.SetWindowLong(handle, WinUser.GWL_EXSTYLE, was.extended)
        if (minimized) was.place.showCmd = WinUser.SW_SHOWMINNOACTIVE
        user.SetWindowPlacement(handle, was.place)
        user.SetWindowPos(handle, null, 0, 0, 0, 0, CHANGED or WinUser.SWP_NOMOVE or WinUser.SWP_NOSIZE)
        before = null
        keepKeys()
    }

    /** The keys keep working in the window with its new shape. */
    private fun keepKeys() { window.requestFocus(); window.mostRecentFocusOwner?.requestFocusInWindow() }

    private fun screen(): RECT = WinUser.MONITORINFO().also { user.GetMonitorInfo(user.MonitorFromWindow(handle, WinUser.MONITOR_DEFAULTTONEAREST), it) }.rcMonitor
    internal fun fills(): Boolean = RECT().also { user.GetWindowRect(handle, it) }.toRectangle() == screen().toRectangle()

    companion object {
        private const val FRAME = WinUser.WS_CAPTION or WinUser.WS_THICKFRAME
        private const val EDGES = 0x1 or 0x100 or 0x200 or 0x20000
        private const val CHANGED = WinUser.SWP_NOZORDER or WinUser.SWP_NOACTIVATE or WinUser.SWP_FRAMECHANGED or 0x200 // and the owner's place

        /** The build's test on Windows: from a maximized and from a normal window, looked at on the screen, and back again. */
        fun check(): String {
            val lines = mutableListOf<String>()
            var problem: Throwable? = null
            for (start in listOf(WindowPlacement.Maximized, WindowPlacement.Floating)) application(exitProcessOnExit = false) {
                val state = rememberWindowState(start, size = DpSize(900.dp, 600.dp))
                Window(::exitApplication, state, title = "Aurea full screen check") {
                    Box(Modifier.fillMaxSize().background(Color(0xFFC814B4)))
                    LaunchedEffect(Unit) {
                        try {
                            delay(1500)
                            window.toFront()
                            val full = FullScreen(window)
                            val was = window.bounds
                            suspend fun edges(): Int {
                                val area = window.graphicsConfiguration.bounds; val robot = Robot()
                                fun count() = listOf(3, area.height / 2, area.height - 4).sumOf { y -> listOf(3, area.width / 3, area.width - 60).count { x ->
                                    robot.getPixelColor(area.x + x, area.y + y).let { it.red > 170 && it.green < 60 && it.blue > 150 } } }
                                val since = System.nanoTime()
                                while (count() < 9 && System.nanoTime() - since < 6_000_000_000) delay(200)
                                return count()
                            }
                            repeat(2) { round ->
                                full.enter(); delay(700)
                                val seen = edges()
                                lines += "$start: fills the screen=${full.fills()}, seen at $seen of 9 places"
                                check(full.fills() && seen == 9) { "The film doesn't fill the screen" }
                                full.leave(); delay(700)
                                lines += "$start: back to ${state.placement} ${window.bounds.width}x${window.bounds.height}"
                                check(state.placement == start && window.bounds == was) { "The window isn't as before: $was, ${window.bounds}" }
                            }
                        } catch (error: Throwable) { problem = problem ?: error }
                        exitApplication()
                    }
                }
            }
            problem?.let { throw IllegalStateException(lines.joinToString("\n") + "\n" + it.stackTraceToString().take(1200)) }
            return "ok\n" + lines.joinToString("\n") { "  $it" }
        }
    }
}
