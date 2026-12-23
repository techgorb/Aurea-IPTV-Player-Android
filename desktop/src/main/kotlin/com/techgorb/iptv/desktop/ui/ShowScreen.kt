package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.techgorb.iptv.desktop.data.TmdbLists
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.Download
import com.techgorb.iptv.desktop.data.Episode
import com.techgorb.iptv.desktop.data.Episodes
import androidx.compose.runtime.collectAsState
import com.techgorb.iptv.desktop.data.EpisodeList
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** A series: its seasons and episodes, with one button that goes on where you stopped. */
@Composable
fun ShowScreen(state: AppState, show: MediaEntry, offline: Boolean = false) = key(show.sourceId, show.uid) {
    var loaded by remember { mutableStateOf<EpisodeList?>(null) }
    // The downloaded episodes need no provider, so they are there at once.
    val downloads by state.downloads.states.collectAsState()
    val kept = remember(downloads) { state.downloads.list.value.filter { it.state == Download.State.DONE && it.item.sourceId == show.sourceId && (it.show?.uid == show.uid || it.item.parentId == show.id) }.map { it.item }.takeIf { it.isNotEmpty() }?.let { Episodes.order(it, complete = false) } }
    var onlyKept by rememberSaveable { mutableStateOf(offline) }
    val list = if (onlyKept && kept != null) kept else loaded
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    var season by remember { mutableStateOf<Int?>(null) }
    // As on Android: kept for each series, and portals start with the newest.
    val sortKey = "episodes.newest.${show.sourceId}.${show.uid}"
    var newestFirst by remember { mutableStateOf(state.settings.getBoolean(sortKey, state.sources.sources.value.orEmpty().any { it.source.id == show.sourceId && it.source.type == SourceType.STALKER })) }
    var sorted by remember { mutableStateOf(false) }
    val wanted = remember { AtomicReference(emptyList<Int>()) }
    LaunchedEffect(attempt) {
        loading = true; problem = false
        val source = withContext(Dispatchers.IO) { state.library.sources().firstOrNull { it.id == show.sourceId } } ?: return@LaunchedEffect
        state.episodes.saved(source, show).takeIf { it.episodes.isNotEmpty() }?.let { loaded = it }
        try { state.episodes.refresh(source, show, wanted::get) { loaded = it }?.let { loaded = it } }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { state.log.recordError("SERIES", "EPISODES_FAILED", error); problem = true }
        loading = false
    }
    val info = rememberInfo(state, show)
    var about by rememberSaveable { mutableStateOf(false) }
    val history = state.player.historyVersion
    val resume = remember(list, history) { list?.let { nextUp(state, it) } }
    val chosen = season?.takeIf { it in list?.seasons.orEmpty() } ?: resume?.first?.season ?: list?.seasons?.firstOrNull()
    Column(Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 12.dp), Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back") { state.back() }
            val poster = show.artwork.ifBlank { info.meta?.posterUrl.orEmpty() }
            if (poster.isNotBlank()) Picture(state.pictures, poster, show.name, 100.dp, RoundedCornerShape(10.dp), Modifier.size(92.dp, 138.dp))
            Column(Modifier.weight(1f).padding(start = 8.dp), Arrangement.spacedBy(8.dp)) {
                Label(show.name, size = 26.sp, weight = FontWeight.SemiBold, maxLines = 2)
                Label(listOfNotNull(show.categoryName.ifBlank { null }, list?.takeIf { it.complete }?.let { "${it.episodes.size} episodes" }).joinToString("  ·  "), size = 13.sp, color = Colors.Muted, maxLines = 1)
                Facts(state, show, info)
                Story(state, show, info, lines = 2)
            }
            val favourite = state.isFavourite(show); val later = state.isLater(show); val seen = remember(history) { state.player.memory.isWatched(show) }
            IconButton(Icons.Heart, if (favourite) "Remove from favourites" else "Add to favourites", tint = if (favourite) Colors.Accent else Colors.Muted) { state.toggleFavourite(show) }
            IconButton(Icons.Clock, if (later) "Remove from Watch later" else "Add to Watch later", tint = if (later) Colors.Accent else Colors.Muted) { state.toggleLater(show) }
            IconButton(Icons.Check, if (seen) "Mark as not watched" else "Mark as watched", tint = if (seen) Colors.Success else Colors.Muted) { state.setWatched(show, !seen) }
            resume?.let { (episode, words) -> Button(words, primary = true) { state.player.play(episode.entry) } }
        }
        val now = list
        Box(Modifier.width(340.dp)) { Choices(listOf(false to "Episodes", true to "Cast & more"), about) { about = it } }
        when {
            about -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 16.dp, bottom = 28.dp), Arrangement.spacedBy(18.dp)) { Details(state, show, info) }
            now == null && loading -> Label("Loading the episodes…", color = Colors.Muted)
            now == null || now.episodes.isEmpty() -> {
                Label(if (problem) "The episodes couldn't be loaded." else "The provider has no episodes for this series.", color = Colors.Muted)
                Button("Try again") { attempt++ }
            }
            else -> {
                Row(Modifier.fillMaxWidth().padding(end = 16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (now.seasons.size > 1) LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(now.seasons) { number ->
                        val active = number == chosen
                        Box(Modifier.background(if (active) Colors.AccentSoft else Colors.PanelAlt, CircleShape).pressable(CircleShape) { season = number }
                            .height(38.dp).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                            Label(if (number > 0) "Season $number" else "Other", color = if (active) Colors.Text else Colors.Muted)
                        }
                    }
                } else Spacer(Modifier.weight(1f))
                if (kept != null) Button(if (onlyKept) "Show all episodes" else "Downloaded (${kept.episodes.size})") { onlyKept = !onlyKept }
                loaded?.takeIf { it.episodes.isNotEmpty() && !onlyKept }?.let { all -> SeasonDownload(state, show, all, chosen, ready = all.complete || !loading) }
                Button(if (newestFirst) "Newest → Oldest" else "Oldest → Newest") { newestFirst = !newestFirst; sorted = true; state.settings.put(sortKey, newestFirst) }
                }
                // Only when episodes have pictures of their own, not the poster of the series again and again.
                val pictures = remember(now, info.episodes) { now.episodes.any { it.entry.artwork.isNotBlank() && it.entry.artwork != show.artwork } || info.episodes.values.any { it.picture.isNotEmpty() } }
                val shown = remember(now, chosen, newestFirst) { now.of(chosen, newestFirst) }
                val told = info.episodes
                LaunchedEffect(now, chosen, info.meta) {
                    if (info.meta == null) info.episodes = emptyMap() else info.episodes += state.tmdbLists.episodes(show, now, setOfNotNull(chosen))
                }
                key(chosen, newestFirst, onlyKept) {
                    val scroll = remember { LazyListState(if (sorted) 0 else (shown.indexOfFirst { it.entry.uid == resume?.first?.entry?.uid && resume.second != "Play" } - 2).coerceAtLeast(0)) }
                    val slots = now.slots[chosen]?.let { if (newestFirst) it.reversed() else it }
                    val latest by rememberUpdatedState(slots)
                    LaunchedEffect(Unit) {
                        snapshotFlow { scroll.layoutInfo.visibleItemsInfo.mapNotNull { latest?.getOrNull(it.index)?.page }.distinct() }.collect(wanted::set)
                    }
                    ScrollList(scroll) {
                        if (slots == null) items(shown, key = { it.entry.uid }) { EpisodeRow(state, it, pictures, told[it.entry.uid], show) }
                        else items(slots.size) { index ->
                            val slot = slots[index]
                            if (slot.episode != null) EpisodeRow(state, slot.episode, pictures, told[slot.episode.entry.uid], show)
                            else Row(Modifier.fillMaxWidth().height(if (pictures) 76.dp else 52.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                                Label(if (slot.number > 0) "${slot.number}" else "·", Modifier.width(48.dp), 15.sp, Colors.Muted, FontWeight.SemiBold, 1)
                                Label("Loading…", Modifier.weight(1f), 15.sp, Colors.Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The episode for the big button and what it says. */
private fun nextUp(state: AppState, list: EpisodeList): Pair<Episode, String>? {
    val memory = state.player.memory
    val first = list.episodes.firstOrNull() ?: return null
    val seen = memory.lastEpisode(first.entry.sourceId, first.entry.parentId)
    val last = list.episodes.firstOrNull { it.entry.uid == seen?.id }
        ?: return if (seen != null && list.slots.isNotEmpty()) null else first to "Play" // it may still be on its way
    if (!memory.isWatched(last.entry)) return last to "Resume ${name(last)}"
    val next = list.next(last.entry.uid) ?: return last to "Play ${name(last)} again"
    return next to "Play ${name(next)}"
}

private fun name(episode: Episode) = when {
    episode.season > 0 && episode.number > 0 -> "S${episode.season}E${episode.number}"
    episode.number > 0 -> "episode ${episode.number}"
    else -> "episode"
}

@Composable
private fun EpisodeRow(state: AppState, episode: Episode, picture: Boolean, told: TmdbLists.EpisodeInfo?, show: MediaEntry) = MenuArea({ titleActions(state, episode.entry) { state.player.play(episode.entry) } }) {
    val playing = state.player.item?.let { it.uid == episode.entry.uid && it.sourceId == episode.entry.sourceId } == true
    Row(Modifier.fillMaxWidth().pressable(RoundedCornerShape(10.dp)) { state.player.play(episode.entry) }.height(if (picture) 76.dp else 52.dp).padding(horizontal = 12.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Label(if (episode.number > 0) "${episode.number}" else "·", Modifier.width(48.dp), 15.sp, Colors.Muted, FontWeight.SemiBold, 1)
        if (picture) Picture(state.pictures, episode.entry.artwork.takeIf { it.isNotBlank() && (it != show.artwork || told?.picture.isNullOrEmpty()) } ?: told?.picture.orEmpty(), episode.entry.name, 112.dp, RoundedCornerShape(8.dp), Modifier.size(112.dp, 63.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(told?.name.orEmpty().ifBlank { episode.entry.name }, size = 15.sp, color = if (playing) Colors.Accent else Colors.Text, maxLines = 1)
            told?.overview?.takeIf { it.isNotBlank() }?.let { Label(it, size = 12.sp, color = Colors.Muted, maxLines = if (picture) 2 else 1, lineHeight = 16.sp) }
        }
        Progress(state, episode.entry)
        EpisodeDownload(state, episode.entry, show)
    }
}

/** A tick when it was watched, or how much is left. */
@Composable
fun Progress(state: AppState, item: MediaEntry) {
    val version = state.player.historyVersion
    val memory = state.player.memory
    val watched = remember(version, item.uid) { memory.isWatched(item) }
    val entry = remember(version, item.uid) { memory.entry(item) }
    when {
        watched -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Check, Colors.Success, 16.dp); Label("Watched", size = 12.sp, color = Colors.Muted)
        }
        entry != null && entry.duration > 0 -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("${((entry.duration - entry.position) / 60_000).coerceAtLeast(1)} min left", size = 12.sp, color = Colors.Muted)
            Box(Modifier.width(80.dp).height(4.dp).background(Colors.PanelRaised, CircleShape)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((entry.position.toFloat() / entry.duration).coerceIn(0f, 1f)).background(Colors.Accent, CircleShape))
            }
        }
    }
}
