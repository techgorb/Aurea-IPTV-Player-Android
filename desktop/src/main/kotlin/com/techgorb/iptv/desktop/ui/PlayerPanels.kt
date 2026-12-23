package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.player.Look
import com.techgorb.iptv.desktop.player.Phase
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.desktop.player.Preset
import com.techgorb.iptv.desktop.player.SoundDevice

internal enum class Panel(val title: String) {
    TRACKS("Sound and subtitles"), PICTURE("Speed and volume"), EPISODES("Episodes"), CHANNELS("Channels"), MORE("More"), CHAPTERS("Chapters"),
    EQUALIZER("Equalizer"), LOOK("Picture"), JUMP("Go to a time"), SLEEP("Sleep timer"), INFO("Information"), KEYS("Keyboard and mouse"),
}

/** The keys and the mouse, as people know them from VLC. */
internal val KEYS = listOf(
    "Space" to "Play or pause", "← →" to "10 seconds back or forward", "Shift + ← →" to "3 seconds", "Ctrl + ← →" to "1 minute", "Ctrl + Alt + ← →" to "5 minutes",
    "↑ ↓, wheel" to "Volume; on a channel the arrows change the channel", "Ctrl + ↑ ↓" to "Volume, also on a channel", "M" to "Sound off or on",
    "F, F11, double-click" to "Full screen", "Esc" to "Leave full screen, then close the player", "I" to "Mini player",
    "N / P" to "Next or previous episode or channel", "Shift + N / P" to "Next or previous chapter", "0–9, Backspace" to "Channel number; the channel before this one",
    "] / [" to "Faster or slower", "+ / −" to "Much faster or slower", "=" to "Normal speed", "E" to "One picture further",
    "V / Shift + V" to "Next subtitle; subtitles off or on", "B" to "Next sound track", "G / H" to "Subtitles earlier or later", "J / K" to "Sound earlier or later",
    "Z, A or C" to "Picture size", "D" to "Stripes of TV pictures away, or not", "L" to "Repeat this title", "Shift + L" to "Repeat a part: beginning, end, off",
    "Ctrl + T" to "Go to a time", "T" to "Show the time", "S" to "Screenshot, saved in Pictures\\Aurea", "Ctrl + E" to "Equalizer", "Ctrl + I" to "Information", "F1" to "This list", "Right-click" to "Everything in one menu",
)

/** What the keys do in the big and in the mini player; true when it was one of them. */
internal fun playerKey(player: Player, event: KeyEvent): Boolean {
    val (shift, ctrl, alt) = Triple(event.isShiftPressed, event.isCtrlPressed, event.isAltPressed)
    val step = if (ctrl && alt) 300_000L else if (ctrl) 60_000L else if (shift) 3_000L else 10_000L
    val rate = player.rate
    when (event.key) {
        Key.DirectionLeft -> player.skip(-step)
        Key.DirectionRight -> player.skip(step)
        Key.DirectionUp -> if (player.live && !ctrl) player.step(-1) else player.changeVolume(player.volume + 5)
        Key.DirectionDown -> if (player.live && !ctrl) player.step(1) else player.changeVolume(player.volume - 5)
        else -> {
            if (ctrl || alt) return false
            when (event.key) {
                Key.Spacebar, Key.MediaPlayPause -> player.togglePause()
                Key.M -> player.toggleMute()
                Key.N -> if (shift) player.stepChapter(1) else player.step(1)
                Key.P -> if (shift) player.stepChapter(-1) else player.step(-1)
                Key.V -> if (shift) player.toggleSubtitles() else player.nextSubtitle()
                Key.B -> player.nextAudio()
                Key.G -> player.delaySubtitles(-50)
                Key.H -> player.delaySubtitles(50)
                Key.J -> player.delaySound(-50)
                Key.K -> player.delaySound(50)
                Key.Z, Key.A, Key.C -> player.nextFit()
                Key.D -> { val on = player.effects.deinterlace != true; player.change { it.copy(deinterlace = on) }; player.say(if (on) "TV stripes are taken away" else "TV stripes stay") }
                Key.E -> player.nextFrame()
                Key.L -> if (shift) player.loop() else player.changeRepeat()
                Key.T -> player.engine.playback.value.let { player.say(clock(it.position) + if (it.length > 0) " / ${clock(it.length)}" else "") }
                else -> {
                    if (player.live) return false
                    when (event.key) {
                        Key.RightBracket -> player.changeRate(rate + 0.1f)
                        Key.LeftBracket -> player.changeRate(rate - 0.1f)
                        Key.NumPadAdd, Key.Plus -> player.changeRate(rate * 1.5f)
                        Key.Equals -> player.changeRate(if (shift) rate * 1.5f else 1f)
                        Key.Minus, Key.NumPadSubtract -> player.changeRate(rate / 1.5f)
                        else -> return false
                    }
                }
            }
        }
    }
    return true
}

/** The menu on the right mouse button. */
internal fun playerMenu(state: AppState, open: (Panel) -> Unit, screenshot: () -> Unit): List<ContextMenuItem> = buildList {
    val player = state.player
    val now = player.engine.playback.value
    fun add(words: String, action: () -> Unit) { add(ContextMenuItem(words, action)) }
    add(if (now.phase == Phase.PAUSED || player.ended) "Play" else "Pause", player::togglePause)
    add(if (player.fullScreen) "Leave full screen" else "Full screen") { player.fullScreen = !player.fullScreen }
    add("Mini player", player::showMini)
    add("Sound and subtitles…") { open(Panel.TRACKS) }
    add("Picture size: ${player.fit.label}", player::nextFit)
    add("Picture and colours…") { open(Panel.LOOK) }
    add("Equalizer…") { open(Panel.EQUALIZER) }
    if (!player.live) {
        add("Speed…") { open(Panel.PICTURE) }
        add("Go to a time…") { open(Panel.JUMP) }
        if (now.chapters.isNotEmpty()) add("Chapters…") { open(Panel.CHAPTERS) }
        add(if (player.repeat) "Don't repeat this title" else "Repeat this title", player::changeRepeat)
    }
    add("Screenshot", screenshot)
    add("Information") { open(Panel.INFO) }
    add("More…") { open(Panel.MORE) }
    add("Close player", player::leave)
}

@Composable
private fun Page(content: @Composable () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 8.dp, bottom = 24.dp), Arrangement.spacedBy(4.dp)) { content() }

/** A line that leads somewhere or changes something, with how it is now. */
@Composable
private fun Line(name: String, now: String = "", onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().pressable(RoundedCornerShape(10.dp), onClick = onClick).height(42.dp).padding(horizontal = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f), maxLines = 1); Label(now, color = Colors.Muted, size = 13.sp, maxLines = 1)
    }

@Composable
internal fun MorePanel(state: AppState, open: (Panel) -> Unit) = Page {
    val player = state.player
    val now by player.engine.playback.collectAsState()
    Line("Equalizer", if (player.effects.equalizer == null) "Off" else "On") { open(Panel.EQUALIZER) }
    Line("Picture and colours", if (player.look == Look() && player.turns == 0 && !player.mirrored) "" else "Changed") { open(Panel.LOOK) }
    if (!player.live) {
        Line("Go to a time", "Ctrl + T") { open(Panel.JUMP) }
        if (now.chapters.isNotEmpty()) Line("Chapters", "${now.chapters.size}") { open(Panel.CHAPTERS) }
        Line("Repeat this title", if (player.repeat) "On" else "Off", player::changeRepeat)
        val from = player.loopFrom; val to = player.loopTo
        Line("Repeat a part (A–B)", when { from == null -> "Off"; to == null -> "From ${clock(from)}: select at the end"; else -> "${clock(from)} – ${clock(to)}" }, player::loop)
        Line("One picture further", "E", player::nextFrame)
    }
    Line("Sleep timer", player.sleepAt?.let { "In ${((it - System.currentTimeMillis()) / 60_000 + 1).coerceAtLeast(1)} min" } ?: "Off") { open(Panel.SLEEP) }
    Line("Information") { open(Panel.INFO) }
    Line("Keyboard and mouse", "F1") { open(Panel.KEYS) }
}

@Composable
internal fun ChaptersPanel(player: Player) = Page {
    val now by player.engine.playback.collectAsState()
    val here = now.chapters.indexOfLast { it.at <= now.position + 500 }
    now.chapters.forEachIndexed { at, chapter -> Option("${clock(chapter.at)}   ${chapter.name}", at == here) { player.goTo(chapter) } }
}

@Composable
internal fun SleepPanel(player: Player) = Page {
    Label(player.sleepAt?.let { "Pauses at ${time(it)}." } ?: "Pauses what plays after:", Modifier.padding(bottom = 6.dp), color = Colors.Muted)
    listOf(0, 15, 30, 45, 60, 90, 120).forEach { minutes -> Option(if (minutes == 0) "Off" else "$minutes minutes", minutes == 0 && player.sleepAt == null) { player.sleep(minutes) } }
}

private val BANDS = listOf("Overall", "60 Hz", "170 Hz", "310 Hz", "600 Hz", "1 kHz", "3 kHz", "6 kHz", "12 kHz", "14 kHz", "16 kHz")

@Composable
internal fun EqualizerPanel(player: Player) = Page {
    var presets by remember { mutableStateOf<List<Preset>>(emptyList()) }
    LaunchedEffect(Unit) { player.engine.presets { presets = it } }
    val values = player.effects.equalizer
    fun use(new: List<Float>?) = player.change { it.copy(equalizer = new) }
    Section("By ear")
    BANDS.forEachIndexed { at, name ->
        val value = values?.get(at) ?: 0f
        Adjust(name, value, -20f, 20f, "%+.0f dB".format(value)) { to -> use((values ?: List(11) { 0f }).toMutableList().also { it[at] = to }) }
    }
    Section("Ready-made")
    Option("Off", values == null) { use(null) }
    presets.forEach { preset -> Option(preset.name, values == preset.values) { use(preset.values) } }
}

@Composable
internal fun LookPanel(player: Player) = Page {
    val look = player.look
    fun percent(value: Float) = "${Math.round(value * 100)}%"
    Section("Colours")
    Adjust("Brightness", look.brightness, 0f, 2f, percent(look.brightness)) { player.change(look.copy(brightness = it)) }
    Adjust("Contrast", look.contrast, 0f, 2f, percent(look.contrast)) { player.change(look.copy(contrast = it)) }
    Adjust("Colour", look.colour, 0f, 2f, percent(look.colour)) { player.change(look.copy(colour = it)) }
    Adjust("Dark parts", look.gamma, 0.5f, 1.5f, percent(look.gamma)) { player.change(look.copy(gamma = it)) }
    if (look != Look()) TextButton("As it was made") { player.change(Look()) }
    Section("This title only")
    Line("Turn to the right", if (player.turns == 0) "" else "${player.turns * 90}°") { player.turns = (player.turns + 1) % 4 }
    Option("Mirrored", player.mirrored) { player.mirrored = !player.mirrored }
    Section("Stripes in TV pictures")
    listOf(null to "Take away when needed", true to "Always take away", false to "Leave them").forEach { (value, name) -> Option(name, player.effects.deinterlace == value) { player.change { it.copy(deinterlace = value) } } }
}

@Composable
private fun Adjust(name: String, value: Float, from: Float, to: Float, shown: String, onChange: (Float) -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Label(name, Modifier.width(84.dp), maxLines = 1)
    Bar(((value - from) / (to - from)).coerceIn(0f, 1f), name, Modifier.weight(1f), live = true) { onChange(from + it * (to - from)) }
    Label(shown, Modifier.width(56.dp), 13.sp, Colors.Muted, maxLines = 1)
}

/** How subtitles look, and where the sound comes out. */
@Composable
internal fun TrackLooks(player: Player) {
    val effects = player.effects
    Section("How subtitles look")
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(6.dp)) {
        listOf(70 to "Small", 100 to "Normal", 140 to "Large", 190 to "Huge").forEach { (size, name) -> Choice(name, effects.subtitleSize == size) { player.change { it.copy(subtitleSize = size) } } }
    }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        listOf(0xFFFFFF to "White", 0xFFE14D to "Yellow", 0x7CF29C to "Green", 0x7FD8FF to "Blue").forEach { (colour, name) ->
            Box(Modifier.size(28.dp).background(Color(0xFF000000 or colour.toLong()), CircleShape).border(3.dp, if (effects.subtitleColour == colour) Colors.Accent else Colors.Panel, CircleShape)
                .pressable(CircleShape) { player.change { it.copy(subtitleColour = colour) } }.semantics { contentDescription = "$name subtitles" })
        }
    }
    Option("On a dark box", effects.subtitleBox) { player.change { it.copy(subtitleBox = !it.subtitleBox) } }
    Label("Subtitles that are pictures, as on many discs, always look the same.", Modifier.padding(start = 12.dp), 12.sp, Colors.Muted)
    var devices by remember { mutableStateOf<List<SoundDevice>>(emptyList()) }
    LaunchedEffect(Unit) { player.engine.soundDevices { devices = it } }
    if (devices.size > 1) {
        Section("Where the sound comes out")
        Option("As in Windows", effects.device.isEmpty()) { player.change { it.copy(device = "") } }
        devices.forEach { device -> Option(device.name, effects.device == device.id) { player.change { it.copy(device = device.id) } } }
    }
    Section("Left and right")
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), Arrangement.spacedBy(6.dp)) {
        listOf(1 to "Normal", 2 to "Swapped", 3 to "Left", 4 to "Right").forEach { (mode, name) -> Choice(name, effects.stereo == mode) { player.change { it.copy(stereo = mode) } } }
    }
}

@Composable
private fun Choice(name: String, chosen: Boolean, onClick: () -> Unit) =
    Box(Modifier.background(if (chosen) Colors.AccentSoft else Colors.PanelRaised, CircleShape).pressable(CircleShape, onClick = onClick).height(34.dp).padding(horizontal = 13.dp), Alignment.Center) { Label(name, size = 13.sp, color = if (chosen) Colors.Accent else Color.White, maxLines = 1) }

@Composable
internal fun InfoPanel(player: Player) = Page {
    var rows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    LaunchedEffect(player.item) { player.engine.details { rows = it } }
    (listOf("Title" to player.item?.name.orEmpty()) + rows.orEmpty()).forEach { (name, value) -> Section(name); Label(value, lineHeight = 21.sp) }
}

@Composable
internal fun KeysPanel() = Page { KEYS.forEach { (key, what) -> KeyLine(key, what) } }

@Composable
internal fun KeyLine(key: String, what: String) = Row(Modifier.padding(vertical = 3.dp), Arrangement.spacedBy(12.dp)) { Label(key, Modifier.width(150.dp), color = Colors.Accent); Label(what, color = Colors.Muted) }

/** "90" is minutes, "1:30" minutes and seconds, "1:30:00" with hours; null when it isn't a time. */
internal fun readTime(text: String): Long? {
    val parts = text.trim().split(':', '.', ' ').map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return when (parts.size) { 1 -> parts[0] * 60; 2 -> parts[0] * 60 + parts[1]; 3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]; else -> return null } * 1000
}

@Composable
internal fun JumpPanel(player: Player, close: () -> Unit) = Page {
    var text by remember { mutableStateOf("") }
    val keys = remember { FocusRequester() }
    val length = player.engine.playback.collectAsState().value.length
    val at = readTime(text)?.takeIf { length <= 0 || it < length }
    fun go() { if (at != null) { player.seekTo(at); close() } }
    LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
    Field("Time", text, { text = it }, Modifier.fillMaxWidth().focusRequester(keys), hint = "1:23:45", onEnter = ::go)
    Label("Hours, minutes and seconds, such as 1:23:45, or only minutes, such as 83." + if (length > 0) " This title is ${clock(length)} long." else "", Modifier.padding(vertical = 8.dp), 13.sp, Colors.Muted, lineHeight = 19.sp)
    Button("Go there", primary = true, enabled = at != null, onClick = ::go)
}
