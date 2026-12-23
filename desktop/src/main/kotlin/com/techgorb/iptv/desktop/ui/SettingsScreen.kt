package com.techgorb.iptv.desktop.ui

import com.techgorb.iptv.nativeapp.data.Kind
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.core.AppInfo
import com.techgorb.iptv.desktop.data.SourceForm
import com.techgorb.iptv.nativeapp.data.LogReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(state: AppState) = Row(Modifier.fillMaxSize().padding(start = 24.dp, top = 28.dp, end = 28.dp), Arrangement.spacedBy(28.dp)) {
    Column(Modifier.width(220.dp), Arrangement.spacedBy(6.dp)) {
        Heading("Settings", Modifier.padding(bottom = 10.dp))
        SettingsPage.entries.forEach { page ->
            val active = page == state.settingsPage
            Box(Modifier.fillMaxWidth().background(if (active) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(10.dp))
                .pressable(RoundedCornerShape(10.dp)) { state.settingsPage = page }.height(42.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                Label(page.label, color = if (active) Colors.Text else Colors.Muted, maxLines = 1)
            }
        }
    }
    when (state.settingsPage) {
        SettingsPage.SOURCES -> SourcesPage(state)
        SettingsPage.PLAYBACK -> PlaybackPage(state)
        SettingsPage.DOWNLOADS -> DownloadSettings(state)
        SettingsPage.TMDB -> TmdbSettings(state)
        SettingsPage.HIDDEN -> HiddenPage(state)
        SettingsPage.LOG -> LogPage(state)
        SettingsPage.ABOUT -> AboutPage(state)
    }
}

@Composable
private fun SourcesPage(state: AppState) {
    val sources by state.sources.sources.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.widthIn(max = 900.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label("Sources", Modifier.weight(1f), 19.sp, weight = FontWeight.SemiBold)
            Button("Add source", primary = true) { state.form = SourceForm() }
        }
        if (sources?.isEmpty() == true) Label("You haven't added a source yet.", color = Colors.Muted)
        sources?.forEach { SourceCard(state, it) }
    }
}

/** Everything that was hidden, the newest first, each with its way back. */
@Composable
private fun HiddenPage(state: AppState) = Column(Modifier.widthIn(max = 900.dp).fillMaxSize(), Arrangement.spacedBy(14.dp)) {
    val rows = remember(state.hidden) { state.hidden.sortedByDescending { it.hiddenAt } }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Label("Hidden content", Modifier.weight(1f), 19.sp, weight = FontWeight.SemiBold)
        if (rows.size > 1) Button("Show everything again", onClick = state::unhideEverything)
    }
    Label("These are hidden in Aurea only. Nothing changes at your provider.", color = Colors.Muted)
    if (rows.isEmpty()) Label("Nothing is hidden. To hide a title or a category, right-click it.", color = Colors.Muted)
    else ScrollList(remember { LazyListState() }) {
        items(rows, key = { "${it.sourceId}:${it.kind}:${it.isCategory}:${it.id}" }) { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).background(Colors.Panel, RoundedCornerShape(12.dp)).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                    Label(row.title, maxLines = 1)
                    val what = when (row.kind) { Kind.LIVE -> "Live TV" to "Channel"; Kind.MOVIE -> "Movies" to "Movie"; Kind.SERIES -> "Series" to "Series" }
                    Label(listOfNotNull(if (row.isCategory) "Category in ${what.first}" else what.second, state.source(row.sourceId)?.name).joinToString("  ·  "), size = 12.sp, color = Colors.Muted, maxLines = 1)
                }
                Button("Show again") { state.unhide(row) }
            }
        }
    }
}

@Composable
private fun PlaybackPage(state: AppState) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), Arrangement.spacedBy(20.dp)) {
    val player = state.player
    Label("Playback", size = 19.sp, weight = FontWeight.SemiBold)
    Setting("Play the next episode automatically", "It starts 10 seconds after an episode ends.") { Switch(player.autoNext, "Play the next episode automatically", player::changeAutoNext) }
    Setting("Use the graphics card for video", "Uses less power and helps with 4K, but it can crash on some PCs, so it starts switched off. If it crashes, Aurea switches it off again. It counts from the next title.") {
        Switch(player.hardware, "Use the graphics card for video", player::changeHardware)
    }
    Label("Keys", Modifier.padding(top = 8.dp), 16.sp, weight = FontWeight.SemiBold)
    KEYS.forEach { (key, what) -> Row { Label(key, Modifier.width(150.dp), color = Colors.Accent); Label(what, color = Colors.Muted) } }
}

@Composable
internal fun Setting(name: String, about: String, control: @Composable () -> Unit) =
    Row(Modifier.widthIn(max = 620.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Label(name); Label(about, size = 13.sp, color = Colors.Muted) }
        control()
    }

private val KEYS = listOf(
    "Space or K" to "Play or pause", "← →" to "10 seconds back or forward (with Shift: 60)", "↑ ↓" to "Volume; on a channel: next or previous channel",
    "N / P" to "Next or previous episode or channel", "F, double-click" to "Full screen", "M" to "Sound off or on", "C / A" to "Next subtitle / next sound track",
    "I" to "Mini player", "S" to "Screenshot, saved in Pictures\\Aurea", "Esc" to "Leave full screen, then close the player",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LogPage(state: AppState) {
    var changes by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf<String?>(null) }
    var titles by remember { mutableStateOf(state.log.includeTitles) }
    var done by remember { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(changes) { text = withContext(Dispatchers.IO) { state.log.flush(); state.log.read() } }
    val log = text ?: return
    val lines = remember(log) { log.lines().filter { it.isNotBlank() } }
    val crash = remember(log) { LogReport.lastCrash(log) }
    val scroll = rememberLazyListState()
    LaunchedEffect(lines) { if (lines.isNotEmpty()) scroll.scrollToItem(lines.lastIndex) }

    Column(Modifier.fillMaxSize().padding(bottom = 28.dp), Arrangement.spacedBy(14.dp)) {
        Label("App log", size = 19.sp, weight = FontWeight.SemiBold)
        Label("What Aurea did, for solving problems. Logins, tokens and server addresses are never written in it. It stays on this PC.", color = Colors.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Copy", enabled = lines.isNotEmpty()) { state.pc.copy(log); done = "Copied" }
            Button("Save log to file…", enabled = lines.isNotEmpty()) {
                state.pc.pickSaveFile("aurea-log.txt")?.let { file ->
                    state.scope.launch {
                        done = withContext(Dispatchers.IO) { runCatching { file.writeText(log) }.fold({ "Saved" }, { "The file couldn't be saved there" }) }
                    }
                }
            }
            Button("Open log folder") { state.pc.openFolder(state.log.file.parentFile) }
            Button("Clear", enabled = lines.isNotEmpty()) { clearing = true }
            if (done.isNotEmpty()) Label(done, Modifier.align(Alignment.CenterVertically), color = Colors.Success)
        }
        Row(Modifier.widthIn(max = 620.dp).fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label("Titles in log")
                Label("Off: what you watch is left out.", size = 13.sp, color = Colors.Muted)
            }
            Switch(titles, "Titles in log") { titles = it; state.log.includeTitles = it }
        }
        if (crash != null) Card(Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label("Last crash", color = Colors.Danger, weight = FontWeight.SemiBold)
                SelectionContainer { Label(crash, size = 12.sp, color = Colors.Muted) }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Colors.Panel, RoundedCornerShape(14.dp)).border(1.dp, Colors.Line, RoundedCornerShape(14.dp)).padding(14.dp)) {
            if (lines.isEmpty()) Label("The log is empty.", color = Colors.Muted)
            else SelectionContainer { LazyColumn(Modifier.fillMaxSize(), scroll) { items(lines) { Label(it, Modifier.padding(vertical = 3.dp), 12.sp, Colors.Muted) } } }
        }
    }
    if (clearing) Question("Clear the app log?", "The lines written so far are deleted.", "Clear", { clearing = false }, danger = true) {
        clearing = false; done = ""
        state.scope.launch { withContext(Dispatchers.IO) { state.log.clear() }; changes++ }
    }
}

@Composable
private fun AboutPage(state: AppState) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), Arrangement.spacedBy(16.dp)) {
    Label("About Aurea IPTV Player", size = 19.sp, weight = FontWeight.SemiBold)
    if (state.version.isNotEmpty()) Label(state.version, color = Colors.Accent)
    UpdateSettings(state)
    SelectionContainer { Label(AppInfo.DISCLAIMER, Modifier.widthIn(max = 720.dp), color = Colors.Muted, lineHeight = 21.sp) }
    Label("Open source: github.com/techgorb/Aurea-IPTV-Player-Android\nThe licences of the parts it's built with are in the \"licenses\" folder next to Aurea.exe.",
        Modifier.widthIn(max = 720.dp), color = Colors.Muted, lineHeight = 21.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Button("Open data folder") { state.pc.openFolder(state.folder.root) }
        Label(if (state.folder.portable) "Everything is kept in the data folder next to Aurea.exe, so you can move the whole Aurea folder." else "Your settings and library are kept in your Windows user folder.",
            size = 13.sp, color = Colors.Muted)
    }
}
