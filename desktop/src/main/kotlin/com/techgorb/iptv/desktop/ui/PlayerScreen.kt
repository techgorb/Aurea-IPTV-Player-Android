package com.techgorb.iptv.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.player.Look
import com.techgorb.iptv.desktop.player.Phase
import com.techgorb.iptv.desktop.player.PictureFit
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.desktop.player.VideoFrames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Rect
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal val numberKeys = listOf(listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine),
    listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)).flatMap { it.mapIndexed { n, key -> key to n } }.toMap()

private val noPointer by lazy {
    // Not every computer can hide it, such as one without a screen.
    runCatching { PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none")) }.getOrDefault(PointerIcon.Default)
}

/** The picture, in the shape that was chosen. Redraws by itself with every new picture. */
@Composable
fun Video(player: Player, modifier: Modifier = Modifier) = Video(player.engine.frames, player.fit, { player.showHdr }, modifier, player.look, player.turns, player.mirrored)

@Composable
fun Video(frames: VideoFrames, fit: PictureFit, isHdr: () -> Boolean, modifier: Modifier = Modifier, look: Look = Look(), turns: Int = 0, mirrored: Boolean = false) {
    Canvas(modifier.clipToBounds()) {
        frames.count
        val picture = frames.picture ?: return@Canvas
        val aspect = fit.ratio ?: picture.aspect
        drawIntoCanvas { compose ->
            val canvas = compose.nativeCanvas
            // Drawn around the middle; a picture on its side has the window's width as its height.
            val (wide, high) = if (turns % 2 == 0) size.width to size.height else size.height to size.width
            val screen = wide / high
            canvas.save()
            canvas.translate(size.width / 2, size.height / 2)
            canvas.rotate(turns * 90f)
            if (mirrored) canvas.scale(-1f, 1f)
            canvas.translate(-wide / 2, -high / 2)
            val whole = Rect.makeWH(wide, high)
            when (fit) {
                PictureFit.STRETCH -> frames.draw(canvas, whole, hdr = isHdr(), look = look)
                PictureFit.FILL -> {
                    val (w, h) = if (aspect > screen) screen / aspect to 1f else 1f to aspect / screen
                    frames.draw(canvas, whole, Rect.makeXYWH((1 - w) / 2, (1 - h) / 2, w, h), isHdr(), look)
                }
                else -> {
                    val (w, h) = if (aspect > screen) wide to wide / aspect else high * aspect to high
                    frames.draw(canvas, Rect.makeXYWH((wide - w) / 2, (high - h) / 2, w, h), hdr = isHdr(), look = look)
                }
            }
            canvas.restore()
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PlayerScreen(state: AppState) {
    val player = state.player
    val now by player.engine.playback.collectAsState()
    val keys = remember { FocusRequester() }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var moved by remember { mutableIntStateOf(0) }
    var active by remember { mutableStateOf(true) }
    val paused = now.phase == Phase.PAUSED || player.ended || player.error != null
    LaunchedEffect(moved, paused, panel) { active = true; if (!paused && panel == null) { delay(3000); active = false } }
    LaunchedEffect(panel) { if (panel == null) keys.requestFocus() }
    // A button that fades away takes the keyboard with it: the player takes it back, also after full screen.
    var held by remember { mutableStateOf(true) }
    LaunchedEffect(held, player.fullScreen) { if (!held) { delay(30); runCatching { keys.requestFocus() } } }
    // A panel belongs to one kind of title.
    LaunchedEffect(player.live) { panel = null }
    val shown = active || paused || panel != null

    Box(Modifier.fillMaxSize().background(Color.Black).onFocusChanged { held = it.hasFocus }.focusRequester(keys).focusable()
        .pointerHoverIcon(if (shown) PointerIcon.Default else noPointer)
        .onPointerEvent(PointerEventType.Move) { moved++ }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            moved++
            if (panel != null) {
                if (event.key == Key.Escape) panel = null
                return@onPreviewKeyEvent event.key == Key.Escape
            }
            val ctrl = event.isCtrlPressed || event.isAltPressed
            when {
                ctrl && event.key == Key.T -> if (!player.live) panel = Panel.JUMP
                ctrl && event.key == Key.E -> panel = Panel.EQUALIZER
                ctrl && (event.key == Key.I || event.key == Key.J) -> panel = Panel.INFO
                event.key == Key.F1 -> panel = Panel.KEYS
                !ctrl && event.key in numberKeys -> player.digit(numberKeys.getValue(event.key))
                !ctrl && event.key == Key.Backspace -> player.backToLastChannel()
                !ctrl && event.key == Key.PageUp -> if (player.live) player.step(-1)
                !ctrl && event.key == Key.PageDown -> if (player.live) player.step(1)
                !ctrl && (event.key == Key.F || event.key == Key.F11) -> player.fullScreen = !player.fullScreen
                !ctrl && event.key == Key.I -> player.showMini()
                !ctrl && event.key == Key.S -> screenshot(state)
                event.key == Key.Escape -> if (player.countdown != null) player.cancelCountdown() else if (player.fullScreen) player.fullScreen = false else player.leave()
                else -> return@onPreviewKeyEvent playerKey(player, event)
            }
            true
        }) {
        MenuArea({ playerMenu(state, { panel = it }) { screenshot(state) } }) { Video(player, Modifier.fillMaxSize()
            .onPointerEvent(PointerEventType.Scroll) { event -> player.changeVolume(player.volume - (event.changes.first().scrollDelta.y * 5).toInt().coerceIn(-10, 10)) }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { player.fullScreen = !player.fullScreen }) { if (panel != null) panel = null else player.togglePause() }
            }) }
        Message(player)
        AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), fadeIn(), fadeOut()) { TopBar(state) }
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), fadeIn(), fadeOut()) { BottomBar(state, panel) { panel = if (panel == it) null else it } }
        Extras(player, raised = shown)
        TypedNumber(player)
        panel?.let { open -> SidePanelInPlayer(open.title, { panel = null }) { PanelContent(state, open, { panel = it }) { panel = null } } }
    }
}

@Composable
private fun BoxScope.Message(player: Player) {
    val error = player.error
    val status = player.status
    Column(Modifier.align(Alignment.Center).widthIn(max = 520.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        if (error != null) {
            Column(Modifier.background(Colors.Panel.copy(alpha = 0.94f), RoundedCornerShape(18.dp)).padding(26.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                Label(error, size = 16.sp, lineHeight = 23.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button("Try again", primary = true, onClick = player::retry)
                    if (player.canStep) Button("Next channel") { player.step(1) }
                    Button("Close", onClick = player::leave)
                }
            }
        } else if (status != null) Pill(status)
    }
    player.notice?.let { Pill(it, Modifier.align(Alignment.TopCenter).padding(top = 84.dp)) }
}

@Composable
private fun Pill(text: String, modifier: Modifier = Modifier) =
    Box(modifier.background(Color.Black.copy(alpha = 0.62f), CircleShape).padding(horizontal = 18.dp, vertical = 10.dp)) { Label(text, size = 15.sp, maxLines = 1) }

@Composable
internal fun BoxScope.TypedNumber(player: Player) {
    if (player.typedNumber.isNotEmpty()) Label(player.typedNumber, Modifier.align(Alignment.TopEnd).padding(24.dp).background(Color(0xD90B0D10), RoundedCornerShape(16.dp)).padding(horizontal = 28.dp, vertical = 12.dp), 34.sp, weight = FontWeight.SemiBold)
}

/** "Start again" after going on somewhere, and the next episode's countdown. */
@Composable
private fun BoxScope.Extras(player: Player, raised: Boolean) {
    val modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = if (raised) 132.dp else 32.dp)
        .background(Colors.Panel.copy(alpha = 0.94f), RoundedCornerShape(18.dp)).padding(16.dp)
    val seconds = player.countdown
    val next = player.next
    if (seconds != null && next != null) Column(modifier.widthIn(max = 380.dp), Arrangement.spacedBy(12.dp)) {
        Label("Next episode in $seconds s", color = Colors.Muted)
        Label(next.entry.name, size = 16.sp, weight = FontWeight.SemiBold, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button("Play now", primary = true, onClick = player::playNextNow)
            Button("Cancel", onClick = player::cancelCountdown)
        }
    } else if (player.resumedAt > 0 && player.error == null && !player.ended) Row(modifier, Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Label("Resumed at ${clock(player.resumedAt)}")
        Button("Start again", onClick = player::startAgain)
    }
}

@Composable
private fun TopBar(state: AppState) = Row(
    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))).padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 30.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    val player = state.player
    IconButton(Icons.Back, "Close player (Esc)", tint = Color.White, onClick = player::leave)
    Column(Modifier.weight(1f)) {
        Label(player.item?.name.orEmpty(), size = 20.sp, weight = FontWeight.SemiBold, maxLines = 1)
        val on = player.item?.takeIf { player.live }?.let { nowAndNext(state, it) }
        if (on?.first != null) Label("${on.first!!.title}  ·  until ${time(on.first!!.endMs)}" + (on.second?.let { "    Next ${time(it.startMs)}  ${it.title}" } ?: ""), size = 13.sp, color = Colors.Muted, maxLines = 1)
        else listOfNotNull(player.item?.categoryName?.takeIf { it.isNotBlank() }, "Plays from this PC".takeIf { player.offline }).joinToString("  ·  ").takeIf { it.isNotEmpty() }?.let { Label(it, size = 13.sp, color = Colors.Muted, maxLines = 1) }
    }
    IconButton(Icons.Camera, "Screenshot (S)", tint = Color.White) { screenshot(state) }
    IconButton(Icons.Mini, "Mini player (I)", tint = Color.White, onClick = player::showMini)
    IconButton(if (player.fullScreen) Icons.Window else Icons.FullScreen, if (player.fullScreen) "Leave full screen (F)" else "Full screen (F)", tint = Color.White) { player.fullScreen = !player.fullScreen }
}

@Composable
private fun BottomBar(state: AppState, open: Panel?, toggle: (Panel) -> Unit) = Column(
    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))).padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 16.dp),
    Arrangement.spacedBy(6.dp),
) {
    val player = state.player
    val now by player.engine.playback.collectAsState()
    if (!player.live) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Label(clock(now.position), size = 13.sp)
        Timeline(now.position, now.length, now.seekable, Modifier.weight(1f), player::seekTo)
        var left by remember { mutableStateOf(false) }
        Box(Modifier.pressable(RoundedCornerShape(6.dp)) { left = !left }) { Label(if (left) "−" + clock(now.length - now.position) else clock(now.length), size = 13.sp, color = Colors.Muted) }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        val steps = player.live && player.canStep || !player.live && player.episodeList != null
        if (steps) IconButton(Icons.Previous, if (player.live) "Previous channel (P)" else "Previous episode (P)", enabled = player.live || player.previous != null, tint = Color.White) { player.step(-1) }
        if (!player.live) IconButton(Icons.Back10, "10 seconds back (←)", enabled = now.seekable, tint = Color.White) { player.skip(-10_000) }
        val stopped = now.phase == Phase.PAUSED || player.ended || player.error != null
        Tooltip(if (stopped) "Play (Space)" else "Pause (Space)") {
            Box(Modifier.size(50.dp).background(Colors.Accent, CircleShape).pressable(CircleShape, onClick = player::togglePause)
                .semantics { contentDescription = if (stopped) "Play" else "Pause" }, contentAlignment = Alignment.Center) {
                Icon(if (stopped) Icons.Play else Icons.Pause, Colors.PrimaryInk, 26.dp)
            }
        }
        if (!player.live) IconButton(Icons.Forward10, "10 seconds forward (→)", enabled = now.seekable, tint = Color.White) { player.skip(10_000) }
        if (steps) IconButton(Icons.Next, if (player.live) "Next channel (N)" else "Next episode (N)", enabled = player.live || player.next != null, tint = Color.White) { player.step(1) }
        Spacer(Modifier.width(8.dp))
        IconButton(if (player.muted || player.volume == 0) Icons.Muted else Icons.Sound, if (player.muted) "Sound on (M)" else "Sound off (M)", tint = Color.White, onClick = player::toggleMute)
        Bar(if (player.muted) 0f else player.volume / 100f, "Volume", Modifier.width(110.dp), live = true) { player.changeVolume((it * 100).toInt()) }
        if (player.live) Label("LIVE", Modifier.padding(start = 12.dp), 13.sp, Colors.Accent, FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        @Composable fun panelButton(panel: Panel, icon: ImageVector) = IconButton(icon, panel.title, tint = if (open == panel) Colors.Accent else Color.White) { toggle(panel) }
        if (player.live && player.canStep) panelButton(Panel.CHANNELS, Icons.List)
        if (!player.live && player.episodeList?.episodes?.isNotEmpty() == true) panelButton(Panel.EPISODES, Icons.List)
        if (player.live && player.lastChannel != null) IconButton(Icons.Swap, "Back to ${player.lastChannel?.name} (Backspace)", tint = Color.White, onClick = player::backToLastChannel)
        Tooltip("Picture size: select again for the next one (Z)") {
            Row(Modifier.pressable(CircleShape, onClick = player::nextFit).height(44.dp).padding(horizontal = 12.dp).semantics { contentDescription = "Picture size" }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Size, Color.White); Label(player.fit.label, size = 13.sp, maxLines = 1)
            }
        }
        panelButton(Panel.TRACKS, Icons.Subtitles)
        panelButton(Panel.PICTURE, Icons.Tune)
        panelButton(Panel.MORE, Icons.More)
    }
}

@Composable
private fun Timeline(position: Long, length: Long, enabled: Boolean, modifier: Modifier, onSeek: (Long) -> Unit) =
    Bar(if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f, "Timeline", modifier, enabled && length > 0, hint = { clock((it * length).toLong()) }) { onSeek((it * length).toLong()) }

/** A line to click or drag on. [live] reports while dragging, otherwise only at the end. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Bar(value: Float, name: String, modifier: Modifier, enabled: Boolean = true, live: Boolean = false, hint: ((Float) -> String)? = null, onChange: (Float) -> Unit) {
    var hover by remember { mutableStateOf<Float?>(null) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableFloatStateOf(1f) }
    val change by androidx.compose.runtime.rememberUpdatedState(onChange)
    Box(modifier.height(28.dp).semantics { contentDescription = name }
        .onPointerEvent(PointerEventType.Move) { hover = (it.changes.first().position.x / size.width).coerceIn(0f, 1f) }
        .onPointerEvent(PointerEventType.Exit) { hover = null }
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .pointerInput(enabled, live) {
            if (!enabled) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val at = (event.changes.first().position.x / size.width).coerceIn(0f, 1f)
                    when (event.type) {
                        PointerEventType.Press -> { drag = at; if (live) change(at) }
                        PointerEventType.Move -> if (drag != null) { drag = at; if (live) change(at) }
                        PointerEventType.Release -> { if (drag != null && !live) change(at); drag = null }
                    }
                }
            }
        }) {
        val shown = drag ?: value
        Canvas(Modifier.fillMaxSize()) {
            width = size.width
            val thick = (if (hover != null && enabled) 6.dp else 4.dp).toPx()
            val top = (size.height - thick) / 2
            val round = CornerRadius(thick / 2)
            drawRoundRect(Color.White.copy(alpha = 0.25f), Offset(0f, top), Size(size.width, thick), round)
            drawRoundRect(Colors.Accent, Offset(0f, top), Size(size.width * shown, thick), round)
            if (enabled) drawCircle(Colors.Accent, (if (hover != null || drag != null) 8.dp else 6.dp).toPx(), Offset(size.width * shown, size.height / 2))
        }
        val at = drag ?: hover
        if (hint != null && at != null && enabled) Box(Modifier.align(Alignment.TopStart).layoutAbove(at * width)) { Pill(hint(at)) }
    }
}

/** Puts a small label above the bar, centred on [x], without taking space. */
private fun Modifier.layoutAbove(x: Float) = layout { content, _ ->
    val label = content.measure(Constraints())
    layout(0, 0) { label.place((x - label.width / 2).toInt(), -label.height - 4) }
}

@Composable
private fun BoxScope.SidePanelInPlayer(title: String, onClose: () -> Unit, content: @Composable () -> Unit) =
    Column(Modifier.align(Alignment.CenterEnd).width(400.dp).fillMaxHeight().background(Colors.Panel.copy(alpha = 0.95f)).padding(start = 22.dp, end = 14.dp, top = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f), 19.sp, weight = FontWeight.SemiBold)
            IconButton(Icons.Close, "Close panel", onClick = onClose)
        }
        content()
    }

@Composable
private fun PanelContent(state: AppState, panel: Panel, open: (Panel) -> Unit, close: () -> Unit) {
    val player = state.player
    val now by player.engine.playback.collectAsState()
    when (panel) {
        Panel.MORE -> MorePanel(state, open)
        Panel.CHAPTERS -> ChaptersPanel(player)
        Panel.EQUALIZER -> EqualizerPanel(player)
        Panel.LOOK -> LookPanel(player)
        Panel.JUMP -> JumpPanel(player, close)
        Panel.SLEEP -> SleepPanel(player)
        Panel.INFO -> InfoPanel(player)
        Panel.KEYS -> KeysPanel()
        Panel.TRACKS -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 24.dp), Arrangement.spacedBy(4.dp)) {
            Section("Sound")
            if (now.audio.isEmpty()) Label("Nothing to choose here.", color = Colors.Muted)
            now.audio.forEach { track -> Option(track.name, track.id == now.audioId) { player.chooseAudio(track) } }
            Section("Subtitles")
            Option("Off", now.subtitles.none { it.id == now.subtitleId }) { player.chooseSubtitle(null) }
            now.subtitles.forEach { track -> Option(track.name, track.id == now.subtitleId) { player.chooseSubtitle(track) } }
            if (!player.live) Button("Subtitle file from this PC…", Modifier.padding(top = 8.dp)) { state.pc.pickSubtitle()?.let(player::addSubtitle) }
            Section("Timing")
            Delay("Sound", player.audioDelay) { player.changeDelays(audio = it) }
            Delay("Subtitles", player.subtitleDelay) { player.changeDelays(subtitle = it) }
            TrackLooks(player)
        }
        Panel.PICTURE -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 24.dp), Arrangement.spacedBy(4.dp)) {
            if (!player.live) {
                Section("Speed")
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { rate -> Option(if (rate == 1f) "Normal" else "${rate.toString().removeSuffix(".0")}×", player.rate == rate) { player.changeRate(rate) } }
            }
            Section("Louder than normal")
            listOf(0 to "Off", 50 to "+50%", 100 to "+100%").forEach { (boost, name) -> Option(name, player.boost == boost) { player.changeBoost(boost) } }
            if (player.engine.frames.picture?.tenBit == true) {
                Section("HDR colours")
                listOf(null to "Automatic", true to "On", false to "Off").forEach { (value, name) -> Option(name, player.hdr == value) { player.hdr = value } }
            }
        }
        Panel.EPISODES -> player.episodeList?.let { list ->
            var season by remember { mutableStateOf(list.episodes.firstOrNull { it.entry.uid == player.item?.uid }?.season ?: list.seasons.first()) }
            if (list.seasons.size > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                val at = list.seasons.indexOf(season)
                IconButton(Icons.Previous, "Season before", enabled = at > 0) { season = list.seasons[at - 1] }
                Label(if (season > 0) "Season $season" else "Other", Modifier.padding(horizontal = 8.dp), weight = FontWeight.SemiBold)
                IconButton(Icons.Next, "Season after", enabled = at < list.seasons.lastIndex) { season = list.seasons[at + 1] }
            }
            val shown = remember(list, season) { list.episodes.filter { it.season == season } }
            key(season) {
                val scroll = remember { LazyListState((shown.indexOfFirst { it.entry.uid == player.item?.uid } - 3).coerceAtLeast(0)) }
                ScrollList(scroll) { items(shown, key = { it.entry.uid }) { e ->
                    Option((if (e.number > 0) "${e.number}.  " else "") + e.entry.name, e.entry.uid == player.item?.uid) { close(); player.play(e.entry) }
                } }
            }
        }
        Panel.CHANNELS -> {
            val scroll = remember { LazyListState((player.channels.indexOfFirst { it.uid == player.item?.uid } - 5).coerceAtLeast(0)) }
            ScrollList(scroll) { itemsIndexed(player.channels, key = { _, it -> it.sourceId to it.uid }) { at, channel -> ChannelLine(state, at + 1, channel, Modifier.pressable(RoundedCornerShape(10.dp)) { player.play(channel) }) } }
        }
    }
}

@Composable
internal fun Section(name: String) = Label(name, Modifier.padding(top = 14.dp, bottom = 4.dp), 13.sp, Colors.Muted, FontWeight.SemiBold)

@Composable
internal fun Option(name: String, chosen: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().background(if (chosen) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(10.dp)).pressable(RoundedCornerShape(10.dp), onClick = onClick)
        .height(40.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f), maxLines = 1)
        if (chosen) Icon(Icons.Check, Colors.Accent, 18.dp)
    }

@Composable
private fun Delay(name: String, value: Long, onChange: (Long) -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    Label(name, Modifier.weight(1f))
    TextButton("Earlier") { onChange(value - 100) }
    Label(if (value == 0L) "0 s" else "%+.1f s".format(value / 1000f), Modifier.widthIn(min = 50.dp), color = Colors.Muted)
    TextButton("Later") { onChange(value + 100) }
}

/** The small window that stays on top while you browse. The mouse shows its buttons. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun MiniPlayer(player: Player, onFull: () -> Unit, onMove: (Int, Int) -> Unit) {
    var over by remember { mutableStateOf(false) }
    val now by player.engine.playback.collectAsState()
    Box(Modifier.fillMaxSize().background(Color.Black).border(1.dp, Colors.Line)
        .onPointerEvent(PointerEventType.Enter) { over = true }.onPointerEvent(PointerEventType.Exit) { over = false }
        .onPointerEvent(PointerEventType.Scroll) { event -> player.changeVolume(player.volume - (event.changes.first().scrollDelta.y * 5).toInt().coerceIn(-10, 10)) }) {
        // The mouse's place on the screen, not in the window: the window moves along with it.
        var held by remember { mutableStateOf<Point?>(null) }
        Video(player, Modifier.fillMaxSize()
            .onPointerEvent(PointerEventType.Press) { if (it.awtEventOrNull?.clickCount == 2) onFull() else held = MouseInfo.getPointerInfo()?.location }
            .onPointerEvent(PointerEventType.Release) { held = null }
            .onPointerEvent(PointerEventType.Move) {
                val from = held ?: return@onPointerEvent
                val to = MouseInfo.getPointerInfo()?.location ?: return@onPointerEvent
                onMove(to.x - from.x, to.y - from.y); held = to
            })
        (player.error ?: player.status ?: player.countdown?.let { "Next episode in $it s" } ?: player.notice)?.let {
            Label(it, Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp)).padding(10.dp), 13.sp, maxLines = 3)
        }
        if (over || now.phase == Phase.PAUSED || player.error != null) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f)).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(player.item?.name.orEmpty(), Modifier.weight(1f), 13.sp, maxLines = 1)
                IconButton(Icons.FullScreen, "Back to the big player", tint = Color.White, onClick = onFull)
                IconButton(Icons.Close, "Stop", tint = Color.White, onClick = player::close)
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).size(46.dp).background(Colors.Accent, CircleShape).pressable(CircleShape, onClick = player::togglePause)
                .semantics { contentDescription = "Play or pause" }, contentAlignment = Alignment.Center) {
                Icon(if (now.phase == Phase.PAUSED || player.ended || player.error != null) Icons.Play else Icons.Pause, Colors.PrimaryInk, 24.dp)
            }
        }
    }
}

private fun screenshot(state: AppState) {
    val player = state.player
    state.scope.launch {
        player.say(withContext(Dispatchers.IO) {
            runCatching {
                val picture = player.engine.frames.screenshot(player.showHdr) ?: return@withContext "There is no picture yet"
                val data = picture.use { it.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes }
                state.pc.pictures.mkdirs()
                File(state.pc.pictures, "Aurea ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))}.png").writeBytes(data)
                "Screenshot saved in Pictures"
            }.getOrElse { state.log.recordError("PLAYBACK", "SCREENSHOT_FAILED", it); "The screenshot couldn't be saved" }
        })
    }
}

fun clock(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
