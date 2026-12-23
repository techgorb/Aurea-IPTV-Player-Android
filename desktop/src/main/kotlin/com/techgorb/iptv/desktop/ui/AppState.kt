package com.techgorb.iptv.desktop.ui

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.techgorb.iptv.desktop.data.Visible
import com.techgorb.iptv.desktop.data.HiddenEntry
import com.techgorb.iptv.desktop.data.HiddenContent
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
import com.techgorb.iptv.desktop.data.Download
import com.techgorb.iptv.desktop.data.Downloads
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.player.Phase
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.desktop.player.PlayerView
import com.techgorb.iptv.desktop.data.JsonShelf
import com.techgorb.iptv.desktop.data.Tmdb
import com.techgorb.iptv.desktop.data.TmdbLists
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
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
    SERIES("Series", Icons.Series, Kind.SERIES), DOWNLOADS("Downloads", Icons.Download), SETTINGS("Settings", Icons.Settings)
}

enum class SettingsPage(val label: String) { SOURCES("Sources"), PLAYBACK("Playback"), DOWNLOADS("Downloads"), TMDB("Movie info (TMDB)"), HIDDEN("Hidden content"), LOG("App log"), ABOUT("About & disclaimer") }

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
    fun pickFolder(now: File): File? = null
}

/** [undo] takes back what the message is about, or does what [button] says. */
class Notice(val text: String, val button: String = "Undo", val undo: (() -> Unit)? = null)

/** A page on top of the list it was opened from. */
sealed interface Page
/** [offline]: opened from the downloads, so a series shows its downloaded episodes first. */
data class TitlePage(val item: MediaEntry, val offline: Boolean = false) : Page
data class PersonPage(val id: Long, val name: String, val photo: String) : Page

class AppState(
    val version: String, val folder: DataFolder, val settings: KeyValueStore, val log: AppLog,
    val library: Library, val sources: SourceManager, val scope: CoroutineScope, val pc: PcServices,
    val player: Player, val episodes: Episodes, val downloads: Downloads, val updates: Updates? = null,
    tmdbServer: String = "https://api.themoviedb.org/3", tmdbImages: String = "https://image.tmdb.org/t/p",
) {
    private val answers = JsonShelf(folder.titles)
    val tmdb = Tmdb(library, settings, answers, log, tmdbServer, tmdbImages)
    val tmdbLists = TmdbLists(tmdb, library, sources.portal, answers, log) { player.view != PlayerView.CLOSED && player.engine.playback.value.phase == Phase.PLAYING }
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

    /** A refresh can give favourites of a playlist another id. */
    suspend fun readFavourites() { favourites = withContext(Dispatchers.IO) { library.favourites() } }

    private val hiding = HiddenContent(settings)
    var hidden by mutableStateOf(hiding.list); private set
    /** Decides which titles and categories may be shown. */
    var visible by mutableStateOf(Visible(hiding.list)); private set
    var later by mutableStateOf(player.memory.later()); private set
    /** A short message at the bottom, with the way back if there is one. */
    var notice by mutableStateOf<Notice?>(null)

    /** Also after a source was loaded: other titles may be in a hidden category now. */
    suspend fun readHidden() {
        val list = hiding.list
        visible = Visible(list, withContext(Dispatchers.IO) { library.inCategories(list.filter { it.isCategory }) })
    }
    private fun hiddenChanged() { hidden = hiding.list; visible = Visible(hiding.list); scope.launch { readHidden() } }
    fun hide(item: MediaEntry) = hide(HiddenEntry(item.sourceId, item.kind, item.uid, item.name, false))
    fun hide(entry: HiddenEntry) {
        hiding.hide(entry); hiddenChanged()
        notice = Notice("“${entry.title}” is hidden.") { unhide(entry) }
    }
    fun unhide(entry: HiddenEntry) { hiding.show(entry); hiddenChanged() }
    fun unhideEverything() { hiding.showEverything(); hiddenChanged() }

    fun isLater(item: MediaEntry) = later.any { it.sourceId == item.sourceId && it.kind == item.kind && it.id == item.uid }
    fun toggleLater(item: MediaEntry) {
        val on = !isLater(item)
        player.memory.setLater(item, on); later = player.memory.later()
        notice = Notice(if (on) "Added to Watch later." else "Removed from Watch later.")
    }

    var recentRemoved by mutableStateOf(0); private set
    fun removeRecent(item: MediaEntry) {
        player.edit { removeTitle(item.sourceId, item.kind, item.parentId.ifBlank { item.uid }); if (item.id != item.uid) removeTitle(item.sourceId, item.kind, item.id) }
        recentRemoved++
    }

    /** Titles kept for later that are still in one of these sources. Reads the library. */
    fun laterTitles(sourceIds: List<Long>): List<MediaEntry> = later.filter { it.sourceId in sourceIds }.mapNotNull { library.title(it.sourceId, it.kind, it.id) }

    /** A series takes its saved episodes with it. */
    fun setWatched(item: MediaEntry, on: Boolean) {
        player.edit { setWatched(listOf(item), on) }
        later = player.memory.tidyLater()
        notice = Notice(if (on) "Marked as watched." else "Marked as not watched.")
        if (item.kind == Kind.SERIES && item.parentId.isBlank()) scope.launch {
            val saved = source(item.sourceId)?.let { episodes.saved(it, item) }?.episodes?.map { it.entry }.orEmpty()
            if (saved.isNotEmpty()) player.edit { setWatched(saved, on) }
        }
    }
    fun isFavourite(item: MediaEntry) = Library.favouriteKey(item.sourceId, item.kind, item.uid) in favourites
    fun toggleFavourite(item: MediaEntry) {
        val key = Library.favouriteKey(item.sourceId, item.kind, item.uid)
        val on = key !in favourites
        favourites = if (on) favourites + key else favourites - key
        scope.launch(Dispatchers.IO) { library.setFavourite(item, on) }
    }
    fun toggleReminder(channel: MediaEntry, programme: Programme) { reminding.toggle(channel, programme); reminders = reminding.list }
    fun shownSources() = sources.sources.value.orEmpty().filter { it.enabled }.map { it.source }
    fun source(id: Long) = sources.sources.value?.firstOrNull { it.source.id == id }?.source
    // ---- Downloads ----

    /** The question "delete this download?" is open for it. */
    var deleting by mutableStateOf<Download?>(null)
    /** Movies or Series opens with this shelf. */
    internal var shelf: Special? = null

    fun download(item: MediaEntry, show: MediaEntry? = null) = download(listOf(item), show)
    fun download(items: List<MediaEntry>, show: MediaEntry? = null) { scope.launch {
        val of = show ?: items.firstOrNull()?.takeIf { it.parentId.isNotBlank() }?.let { episode -> withContext(Dispatchers.IO) { library.show(episode.sourceId, episode.parentId) ?: library.title(episode.sourceId, Kind.SERIES, episode.parentId) } ?:
            MediaEntry(episode.sourceId, episode.parentId, Kind.SERIES, episode.categoryId, episode.categoryName, episode.parentId) }
        val new = downloads.add(items, of)
        notice = Notice(when { new == 0 && items.size == 1 -> "It is in Downloads already."; new == 0 -> "All these episodes are in Downloads already."; new == 1 -> "Added to Downloads."; else -> "$new episodes added to Downloads. They come one at a time." }, "View") { screen = Screen.DOWNLOADS }
    } }
    fun removeDownload(it: Download) {
        if (player.item?.let(Download::keyOf) == it.id && player.offline) { notice = Notice("It is playing now. Stop it first."); return }
        scope.launch { if (!downloads.remove(it.id)) notice = Notice("Windows is still using this file. Try again in a moment.") }
    }

    /** What is saved on this PC: films one by one, episodes as their series, the newest first. */
    fun downloaded(kind: Kind): List<MediaEntry> = downloads.list.value.filter { it.state == Download.State.DONE && it.item.kind == kind }.sortedByDescending { it.finishedAt }
        .map { it.show ?: it.item }.distinctBy { it.sourceId to it.uid }

    fun removeSource(id: Long) { downloads.sourceRemoved(id); player.sourceRemoved(id); reminding.removeSource(id); reminders = reminding.list; hiding.removeSource(id); hiddenChanged(); later = player.memory.later(); scope.launch { sources.remove(id); readFavourites() } }

    private var opened by mutableStateOf(Screen.HOME)
    var screen: Screen
        get() = opened
        set(value) { opened = value; pages = emptyList(); guideOpen = false }
    /** The open pages, the visible one last: from a movie to an actor to another movie, and back the same way. */
    var pages by mutableStateOf<List<Page>>(emptyList()); private set
    fun open(page: Page) { if (pages.lastOrNull() != page) pages = (pages + page).takeLast(30) }
    fun back() { pages = pages.dropLast(1) }
    fun showInfoSettings() { settingsPage = SettingsPage.TMDB; screen = Screen.SETTINGS }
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

    init {
        sources.inUse = { id -> player.item?.sourceId == id || downloads.busy(id) }
        scope.launch { readFavourites() }
        scope.launch { sources.sources.map { all -> all?.map { it.source.id to it.refreshedAt } }.distinctUntilChanged().collect { if (it != null && hidden.isNotEmpty()) readHidden() } }
        scope.launch(Dispatchers.IO) { delay(25_000); answers.tidy() }
        scope.launch { downloads.finished.collect { if (screen != Screen.DOWNLOADS) notice = Notice("“${it.item.name}” is downloaded.", "View") { screen = Screen.DOWNLOADS } } }
        scope.launch { delay(15_000); while (true) { downloads.sweep(player.memory, player.item); delay(3_600_000) } }
        // TMDB's rows on Home: a moment after the start or a change, so that they are never in the way.
        scope.launch {
            val ready = sources.sources.map { all -> all?.filter { it.enabled && it.progress == null }?.map { it.source to it.refreshedAt } }.distinctUntilChanged()
            combine(ready, tmdb.changed) { list, _ -> list }.collectLatest { list ->
                if (list.isNullOrEmpty()) return@collectLatest
                delay(2_000)
                val version = list.joinToString { "${it.first.id}:${it.second}" }
                while (true) { tmdbLists.refresh(list.map { it.first }, version); tmdbLists.refreshPicks(list.map { it.first }, version, player.memory); delay(1_860_000) }
            }
        }
        scope.launch { while (true) {
            minute = System.currentTimeMillis() / 60_000 * 60_000
            reminding.due().firstOrNull()?.let { ringing = it; reminders = reminding.list; pc.callAttention() }
            delay(5_000)
        } }
    }

    fun acceptDisclaimer() { settings.put("disclaimer_seen", true); disclaimerSeen = true }
    fun showSources() { settingsPage = SettingsPage.SOURCES; screen = Screen.SETTINGS }
}
