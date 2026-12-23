package com.techgorb.iptv.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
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
import com.techgorb.iptv.desktop.WindowsMedia.MediaKey
import com.techgorb.iptv.desktop.data.Downloads
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.desktop.player.PlayerView
import com.techgorb.iptv.desktop.player.VlcEngine
import com.techgorb.iptv.desktop.ui.MiniPlayer
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.platform.FolderSecretStore
import com.techgorb.iptv.desktop.platform.LastRun
import com.techgorb.iptv.desktop.platform.LibraryFile
import com.techgorb.iptv.desktop.platform.LibraryProblem
import com.techgorb.iptv.desktop.platform.SelfCheck
import com.techgorb.iptv.desktop.platform.SingleInstance
import com.techgorb.iptv.desktop.platform.UpdateInstall
import com.techgorb.iptv.desktop.platform.Updates
import com.techgorb.iptv.desktop.platform.WindowsSecretStore
import com.techgorb.iptv.desktop.ui.AppState
import com.techgorb.iptv.desktop.ui.AureaApp
import com.techgorb.iptv.desktop.ui.Colors
import com.techgorb.iptv.desktop.ui.LibraryProblemScreen
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.io.File
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JWindow
import javax.swing.SwingConstants
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    CorePlatform.install(DesktopCorePlatform)
    if (args.firstOrNull() == "--self-check") exitProcess(if (SelfCheck.run(File(args.getOrElse(1) { "self-check.txt" }), PlayerCheck.of(args.getOrNull(2)?.let(::File)))) 0 else 1)
    if (args.firstOrNull() == "--install" && args.size > 1) return installUpdate(File(args[1]))
    val folder = try { DataFolder.forThisPc() } catch (error: Exception) {
        tell(if (error is DataFolder.InUse) "An older Aurea is still open. Close it first, then open this one: it takes over your sources and settings."
            else "Aurea can't write to its data folder. Put the Aurea folder somewhere you can save files.")
        exitProcess(1)
    }
    val instance = SingleInstance(folder.root)
    if (!instance.isFirst) return instance.askFirstToShow()
    Start(folder, instance, args.toSet()).run()
}

/** This is the new version, started by the old one: takes its place and opens it again. */
private fun installUpdate(target: File) {
    val note = runCatching { JWindow().apply {
        contentPane.add(JLabel("Updating Aurea…", SwingConstants.CENTER).apply { foreground = java.awt.Color.WHITE; font = font.deriveFont(16f); preferredSize = Dimension(320, 96) })
        contentPane.background = java.awt.Color(0x14, 0x19, 0x20)
        pack(); setLocationRelativeTo(null); isAlwaysOnTop = true; isVisible = true
    } }.getOrNull()
    val done = UpdateInstall.replace(File(System.getProperty("jpackage.app-path")).absoluteFile.parentFile, target)
    runCatching { UpdateInstall.start(File(target, "Aurea.exe"), listOf(if (done) "--updated" else "--update-failed"), target) }
    note?.dispose()
    exitProcess(if (done) 0 else 1)
}

private fun tell(message: String) = JOptionPane.showMessageDialog(null, message, AppInfo.NAME, JOptionPane.ERROR_MESSAGE)

private class Start(private val folder: DataFolder, private val instance: SingleInstance, private val arguments: Set<String>) {
    private val settings = FileSettings(folder.settings)
    private val history = FileSettings(folder.history)
    private val log = AppLog(folder.logs, settings)
    private val lastRun = LastRun(settings)
    private val engine = VlcEngine(onCard = lastRun::usingCard) { log.recordError("PLAYBACK", "VLC_PROBLEM", it) }
    // The packaged Aurea.exe passes its version in; there is none when run from the code.
    private val version = AppInfo.versionLabel(System.getProperty("jpackage.app-version"))
    @Volatile private var state: AppState? = null
    private val updates = System.getProperty("jpackage.app-version")?.let { number ->
        Updates(number, System.getProperty("jpackage.app-path")?.takeIf { folder.portable }?.let { File(it).absoluteFile.parentFile }, folder, settings, log)
    }

    fun run() {
        Thread.setDefaultUncaughtExceptionHandler { thread, error -> crash(thread.name, error) }
        log.record("APP", "APP_STARTED", "version=$version windows=${System.getProperty("os.version")} portable=${folder.portable}")
        if ("--updated" in arguments) log.record("UPDATE", "INSTALLED", "version=$version")
        if ("--update-failed" in arguments) updates?.failed()
        lastRun.started()
        application { AureaWindow { close(); exitApplication() } }
    }

    private fun crash(thread: String, error: Throwable) = log.recordCrash(state?.screen?.label ?: "Start", thread, error)

    private fun close() {
        state?.player?.close()
        state?.downloads?.close()
        engine.close()
        log.record("APP", "APP_CLOSED")
        lastRun.ended()
        log.flush()
        settings.close(); history.close()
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
                settings.close(); history.close()
                tell("Aurea had a problem and has to close. Your library is safe.\n\nOpen Aurea again to see the details in Settings › App log.")
                Runtime.getRuntime().halt(1)
            } }
        }
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides onError) {
            Window(onClose, window, title = AppInfo.NAME, icon = rememberVectorPainter(AureaLogo)) {
                var app by remember { mutableStateOf<AppState?>(null) }
                val full = remember { FullScreen(this@Window.window) }
                var problem by remember { mutableStateOf<LibraryProblem?>(null) }
                var attempt by remember { mutableStateOf(0) }
                var fresh by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    this@Window.window.minimumSize = Dimension(1024, 640)
                    this@Window.window.background = java.awt.Color(0x0A, 0x0D, 0x12)
                }
                LaunchedEffect(attempt) {
                    problem = null
                    try {
                        if (fresh) { fresh = false; withContext(Dispatchers.IO) { LibraryProblem.putAside(folder, settings) }; log.record("APP", "LIBRARY_PUT_ASIDE") }
                        app = open(WindowsPc(this@Window.window, onClose))
                    } catch (cancel: CancellationException) { throw cancel } catch (error: Throwable) { // also a part that can't be loaded
                        problem = withContext(Dispatchers.IO) { LibraryProblem.of(error, folder) }.also { log.recordError("APP", "LIBRARY_OPEN_FAILED", error, it.details) }
                    }
                }
                LaunchedEffect(Unit) {
                    snapshotFlow { window.size to window.placement }.drop(1).collect { (size, placement) ->
                        if (full.on || app?.player?.fullScreen == true) return@collect // belongs to the film, not to the window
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
                app?.player?.let { player ->
                    LaunchedEffect(player.fullScreen) {
                        if (player.fullScreen) full.enter() else full.leave()
                        // The keys keep working in the window with its new shape.
                        this@Window.window.requestFocus(); this@Window.window.mostRecentFocusOwner?.requestFocusInWindow()
                    }
                    if (player.view != PlayerView.CLOSED) DisposableEffect(player) {
                        val keys = WindowsMedia.MediaKeys { key -> when (key) {
                            MediaKey.PLAY_PAUSE -> player.togglePause()
                            MediaKey.NEXT -> player.step(1)
                            MediaKey.PREVIOUS -> player.step(-1)
                            MediaKey.STOP -> player.close()
                        } }
                        onDispose { keys.close() }
                    }
                }
                app?.let { AureaApp(it) } ?: Box(Modifier.fillMaxSize().background(Colors.Background), Alignment.Center) {
                    problem?.let { what -> LibraryProblemScreen(what, { attempt++ }, { fresh = true; attempt++ }) { WindowsPc(this@Window.window, onClose).copy("Aurea $version ${what.details}\n${log.read().takeLast(4000)}") } }
                }
                app?.player?.takeIf { it.view == PlayerView.MINI }?.let { MiniWindow(it) { this@Window.window.toFront() } }
            }
        }
    }

    /** The small player: always on top, moved by dragging the picture, resized at its edges. */
    @Composable
    private fun MiniWindow(player: Player, showMain: () -> Unit) {
        val screen = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
        val state = rememberWindowState(
            width = settings.getLong("mini.width", 420).coerceIn(280, 1600).toInt().dp, height = settings.getLong("mini.height", 236).coerceIn(158, 900).toInt().dp,
            position = WindowPosition((screen.x + screen.width - settings.getLong("mini.width", 420).coerceIn(280, 1600) - 24).toInt().dp,
                (screen.y + screen.height - settings.getLong("mini.height", 236).coerceIn(158, 900) - 24).toInt().dp),
        )
        val back = { player.showFull(); showMain() }
        Window(player::close, state, title = "Aurea mini player", icon = rememberVectorPainter(AureaLogo), undecorated = true, alwaysOnTop = true,
            onPreviewKeyEvent = { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.Spacebar, Key.K -> { player.togglePause(); true }
                    Key.DirectionLeft -> { player.skip(if (event.isShiftPressed) -60_000 else -10_000); true }
                    Key.DirectionRight -> { player.skip(if (event.isShiftPressed) 60_000 else 10_000); true }
                    Key.DirectionUp -> { if (player.live) player.step(-1) else player.changeVolume(player.volume + 5); true }
                    Key.DirectionDown -> { if (player.live) player.step(1) else player.changeVolume(player.volume - 5); true }
                    Key.M -> { player.toggleMute(); true }
                    Key.N -> { player.step(1); true }
                    Key.P -> { player.step(-1); true }
                    Key.I, Key.F, Key.Escape -> { back(); true }
                    else -> false
                }
            }) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(280, 158)
                snapshotFlow { state.size }.drop(1).collect { settings.put("mini.width", it.width.value.toLong()); settings.put("mini.height", it.height.value.toLong()) }
            }
            MiniPlayer(player, back) { x, y -> window.setLocation(window.x + x, window.y + y) }
        }
    }

    private suspend fun open(pc: WindowsPc): AppState {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, error -> crash("background", error) })
        val library = withContext(Dispatchers.IO) {
            // Beside Aurea.exe the key goes with the folder; in the Windows user folder Windows keeps it.
            val secrets = if (folder.portable) FolderSecretStore(folder.key, WindowsSecretStore) else null
            LibraryFile(folder) { log.record("APP", "LIBRARY_FILE", it) }.use { Library(folder.database, secrets ?: WindowsSecretStore, settings) }.also { library ->
                if (secrets != null) library.moveSecrets(settings, secrets::isMine).let { if (it > 0) log.record("APP", "LOGINS_MOVED", "count=$it") }
            }
        }
        log.sources = library::sources
        val sources = SourceManager(library, settings, log, folder, scope)
        try { sources.open() } catch (error: Throwable) { library.close(); throw error }
        val links = PlayLinks(settings)
        val episodes = Episodes(library, links)
        val downloads = withContext(Dispatchers.IO) { Downloads(library, links, settings, folder, if (folder.portable) folder.downloads else WindowsPc.videos, log, scope, WindowsMedia::keepWorking) }
        val player = Player(engine, library, links, episodes, WatchMemory(history), settings, log, scope, downloads, WindowsMedia::keepAwake)
        withContext(Dispatchers.IO) { lastRun.crash() }?.let { what ->
            log.record("CRASH", "LAST_RUN_CRASHED", what)
            if (lastRun.usedCard && player.hardware) {
                player.changeHardware(false)
                log.record("PLAYBACK", "GRAPHICS_CARD_OFF")
            }
        }
        engine.prepare()
        scope.launch(Dispatchers.IO) { delay(20_000); state?.pictures?.tidy() }
        scope.launch(Dispatchers.IO) { log.record("PLAYBACK", "PLAYER_READY", "vlc=\"${engine.version}\" graphics=${engine.graphics}") }
        updates?.let { scope.launch { it.tidy(); it.watch() } }
        return AppState(version, folder, settings, log, library, sources, scope, pc, player, episodes, downloads, updates).also { state = it }
    }
}
