package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.data.Programme
import com.techgorb.iptv.desktop.player.PlayerView
import com.techgorb.iptv.nativeapp.data.EpgTimeline
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val HALF = 1_800_000L
private const val HOURS = 24
private val NAMES = 250.dp

/** Channels down the side, a day across the top. The wheel goes through the channels, Shift and the wheel through the time. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun GuideGrid(state: AppState, shelf: Shelf, sources: List<Long>) {
    val start = remember { state.minute / HALF * HALF - HALF }
    var channels by remember { mutableStateOf<List<MediaEntry>?>(null) }
    var chosen by remember { mutableStateOf<Pair<MediaEntry, Programme>?>(null) }
    val minuteWidth = with(LocalDensity.current) { 5.dp.toPx() }
    val keys = remember { FocusRequester() }
    LaunchedEffect(Unit) { keys.requestFocus() }
    LaunchedEffect(shelf) { channels = withContext(Dispatchers.IO) { channelsOf(state, shelf, sources) } }
    fun watch(channel: MediaEntry) { state.player.preview(channel, state.visible.of(channels.orEmpty())); state.player.showFull() }

    // Read here, not only inside: what is measured later can miss a change made at that very moment.
    val visible = state.visible
    val loaded = remember(channels, visible) { channels?.let(visible::of) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(start = 24.dp, top = 24.dp, end = 12.dp).focusRequester(keys).focusable()
        .onKeyEvent { if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) { state.guideOpen = false; true } else false }) {
        val strip = with(LocalDensity.current) { (maxWidth - NAMES - 14.dp).toPx() }
        val furthest = (HOURS * 60 * minuteWidth - strip).coerceAtLeast(0f)
        fun atNow() = ((state.minute - start) / 60_000 * minuteWidth - 40).coerceIn(0f, furthest)
        var left by remember { mutableFloatStateOf(atNow()) }
        fun move(by: Float) { left = (left + by).coerceIn(0f, furthest) }
        // Which hours exist as items; the exact place is only used when laying them out, so scrolling stays smooth.
        val hour by remember(minuteWidth) { derivedStateOf { (left / minuteWidth / 60).toInt() } }
        val from = start + (hour - 1).coerceAtLeast(0) * 2 * HALF
        val until = start + (hour + (strip / minuteWidth / 60).toInt() + 3) * 2 * HALF

        @Composable fun Strip(cells: List<Pair<Long, Long>>, modifier: Modifier, cell: @Composable (Int) -> Unit) =
            Layout({ cells.indices.forEach { Box { cell(it) } } }, modifier.clipToBounds().drawWithContent {
                drawContent()
                val x = (state.minute - start) / 60_000f * minuteWidth - left
                if (x > 0) drawLine(Colors.Accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            }) { items, limits ->
                val placed = items.mapIndexedNotNull { at, item ->
                    val x = ((cells[at].first - start) / 60_000f * minuteWidth - left).coerceAtLeast(0f)
                    val end = ((cells[at].second - start) / 60_000f * minuteWidth - left).coerceAtMost(limits.maxWidth.toFloat())
                    if (end - x < 3) null else x.toInt() to item.measure(Constraints.fixed((end - x).toInt() - 2, limits.maxHeight))
                }
                layout(limits.maxWidth, limits.maxHeight) { placed.forEach { (x, item) -> item.place(x, 0) } }
            }

        Column(Modifier.fillMaxSize(), Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(end = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                IconButton(Icons.Back, "Close the guide (Esc)") { state.guideOpen = false }
                Column(Modifier.weight(1f)) {
                    Label("TV guide", size = 22.sp, weight = FontWeight.SemiBold)
                    Label(shelf.name + (state.player.item?.takeIf { state.player.view == PlayerView.PREVIEW }?.let { "  ·  Watching ${it.name}" } ?: ""), size = 13.sp, color = Colors.Muted, maxLines = 1)
                }
                if (state.player.view == PlayerView.PREVIEW) PreviewPicture(state, Modifier.size(160.dp, 90.dp))
                Button("‹ 2 h") { move(-120 * minuteWidth) }
                Button("Now") { left = atNow() }
                Button("2 h ›") { move(120 * minuteWidth) }
            }
            Row(Modifier.fillMaxWidth().height(26.dp).padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(day(start + (hour * 2 + 1) * HALF), Modifier.width(NAMES).padding(start = 12.dp), 13.sp, Colors.Muted, FontWeight.SemiBold)
                val halves = ((from - start) / HALF until ((until - start) / HALF).coerceAtMost(HOURS * 2L)).map { start + it * HALF to start + (it + 1) * HALF }
                Strip(halves, Modifier.weight(1f).fillMaxHeight()) { Label(time(halves[it].first), size = 12.sp, color = Colors.Muted, maxLines = 1) }
            }
            val list = loaded.orEmpty()
            if (list.isEmpty()) { if (loaded != null) Label("No channels here", color = Colors.Muted) }
            else Box(Modifier.fillMaxSize()
                .onPointerEvent(PointerEventType.Scroll, PointerEventPass.Initial) { event ->
                    val change = event.changes.first()
                    val sideways = if (event.keyboardModifiers.isShiftPressed && change.scrollDelta.x == 0f) change.scrollDelta.y else change.scrollDelta.x
                    if (sideways != 0f) { move(sideways * 60 * minuteWidth / 2); change.consume() }
                }
                .pointerInput(furthest) { detectHorizontalDragGestures { change, by -> change.consume(); move(-by) } }) {
                ScrollList(remember { LazyListState((list.indexOfFirst { it.uid == state.player.item?.uid && it.sourceId == state.player.item?.sourceId } - 3).coerceAtLeast(0)) }) {
                    itemsIndexed(list, key = { _, it -> it.sourceId.toString() + ":" + it.uid }) { at, channel ->
                        val playing = state.player.item?.let { it.uid == channel.uid && it.sourceId == channel.sourceId } == true
                        Row(Modifier.fillMaxWidth().height(58.dp).padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.width(NAMES).fillMaxHeight().padding(end = 6.dp).pressable(RoundedCornerShape(8.dp)) { watch(channel) }.padding(horizontal = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                                Label("${at + 1}", Modifier.width(34.dp), 12.sp, Colors.Muted, maxLines = 1)
                                Picture(state.pictures, logoOf(state, channel), channel.name, 48.dp, RoundedCornerShape(6.dp), Modifier.size(48.dp, 32.dp), whole = true)
                                Label(channel.name, Modifier.weight(1f), 13.sp, if (playing) Colors.Accent else Colors.Text, maxLines = 2, lineHeight = 16.sp)
                            }
                            val known = programmes(state, channel, start, start + HOURS * 2 * HALF)
                            if (known == null) Spacer(Modifier.weight(1f)) else {
                                val shown = remember(known, from, until) { EpgTimeline.segments(known, start, HOURS).filter { it.endMs > from && it.startMs < until } }
                                Strip(shown.map { it.startMs to it.endMs }, Modifier.weight(1f).fillMaxHeight()) { index ->
                                    val it = shown[index]
                                    val current = it.hasProgramme && it.startMs <= state.minute && it.endMs > state.minute
                                    Column(Modifier.fillMaxSize().background(if (current) Colors.AccentSoft else if (it.hasProgramme) Colors.PanelAlt else Colors.Panel, RoundedCornerShape(8.dp))
                                        .pressable(RoundedCornerShape(8.dp)) {
                                            if (it.hasProgramme) known.firstOrNull { p -> p.startMs <= it.startMs && p.endMs >= it.endMs }?.let { p -> chosen = channel to Programme(p.title, p.description, p.startMs, p.endMs) }
                                            else if (it.startMs <= state.minute && it.endMs > state.minute) watch(channel)
                                        }.padding(horizontal = 10.dp), Arrangement.Center) {
                                        Label(it.title, size = 13.sp, color = if (it.hasProgramme) Colors.Text else Color(0xFF7F8A96), maxLines = 1)
                                        if (it.hasProgramme) Label("${time(it.startMs)}–${time(it.endMs)}", size = 11.sp, color = Colors.Muted, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    chosen?.let { (channel, programme) -> ProgrammeCard(state, channel, programme, { watch(channel) }) { chosen = null } }
}
