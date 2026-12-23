package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.techgorb.iptv.desktop.data.Programme
import com.techgorb.iptv.desktop.player.PlayerView
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.EpgTimeline
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
internal fun time(ms: Long): String = clockFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
internal fun day(ms: Long): String = dayFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

/** The channel's programmes from [from] to [to], null until known. Shows what is saved at once; the provider is asked only when the channel stays on screen. */
@Composable
internal fun programmes(state: AppState, channel: MediaEntry, from: Long, to: Long): List<EpgProgram>? {
    val version by state.sources.guideVersion.collectAsState()
    return produceState<List<EpgProgram>?>(null, channel.sourceId, channel.uid, from, version) {
        val source = state.source(channel.sourceId) ?: return@produceState
        withContext(Dispatchers.IO) { state.guide.saved(channel, from, to) }.let { if (it.isNotEmpty()) value = it }
        delay(300)
        value = try { state.guide.between(source, channel, from, to) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { value.orEmpty() }
    }.value
}

@Composable
internal fun nowAndNext(state: AppState, channel: MediaEntry): Pair<EpgProgram?, EpgProgram?>? {
    // The same window for half an hour, so it isn't read again every minute.
    val from = state.minute / 1_800_000 * 1_800_000
    val list = programmes(state, channel, from, from + 12 * 3_600_000) ?: return null
    return EpgTimeline.current(list, state.minute) to EpgTimeline.next(list, state.minute)
}

@Composable
private fun Progress(now: EpgProgram, time: Long, modifier: Modifier = Modifier) = Box(modifier.height(3.dp).background(Color.White.copy(alpha = 0.14f), CircleShape)) {
    Box(Modifier.fillMaxHeight().fillMaxWidth(((time - now.startMs).toFloat() / (now.endMs - now.startMs)).coerceIn(0f, 1f)).background(Colors.Accent, CircleShape))
}

/** Number, logo, name and what is on now. */
@Composable
internal fun ChannelLine(state: AppState, number: Int?, item: MediaEntry, modifier: Modifier, end: @Composable () -> Unit = {}) {
    val playing = state.player.item?.let { it.uid == item.uid && it.sourceId == item.sourceId } == true
    val now = nowAndNext(state, item)?.first
    Row(Modifier.fillMaxWidth().background(if (playing) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(10.dp)).then(modifier).height(64.dp).padding(start = 8.dp, end = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        if (number != null) Label("$number", Modifier.width(34.dp), 12.sp, Colors.Muted, maxLines = 1)
        Picture(state.pictures, logoOf(state, item), item.name, 56.dp, RoundedCornerShape(8.dp), Modifier.size(56.dp, 38.dp), whole = true)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Label(item.name, size = 14.sp, color = if (playing) Colors.Accent else Colors.Text, maxLines = 1)
            if (now != null) { Label(now.title, size = 12.sp, color = Colors.Muted, maxLines = 1); Progress(now, state.minute, Modifier.fillMaxWidth()) }
        }
        end()
    }
}

/** All channels of a shelf, in the order of their numbers. */
internal fun channelsOf(state: AppState, shelf: Shelf, sources: List<Long>, limit: Int = Int.MAX_VALUE): List<MediaEntry> = when (shelf.special) {
    Special.FAVOURITES -> state.library.favourites(Kind.LIVE, sources)
    Special.RECENT -> state.player.memory.history().filter { it.kind == Kind.LIVE && it.sourceId in sources }.sortedByDescending { it.watchedAt }.mapNotNull { state.library.title(it.sourceId, Kind.LIVE, it.id) }
    else -> state.library.titles(shelf.sourceId, Kind.LIVE, shelf.category?.id, limit)
}

/** The channels of the chosen category, and beside them the picture with its programmes. */
@Composable
internal fun LivePanes(state: AppState, shelf: Shelf?, sources: List<Long>, version: Any) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val player = state.player
    val keys = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf<List<MediaEntry>>(emptyList()) }
    fun watch(item: MediaEntry, list: List<MediaEntry>) { if (!focused) keys.requestFocus(); player.preview(item, list) }
    Row(Modifier.fillMaxSize().onFocusChanged { focused = it.hasFocus }.focusRequester(keys).focusable().onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || searching) return@onPreviewKeyEvent false
        val shown = player.view == PlayerView.PREVIEW
        if (event.isCtrlPressed || event.isAltPressed) return@onPreviewKeyEvent shown && (event.key == Key.DirectionUp || event.key == Key.DirectionDown) && playerKey(player, event)
        when (event.key) {
            in numberKeys -> player.digit(numberKeys.getValue(event.key), channels) { watch(it, channels) }
            Key.PageUp -> if (shown) player.step(-1) else return@onPreviewKeyEvent false
            Key.PageDown -> if (shown) player.step(1) else return@onPreviewKeyEvent false
            Key.Backspace -> player.backToLastChannel()
            Key.V, Key.B, Key.Z, Key.J, Key.K, Key.D -> if (shown) playerKey(player, event) else return@onPreviewKeyEvent false
            Key.F -> if (shown) player.showFull()
            Key.M -> player.toggleMute()
            Key.I -> if (shown) player.showMini()
            Key.G -> state.guideOpen = true
            Key.Escape -> if (shown) player.close() else return@onPreviewKeyEvent false
            else -> return@onPreviewKeyEvent false
        }
        true
    }, Arrangement.spacedBy(16.dp)) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            if (shelf != null) key(shelf.sourceId, shelf.category?.id, shelf.special, version) {
                ChannelList(state, shelf, sources, { searching = it }, { channels = it }, ::watch)
            }
        }
        LivePreview(state, Modifier.width((this@BoxWithConstraints.maxWidth * 0.47f).coerceIn(300.dp, 620.dp)).fillMaxHeight())
    }
    TypedNumber(player)
}

@Composable
private fun ChannelList(state: AppState, shelf: Shelf, sources: List<Long>, onSearching: (Boolean) -> Unit, onList: (List<MediaEntry>) -> Unit, watch: (MediaEntry, List<MediaEntry>) -> Unit) {
    var typed by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf<List<MediaEntry>?>(null) }
    val visible = state.visible
    val all = remember(loaded, visible) { loaded?.let(visible::of) }
    var found by remember { mutableStateOf<List<MediaEntry>?>(null) }
    var started by remember { mutableStateOf<MediaEntry?>(null) }
    LaunchedEffect(typed) { if (typed.isNotBlank()) delay(220); search = typed.trim() }
    // Taken out of its own list, a channel is gone at once; watching one doesn't move the list under the mouse.
    val changes = when (shelf.special) { Special.FAVOURITES -> state.favourites; Special.RECENT -> state.recentRemoved; else -> null }
    LaunchedEffect(changes) {
        val first = withContext(Dispatchers.IO) { channelsOf(state, shelf, sources, 300) }
        loaded = first
        if (first.size < 300 || shelf.special != null) return@LaunchedEffect
        val rest = withContext(Dispatchers.IO) { channelsOf(state, shelf, sources) }
        loaded = rest
    }
    LaunchedEffect(all) {
        val list = all ?: return@LaunchedEffect
        onList(list)
        // The channel started at once; the whole list to zap through follows.
        started?.let { state.player.useChannels(it, list) }
    }
    LaunchedEffect(search, all) {
        val list = all
        found = if (search.isEmpty() || list == null) null else withContext(Dispatchers.IO) {
            val words = search.split(Regex("\\s+"))
            val exact = list.filter { item -> words.all { item.name.contains(it, ignoreCase = true) } }
            if (exact.size >= 8 || shelf.special != null) exact else (exact + state.library.similar(shelf.sourceId, Kind.LIVE, shelf.category?.id, search)).filter(visible).distinctBy { it.sourceId to it.uid }
        }
    }
    val list = found ?: all
    val numbers = remember(all) { all.orEmpty().withIndex().associate { (at, item) -> (item.sourceId to item.uid) to at + 1 } }
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            SearchBox(typed, Modifier.weight(1f).onFocusChanged { onSearching(it.hasFocus) }) { typed = it }
            IconButton(Icons.Guide, "TV guide (G)") { state.guideOpen = true }
        }
        if (list != null && list.isEmpty()) Label(when { search.isNotEmpty() -> "Nothing found for “$search”"; shelf.special == Special.FAVOURITES -> "No favourite channels yet. Select the heart on a channel."; shelf.special == Special.RECENT -> "Channels you watch appear here."; else -> "No channels here" }, color = Colors.Muted, lineHeight = 20.sp)
        else if (list != null) key(search) { ScrollList(remember { LazyListState() }) {
            items(list, key = { it.sourceId.toString() + ":" + it.uid }) { item ->
                val source = remember { MutableInteractionSource() }
                val hovered by source.collectIsHoveredAsState()
                val favourite = state.isFavourite(item)
                MenuArea({ titleActions(state, item, recent = shelf.special == Special.RECENT) { started = item; watch(item, list); state.player.showFull() } }) {
                    ChannelLine(state, numbers[item.sourceId to item.uid] ?: 0, item, Modifier.hoverable(source).pressable(RoundedCornerShape(10.dp)) { started = item; watch(item, list) }) {
                        if (hovered || favourite) IconButton(Icons.Heart, if (favourite) "Remove from favourites" else "Add to favourites", tint = if (favourite) Colors.Accent else Colors.Muted) { state.toggleFavourite(item) }
                    }
                }
            }
        } }
    }
}

@Composable
private fun LivePreview(state: AppState, modifier: Modifier) = Column(modifier.padding(bottom = 14.dp), Arrangement.spacedBy(14.dp)) {
    val player = state.player
    val channel = player.item?.takeIf { player.live }
    PreviewPicture(state, Modifier.fillMaxWidth().aspectRatio(16f / 9))
    if (channel != null) key(channel.sourceId, channel.uid) { OnNow(state, channel); Schedule(state, channel) }
}

@Composable
private fun OnNow(state: AppState, channel: MediaEntry) {
    val shown = nowAndNext(state, channel)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) {
            Label(channel.name, size = 18.sp, weight = FontWeight.SemiBold, maxLines = 1)
            shown?.first?.let { now ->
                Label("${now.title}  ·  ${((now.endMs - state.minute) / 60_000).coerceAtLeast(1)} min left", size = 13.sp, color = Colors.Muted, maxLines = 1)
                Progress(now, state.minute, Modifier.fillMaxWidth())
            }
        }
        val favourite = state.isFavourite(channel)
        IconButton(Icons.Heart, if (favourite) "Remove this channel from favourites" else "Add this channel to favourites", tint = if (favourite) Colors.Accent else Colors.Muted) { state.toggleFavourite(channel) }
    }
}

@Composable
internal fun PreviewPicture(state: AppState, modifier: Modifier) {
    val player = state.player
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color.Black).hoverable(source), Alignment.Center) {
        when (player.view) {
            PlayerView.CLOSED -> Label("Select a channel to watch it here.\nSelect it again for full screen.", color = Colors.Muted, lineHeight = 21.sp)
            PlayerView.MINI -> Label("Playing in the mini player", color = Colors.Muted)
            else -> {
                Video(player, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().pressable(RoundedCornerShape(14.dp), onClick = player::showFull).semantics { contentDescription = "Full screen" })
                val error = player.error
                if (error != null) Column(Modifier.padding(18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) { Label(error, lineHeight = 20.sp); Button("Try again", onClick = player::retry) }
                else player.status?.let { Label(it, Modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape).padding(horizontal = 16.dp, vertical = 8.dp)) }
                if (hovered && error == null) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.Previous, "Previous channel (Page Up)", tint = Color.White) { player.step(-1) }
                    IconButton(Icons.Next, "Next channel (Page Down)", tint = Color.White) { player.step(1) }
                    if (player.lastChannel != null) IconButton(Icons.Swap, "Back to ${player.lastChannel?.name} (Backspace)", tint = Color.White, onClick = player::backToLastChannel)
                    IconButton(if (player.muted) Icons.Muted else Icons.Sound, "Sound on or off (M)", tint = Color.White, onClick = player::toggleMute)
                    Spacer(Modifier.weight(1f))
                    IconButton(Icons.Mini, "Mini player (I)", tint = Color.White, onClick = player::showMini)
                    IconButton(Icons.Close, "Stop (Esc)", tint = Color.White, onClick = player::close)
                }
            }
        }
    }
}

/** The channel's day: what was on and can be watched again, what is on, and what comes. */
@Composable
private fun Schedule(state: AppState, channel: MediaEntry) {
    val version by state.sources.guideVersion.collectAsState()
    var list by remember { mutableStateOf<List<Programme>?>(null) }
    var open by remember { mutableStateOf<Programme?>(null) }
    LaunchedEffect(version, state.minute / 1_800_000) {
        val source = state.source(channel.sourceId) ?: return@LaunchedEffect
        delay(700) // only for a channel that stays, not while zapping past it
        list = try { state.guide.around(source, channel) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { list.orEmpty() }
    }
    val rows = list ?: return
    if (rows.isEmpty()) return Label("This channel has no TV guide.", color = Colors.Muted)
    key(rows.size) {
        val scroll = remember { LazyListState((rows.indexOfFirst { it.end > state.minute }).coerceAtLeast(0)) }
        ScrollList(scroll) { itemsIndexed(rows, key = { _, it -> it.start }) { at, programme ->
            if (at == 0 || day(rows[at - 1].start) != day(programme.start)) Label(day(programme.start), Modifier.padding(start = 8.dp, top = 10.dp, bottom = 6.dp), 12.sp, Colors.Muted, FontWeight.SemiBold)
            val current = programme.start <= state.minute && programme.end > state.minute
            val past = programme.end <= state.minute
            Row(Modifier.fillMaxWidth().background(if (current) Colors.PanelAlt else Color.Transparent, RoundedCornerShape(10.dp)).pressable(RoundedCornerShape(10.dp)) { open = programme }.heightIn(min = 40.dp).padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Label(time(programme.start), Modifier.width(42.dp), 13.sp, if (current) Colors.Accent else Colors.Muted)
                Label(programme.title, Modifier.weight(1f), 14.sp, if (past && !programme.archive) Colors.Muted else Colors.Text, maxLines = 1)
                if (programme.archive) Icon(Icons.Play, Colors.Accent, 16.dp)
                if (state.reminders.any { it.sourceId == channel.sourceId && it.uid == channel.uid && it.start == programme.start }) Icon(Icons.Bell, Colors.Accent, 16.dp)
            }
        } }
    }
    open?.let { ProgrammeCard(state, channel, it, { state.player.showFull() }) { open = null } }
}

/** One programme and everything that can be done with it. */
@Composable
internal fun ProgrammeCard(state: AppState, channel: MediaEntry, programme: Programme, watch: () -> Unit, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    val now = System.currentTimeMillis()
    // From the grid it isn't known yet whether the provider kept it.
    val again by produceState(programme.takeIf { it.archive }, programme) {
        val source = state.source(channel.sourceId)
        if (value == null && source != null && programme.start <= now) value = runCatching { state.guide.around(source, channel).firstOrNull { it.start == programme.start && it.archive } }.getOrNull()
    }
    Column(Modifier.padding(24.dp).widthIn(min = 420.dp, max = 560.dp).background(Colors.Panel, RoundedCornerShape(20.dp)).padding(28.dp), Arrangement.spacedBy(14.dp)) {
        Label(programme.title, size = 20.sp, weight = FontWeight.SemiBold)
        Label("${channel.name}  ·  ${day(programme.start)}  ${time(programme.start)}–${time(programme.end)}", size = 13.sp, color = Colors.Muted)
        if (programme.description.isNotBlank()) Label(programme.description, Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), lineHeight = 21.sp)
        if (programme.end <= now && again == null) Label("The provider doesn't have this to watch again.", color = Colors.Muted)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            Button("Close", onClick = close)
            again?.let { old -> Button(if (programme.end > now) "Start over" else "Watch", primary = programme.end <= now) {
                close()
                state.source(channel.sourceId)?.let { source -> state.scope.launch {
                    try { state.player.play(withContext(Dispatchers.IO) { state.guide.again(source, channel, old) }) }
                    catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { state.log.recordError("GUIDE", "CATCH_UP_FAILED", error) }
                } }
            } }
            if (programme.start <= now && programme.end > now) Button("Watch live", primary = true) { close(); watch() }
            if (programme.start > now) {
                val set = state.reminders.any { it.sourceId == channel.sourceId && it.uid == channel.uid && it.start == programme.start }
                Button(if (set) "Cancel reminder" else "Remind me", primary = !set) { state.toggleReminder(channel, programme); close() }
            }
        }
    }
}

/** "Starts in 2 minutes", over whatever is on screen. */
@Composable
internal fun BoxScope.ReminderNote(state: AppState) {
    val reminder = state.ringing ?: return
    LaunchedEffect(reminder) { delay(120_000); if (state.ringing == reminder) state.ringing = null }
    Column(Modifier.align(Alignment.TopEnd).padding(24.dp).width(360.dp).background(Colors.PanelRaised, RoundedCornerShape(18.dp)).padding(18.dp), Arrangement.spacedBy(10.dp)) {
        Label(if (reminder.start > System.currentTimeMillis()) "Starts at ${time(reminder.start)}" else "Started at ${time(reminder.start)}", size = 13.sp, color = Colors.Accent)
        Label(reminder.title, size = 16.sp, weight = FontWeight.SemiBold, maxLines = 2)
        Label(reminder.channel, size = 13.sp, color = Colors.Muted, maxLines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Watch", primary = true) {
                state.ringing = null
                state.scope.launch { withContext(Dispatchers.IO) { state.library.title(reminder.sourceId, Kind.LIVE, reminder.uid) }?.let { state.player.play(it, listOf(it)); state.player.showFull() } }
            }
            Button("Close") { state.ringing = null }
        }
    }
}
