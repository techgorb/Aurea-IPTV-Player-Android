package com.techgorb.iptv.desktop.ui

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.DarkDefaultContextMenuRepresentation
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.layout
import com.techgorb.iptv.desktop.player.PlayerView
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.core.AppInfo
import com.techgorb.iptv.nativeapp.data.Kind
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import com.techgorb.iptv.desktop.AureaLogo

private val digits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six)

/** The whole window. Arrow keys move between items, Ctrl+1 to Ctrl+6 open the menu's screens. */
@Composable
fun AureaApp(state: AppState) = CompositionLocalProvider(LocalContextMenuRepresentation provides DarkDefaultContextMenuRepresentation) {
    val focus = LocalFocusManager.current
    val playing = state.player.view == PlayerView.FULL
    var held by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Colors.Background).onFocusChanged { held = it.hasFocus }.onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val digit = digits.indexOf(event.key)
        when {
            event.isCtrlPressed && digit >= 0 -> { state.screen = Screen.entries[digit]; true }
            event.key == Key.Escape && !playing && state.pages.isNotEmpty() -> { state.back(); true }
            event.key == Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
            event.key == Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
            event.key == Key.DirectionLeft -> focus.moveFocus(FocusDirection.Left)
            event.key == Key.DirectionRight -> focus.moveFocus(FocusDirection.Right)
            else -> false
        }
    }) {
        val wide = maxWidth >= 1200.dp
        // Behind the player the lists stay as they were, but nothing of them is drawn.
        Row(Modifier.fillMaxSize().layout { content, limits -> content.measure(limits).let { layout(it.width, it.height) { if (!playing) it.place(0, 0) } } }) {
            SideMenu(state, wide)
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (val screen = state.screen) {
                    Screen.SETTINGS -> SettingsScreen(state)
                    Screen.DOWNLOADS -> DownloadsScreen(state)
                    else -> {
                        val page = state.pages.lastOrNull()
                        Box(Modifier.layout { content, limits -> content.measure(limits).let { layout(it.width, it.height) { if (page == null) it.place(0, 0) } } }) { if (screen == Screen.HOME) HomeScreen(state) else LibraryScreen(state, screen) }
                        // Going back shows a page as it was left.
                        val kept = rememberSaveableStateHolder()
                        // The keyboard belongs to the page, also after the player or a question closes, or the selected button goes away: Esc goes back.
                        val keys = remember { FocusRequester() }
                        LaunchedEffect(page, playing) { if (page != null && !playing) runCatching { keys.requestFocus() } }
                        LaunchedEffect(page, playing, held) { if (page != null && !playing && !held) runCatching { keys.requestFocus() } }
                        if (page != null) Box(Modifier.fillMaxSize().focusRequester(keys).focusable()) { kept.SaveableStateProvider("${state.pages.size}:$page".hashCode()) { when {
                            page is PersonPage -> PersonScreen(state, page)
                            page is TitlePage && page.item.kind == Kind.SERIES -> ShowScreen(state, page.item, page.offline)
                            page is TitlePage -> MovieScreen(state, page.item)
                        } } }
                    }
                }
            }
        }
        if (playing) PlayerScreen(state) else UpdateNote(state)
        ReminderNote(state)
        if (!playing) NoticeNote(state)
    }
    state.form?.let { SourcePanel(state, it) }
    state.deleting?.let { DeleteDownload(state, it) }
    if (!state.disclaimerSeen) Question("Media player only", AppInfo.DISCLAIMER, "I understand", onDismiss = null,
        top = { Image(rememberVectorPainter(AureaLogo), null, Modifier.size(72.dp)) }, onConfirm = state::acceptDisclaimer)
}

@Composable
private fun SideMenu(state: AppState, wide: Boolean) {
    Column(Modifier.width(if (wide) 212.dp else 76.dp).fillMaxHeight().background(Colors.Panel).padding(12.dp), Arrangement.spacedBy(6.dp)) {
        Row(Modifier.padding(start = 8.dp, top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Image(rememberVectorPainter(AureaLogo), null, Modifier.size(36.dp))
            if (wide) Label("Aurea", size = 20.sp, weight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(14.dp))
        Screen.entries.forEach { screen ->
            if (screen == Screen.SETTINGS) Spacer(Modifier.weight(1f))
            val active = screen == state.screen
            val tint = if (active) Colors.Accent else Colors.Muted
            val item = @Composable {
                Row(
                    Modifier.fillMaxWidth().background(if (active) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(12.dp))
                        .pressable { state.screen = screen }.height(46.dp).padding(horizontal = 14.dp)
                        .semantics { contentDescription = if (active) "${screen.label}, selected" else screen.label },
                    Arrangement.spacedBy(if (screen == Screen.DOWNLOADS) 6.dp else 14.dp), Alignment.CenterVertically,
                ) {
                    Icon(screen.icon, tint, 24.dp)
                    if (screen == Screen.DOWNLOADS) Spacer(Modifier.width(2.dp))
                    if (wide) Label(screen.label, if (screen == Screen.DOWNLOADS) Modifier.weight(1f) else Modifier, size = 15.sp, color = if (active) Colors.Text else Colors.Muted,
                        weight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                    if (wide && screen == Screen.DOWNLOADS) DownloadCount(state)
                }
            }
            if (wide) item() else Tooltip(screen.label, content = item)
        }
    }
}
