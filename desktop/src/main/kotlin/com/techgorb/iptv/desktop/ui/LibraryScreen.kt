package com.techgorb.iptv.desktop.ui

import androidx.compose.runtime.produceState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.defaultScrollbarStyle
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.Portal
import com.techgorb.iptv.desktop.data.SourceState
import com.techgorb.iptv.desktop.data.TitleSort
import com.techgorb.iptv.nativeapp.data.Category
import androidx.compose.ui.focus.onFocusChanged
import com.techgorb.iptv.desktop.data.ChannelLogo
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import java.text.NumberFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PAGE = 300
/** How many of a portal's pages are fetched at first, and when more are wanted. */
private const val FIRST_PAGES = 12
private const val PAGES_AT_ONCE = 40

/** One line in the category pane: a source's name, "All" of a source, or a category. */
internal data class Shelf(val sourceId: Long, val name: String, val count: Int = 0, val category: Category? = null, val heading: Boolean = false,
    /** Its titles come from the portal while scrolling. */
    val portal: Source? = null, val special: Special? = null)

internal enum class Special(val label: String) {
    FAVOURITES("Favourites"), RECENT("Recently played"), LATER("Watch later"), DOWNLOADED("Downloaded");
    fun on(kind: Kind) = this == FAVOURITES || (this == RECENT) == (kind == Kind.LIVE)
}

/** Categories on the left, posters or channels on the right. Only what is on screen is drawn, and more is read while scrolling. */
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
            shelves = Special.entries.filter { it.on(kind) }.map { Shelf(0, it.label, special = it) } + withContext(Dispatchers.IO) {
                shown.flatMap { item ->
                    val id = item.source.id
                    val portal = item.source.takeIf { it.type == SourceType.STALKER && kind != Kind.LIVE }
                    listOfNotNull(Shelf(id, item.source.name, heading = true).takeIf { shown.size > 1 }, Shelf(id, if (kind == Kind.LIVE) "All channels" else "All ${screen.label.lowercase()}", item.count(kind), portal = portal)) +
                        (if (portal != null) state.library.portalCategories(id, kind) else state.library.categories(id, kind)).map { (category, count) -> Shelf(id, category.name, count, category, portal = portal) }
                }
            }
            val asked = state.shelf; state.shelf = null
            selected = shelves.firstOrNull { asked != null && it.special == asked } ?: shelves.firstOrNull { it.sourceId == selected?.sourceId && it.category?.id == selected?.category?.id && it.special == selected?.special && !it.heading } ?: shelves.firstOrNull { !it.heading && it.special == null }
        }
        var hiding by remember { mutableStateOf<Category?>(null) }
        hiding?.let { HideCategory(state, it) { hiding = null } }
        LaunchedEffect(state.visible) {
            selected?.let { now -> if (now.category != null && !state.visible.category(now.sourceId, kind, now.category.id)) selected = shelves.firstOrNull { it.sourceId == now.sourceId && it.category == null && !it.heading } }
        }
        val live = kind == Kind.LIVE
        if (live) DisposableEffect(Unit) { onDispose { state.player.previewGone() } }
        val shelfNow = selected
        if (live && state.guideOpen && shelfNow != null) GuideGrid(state, shelfNow, shown.map { it.source.id })
        else Row(Modifier.fillMaxSize().padding(start = 24.dp, top = 28.dp, end = 12.dp), Arrangement.spacedBy(if (live) 14.dp else 20.dp)) {
            Column(Modifier.width(if (live) 210.dp else 270.dp).fillMaxHeight(), Arrangement.spacedBy(14.dp)) {
                Heading(if (kind == Kind.LIVE) "Live TV" else screen.label)
                // Read here, not only inside the list: a list that starts empty can miss a change made at that very moment.
                val visible = state.visible
                val lines = remember(shelves, visible) { shelves.filter { it.category == null || visible.category(it.sourceId, kind, it.category.id) } }
                if (lines.isNotEmpty()) ScrollList(remember { LazyListState() }) {
                    items(lines) { shelf ->
                        if (shelf.heading) Label(shelf.name, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp), 13.sp, Colors.Muted, FontWeight.SemiBold, 1)
                        else {
                            val active = shelf == selected
                            MenuArea({ listOfNotNull(shelf.category?.let { ContextMenuItem("Hide this category") { hiding = it.copy(sourceId = shelf.sourceId, kind = kind) } }) }) { Row(Modifier.fillMaxWidth().background(if (active) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(10.dp))
                                .pressable(RoundedCornerShape(10.dp)) { selected = shelf }.height(40.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                                Label(shelf.name, Modifier.weight(1f), color = if (active) Colors.Text else Colors.Muted, maxLines = 1)
                                if (shelf.count > 0) Label(NumberFormat.getIntegerInstance().format(shelf.count), size = 12.sp, color = Colors.Muted)
                            } }
                        }
                    }
                }
            }
            if (live) LivePanes(state, shelfNow, shown.map { it.source.id }, version)
            else shelfNow?.let { shelf -> key(shelf.sourceId, shelf.category?.id, shelf.special, shown.map { it.source.id }) { Titles(state, kind, shelf, shown.map { it.source.id }, shown.map { it.refreshedAt }) } }
        }
    }
}

@Composable
private fun Titles(state: AppState, kind: Kind, shelf: Shelf, sources: List<Long>, loads: List<Long>) {
    // Remembered for each category, as on Android.
    val saved = "library.sort.${shelf.sourceId}.${kind.name}.${Integer.toHexString((shelf.category?.id ?: "all").hashCode())}"
    var sort by remember { mutableStateOf(listOf(saved, "library.sort").firstNotNullOfOrNull { key -> TitleSort.entries.firstOrNull { it.name == state.settings.getString(key) } } ?: TitleSort.NAME) }
    var typed by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    LaunchedEffect(typed) { if (typed.isNotBlank()) delay(220); search = typed.trim() }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(end = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Label(shelf.name, Modifier.weight(1f), 19.sp, weight = FontWeight.SemiBold, maxLines = 1)
            SearchBox(typed, Modifier.width(230.dp)) { typed = it }
            if (shelf.special == null) Pick(TitleSort.entries.map { it to it.label }, sort) { sort = it; state.settings.put(saved, it.name) }
        }
        if (shelf.special != null) Kept(state, kind, shelf.special, sources, loads, search)
        else key(sort, search) {
            if (search.isNotEmpty()) Found(state, kind, shelf, loads, sort, search)
            else if (shelf.portal != null) PortalTitles(state, kind, shelf, loads, shelf.portal, sort)
            else TitleList(state, kind, shelf, loads, sort)
        }
    }
}

/** The user's own lists: favourites and what is to be watched later. */
@Composable
private fun Kept(state: AppState, kind: Kind, special: Special, sources: List<Long>, loads: List<Long>, search: String) {
    var all by remember { mutableStateOf<List<MediaEntry>?>(null) }
    val downloads by state.downloads.states.collectAsState()
    LaunchedEffect(loads, when (special) { Special.LATER -> state.later; Special.DOWNLOADED -> downloads; else -> state.favourites }) {
        all = withContext(Dispatchers.IO) { if (special == Special.DOWNLOADED) state.downloaded(kind) else if (special == Special.LATER) state.laterTitles(sources).filter { it.kind == kind } else state.library.favourites(kind, sources) }
    }
    val words = search.split(Regex("\\s+"))
    val list = all?.let(state.visible::of)?.filter { item -> words.all { item.name.contains(it, ignoreCase = true) } } ?: return
    if (list.isEmpty()) Label(when { search.isNotEmpty() -> "Nothing found for “$search”"; special == Special.LATER -> "Nothing here yet. Right-click a poster and select “Add to Watch later”."; special == Special.DOWNLOADED -> "Nothing downloaded yet. Right-click a movie or an episode and select “Download”."; else -> "Nothing here yet. Right-click a poster and select “Add to favourites”." }, color = Colors.Muted)
    else Posters(state, kind, list, remember(search) { LazyGridState() }, null, offline = special == Special.DOWNLOADED)
}

/** What matches the typed words: saved titles at once, then the portal's own search. */
@Composable
private fun Found(state: AppState, kind: Kind, shelf: Shelf, loads: List<Long>, sort: TitleSort, search: String) {
    var titles by remember { mutableStateOf<List<MediaEntry>?>(null) }
    var asking by remember { mutableStateOf(shelf.portal != null) }
    LaunchedEffect(loads) {
        suspend fun saved() = withContext(Dispatchers.IO) {
            val exact = state.library.titles(shelf.sourceId, kind, shelf.category?.id, 500, sort = sort, search = search)
            if (exact.size >= 8) exact else (exact + state.library.similar(shelf.sourceId, kind, shelf.category?.id, search)).distinctBy { it.uid }
        }
        titles = saved()
        if (shelf.portal != null) {
            delay(400) // still typing: the portal is asked once, not for every letter
            try { state.sources.portal.search(shelf.portal, kind, search); titles = saved() }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { state.log.recordError("SEARCH", "PORTAL_SEARCH_FAILED", error) }
            asking = false
        }
    }
    val now = titles?.let(state.visible::of) ?: return
    if (now.isEmpty()) Label(if (asking) "Searching the portal…" else "Nothing found for “$search”", color = Colors.Muted)
    else Posters(state, kind, now, remember { LazyGridState() },
        if (asking) { { Label("Searching the portal…", Modifier.padding(12.dp), color = Colors.Muted) } } else null)
}

@Composable
private fun TitleList(state: AppState, kind: Kind, shelf: Shelf, loads: List<Long>, sort: TitleSort) {
    val titles = remember { mutableStateListOf<MediaEntry>() }
    val shown by remember { derivedStateOf { state.visible.of(titles) } }
    val grid = remember { LazyGridState() }
    LaunchedEffect(loads) {
        // After a refresh as much as was there is read again and swapped in at once, so that the wall stays where it is.
        var from = 0
        while (true) {
            val wanted = if (from == 0) maxOf(PAGE, titles.size) else PAGE
            val page = withContext(Dispatchers.IO) { state.library.titles(shelf.sourceId, kind, shelf.category?.id, wanted, from, sort = sort) }
            Snapshot.withMutableSnapshot { if (from == 0) titles.clear(); titles.addAll(page) }
            from += page.size
            if (page.size < wanted) break
            snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > shown.size - PAGE / 2 }.first { it }
        }
    }
    if (shown.isNotEmpty()) Posters(state, kind, shown, grid, null)
    else if (titles.isNotEmpty()) Label("Nothing in this category", color = Colors.Muted)
}

/**
 * A portal's titles, which come page by page. As on Android, what is loaded is sorted, and the rest follows while
 * the user looks through them. Only a few pages come by themselves: a big portal has thousands of pages, and asking for all of them at once can get an account blocked.
 */
@Composable
private fun PortalTitles(state: AppState, kind: Kind, shelf: Shelf, loads: List<Long>, portal: Source, sort: TitleSort) {
    val category = shelf.category?.id
    var titles by remember { mutableStateOf<List<MediaEntry>?>(null) }
    var loaded by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var limit by remember { mutableStateOf(PAGE) }
    var pages by remember { mutableStateOf(0) }
    var round by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var complete by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    val grid = remember { LazyGridState() }
    LaunchedEffect(limit, pages, loads) {
        val atTop = grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset == 0
        withContext(Dispatchers.IO) {
            val library = state.library
            Triple(library.titles(shelf.sourceId, kind, category, limit, sort = sort), if (category == null) library.countTitles(shelf.sourceId, kind) else library.countTitles(shelf.sourceId, kind, category),
                library.portalTotal(shelf.sourceId, kind, category ?: Portal.ALL).takeIf { it > 0 } ?: if (category == null) library.portalEstimate(shelf.sourceId, kind) else 0)
        }.let { (list, now, all) -> titles = list; loaded = now; total = all }
        // The list holds on to the first poster; at the top, what comes before it has to show.
        if (atTop) grid.requestScrollToItem(0)
    }
    LaunchedEffect(round, loads) {
        loading = true; problem = false; complete = false
        try {
            for (page in 1..if (round == 0) FIRST_PAGES else PAGES_AT_ONCE) {
                if (!state.sources.portal.more(portal, kind, category ?: Portal.ALL)) { complete = true; break }
                // Sorting again after every page would make the posters jump about.
                if (page < 3 || page % 5 == 0) pages++
                delay(150)
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { state.log.recordError("SOURCE", "PORTAL_PAGE_FAILED", error); problem = true }
        pages++; loading = false
    }
    LaunchedEffect(Unit) {
        snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > limit - PAGE / 2 && (titles?.size ?: 0) >= limit }.collect { if (it) limit += PAGE }
    }
    LaunchedEffect(Unit) {
        snapshotFlow {
            val end = titles?.size ?: 0
            !loading && !complete && !problem && end < limit && grid.firstVisibleItemIndex > 0 && (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) > end - 40
        }.collect { if (it) round++ }
    }
    val shown = titles?.let(state.visible::of) ?: return
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(8.dp)) {
        if (!complete) Row(Modifier.fillMaxWidth().height(36.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            val of = if (total > loaded) "%,d of %,d titles".format(loaded, total) else "%,d titles".format(loaded)
            Label(if (problem) "The portal didn't answer. Sorted: $of." else if (loading) "Sorted: $of. More are coming…" else "Sorted: $of loaded so far.", Modifier.weight(1f, false), 13.sp, Colors.Muted, maxLines = 1)
            if (!loading) TextButton(if (problem) "Try again" else "Load more") { round++ }
        }
        if (shown.isNotEmpty()) Posters(state, kind, shown, grid, null)
        else if (!loading) Label("Nothing in this category", color = Colors.Muted)
    }
}

/** A wall of posters. [last] comes after the last one. */
@Composable
private fun Posters(state: AppState, kind: Kind, titles: List<MediaEntry>, grid: LazyGridState, last: (@Composable () -> Unit)?, offline: Boolean = false) =
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(end = 14.dp), grid, PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(titles, key = { "${it.sourceId}:${it.uid}" }) { item -> Poster(state, item) { if (kind == Kind.LIVE) state.player.play(item) else state.open(TitlePage(item, offline)) } }
            if (last != null) item(key = "more", span = { GridItemSpan(maxLineSpan) }) { last() }
        }
        VerticalScrollbar(rememberScrollbarAdapter(grid), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = scrollbarLook())
    }

@Composable
internal fun Poster(state: AppState, item: MediaEntry, recent: Boolean = false, note: String? = null, art: String = "", open: () -> Unit) = MenuArea({ titleActions(state, item, recent, open) }) { menu ->
    val playing = state.player.item?.let { it.sourceId == item.sourceId && (it.uid == item.uid || item.kind == Kind.SERIES && it.parentId.isNotEmpty() && it.parentId == item.id) } == true
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.pointedAt(item, hovered).hoverable(source).pressable(shape, onClick = open).padding(bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Picture(state.pictures, posterOf(state, item, art), item.name, 190.dp, shape, Modifier.fillMaxSize(), whole = item.kind == Kind.LIVE)
            if (hovered || playing) Box(Modifier.fillMaxSize().border(2.dp, if (playing) Colors.Accent else Colors.Ring.copy(alpha = 0.75f), shape))
            if (item.kind != Kind.LIVE) PosterMark(state, item)
            if (hovered) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(32.dp).background(Color(0xCC0A0D12), CircleShape).pressable(CircleShape, onClick = menu).semantics { contentDescription = "More for ${item.name}" }, contentAlignment = Alignment.Center) { Icon(Icons.More, Color.White, 18.dp) }
        }
        // Always two lines high, so every row of posters lines up.
        Label(item.name, Modifier.fillMaxWidth().height(if (note == null) 36.dp else 18.dp).padding(horizontal = 4.dp), 13.sp, if (playing) Colors.Accent else Colors.Text, maxLines = if (note == null) 2 else 1, lineHeight = 17.sp)
        if (note != null) Label(note, Modifier.padding(horizontal = 4.dp), 12.sp, Colors.Muted, maxLines = 1)
    }
}

/** A channel on Home: its logo, and what is on now. */
@Composable
internal fun ChannelTile(state: AppState, item: MediaEntry, recent: Boolean = false, open: () -> Unit) = MenuArea({ titleActions(state, item, recent, open) }) { menu ->
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val playing = state.player.item?.let { it.sourceId == item.sourceId && it.uid == item.uid } == true
    val shape = RoundedCornerShape(12.dp)
    val now = nowAndNext(state, item)?.first
    Column(Modifier.pointedAt(item, hovered).hoverable(source).pressable(shape, onClick = open).padding(bottom = 6.dp), Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).background(Colors.PanelAlt, shape)) {
            Picture(state.pictures, logoOf(state, item), item.name, 180.dp, RoundedCornerShape(6.dp), Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp), whole = true)
            if (hovered || playing) Box(Modifier.fillMaxSize().border(2.dp, if (playing) Colors.Accent else Colors.Ring.copy(alpha = 0.75f), shape))
            if (hovered) Box(Modifier.align(Alignment.TopStart).padding(6.dp).size(32.dp).background(Color(0xCC0A0D12), CircleShape).pressable(CircleShape, onClick = menu).semantics { contentDescription = "More for ${item.name}" }, contentAlignment = Alignment.Center) { Icon(Icons.More, Color.White, 18.dp) }
        }
        Label(item.name, Modifier.padding(horizontal = 4.dp), 13.sp, if (playing) Colors.Accent else Colors.Text, maxLines = 1)
        Label(now?.title.orEmpty(), Modifier.padding(horizontal = 4.dp), 12.sp, Colors.Muted, maxLines = 1)
    }
}

/** Home's spotlight follows the mouse and the keyboard. */
@Composable
private fun Modifier.pointedAt(item: MediaEntry, hovered: Boolean): Modifier {
    val spotlight = LocalSpotlight.current ?: return this
    LaunchedEffect(hovered) { if (hovered) spotlight(item) }
    return onFocusChanged { if (it.isFocused) spotlight(item) }
}

@Composable
internal fun logoOf(state: AppState, channel: MediaEntry): String {
    val sources by state.sources.sources.collectAsState()
    return remember(channel.artwork, channel.sourceId, sources == null) { ChannelLogo.links(channel.artwork, sources?.firstOrNull { it.source.id == channel.sourceId }?.source?.server.orEmpty()) }
}

/** The provider's poster, or TMDB's when there is none: [other], or the one of a match that is saved. */
@Composable
internal fun posterOf(state: AppState, item: MediaEntry, other: String = ""): String {
    if (item.kind == Kind.LIVE) return logoOf(state, item)
    if (item.artwork.isNotBlank() || other.isNotBlank()) return item.artwork.ifBlank { other }
    val changed by state.tmdb.changed.collectAsState()
    val saved by produceState("", item.sourceId, item.uid, changed) { value = withContext(Dispatchers.IO) { state.tmdb.saved(item)?.posterUrl.orEmpty() } }
    return saved
}

/** A tick on what was watched, and a bar for what was started. */
@Composable
private fun BoxScope.PosterMark(state: AppState, item: MediaEntry) {
    val version = state.player.historyVersion
    val watched = remember(version, item.uid) { state.player.memory.isWatched(item) }
    val entry = remember(version, item.uid) { state.player.memory.entry(item) }
    if (watched) Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(24.dp).semantics { contentDescription = "Watched" }.background(Color(0xCC0A0D12), CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Check, Colors.Success, 14.dp) }
    else if (entry != null && entry.duration > 0) Box(Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth().height(4.dp)
        .semantics { contentDescription = "${((entry.duration - entry.position) / 60_000).coerceAtLeast(1)} min left" }.background(Color(0xCC0A0D12), CircleShape)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((entry.position.toFloat() / entry.duration).coerceIn(0f, 1f)).background(Colors.Accent, CircleShape))
    }
}

@Composable
fun ScrollList(scroll: LazyListState, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize().padding(end = 14.dp), scroll, contentPadding = PaddingValues(bottom = 24.dp), content = content)
    VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        style = scrollbarLook())
}

@Composable
internal fun scrollbarLook() = defaultScrollbarStyle().copy(unhoverColor = Color.White.copy(alpha = 0.14f), hoverColor = Color.White.copy(alpha = 0.35f))

@Composable
private fun Nothing(state: AppState, screen: Screen, sources: List<SourceState>) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val loading = sources.any { it.enabled && it.progress != null }
        Label(if (loading) "Loading your library…" else "No ${if (screen == Screen.LIVE) "live channels" else screen.label.lowercase()} in your sources", size = 18.sp)
        Button("Open sources", onClick = state::showSources)
    }
}
