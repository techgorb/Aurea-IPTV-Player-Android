package com.techgorb.iptv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.techgorb.iptv.core.AppInfo
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.platform.SelfCheck
import com.techgorb.iptv.desktop.platform.SingleInstance
import com.techgorb.iptv.desktop.platform.WindowsSecretStore
import com.techgorb.iptv.desktop.ui.AppState
import com.techgorb.iptv.desktop.ui.AureaApp
import com.techgorb.iptv.desktop.ui.Colors
import com.techgorb.iptv.desktop.ui.Label
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.Frame
import java.io.File
import javax.swing.JOptionPane
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    CorePlatform.install(DesktopCorePlatform)
    if (args.firstOrNull() == "--self-check") exitProcess(if (SelfCheck.run(File(args.getOrElse(1) { "self-check.txt" }))) 0 else 1)
    val folder = try { DataFolder.forThisPc() } catch (error: Exception) {
        tell("Aurea can't write to its data folder. If you use portable.txt, put the Aurea folder somewhere you can save files.")
        exitProcess(1)
    }
    val instance = SingleInstance(folder.root)
    if (!instance.isFirst) return instance.askFirstToShow()
    Start(folder, instance).run()
}

private fun tell(message: String) = JOptionPane.showMessageDialog(null, message, AppInfo.NAME, JOptionPane.ERROR_MESSAGE)

private class Start(private val folder: DataFolder, private val instance: SingleInstance) {
    private val settings = FileSettings(folder.settings)
    private val log = AppLog(folder.logs, settings)
    // The packaged Aurea.exe passes its version in; there is none when run from the code.
    private val version = AppInfo.versionLabel(System.getProperty("jpackage.app-version"))
    @Volatile private var state: AppState? = null

    fun run() {
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> crash(thread.name, error) }
        log.record("APP", "APP_STARTED", "version=$version windows=${System.getProperty("os.version")} portable=${folder.portable}")
        application { AureaWindow { close(); exitApplication() } }
    }

    private fun crash(thread: String, error: Throwable) = log.recordCrash(state?.screen?.label ?: "Start", thread, error)

    private fun close() {
        log.record("APP", "APP_CLOSED")
        log.flush()
        settings.close()
        // Changes to the library are saved when they are made: closing doesn't wait for a source that is loading.
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun AureaWindow(onClose: () -> Unit) {
        val window = rememberWindowState(
            if (settings.getBoolean("window.maximized")) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = WindowPosition(Alignment.Center),
            size = DpSize(settings.getLong("window.width", 1280).coerceIn(1024, 7680).toInt().dp, settings.getLong("window.height", 760).coerceIn(640, 4320).toInt().dp),
        )
        // A problem while drawing: write it down, say so without any private details, and stop.
        val onError = remember {
            WindowExceptionHandlerFactory { WindowExceptionHandler { error ->
                crash("ui", error)
                settings.close()
                tell("Aurea had a problem and has to close. Your library is safe.\n\nOpen Aurea again to see the details in Settings › App log.")
                Runtime.getRuntime().halt(1)
            } }
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides onError) {
            Window(onClose, window, title = AppInfo.NAME, icon = rememberVectorPainter(AureaLogo)) {
                var app by remember { mutableStateOf<AppState?>(null) }
                var problem by remember { mutableStateOf("") }
                LaunchedEffect(Unit) {
                    this@Window.window.minimumSize = Dimension(1024, 640)
                    this@Window.window.background = java.awt.Color(0x0A, 0x0D, 0x12)
                    try { app = open(WindowsPc(this@Window.window)) } catch (error: Exception) {
                        log.recordError("APP", "LIBRARY_OPEN_FAILED", error)
                        problem = "Your library can't be opened. It may be damaged or from another version of Aurea.\nThe app log in ${log.file.parent} has the details."
                    }
                }
                LaunchedEffect(Unit) {
                    snapshotFlow { window.size to window.placement }.drop(1).collect { (size, placement) ->
                        settings.put("window.maximized", placement == WindowPlacement.Maximized)
                        if (placement == WindowPlacement.Floating) {
                            settings.put("window.width", size.width.value.toLong()); settings.put("window.height", size.height.value.toLong())
                        }
                    }
                }
                // Aurea was started again: show this window instead of a second one.
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(500)
                        if (withContext(Dispatchers.IO) { instance.takeShowRequest() }) {
                            window.isMinimized = false
                            this@Window.window.state = this@Window.window.state and Frame.ICONIFIED.inv()
                            this@Window.window.toFront(); this@Window.window.requestFocus()
                        }
                    }
                }
                app?.let { AureaApp(it) } ?: Box(Modifier.fillMaxSize().background(Colors.Background), Alignment.Center) { if (problem.isNotEmpty()) Label(problem) }
            }
        }
    }

    private suspend fun open(pc: WindowsPc): AppState {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, error -> crash("background", error) })
        val library = withContext(Dispatchers.IO) { Library(folder.database, WindowsSecretStore, settings) }
        log.sources = library::sources
        val sources = SourceManager(library, settings, log, folder, scope)
        sources.open()
        return AppState(version, folder, settings, log, library, sources, scope, pc).also { state = it }
    }
}
