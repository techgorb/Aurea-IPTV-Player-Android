package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.Portal
import com.techgorb.iptv.desktop.data.SourceState
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

private const val PAGE = 300

/** One line in the category pane: a source's name, "All" of a source, or a category. */
private data class Shelf(val sourceId: Long, val name: String, val count: Int = 0, val category: Category? = null, val heading: Boolean = false,
    /** Its titles come from the portal while scrolling. */
    val portal: Source? = null)

/** Categories on the left, titles from A to Z on the right. Only what is on screen is drawn, and more is read while scrolling. */
@Composable
fun LibraryScreen(state: AppState, screen: Screen) {
    val kind = screen.kind ?: return
    val all by state.sources.sources.collectAsState()
    val list = all ?: return
    if (list.isEmpty()) return Welcome(state)
    val shown = list.filter { it.enabled && it.has(kind) }
    if (shown.isEmpty()) return Nothing(state, screen, list)
    // Read again only when what is shown changed, not at every progress message.
    val version = shown.map { Triple(it.source.id, it.refreshedAt, it.count(kind)) }
    key(kind) {
        var shelves by remember { mutableStateOf<List<Shelf>>(emptyList()) }
        var selected by remember { mutableStateOf<Shelf?>(null) }
        LaunchedEffect(version) {
            shelves = withContext(Dispatchers.IO) {
                shown.flatMap { item ->
                    val id = item.source.id
                    val portal = item.source.takeIf { it.type == SourceType.STALKER && kind != Kind.LIVE }
                    listOfNotNull(Shelf(id, item.source.name, heading = true).takeIf { shown.size > 1 }, Shelf(id, if (kind == Kind.LIVE) "All channels" else "All ${screen.label.lowercase()}", item.count(kind), portal = portal)) +
                        (if (portal != null) state.library.portalCategories(id, kind) else state.library.categories(id, kind)).map { (category, count) -> Shelf(id, category.name, count, category, portal = portal) }
                }
            }
            selected = shelves.firstOrNull { it.sourceId == selected?.sourceId && it.category?.id == selected?.category?.id && !it.heading } ?: shelves.firstOrNull { !it.heading }
        }
        Row(Modifier.fillMaxSize().padding(start = 24.dp, top = 28.dp, end = 12.dp), Arrangement.spacedBy(20.dp)) {
            Column(Modifier.width(270.dp).fillMaxHeight(), Arrangement.spacedBy(14.dp)) {
                Heading(if (kind == Kind.LIVE) "Live TV" else screen.label)
                // Read here, not only inside the list: a list that starts empty can miss a change made at that very moment.
                val lines = shelves
                if (lines.isNotEmpty()) ScrollList(remember { LazyListState() }) {
                    items(lines) { shelf ->
                        if (shelf.heading) Label(shelf.name, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp), 13.sp, Colors.Muted, FontWeight.SemiBold, 1)
                        else {
                            val active = shelf == selected
                            Row(Modifier.fillMaxWidth().background(if (active) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(10.dp))
                                .pressable(RoundedCornerShape(10.dp)) { selected = shelf }.height(40.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                Label(shelf.name, Modifier.weight(1f), color = if (active) Colors.Text else Colors.Muted, maxLines = 1)
                                if (shelf.count > 0) Label(NumberFormat.getIntegerInstance().format(shelf.count), size = 12.sp, color = Colors.Muted)
                            }
                        }
                    }
                }
            }
            selected?.let { shelf -> key(shelf.sourceId, shelf.category?.id, version) { Titles(state, kind, shelf) } }
        }
    }
}

@Composable
private fun Titles(state: AppState, kind: Kind, shelf: Shelf) {
    val titles = remember { mutableStateListOf<MediaEntry>() }
    val scroll = remember { LazyListState() }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf(false) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        loading = true; problem = false
        suspend fun nearTheEnd(left: Int) = snapshotFlow { (scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > titles.size - left }.first { it }
        var more = true
        while (true) {
            val page = withContext(Dispatchers.IO) { state.library.titles(shelf.sourceId, kind, shelf.category?.id, PAGE, titles.size, asLoaded = shelf.portal != null) }
            titles.addAll(page)
            if (page.size == PAGE) { nearTheEnd(PAGE / 2); continue }
            if (shelf.portal == null || !more) break
            if (titles.size > 0) nearTheEnd(40)
            more = try { state.sources.portal.more(shelf.portal, kind, shelf.category?.id ?: Portal.ALL) }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { state.log.recordError("SOURCE", "PORTAL_PAGE_FAILED", error); problem = true; break }
        }
        loading = false
    }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth().height(34.dp), Arrangement.spacedBy(12.dp), Alignment.Bottom) {
            Label(shelf.name, Modifier.weight(1f, fill = false), 19.sp, weight = FontWeight.SemiBold, maxLines = 1)
        }
        if (titles.isNotEmpty()) ScrollList(scroll) {
            items(titles, key = { it.uid }) { item ->
                val playing = state.player.item?.let { it.uid == item.uid && it.sourceId == item.sourceId } == true
                Row(Modifier.fillMaxWidth().pressable(RoundedCornerShape(10.dp)) {
                    when (kind) {
                        Kind.SERIES -> state.show = item
                        Kind.MOVIE -> state.player.play(item)
                        // The channel starts at once; the list to zap through follows.
                        Kind.LIVE -> { state.player.play(item, titles.toList()); state.scope.launch {
                            val all = withContext(Dispatchers.IO) { state.library.titles(shelf.sourceId, kind, shelf.category?.id, Int.MAX_VALUE) }
                            state.player.useChannels(item, all)
                        } }
                    }
                }.height(44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Label(item.name, Modifier.weight(1f), 15.sp, color = if (playing) Colors.Accent else Colors.Text, maxLines = 1)
                    if (kind == Kind.MOVIE) Progress(state, item)
                    if (shelf.category == null) Label(item.categoryName, Modifier.padding(start = 16.dp), 13.sp, Colors.Muted, maxLines = 1)
                }
            }
            if (shelf.portal != null && (loading || problem)) item(key = "more") { LoadingRow(problem) { attempt++ } }
        } else if (shelf.portal != null) { if (loading || problem) LoadingRow(problem) { attempt++ } else Label("Nothing in this category", color = Colors.Muted) }
    }
}

@Composable
private fun LoadingRow(problem: Boolean, retry: () -> Unit) = Row(Modifier.height(44.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Label(if (problem) "The portal didn't answer." else "Loading…", color = Colors.Muted)
    if (problem) TextButton("Try again", onClick = retry)
}

@Composable
fun ScrollList(scroll: LazyListState, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), scroll, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp), content = content)
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        style = defaultScrollbarStyle().copy(unhoverColor = Color.White.copy(alpha = 0.14f), hoverColor = Color.White.copy(alpha = 0.35f)))
}

@Composable
private fun Nothing(state: AppState, screen: Screen, sources: List<SourceState>) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val loading = sources.any { it.enabled && it.progress != null }
        Label(if (loading) "Loading your library…" else "No ${if (screen == Screen.LIVE) "live channels" else screen.label.lowercase()} in your sources", size = 18.sp)
        Button("Open sources", onClick = state::showSources)
    }
}
