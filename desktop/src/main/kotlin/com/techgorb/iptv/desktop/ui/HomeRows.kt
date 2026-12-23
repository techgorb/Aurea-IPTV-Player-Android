package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import com.techgorb.iptv.desktop.data.TitleSort
import androidx.compose.runtime.collectAsState
import com.techgorb.iptv.desktop.data.TmdbLists
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.Watched
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A started title: its poster (for a series the one of the series) and what is played. */
private class Started(val shown: MediaEntry, val plays: MediaEntry?, val at: Watched, val finished: Boolean)
private class Rows(val started: List<Started>, val later: List<MediaEntry>, val favourites: List<MediaEntry>, val recent: List<MediaEntry>, val downloaded: List<MediaEntry>, val picks: List<TmdbLists.Row>, val tmdb: List<TmdbLists.Row>) {
    val isEmpty get() = started.isEmpty() && later.isEmpty() && favourites.isEmpty() && recent.isEmpty() && downloaded.isEmpty() && tmdb.isEmpty()
}

/** The user's own rows on Home, in Android's order. */
@Composable
internal fun HomeRows(state: AppState, sources: List<Long>, version: Any, feature: (MediaEntry?) -> Unit, point: (MediaEntry) -> Unit) = CompositionLocalProvider(LocalSpotlight provides point) {
    var rows by remember { mutableStateOf<Rows?>(null) }
    val visible = state.visible
    val fresh by state.tmdbLists.changed.collectAsState(); val info by state.tmdb.changed.collectAsState()
    val downloads by state.downloads.states.collectAsState()
    LaunchedEffect(downloads, version, state.player.historyVersion, state.later, state.favourites, visible, fresh, info) {
        rows = withContext(Dispatchers.IO) {
            val memory = state.player.memory
            val played = memory.latestTitles().filter { it.sourceId in sources }
            fun title(it: Watched) = state.library.title(it.sourceId, it.kind, it.id)
            fun whole(it: Watched) = if (it.parentId.isBlank()) title(it) else state.library.title(it.sourceId, it.kind, it.parentId) ?: state.library.show(it.sourceId, it.parentId) ?: title(it)
            Rows(
                played.asSequence().filter { it.kind != Kind.LIVE }.mapNotNull { at ->
                    // A series whose episodes aren't saved is there too: its page loads them.
                    val plays = title(at)
                    val done = plays != null && memory.isWatched(plays)
                    if (done && at.parentId.isBlank()) return@mapNotNull null
                    whole(at)?.takeIf(visible)?.let { Started(it, plays, at, done) }
                }.take(20).toList(),
                visible.of(state.laterTitles(sources)),
                visible.of(Kind.entries.filter { it != Kind.LIVE }.plus(Kind.LIVE).flatMap { state.library.favourites(it, sources) }).take(40),
                played.asSequence().mapNotNull(::whole).filter(visible).distinctBy { Triple(it.sourceId, it.kind, it.uid) }.take(20).toList(),
                // Also of a source that is switched off: they are on this PC.
                visible.of((state.downloaded(Kind.MOVIE) + state.downloaded(Kind.SERIES))).take(20),
                state.tmdbLists.picks(sources, visible),
                state.tmdbLists.rows(sources, visible),
            )
        }
    }
    // The newest of the whole library: sorted once, and again when a source was loaded.
    var added by remember { mutableStateOf<Map<Kind, List<MediaEntry>>?>(null) }
    LaunchedEffect(version, visible) {
        added = withContext(Dispatchers.IO) { Kind.entries.associateWith { kind ->
            if (kind == Kind.LIVE) sources.flatMap { visible.of(state.library.titles(it, kind, limit = 40)) }.take(20)
            else sources.flatMap { visible.of(state.library.titles(it, kind, limit = 40, sort = TitleSort.NEWEST)) }.sortedByDescending { it.providerAddedAt }.take(20)
        } }
    }
    val now = rows ?: return@CompositionLocalProvider
    val new = added ?: return@CompositionLocalProvider
    // The spotlight starts with something new that has a wide picture, as on Android.
    LaunchedEffect(new, now.isEmpty) { feature(withContext(Dispatchers.IO) {
        val titles = new[Kind.MOVIE].orEmpty() + new[Kind.SERIES].orEmpty()
        titles.firstOrNull { state.tmdb.saved(it)?.backdropUrl?.isNotBlank() == true } ?: titles.firstOrNull() ?: now.recent.firstOrNull() ?: new[Kind.LIVE]?.firstOrNull()
    }) }
    var clearing by remember { mutableStateOf(false) }
    fun open(item: MediaEntry, among: List<MediaEntry>) = when {
        item.kind != Kind.LIVE && item.parentId.isBlank() -> state.open(TitlePage(item))
        else -> state.player.play(item, if (item.kind == Kind.LIVE) among.filter { it.kind == Kind.LIVE } else emptyList())
    }
    PosterRow("Continue watching", now.started, { keyOf(it.shown) }) { one ->
        val left = if (one.finished) "Episode watched" else if (one.at.duration > 0) "${((one.at.duration - one.at.position) / 60_000).coerceAtLeast(1)} min left" else "Resume"
        // After a finished episode the page of the series knows the next one.
        Poster(state, one.shown, recent = true, note = if (one.at.parentId.isBlank()) left else "${episodeName(one.at.title)}  ·  $left") { if (one.finished || one.plays == null) state.open(TitlePage(one.shown)) else state.player.play(one.plays) }
    }
    PosterRow("Watch later", now.later, ::keyOf) { Poster(state, it) { open(it, now.later) } }
    PosterRow("Downloaded", now.downloaded, ::keyOf) { Poster(state, it) { state.open(TitlePage(it, offline = true)) } }
    now.picks.forEach { row -> PosterRow(row.title, row.items, ::keyOf) { Poster(state, it) { open(it, row.items) } } }
    PosterRow("Recently added movies", new[Kind.MOVIE].orEmpty(), ::keyOf) { Poster(state, it) { open(it, emptyList()) } }
    PosterRow("Recently added series", new[Kind.SERIES].orEmpty(), ::keyOf) { Poster(state, it) { open(it, emptyList()) } }
    now.tmdb.forEach { row -> PosterRow(row.title, row.items, ::keyOf) { Poster(state, it) { open(it, row.items) } } }
    // Channels have logos, not posters: they get rows of their own.
    val (channels, titles) = now.favourites.partition { it.kind == Kind.LIVE }
    PosterRow("Favourites", titles, ::keyOf) { Poster(state, it) { open(it, titles) } }
    PosterRow("Favourite channels", channels, ::keyOf, CHANNEL) { ChannelTile(state, it) { open(it, channels) } }
    val (watched, played) = now.recent.partition { it.kind == Kind.LIVE }
    PosterRow("Recent channels", watched, ::keyOf, CHANNEL, end = { TextButton("Clear all") { clearing = true } }) { ChannelTile(state, it, recent = true) { open(it, watched) } }
    PosterRow("Recently played", played, ::keyOf, end = { TextButton("Clear all") { clearing = true } }) { Poster(state, it, recent = true) { open(it, played) } }
    // A playlist with only channels: something to start with.
    if (now.isEmpty && new[Kind.MOVIE].isNullOrEmpty() && new[Kind.SERIES].isNullOrEmpty()) PosterRow("Channels", new[Kind.LIVE].orEmpty(), ::keyOf, CHANNEL) { ChannelTile(state, it) { open(it, new[Kind.LIVE].orEmpty()) } }
    if (now.tmdb.isNotEmpty()) Label("Metadata and images provided by TMDB", size = 11.sp, color = Colors.Muted)
    if (clearing) Question("Clear Recently played?", "This removes what you played and where you stopped. Favourites and Watch later stay.", "Clear all", { clearing = false }, danger = true) {
        state.player.edit { clearHistory() }; clearing = false
    }
}

private val CHANNEL = 212.dp

/** "Example Show - S01E03" is only "S01E03" under the poster of the show. */
private fun episodeName(name: String) = Regex("(?i)s\\d{1,2}\\s?e\\d{1,3}").find(name)?.value?.uppercase() ?: name

private fun keyOf(item: MediaEntry): Any = "${item.sourceId}:${item.kind}:${item.uid}"

/** Posters side by side, with arrows for the mouse where they don't all fit. */
@Composable
internal fun <T> PosterRow(title: String, list: List<T>, id: (T) -> Any, width: Dp = 146.dp, end: @Composable () -> Unit = {}, poster: @Composable (T) -> Unit) {
    if (list.isEmpty()) return
    val row = remember { LazyListState() }
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f), 19.sp, weight = FontWeight.SemiBold)
            end()
            if (row.canScrollBackward || row.canScrollForward) {
                fun page(by: Int) { scope.launch { row.animateScrollToItem((row.firstVisibleItemIndex + by * (row.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)).coerceAtLeast(0)) } }
                IconButton(Icons.Back, "Back in $title", enabled = row.canScrollBackward) { page(-1) }
                IconButton(Icons.Forward, "More in $title", enabled = row.canScrollForward) { page(1) }
            }
        }
        LazyRow(Modifier.fillMaxWidth(), row, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(list, key = { id(it).toString() }) { Box(Modifier.width(width)) { poster(it) } }
        }
    }
}
