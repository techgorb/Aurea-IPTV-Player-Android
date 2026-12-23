package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The last searches: clear all first, then each with its own cross, as on Android. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecentSearches(state: AppState) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    TextButton("Clear all") { state.forgetSearch(null) }
    state.recentSearches.forEach { term ->
        Row(Modifier.height(36.dp).background(Colors.PanelAlt, CircleShape), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.pressable(CircleShape) { state.homeSearch = term }.fillMaxHeight().padding(start = 14.dp, end = 8.dp), contentAlignment = Alignment.Center) { Label(term, size = 13.sp, maxLines = 1) }
            Box(Modifier.size(32.dp).pressable(CircleShape) { state.forgetSearch(term) }.semantics { contentDescription = "Forget $term" }, contentAlignment = Alignment.Center) { Icon(Icons.Close, Colors.Muted, 12.dp) }
        }
    }
}

private class Results(val channels: List<MediaEntry> = emptyList(), val movies: List<MediaEntry> = emptyList(), val series: List<MediaEntry> = emptyList()) {
    val isEmpty get() = channels.isEmpty() && movies.isEmpty() && series.isEmpty()
}

/** Channels, movies and series of all sources: saved ones at once, then what the portals find themselves. */
@Composable
internal fun Everything(state: AppState, sources: List<Source>) {
    val term = state.homeSearch.trim()
    var results by remember { mutableStateOf<Results?>(null) }
    var shownFor by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(term, sources.map { it.id }) {
        delay(280)
        suspend fun saved() = withContext(Dispatchers.IO) {
            fun find(kind: Kind, limit: Int): List<MediaEntry> {
                val exact = sources.flatMap { state.library.titles(it.id, kind, limit = limit, search = term) }
                val more = if (exact.size < 5 && term.count { !it.isWhitespace() } >= 4) sources.flatMap { state.library.similar(it.id, kind, null, term) } else emptyList()
                return (exact + more).distinctBy { it.sourceId to it.uid }
            }
            Results(find(Kind.LIVE, 500), find(Kind.MOVIE, 240), find(Kind.SERIES, 240))
        }
        results = saved(); shownFor = term
        val portals = if (term.count { !it.isWhitespace() } >= 2) sources.filter { it.type == SourceType.STALKER } else emptyList()
        status = if (portals.isEmpty()) null else "Searching your portal…"
        // Kept only once typing has stopped for a while.
        launch { delay(1500); if (term.length >= 2) state.rememberSearch(term) }
        delay(300)
        var silent = false
        for (portal in portals) {
            try { state.sources.portal.search(portal, term); results = saved() }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { state.log.recordError("SEARCH", "PORTAL_SEARCH_FAILED", error); silent = true }
        }
        status = if (silent) "Some sources didn't answer." else null
    }
    val visible = state.visible
    val now = remember(results, visible) { results?.let { Results(visible.of(it.channels), visible.of(it.movies), visible.of(it.series)) } } ?: return
    val several = sources.size > 1
    val names = remember(sources) { sources.associate { it.id to it.name } }
    key(shownFor) {
        val grid = remember { LazyGridState() }
        var open by remember { mutableStateOf(emptySet<String>()) }
        Column(Modifier.fillMaxSize().padding(start = 32.dp, top = 14.dp, end = 12.dp), Arrangement.spacedBy(10.dp)) {
            if (now.isEmpty) Label(status ?: "Nothing found for “$shownFor”", color = Colors.Muted)
            else status?.let { Label(it, size = 13.sp, color = Colors.Muted) }
            Box(Modifier.fillMaxSize()) {
                LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(end = 14.dp), grid, PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    fun <T> LazyGridScope.part(title: String, list: List<T>, few: Int, content: LazyGridScope.(List<T>) -> Unit) {
                        if (list.isEmpty()) return
                        item(key = title, span = { GridItemSpan(maxLineSpan) }) {
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Label("$title  ·  ${list.size}", size = 18.sp, weight = FontWeight.SemiBold)
                                if (list.size > few) TextButton(if (title in open) "Show less" else "Show all") { open = if (title in open) open - title else open + title }
                            }
                        }
                        content(if (title in open) list else list.take(few))
                    }
                    part("Movies", now.movies, 12) { list -> items(list, key = { "m${it.sourceId}:${it.uid}" }) { item -> Found(several, names, item) { Poster(state, item) { state.open(TitlePage(item)) } } } }
                    part("Series", now.series, 12) { list -> items(list, key = { "s${it.sourceId}:${it.uid}" }) { item -> Found(several, names, item) { Poster(state, item) { state.open(TitlePage(item)) } } } }
                    part("Channels", now.channels, 6) { list -> items(list, key = { "c${it.sourceId}:${it.uid}" }, span = { GridItemSpan(maxLineSpan) }) { item ->
                        val watch = { state.player.play(item, now.channels) }
                        MenuArea({ titleActions(state, item, open = watch) }) { ChannelLine(state, null, item, Modifier.pressable(RoundedCornerShape(10.dp), onClick = watch)) { if (several) Label(names[item.sourceId].orEmpty(), Modifier.padding(end = 8.dp), 12.sp, Colors.Muted, maxLines = 1) } }
                    } }
                }
                VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = scrollbarLook())
            }
        }
    }
}

/** With more than one source it says where a title comes from. */
@Composable
private fun Found(several: Boolean, names: Map<Long, String>, item: MediaEntry, poster: @Composable () -> Unit) = Column {
    poster()
    if (several) Label(names[item.sourceId].orEmpty(), Modifier.padding(horizontal = 4.dp), 12.sp, Colors.Muted, maxLines = 1)
}
