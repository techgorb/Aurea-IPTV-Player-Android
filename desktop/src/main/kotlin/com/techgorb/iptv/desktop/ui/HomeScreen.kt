package com.techgorb.iptv.desktop.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.AureaLogo
import com.techgorb.iptv.desktop.data.SourceForm
import com.techgorb.iptv.desktop.data.SourceState
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Posters on Home tell it what the mouse or the keyboard is on. */
internal val LocalSpotlight = compositionLocalOf<((MediaEntry) -> Unit)?> { null }

/** As on Android's newest Home: a spotlight on the title you point at, and rows below it. Sources are in Settings. */
@Composable
fun HomeScreen(state: AppState) {
    val sources by state.sources.sources.collectAsState()
    val list = sources ?: return
    if (list.isEmpty()) return Welcome(state)
    val shown = list.filter { it.enabled }
    val searching = state.homeSearch.isNotBlank() && shown.isNotEmpty()
    var featured by remember { mutableStateOf<MediaEntry?>(null) }
    var pointed by remember { mutableStateOf<MediaEntry?>(null) }
    var typing by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tall = (maxHeight * 0.4f).coerceIn(230.dp, 400.dp)
        val narrow = maxWidth < 760.dp
        val spotlight = (pointed ?: featured).takeIf { !searching && shown.isNotEmpty() }
        Column(Modifier.fillMaxSize()) {
            if (spotlight != null) Spotlight(state, spotlight, Modifier.fillMaxWidth().height(tall)) else Spacer(Modifier.height(78.dp))
            if (searching) Everything(state, shown.map { it.source })
            else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 32.dp, top = 10.dp, end = 32.dp, bottom = 32.dp), Arrangement.spacedBy(24.dp)) {
                SourceNotes(state, list, shown)
                HomeRows(state, shown.map { it.source.id }, shown.map { Triple(it.source.id, it.refreshedAt, listOf(it.live, it.movies, it.series).map { count -> count > 0 }) }, { featured = it }) { pointed = it }
            }
        }
        // Always the same box, so typing goes on while it moves to the middle of attention.
        if (shown.isNotEmpty()) Column(Modifier.align(if (searching || spotlight == null) Alignment.TopStart else Alignment.TopEnd).padding(start = 32.dp, top = 22.dp, end = 32.dp)
            .widthIn(max = if (searching || spotlight == null) 900.dp else if (narrow) 280.dp else 380.dp).onFocusChanged { typing = it.hasFocus }, Arrangement.spacedBy(8.dp)) {
            SearchBox(state.homeSearch, Modifier.fillMaxWidth(), "Search movies, series and channels…") { state.homeSearch = it }
            if (typing && state.homeSearch.isBlank() && state.recentSearches.isNotEmpty())
                Box(Modifier.background(Colors.PanelRaised, RoundedCornerShape(16.dp)).border(1.dp, Colors.Line, RoundedCornerShape(16.dp)).padding(12.dp)) { RecentSearches(state) }
        }
    }
}

/** Sources are only here while there is something to do about them. */
@Composable
private fun SourceNotes(state: AppState, all: List<SourceState>, shown: List<SourceState>) {
    if (shown.isEmpty()) {
        Label("All sources are turned off. Turn one on.", size = 15.sp, color = Colors.Muted)
        all.forEach { key(it.source.id) { SourceCard(state, it) } }
        return
    }
    val empty = shown.filter { it.isEmpty && Kind.entries.none(it::has) }
    empty.forEach { key(it.source.id) { SourceCard(state, it) } }
    (shown - empty.toSet()).filter { it.progress == null && (it.error != null || it.source.credentialRecoveryNeeded) }.forEach { one ->
        Row(Modifier.background(Colors.Panel, RoundedCornerShape(12.dp)).padding(start = 16.dp, top = 6.dp, end = 8.dp, bottom = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Label("${one.source.name} couldn't be updated. Your saved library is still here.", Modifier.weight(1f, fill = false), 13.sp, Colors.Muted, maxLines = 2)
            TextButton("Open sources") { state.settingsPage = SettingsPage.SOURCES; state.screen = Screen.SETTINGS }
        }
    }
}

/** The title you point at: its picture, facts and plot, and what you can do with it. */
@Composable
private fun Spotlight(state: AppState, asked: MediaEntry, modifier: Modifier) {
    // Passing over a row with the mouse doesn't change it at every poster.
    var item by remember { mutableStateOf(asked) }
    LaunchedEffect(asked.sourceId, asked.uid) { if (item.uid != asked.uid || item.sourceId != asked.sourceId) { delay(220); item = asked } }
    val info = remember(item.sourceId, item.kind, item.uid) { TitleInfo() }
    val changed by state.tmdb.changed.collectAsState()
    LaunchedEffect(info, changed) {
        if (item.kind == Kind.LIVE) return@LaunchedEffect
        info.meta = withContext(Dispatchers.IO) { state.tmdb.saved(item) }
        if (info.meta == null && state.tmdb.on) { delay(700); info.meta = state.tmdb.lookup(item) }
    }
    val live = item.kind == Kind.LIVE
    val wide = info.meta?.backdropUrl.orEmpty()
    val poster = posterOf(state, item)
    Box(modifier) {
        Crossfade(Triple(item, wide, poster), Modifier.fillMaxSize(), tween(220)) { (one, backdrop, picture) ->
            Box(Modifier.fillMaxSize()) {
                if (backdrop.isNotEmpty()) Picture(state.pictures, backdrop, "", 1100.dp, RectangleShape, Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.82f))
                else {
                    // Without a wide picture: the poster itself, on its own colours.
                    if (picture.isNotEmpty() && one.kind != Kind.LIVE) Picture(state.pictures, picture, "", 24.dp, RectangleShape, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Color(0x700A0D12)))
                    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(top = 74.dp, end = 32.dp, bottom = 16.dp)) {
                        if (one.kind == Kind.LIVE) Picture(state.pictures, picture, one.name, 240.dp, RoundedCornerShape(12.dp), Modifier.fillMaxHeight().size(240.dp, 160.dp), whole = true)
                        else Picture(state.pictures, picture, one.name, 220.dp, RoundedCornerShape(12.dp), Modifier.fillMaxHeight().size(130.dp, 195.dp))
                    }
                }
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Colors.Background, 0.19f to Colors.Background, 0.38f to Color(0xC80A0D12), 0.7f to Color(0x400A0D12), 1f to Color(0x100A0D12))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(90.dp).background(Brush.verticalGradient(listOf(Color(0x000A0D12), Colors.Background))))
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 32.dp, bottom = 14.dp).fillMaxWidth(0.55f), Arrangement.spacedBy(9.dp)) {
            Label(item.name, size = 28.sp, weight = FontWeight.SemiBold, maxLines = 2, lineHeight = 34.sp)
            if (live) {
                val now = nowAndNext(state, item)?.first
                Label(listOfNotNull("Live", item.categoryName.takeIf { it.isNotBlank() }).joinToString("   ·   "), size = 13.sp, color = Colors.Accent, maxLines = 1)
                if (now != null) Label("${now.title}  ·  until ${time(now.endMs)}", color = Color(0xFFD5DDE4), maxLines = 2)
            } else {
                Facts(state, item, info)
                val plot = info.meta?.overview.orEmpty().ifBlank { remember(item) { state.tmdb.told(item).overview } }
                if (plot.isNotBlank()) Label(plot, color = Color(0xFFD5DDE4), maxLines = 2, lineHeight = 20.sp)
                else if (item.categoryName.isNotBlank()) Label(item.categoryName, size = 13.sp, color = Colors.Muted, maxLines = 1)
            }
            Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
                when (item.kind) {
                    Kind.LIVE -> Button("Watch", primary = true) { state.player.play(item) }
                    Kind.MOVIE -> {
                        val history = state.player.historyVersion
                        val at = remember(history, item) { state.player.memory.resume(item) }
                        Button(if (at > 0) "Resume" else "Play", primary = true) { state.player.play(item) }
                        Button("Details") { state.open(TitlePage(item)) }
                    }
                    Kind.SERIES -> Button("Episodes", primary = true) { state.open(TitlePage(item)) }
                }
            }
        }
    }
}

@Composable
fun Welcome(state: AppState) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Image(rememberVectorPainter(AureaLogo), null, Modifier.size(112.dp))
        Heading("Welcome to Aurea")
        Label("Add your playlist or provider to start.", size = 15.sp, color = Colors.Muted)
        Button("Add your first source", Modifier.padding(top = 6.dp), primary = true) { state.form = SourceForm() }
    }
}
