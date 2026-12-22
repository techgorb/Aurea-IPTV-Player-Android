package com.techgorb.iptv.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.SourceForm
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.CoroutineScope
import java.io.File

enum class Screen(val label: String, val icon: ImageVector, val kind: Kind? = null) {
    HOME("Home", Icons.Home), LIVE("Live", Icons.Live, Kind.LIVE), MOVIES("Movies", Icons.Movies, Kind.MOVIE),
    SERIES("Series", Icons.Series, Kind.SERIES), SETTINGS("Settings", Icons.Settings)
}

enum class SettingsPage(val label: String) { SOURCES("Sources"), PLAYBACK("Playback"), LOG("App log"), ABOUT("About & disclaimer") }

/** The parts of Windows the screens ask for, so tests can stand in for them. */
interface PcServices {
    fun pickPlaylist(): File?
    fun pickSaveFile(name: String): File?
    fun openFolder(folder: File)
    fun copy(text: String)
    fun paste(): String
    fun pickSubtitle(): File?
    /** The folder for screenshots. */
    val pictures: File
}

class AppState(
    val version: String, val folder: DataFolder, val settings: KeyValueStore, val log: AppLog,
    val library: Library, val sources: SourceManager, val scope: CoroutineScope, val pc: PcServices,
    val player: Player, val episodes: Episodes,
) {
    val pictures = Pictures(folder.pictures)
    private var opened by mutableStateOf(Screen.HOME)
    var screen: Screen
        get() = opened
        set(value) { opened = value; show = null }
    /** The series whose page is open, on top of the list it was chosen from. */
    var show by mutableStateOf<MediaEntry?>(null)
    var settingsPage by mutableStateOf(SettingsPage.SOURCES)
    /** The open "Add source" or "Edit source" form. */
    var form by mutableStateOf<SourceForm?>(null)
    var disclaimerSeen by mutableStateOf(settings.getBoolean("disclaimer_seen"))
        private set

    fun acceptDisclaimer() { settings.put("disclaimer_seen", true); disclaimerSeen = true }
    fun showSources() { settingsPage = SettingsPage.SOURCES; screen = Screen.SETTINGS }
}
