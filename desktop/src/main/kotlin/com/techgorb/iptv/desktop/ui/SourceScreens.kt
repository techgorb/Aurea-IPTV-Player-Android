package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.SourceForm
import com.techgorb.iptv.desktop.data.SourceManager
import com.techgorb.iptv.desktop.data.SourceState
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun number(value: Int) = NumberFormat.getIntegerInstance().format(value)

@Composable
fun SourceCard(state: AppState, item: SourceState) {
    var removing by remember { mutableStateOf(false) }
    val id = item.source.id
    Card(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                Label(item.source.name, size = 16.sp, weight = FontWeight.SemiBold, maxLines = 1)
                Label("${when (item.source.type) { SourceType.XTREAM -> "Xtream"; SourceType.STALKER -> "Stalker portal"; SourceType.M3U -> "M3U playlist" }}  ·  ${number(item.live)} live  ·  ${item.words(Kind.MOVIE)} ${if (item.movies == 1) "movie" else "movies"}  ·  ${item.words(Kind.SERIES)} series",
                    size = 13.sp, color = Colors.Muted)
                when {
                    item.progress != null -> Label(item.progress!!, size = 13.sp, color = Colors.Accent)
                    item.source.credentialRecoveryNeeded -> Label("The saved login can't be read on this PC. Select Edit and enter it again.", size = 13.sp, color = Colors.Danger)
                    item.error != null -> Label(item.error + if (item.isEmpty) "" else " Your saved library is still here.", size = 13.sp, color = Colors.Danger)
                    item.refreshedAt > 0 -> Label("Updated ${remember(item.refreshedAt) { date(item.refreshedAt) }}${item.guide?.let { "  ·  $it" }.orEmpty()}", size = 13.sp, color = Colors.Muted)
                }
            }
            if (!item.isFile) Tooltip("How often this source is refreshed by itself while Aurea is open") {
                Pick(SourceManager.REFRESH_CHOICES.map { it to if (it == 0) "Refresh by hand" else "Refresh every $it h" }, item.refreshHours) { state.sources.setRefreshHours(id, it) }
            }
            if (item.progress != null) TextButton("Stop") { state.sources.cancel(id) }
            else IconButton(Icons.Refresh, "Refresh", enabled = !item.source.credentialRecoveryNeeded) { state.sources.refresh(id) }
            IconButton(Icons.Edit, "Edit") { state.form = SourceForm.of(item.source) }
            IconButton(Icons.Delete, "Remove") { removing = true }
            Tooltip(if (item.enabled) "Shown in your library" else "Hidden") { Switch(item.enabled, "Show ${item.source.name}") { state.sources.setEnabled(id, it) } }
        }
    }
    if (removing) Question("Remove ${item.source.name}?", "Its channels, movies, series and saved login are deleted from this PC. Your subscription isn't affected.",
        "Remove", { removing = false }, danger = true) { removing = false; state.removeSource(id) }
}

private fun date(time: Long) =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))

/** Add source and Edit source: one form for every kind. */
@Composable
fun SourcePanel(state: AppState, start: SourceForm) {
    var form by remember(start) { mutableStateOf(start) }
    var message by remember(start) { mutableStateOf("") }
    var busy by remember(start) { mutableStateOf(false) }
    var guide by remember(start) { mutableStateOf("") }
    LaunchedEffect(start) { if (start.id != 0L) guide = withContext(Dispatchers.IO) { state.sources.typedGuide(start.id) } }
    var pickedName by remember(start) { mutableStateOf("") }
    LaunchedEffect(form, guide) { message = "" }
    val xtream = form.type == SourceType.XTREAM
    val portal = form.type == SourceType.STALKER

    fun save() {
        if (busy) return
        val guideLink = if (form.type == SourceType.STALKER) "" else guide.trim()
        if (guideLink.isNotEmpty() && !ProviderUrlNormalizer.isValidHttpEndpoint(guideLink)) { message = "The TV guide link must start with http:// or https://"; return }
        when (val result = form.check()) {
            is SourceForm.Problem -> message = result.message
            is SourceForm.Ready -> {
                busy = true; message = ""
                state.scope.launch {
                    try {
                        state.sources.save(result.source, guideLink)
                        state.form = null
                        if (start.id == 0L) state.showSources()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        state.log.recordError("SOURCE", "SAVE_FAILED", error)
                        message = "The source couldn't be saved. The app log has the details."
                    } finally { busy = false }
                }
            }
        }
    }
    fun useFile(file: File) {
        busy = true; message = ""
        state.scope.launch {
            try {
                val address = withContext(Dispatchers.IO) { state.folder.importPlaylist(file) }
                pickedName = file.name
                form = form.copy(address = address, name = form.name.ifBlank { file.nameWithoutExtension })
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                state.log.recordError("SOURCE", "PLAYLIST_FILE_FAILED", error)
                message = "That file couldn't be read. Choose another one or use a link."
            } finally { busy = false }
        }
    }

    SidePanel(if (start.id == 0L) "Add source" else "Edit source", { if (!busy) state.form = null }) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Choices(listOf(SourceType.M3U to "M3U playlist", SourceType.XTREAM to "Xtream Codes", SourceType.STALKER to "Stalker"), form.type, !busy) {
                form = form.copy(type = it, address = if (form.isFile) "" else form.address); message = ""
            }
            Field("Name", form.name, { form = form.copy(name = it) }, hint = "For example: Home", enabled = !busy, onEnter = ::save)
            if (form.isFile) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
                    Label("Playlist file", size = 13.sp, color = Colors.Muted)
                    Label(pickedName.ifEmpty { "Aurea's saved copy" }, maxLines = 1)
                }
                TextButton("Use a link instead", !busy) { form = form.copy(address = "") }
            } else Field(if (xtream) "Server address" else if (portal) "Portal address" else "Playlist link", form.address, { form = form.copy(address = it) },
                hint = if (xtream) "http://provider.example:8080" else if (portal) "http://provider.example/c/" else "http://provider.example/playlist.m3u", enabled = !busy, onEnter = ::save) {
                TextButton("Paste", !busy) { form = form.copy(address = state.pc.paste().lineSequence().firstOrNull().orEmpty().trim()) }
            }
            if (xtream) {
                Field("User name", form.username, { form = form.copy(username = it) }, enabled = !busy, onEnter = ::save)
                Field("Password", form.password, { form = form.copy(password = it) }, enabled = !busy, secret = true, onEnter = ::save)
            } else if (portal) {
                Field("MAC address", form.mac, { form = form.copy(mac = it) }, hint = "00:1A:79:12:34:56", enabled = !busy, onEnter = ::save) {
                    TextButton("New", !busy) { form = form.copy(mac = SourceForm.newMac()) }
                }
                Label("Use the address your provider has registered for you. If they ask for one, select New and give them that.", size = 13.sp, color = Colors.Muted)
            } else {
                Button("Import playlist file…", enabled = !busy) { state.pc.pickPlaylist()?.let(::useFile) }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Label("What's in it", size = 13.sp, color = Colors.Muted)
                    Choices(listOf("auto" to "Find out", "live" to "Live TV only", "vod" to "Movies & series"), form.content, !busy) { form = form.copy(content = it) }
                }
            }
            if (!portal) Field("TV guide link (optional)", guide, { guide = it }, hint = if (xtream) "Your provider's own guide is used" else "The playlist's own guide is used", enabled = !busy, onEnter = ::save)
            if (message.isNotEmpty()) Label(message, color = Colors.Danger)
            Button(if (busy) "One moment…" else "Save and load", Modifier.fillMaxWidth(), primary = true, enabled = !busy, onClick = ::save)
            Label(if (form.isFile) "Aurea keeps its own copy of the file on this PC." else if (state.folder.portable) "Your login is encrypted and stays in your Aurea folder. Don't share that folder." else "Your login is encrypted by Windows and stays on this PC.", size = 13.sp, color = Colors.Muted)
        }
    }
}
