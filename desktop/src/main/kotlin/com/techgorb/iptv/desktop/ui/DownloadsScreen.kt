package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.techgorb.iptv.desktop.data.Download
import com.techgorb.iptv.desktop.data.Downloads
import com.techgorb.iptv.desktop.data.EpisodeList
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What is on its way and what is ready, as Android's Downloads screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsScreen(state: AppState) = Column(Modifier.fillMaxSize().padding(start = 32.dp, top = 28.dp, end = 18.dp), Arrangement.spacedBy(18.dp)) {
    val all by state.downloads.list.collectAsState()
    val states by state.downloads.states.collectAsState()
    val missing by state.downloads.missing.collectAsState()
    val waits by state.downloads.waitingFor.collectAsState()
    var space by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(states) { while (true) { space = withContext(Dispatchers.IO) { state.downloads.look(); state.downloads.space() }; delay(5_000) } }
    val coming = all.filter { it.state != Download.State.DONE }
    val (lost, ready) = all.filter { it.state == Download.State.DONE }.sortedByDescending { it.finishedAt }.partition { it.id in missing }

    Row(Modifier.fillMaxWidth().padding(end = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Heading("Downloads", Modifier.weight(1f))
        if (coming.any { it.state == Download.State.WAITING || it.state == Download.State.RUNNING }) Button("Pause all", onClick = state.downloads::pauseAll)
        else if (coming.isNotEmpty()) Button("Resume all", onClick = state.downloads::resumeAll)
        IconButton(Icons.Folder, "Open the download folder") { state.pc.openFolder(state.downloads.target) }
        IconButton(Icons.Settings, "Settings for downloads") { state.settingsPage = SettingsPage.DOWNLOADS; state.screen = Screen.SETTINGS }
    }
    space?.let { (used, free) -> Column(Modifier.widthIn(max = 1100.dp).fillMaxWidth().padding(end = 14.dp), Arrangement.spacedBy(8.dp)) {
        Bar(if (used + free > 0) used.toFloat() / (used + free) else 0f)
        Label("${Downloads.size(used)} used by downloads  ·  ${Downloads.size(free)} free", size = 13.sp, color = Colors.Muted)
    } }
    ScrollList(remember { LazyListState() }) {
        fun title(text: String) = item(key = text) { Label(text, Modifier.padding(top = 10.dp, bottom = 8.dp), 13.sp, Colors.Muted, FontWeight.SemiBold) }
        title(if (coming.isEmpty()) "IN PROGRESS" else "IN PROGRESS  ·  ${coming.size}")
        if (coming.isEmpty()) item(key = "nothing") { Label("Nothing is being downloaded. Select Download on any movie or episode. Downloads run while Aurea is open.", Modifier.padding(bottom = 12.dp), color = Colors.Muted, lineHeight = 21.sp) }
        items(coming, key = { it.id }) { Coming(state, it, waits) }
        if (lost.isNotEmpty()) {
            title("NEEDS ATTENTION  ·  ${lost.size}")
            items(lost, key = { it.id }) { one -> Line(state, one, "The file can't be found or opened. Connect the drive it is on, or delete it here and download it again.", Colors.Danger) { IconButton(Icons.Delete, "Delete") { state.deleting = one } } }
        }
        title(if (ready.isEmpty()) "READY TO WATCH OFFLINE" else "READY TO WATCH OFFLINE  ·  ${ready.size}")
        if (ready.isEmpty()) item(key = "none") { Label("Finished downloads show here. They play without internet.", color = Colors.Muted) }
        else item(key = "shelves") { FlowRow(Modifier.padding(bottom = 12.dp), Arrangement.spacedBy(10.dp), Arrangement.spacedBy(10.dp)) {
            if (ready.any { it.item.kind == Kind.MOVIE }) Button("Downloaded movies") { state.screen = Screen.MOVIES; state.shelf = Special.DOWNLOADED }
            if (ready.any { it.item.kind == Kind.SERIES }) Button("Downloaded series") { state.screen = Screen.SERIES; state.shelf = Special.DOWNLOADED }
        } }
        items(ready, key = { it.id }) { one ->
            MenuArea({ listOf(ContextMenuItem("Play") { state.player.play(one.item) }, ContextMenuItem("Details") { state.openDownload(one) }, ContextMenuItem("Open its folder") { state.pc.openFolder(state.downloads.fileOf(one).parentFile) }, ContextMenuItem("Delete download") { state.deleting = one }) }) {
                Line(state, one, listOfNotNull(Downloads.size(one.bytes), if (one.encrypted) null else "not encrypted").joinToString("  ·  "), onClick = { state.player.play(one.item) }) {
                    Progress(state, one.item)
                    IconButton(Icons.Play, "Play", tint = Colors.Accent) { state.player.play(one.item) }
                    IconButton(Icons.Delete, "Delete") { state.deleting = one }
                }
            }
        }
    }
}

private fun AppState.openDownload(one: Download) { screen = if (one.item.kind == Kind.MOVIE) Screen.MOVIES else Screen.SERIES; open(TitlePage(one.show ?: one.item, offline = true)) }

@Composable
private fun Coming(state: AppState, one: Download, waits: String) {
    val rest = one.state == Download.State.PAUSED || one.state == Download.State.FAILED
    val percent = if (one.total > 0) (one.bytes * 100 / one.total).coerceIn(0, 100) else -1
    val much = when { one.bytes <= 0 -> null; one.total > 0 -> "${Downloads.size(one.bytes)} of ${Downloads.size(one.total)}  ·  $percent %"; else -> Downloads.size(one.bytes) }
    val what = when (one.state) {
        Download.State.RUNNING -> if (one.bytes <= 0) "Connecting…" else listOfNotNull(much, one.speed.takeIf { it > 0 }?.let { "${Downloads.size(it)} a second" }, one.left.takeIf { it >= 0 }?.let { "about ${lasts(it)} left" }).joinToString("  ·  ")
        Download.State.PAUSED -> listOfNotNull("Paused", much).joinToString("  ·  ")
        Download.State.FAILED -> one.problem
        else -> listOfNotNull(one.problem.takeIf { it.isNotEmpty() }?.let { "$it Aurea tries again by itself." } ?: waits.ifEmpty { "Waiting for its turn" }, much).joinToString("  ·  ")
    }
    Line(state, one, what, if (one.state == Download.State.FAILED) Colors.Danger else Colors.Muted, bar = if (percent >= 0) percent / 100f else null) {
        if (one.state == Download.State.FAILED) TextButton("Try again") { state.downloads.resume(one.id) }
        else if (one.retryAt > System.currentTimeMillis()) TextButton("Try now") { state.downloads.resume(one.id) }
        if (one.state != Download.State.FAILED) IconButton(if (rest) Icons.Play else Icons.Pause, if (rest) "Resume" else "Pause") { if (rest) state.downloads.resume(one.id) else state.downloads.pause(one.id) }
        IconButton(Icons.Close, "Cancel download") { state.deleting = one }
    }
}

private fun lasts(seconds: Long) = when { seconds < 60 -> "$seconds s"; seconds < 3600 -> "${seconds / 60} min"; else -> "${seconds / 3600} h ${seconds % 3600 / 60} min" }

@Composable
private fun Line(state: AppState, one: Download, what: String, color: Color = Colors.Muted, bar: Float? = null, onClick: (() -> Unit)? = null, buttons: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.widthIn(max = 1100.dp).fillMaxWidth().padding(bottom = 8.dp).background(Colors.Panel, shape).then(if (onClick != null) Modifier.pressable(shape, onClick = onClick) else Modifier).padding(horizontal = 12.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Picture(state.pictures, (one.show ?: one.item).let { posterOf(state, it) }, one.item.name, 44.dp, RoundedCornerShape(6.dp), Modifier.size(44.dp, 66.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Label(one.item.name, size = 15.sp, maxLines = 1)
            one.show?.takeIf { !one.item.name.contains(it.name, true) }?.let { Label(it.name, size = 12.sp, color = Colors.Muted, maxLines = 1) }
            if (bar != null) Bar(bar)
            Label(what, size = 12.sp, color = color, maxLines = 2)
        }
        buttons()
    }
}

@Composable
private fun Bar(part: Float) = Box(Modifier.fillMaxWidth().height(5.dp).background(Colors.PanelRaised, CircleShape)) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(part.coerceIn(0f, 1f)).background(Colors.Accent, CircleShape))
}

/** How many are still on their way, beside "Downloads" in the menu. */
@Composable
internal fun DownloadCount(state: AppState) {
    val states by state.downloads.states.collectAsState()
    val count = states.values.count { it == Download.State.WAITING || it == Download.State.RUNNING }
    if (count > 0) Label("$count", size = 12.sp, color = Colors.Accent, weight = FontWeight.SemiBold)
}

/** Download, how far it is, or that it is saved. */
@Composable
internal fun DownloadButton(state: AppState, item: MediaEntry) {
    val states by state.downloads.states.collectAsState()
    when (states[Download.keyOf(item)]) {
        null -> Button("Download") { state.download(item) }
        Download.State.DONE -> Button("Downloaded  ✓") { state.deleting = state.downloads.of(item) }
        else -> {
            val list by state.downloads.list.collectAsState()
            val one = list.firstOrNull { it.id == Download.keyOf(item) } ?: return
            Button(when {
                one.state == Download.State.PAUSED -> "Download paused"
                one.state == Download.State.FAILED -> "Download failed"
                one.state == Download.State.RUNNING && one.total > 0 -> "Downloading ${one.bytes * 100 / one.total} %"
                one.state == Download.State.RUNNING -> "Downloading…"
                else -> "In Downloads"
            }) { state.screen = Screen.DOWNLOADS }
        }
    }
}

@Composable
internal fun EpisodeDownload(state: AppState, episode: MediaEntry, show: MediaEntry) {
    val states by state.downloads.states.collectAsState()
    when (states[Download.keyOf(episode)]) {
        null -> IconButton(Icons.Download, "Download") { state.download(episode, show) }
        Download.State.DONE -> IconButton(Icons.Check, "Downloaded. Select to delete", tint = Colors.Accent) { state.deleting = state.downloads.of(episode) }
        Download.State.FAILED -> IconButton(Icons.Download, "The download failed. Select for details", tint = Colors.Danger) { state.screen = Screen.DOWNLOADS }
        else -> IconButton(Icons.Clock, "In Downloads", tint = Colors.Accent) { state.screen = Screen.DOWNLOADS }
    }
}

/** One season, or all of them. */
@Composable
internal fun SeasonDownload(state: AppState, show: MediaEntry, all: EpisodeList, season: Int?, ready: Boolean) {
    var open by remember { mutableStateOf(false) }
    Button("Download season…", enabled = ready) { open = true }
    if (!open) return
    fun add(episodes: List<MediaEntry>) { open = false; state.download(episodes, show) }
    Dialog({ open = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.padding(24.dp).width(420.dp).background(Colors.Panel, RoundedCornerShape(20.dp)).border(1.dp, Colors.Line, RoundedCornerShape(20.dp)).padding(24.dp), Arrangement.spacedBy(12.dp)) {
            Label("Download for offline viewing", size = 19.sp, weight = FontWeight.SemiBold)
            Label("Episodes that are saved already are skipped.", size = 13.sp, color = Colors.Muted)
            Column(Modifier.weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
                all.seasons.forEach { number ->
                    val episodes = all.episodes.filter { it.season == number }.map { it.entry }
                    Choice((if (number > 0) "Season $number" else "Episodes") + "  (${episodes.size})", number == season) { add(episodes) }
                }
                if (all.seasons.size > 1) Choice("All seasons  (${all.episodes.size})", false) { add(all.episodes.map { it.entry }) }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.End) { Button("Cancel") { open = false } }
        }
    }
}

@Composable
private fun Choice(text: String, active: Boolean, onClick: () -> Unit) =
    Box(Modifier.fillMaxWidth().background(if (active) Colors.AccentSoft else Colors.PanelAlt, RoundedCornerShape(10.dp)).pressable(RoundedCornerShape(10.dp), onClick = onClick).height(42.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) { Label(text, maxLines = 1) }

@Composable
internal fun DeleteDownload(state: AppState, one: Download) {
    val done = one.state == Download.State.DONE
    Question(if (done) "Delete “${one.item.name}”?" else "Cancel this download?", if (done) "The file is deleted from this PC. The title stays in your library." else "What was downloaded of “${one.item.name}” so far is deleted.",
        if (done) "Delete" else "Cancel download", { state.deleting = null }, danger = true, dismiss = "Keep") { state.deleting = null; state.removeDownload(one) }
}

@Composable
internal fun DownloadSettings(state: AppState) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 28.dp), Arrangement.spacedBy(20.dp)) {
    val downloads = state.downloads
    var target by remember { mutableStateOf(downloads.target) }
    var encrypt by remember { mutableStateOf(downloads.encrypt) }; var pause by remember { mutableStateOf(downloads.pauseWhileWatching) }
    var slot by remember { mutableStateOf(downloads.onlyInSlot) }; var from by remember { mutableStateOf(downloads.slotStart) }; var to by remember { mutableStateOf(downloads.slotEnd) }
    var clean by remember { mutableStateOf(downloads.deleteWatched) }; var limit by remember { mutableStateOf(downloads.limit) }
    Label("Downloads", size = 19.sp, weight = FontWeight.SemiBold)
    Setting("Folder for new downloads", target.path + if (state.folder.portable && target == downloads.standard) "\nIt is in the Aurea folder, so downloads move along with it." else "") {
        Button("Change…") { state.pc.pickFolder(target)?.let { downloads.target = it; target = downloads.target } }
    }
    if (target != downloads.standard) TextButton("Use the standard folder again") { downloads.target = downloads.standard; target = downloads.standard }
    Setting("Encrypt downloads", "On, as on Android: they play only in this Aurea. Off: ordinary video files with their own names, which also play in other programs and on other devices. It counts for new downloads.") {
        Switch(encrypt, "Encrypt downloads") { encrypt = it; downloads.encrypt = it }
    }
    Setting("Pause downloads while watching", "Most accounts allow one stream. Downloads go on by themselves a few seconds after you stop.") {
        Switch(pause, "Pause downloads while watching") { pause = it; downloads.pauseWhileWatching = it }
    }
    Setting("Download only in a time slot", "A download starts only between these hours, while Aurea is open.") { Switch(slot, "Download only in a time slot") { slot = it; downloads.onlyInSlot = it } }
    if (slot) Row(Modifier.padding(start = 2.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val hours = (0..23).map { it to "%02d:00".format(it) }
        Label("From", color = Colors.Muted); Pick(hours, from) { from = it; downloads.slotStart = it }
        Label("to", color = Colors.Muted); Pick(hours, to) { to = it; downloads.slotEnd = it }
    }
    Setting("Delete downloads after watching", "They are removed 12 hours after you watched them to the end.") { Switch(clean, "Delete downloads after watching") { clean = it; downloads.deleteWatched = it } }
    Setting("Most space for downloads", "Aurea always leaves 1 GB of the drive free.") {
        Pick((listOf(0, 20, 50, 80, 100, 200, 500, 1000) + limit).distinct().sorted().map { it to if (it == 0) "No limit" else "$it GB" }, limit) { limit = it; downloads.limit = it }
    }
}
