package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.techgorb.iptv.desktop.data.Tmdb
import com.techgorb.iptv.desktop.data.TmdbLists
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

/** What TMDB tells about the title of a page; filled in while the page is already there. */
internal class TitleInfo {
    var meta by mutableStateOf<Tmdb.Metadata?>(null)
    var extras by mutableStateOf<Tmdb.Extras?>(null)
    var loading by mutableStateOf(true)
    var problem by mutableStateOf<String?>(null)
    var episodes by mutableStateOf(emptyMap<String, TmdbLists.EpisodeInfo>())
}

@Composable
internal fun rememberInfo(state: AppState, item: MediaEntry): TitleInfo {
    val info = remember(item.sourceId, item.uid) { TitleInfo() }
    val changed by state.tmdb.changed.collectAsState()
    LaunchedEffect(info, changed) {
        info.loading = state.tmdb.on
        val found = state.tmdb.lookup(item)
        if (found?.tmdbId != info.meta?.tmdbId) { info.extras = null; info.episodes = emptyMap() }
        info.meta = found; info.problem = state.tmdb.problem; info.loading = false
        if (found != null) info.extras = state.tmdb.extras(found)
    }
    return info
}

/** Rating, year and length: TMDB's, or what the provider tells. */
@Composable
internal fun Facts(state: AppState, item: MediaEntry, info: TitleInfo) {
    val told = remember(item) { state.tmdb.told(item) }
    val meta = info.meta
    val rating = when {
        meta != null && meta.rating > 0 -> "★ ${"%.1f".format(meta.rating)}" + if (meta.voteCount >= 20) " (${NumberFormat.getIntegerInstance().format(meta.voteCount)} votes)" else ""
        told.rating.isNotEmpty() -> "★ ${told.rating}"
        else -> ""
    }
    val facts = listOf(rating, meta?.releaseDate?.take(4).orEmpty().ifEmpty { told.year }, meta?.runtime.orEmpty().ifEmpty { told.minutes?.let { "${it / 60}h ${it % 60}m" }.orEmpty() }, meta?.genres.orEmpty().ifEmpty { told.genres }).filter { it.isNotBlank() }
    if (facts.isNotEmpty()) Label(facts.joinToString("   ·   "), size = 13.sp, color = Colors.Accent, maxLines = 2)
}

/** The plot. With [lines] it is cut there, and a click shows all of it. */
@Composable
internal fun Story(state: AppState, item: MediaEntry, info: TitleInfo, lines: Int = Int.MAX_VALUE) {
    val story = info.meta?.overview.orEmpty().ifBlank { remember(item) { state.tmdb.told(item).overview } }
    if (story.isNotBlank()) Unfold(story, lines)
}

@Composable
private fun Unfold(text: String, lines: Int) {
    var whole by remember(text) { mutableStateOf(false) }
    Label(text, Modifier.widthIn(max = 860.dp).then(if (lines < Int.MAX_VALUE) Modifier.pressable(RoundedCornerShape(6.dp)) { whole = !whole } else Modifier),
        14.sp, Color(0xFFD5DDE4), maxLines = if (whole) Int.MAX_VALUE else lines, lineHeight = 21.sp)
}

/** A movie: what it is about, and everything that can be done with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MovieScreen(state: AppState, item: MediaEntry) = key(item.sourceId, item.uid) {
    val info = rememberInfo(state, item)
    val meta = info.meta
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth()) {
            if (meta != null && meta.backdropUrl.isNotBlank()) Box(Modifier.matchParentSize()) {
                Picture(state.pictures, meta.backdropUrl, "", 1100.dp, RectangleShape, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x800A0D12), Color(0xD90A0D12), Colors.Background))))
            }
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 24.dp, end = 28.dp, bottom = 20.dp), Arrangement.spacedBy(18.dp)) {
                IconButton(Icons.Back, "Back") { state.back() }
                Row(Modifier.padding(start = 8.dp), Arrangement.spacedBy(28.dp)) {
                    Picture(state.pictures, item.artwork.ifBlank { meta?.posterUrl.orEmpty() }, item.name, 220.dp, RoundedCornerShape(14.dp), Modifier.size(220.dp, 330.dp))
                    Column(Modifier.weight(1f).heightIn(min = 330.dp), Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                        Label(item.name, size = 30.sp, weight = FontWeight.SemiBold, maxLines = 3)
                        Facts(state, item, info)
                        if (item.categoryName.isNotBlank()) Label(item.categoryName, size = 13.sp, color = Colors.Muted, maxLines = 1)
                        Story(state, item, info, lines = 6)
                        MovieButtons(state, item, info)
                    }
                }
            }
        }
        Column(Modifier.padding(start = 32.dp, end = 28.dp, bottom = 32.dp), Arrangement.spacedBy(18.dp)) { Details(state, item, info) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MovieButtons(state: AppState, item: MediaEntry, info: TitleInfo) {
    val history = state.player.historyVersion
    val at = remember(history) { state.player.memory.resume(item) }
    val seen = remember(history) { state.player.memory.isWatched(item) }
    val favourite = state.isFavourite(item); val later = state.isLater(item)
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(if (at > 0) "Resume at ${clock(at)}" else "Play", primary = true) { state.player.play(item) }
        if (at > 0) Button("Start over") { state.player.play(item, fromStart = true) }
        DownloadButton(state, item)
        info.extras?.trailer?.let { Button("Watch trailer") { state.pc.openPage("https://www.youtube.com/watch?v=$it") } }
        IconButton(Icons.Heart, if (favourite) "Remove from favourites" else "Add to favourites", tint = if (favourite) Colors.Accent else Colors.Muted) { state.toggleFavourite(item) }
        IconButton(Icons.Clock, if (later) "Remove from Watch later" else "Add to Watch later", tint = if (later) Colors.Accent else Colors.Muted) { state.toggleLater(item) }
        IconButton(Icons.Check, if (seen) "Mark as not watched" else "Mark as watched", tint = if (seen) Colors.Success else Colors.Muted) { state.setWatched(item, !seen) }
    }
}

/** Cast, similar titles from the user's own sources, and the way to put a wrong match right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Details(state: AppState, item: MediaEntry, info: TitleInfo) {
    val meta = info.meta; val extras = info.extras
    var fixing by remember { mutableStateOf(false) }
    val told = remember(item) { state.tmdb.told(item) }
    val director = meta?.director.orEmpty().ifBlank { told.director }
    if (director.isNotBlank()) Label((if (item.kind == Kind.SERIES) "Created by  ·  " else "Director  ·  ") + director, size = 13.sp, color = Colors.Muted)
    if (item.kind == Kind.SERIES) extras?.trailer?.let { Button("Watch trailer") { state.pc.openPage("https://www.youtube.com/watch?v=$it") } }
    if (!extras?.cast.isNullOrEmpty()) PosterRow("Cast", extras!!.cast.take(15), { it.personId to it.name }, 108.dp) { person ->
        Column(Modifier.fillMaxWidth().pressable(RoundedCornerShape(12.dp), person.personId > 0) { state.open(PersonPage(person.personId, person.name, person.photoUrl)) }.padding(4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
            Picture(state.pictures, person.photoUrl, person.name, 92.dp, CircleShape, Modifier.size(92.dp))
            Label(person.name, size = 12.sp, weight = FontWeight.SemiBold, maxLines = 2)
            if (person.character.isNotBlank()) Label(person.character, size = 11.sp, color = Colors.Muted, maxLines = 1)
        }
    } else meta?.cast.orEmpty().ifBlank { told.cast }.takeIf { it.isNotBlank() }?.let { Label("Cast  ·  $it", size = 13.sp, color = Colors.Muted) }

    var similar by remember(meta?.tmdbId) { mutableStateOf(emptyList<Pair<Tmdb.ListItem, MediaEntry>>()) }
    val visible = state.visible
    LaunchedEffect(extras) {
        val wanted = extras?.similar?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        similar = state.tmdbLists.find(wanted, state.shownSources(), searches = 12, most = 12, waiting = true, allowed = { visible(it) && !(it.sourceId == item.sourceId && it.kind == item.kind && it.uid == item.uid) }) { found -> similar = found.map { (at, entry) -> wanted[at] to entry } }
    }
    PosterRow("More like this", similar.filter { visible(it.second) }, { (_, it) -> "${it.sourceId}:${it.uid}" }) { (tmdb, it) -> Poster(state, it, art = tmdb.posterUrl) { state.open(TitlePage(it)) } }

    when {
        !state.tmdb.hasKey -> Hint(state, "Add your free TMDB key in Settings › Movie info (TMDB) for plots, cast, trailers and ratings.")
        !state.tmdb.on -> Hint(state, "TMDB is switched off. You can turn it on in Settings › Movie info (TMDB).")
        info.loading -> Label("Looking it up on TMDB…", size = 13.sp, color = Colors.Muted)
        else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(if (meta != null) "TMDB: ${meta.title}${meta.releaseDate.take(4).let { if (it.isEmpty()) "" else " ($it)" }}" else info.problem ?: "TMDB has no sure match for this title.", Modifier.weight(1f, fill = false), 13.sp, Colors.Muted, maxLines = 1)
            TextButton(if (meta != null) "Wrong? Fix match" else "Find it yourself") { fixing = true }
        }
    }
    if (meta != null) Label("Metadata and images provided by TMDB", size = 11.sp, color = Colors.Muted)
    if (fixing) FixMatch(state, item) { fixing = false }
}

@Composable
private fun Hint(state: AppState, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Label(text, Modifier.weight(1f, fill = false), 13.sp, Colors.Muted); TextButton("Open settings") { state.showInfoSettings() }
}

/** The user looks for the right title; what they choose stays. */
@Composable
private fun FixMatch(state: AppState, item: MediaEntry, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    val scope = rememberCoroutineScope()
    var words by remember { mutableStateOf(TitleCleaner.parse(item.name).title) }
    var found by remember { mutableStateOf<List<Tmdb.ListItem>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun search() { if (words.trim().length >= 2 && !busy) scope.launch {
        busy = true; status = "Searching…"
        found = state.tmdb.search(words.trim(), item.kind)
        status = if (found == null) state.tmdb.problem ?: "TMDB couldn't be reached." else if (found!!.isEmpty()) "Nothing found for “${words.trim()}”" else null
        busy = false
    } }
    LaunchedEffect(Unit) { search() }
    Column(Modifier.width(560.dp).background(Colors.Panel, RoundedCornerShape(20.dp)).border(1.dp, Colors.Line, RoundedCornerShape(20.dp)).padding(24.dp), Arrangement.spacedBy(14.dp)) {
        Label("Find the right title", size = 19.sp, weight = FontWeight.SemiBold)
        Label(item.name, size = 13.sp, color = Colors.Muted, maxLines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
            Field("Title", words, { words = it }, Modifier.weight(1f), onEnter = ::search)
            Button("Search", enabled = !busy) { search() }
        }
        status?.let { Label(it, color = Colors.Muted) }
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp)) {
            found?.forEach { one ->
                Row(Modifier.fillMaxWidth().pressable(RoundedCornerShape(10.dp), !busy) { scope.launch {
                    busy = true
                    if (state.tmdb.choose(item, one.tmdbId)) { state.notice = Notice("Saved: ${one.title}"); close() } else { status = "That title couldn't be loaded."; busy = false }
                } }.padding(8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    Picture(state.pictures, one.posterUrl, one.title, 44.dp, RoundedCornerShape(6.dp), Modifier.size(44.dp, 66.dp))
                    Label(one.title, Modifier.weight(1f), maxLines = 2); Label(one.year, color = Colors.Muted)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End) { Button("Cancel", onClick = close) }
    }
}

/** An actor or director, and everything of theirs in the user's own sources, the newest first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonScreen(state: AppState, page: PersonPage) = key(page.id) {
    var person by remember { mutableStateOf<Tmdb.Person?>(null) }
    var titles by remember { mutableStateOf(emptyList<Pair<Tmdb.ListItem, MediaEntry>>()) }
    var status by remember { mutableStateOf<String?>("Looking for their titles in your sources…") }
    val visible = state.visible
    LaunchedEffect(Unit) {
        val it = state.tmdb.person(page.id)
        if (it == null) { status = state.tmdb.problem ?: "TMDB couldn't be reached."; return@LaunchedEffect }
        person = it
        // A film with the same name whose cast doesn't have this person is another film.
        titles = state.tmdbLists.find(it.titles, state.shownSources(), searches = 60, most = 80, waiting = true, person = it.name, allowed = visible) { found ->
            titles = found.map { (at, entry) -> it.titles[at] to entry }; status = "Looking for more of their titles…"
        }
        status = if (titles.isEmpty()) "None of their titles are in your sources." else null
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 24.dp, top = 24.dp, end = 28.dp, bottom = 32.dp), Arrangement.spacedBy(20.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Back, "Back") { state.back() }
            Picture(state.pictures, person?.photoUrl.orEmpty().ifBlank { page.photo }, page.name, 120.dp, CircleShape, Modifier.size(120.dp))
            Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                Heading(page.name)
                person?.facts?.takeIf { it.isNotBlank() }?.let { Label(it, size = 13.sp, color = Colors.Muted) }
            }
        }
        person?.biography?.takeIf { it.isNotBlank() }?.let { Unfold(it, 4) }
        for ((kind, name) in listOf(Kind.MOVIE to "Movies", Kind.SERIES to "Series")) {
            val list = titles.filter { it.second.kind == kind && visible(it.second) }
            if (list.isEmpty()) continue
            Label("$name in your sources  ·  ${list.size}", size = 19.sp, weight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                list.forEach { (tmdb, it) -> key(it.sourceId, it.uid) { Box(Modifier.width(150.dp)) { Poster(state, it, art = tmdb.posterUrl) { state.open(TitlePage(it)) } } } }
            }
        }
        status?.let { Label(it, color = Colors.Muted) }
        if (person != null) Label("Information and images provided by TMDB", size = 11.sp, color = Colors.Muted)
    }
}

/** The user's own TMDB key. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TmdbSettings(state: AppState) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), Arrangement.spacedBy(16.dp)) {
    val changed by state.tmdb.changed.collectAsState()
    val scope = rememberCoroutineScope()
    val hasKey = remember(changed) { state.tmdb.hasKey }; val on = remember(changed) { state.tmdb.on }
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    fun save() { if (!busy) scope.launch {
        busy = true; result = "Checking…" to true
        val problem = state.tmdb.useKey(typed)
        result = if (problem == null) "The key works. TMDB is on." to true else problem to false
        if (problem == null) typed = ""
        busy = false
    } }
    Label("Movie info (TMDB)", size = 19.sp, weight = FontWeight.SemiBold)
    Label("Plots, ratings, cast, trailers, similar titles, episode names and more rows on Home, from the free film database TMDB. It needs your own key: make a free account at themoviedb.org, open Settings › API there and copy the \"API Key\".",
        Modifier.widthIn(max = 720.dp), color = Colors.Muted, lineHeight = 21.sp)
    Field(if (hasKey) "Your TMDB key (saved; type a new one to change it)" else "Your TMDB key", typed, { typed = it }, Modifier.widthIn(max = 620.dp).fillMaxWidth(), if (hasKey) "••••••••" else "Paste it here", secret = true, onEnter = ::save)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button("Save and test", primary = true, enabled = !busy && typed.isNotBlank()) { save() }
        Button("Get a free key") { state.pc.openPage("https://www.themoviedb.org/settings/api") }
        if (hasKey) Button("Remove key", danger = true) { state.tmdb.removeKey(); result = "The key is removed." to true }
    }
    result?.let { (words, good) -> Label(words, color = if (good) Colors.Success else Colors.Danger) }
    if (hasKey) Row(Modifier.widthIn(max = 620.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Label("Look titles up on TMDB"); Label("Only what identifies a title is sent, such as its name and year. Never your provider or login.", size = 13.sp, color = Colors.Muted) }
        Switch(on, "Look titles up on TMDB") { state.tmdb.on = it }
    }
    Label("The key is kept encrypted on this PC. This product uses the TMDB API but is not endorsed or certified by TMDB.", Modifier.widthIn(max = 720.dp), 13.sp, Colors.Muted)
}
