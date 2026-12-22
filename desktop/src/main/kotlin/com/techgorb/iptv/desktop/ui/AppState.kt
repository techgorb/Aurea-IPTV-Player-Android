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
import com.techgorb.iptv.desktop.platform.Updates
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.desktop.data.Guide
import com.techgorb.iptv.desktop.data.Programme
import com.techgorb.iptv.desktop.data.Reminder
import com.techgorb.iptv.desktop.data.Reminders
import com.techgorb.iptv.desktop.player.PlayLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    /** Makes Aurea's button in the taskbar blink. */
    fun callAttention() = Unit
    /** Closes Aurea as its window's cross does. */
    fun quit() = Unit
    fun openPage(address: String) = Unit
}

class AppState(
    val version: String, val folder: DataFolder, val settings: KeyValueStore, val log: AppLog,
    val library: Library, val sources: SourceManager, val scope: CoroutineScope, val pc: PcServices,
    val player: Player, val episodes: Episodes, val updates: Updates? = null,
) {
    val pictures = Pictures(folder.pictures)
    val guide = Guide(library, PlayLinks(settings), log)
    private val reminding = Reminders(settings)
    var reminders by mutableStateOf(reminding.list); private set
    /** The programme that is about to start. */
    var ringing by mutableStateOf<Reminder?>(null)
    /** The time, by the minute: what is on now follows it. */
    var minute by mutableStateOf(System.currentTimeMillis() / 60_000 * 60_000); private set
    var favourites by mutableStateOf<Set<String>>(emptySet()); private set
    /** The guide with all channels is open in Live TV. */
    var guideOpen by mutableStateOf(false)

    init {
        scope.launch { readFavourites() }
        scope.launch { while (true) {
            minute = System.currentTimeMillis() / 60_000 * 60_000
            reminding.due().firstOrNull()?.let { ringing = it; reminders = reminding.list; pc.callAttention() }
            delay(5_000)
        } }
    }

    /** A refresh can give favourites of a playlist another id. */
    suspend fun readFavourites() { favourites = withContext(Dispatchers.IO) { library.favourites() } }
    fun isFavourite(item: MediaEntry) = Library.favouriteKey(item.sourceId, item.kind, item.uid) in favourites
    fun toggleFavourite(item: MediaEntry) {
        val key = Library.favouriteKey(item.sourceId, item.kind, item.uid)
        val on = key !in favourites
        favourites = if (on) favourites + key else favourites - key
        scope.launch(Dispatchers.IO) { library.setFavourite(item, on) }
    }
    fun toggleReminder(channel: MediaEntry, programme: Programme) { reminding.toggle(channel, programme); reminders = reminding.list }
    fun source(id: Long) = sources.sources.value?.firstOrNull { it.source.id == id }?.source
    fun removeSource(id: Long) { player.sourceRemoved(id); reminding.removeSource(id); reminders = reminding.list; scope.launch { sources.remove(id); readFavourites() } }

    private var opened by mutableStateOf(Screen.HOME)
    var screen: Screen
        get() = opened
        set(value) { opened = value; show = null; guideOpen = false }
    /** The series whose page is open, on top of the list it was chosen from. */
    var show by mutableStateOf<MediaEntry?>(null)
    /** What is typed in Home's search, which looks through everything. */
    var homeSearch by mutableStateOf("")
    var recentSearches by mutableStateOf(settings.getString("search.recent").split('\n').filter { it.isNotBlank() }); private set
    fun rememberSearch(term: String) = keepSearches((listOf(term) + recentSearches.filterNot { it.equals(term, true) }).take(10))
    fun forgetSearch(term: String?) = keepSearches(if (term == null) emptyList() else recentSearches - term)
    private fun keepSearches(list: List<String>) { recentSearches = list; settings.put("search.recent", list.joinToString("\n")) }
    var settingsPage by mutableStateOf(SettingsPage.SOURCES)
    /** The open "Add source" or "Edit source" form. */
    var form by mutableStateOf<SourceForm?>(null)
    var disclaimerSeen by mutableStateOf(settings.getBoolean("disclaimer_seen"))
        private set

    fun acceptDisclaimer() { settings.put("disclaimer_seen", true); disclaimerSeen = true }
    fun showSources() { settingsPage = SettingsPage.SOURCES; screen = Screen.SETTINGS }
}
