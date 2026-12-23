package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.techgorb.iptv.desktop.data.Download
import com.techgorb.iptv.desktop.data.HiddenEntry
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.delay
import java.awt.event.KeyEvent

private val menuKey = Key(KeyEvent.VK_CONTEXT_MENU)

/** A menu on the right mouse button, the keyboard's menu key and Shift+F10. [content] gets what opens it from a button. */
@Composable
internal fun MenuArea(items: () -> List<ContextMenuItem>, content: @Composable (open: () -> Unit) -> Unit) {
    val menu = remember { ContextMenuState() }
    val open = { menu.status = ContextMenuState.Status.Open(Rect(Offset(24f, 24f), 0f)) }
    ContextMenuArea(items, menu) {
        Box(Modifier.onPreviewKeyEvent {
            val asked = it.key == menuKey || it.key == Key.F10 && it.isShiftPressed
            if (asked && it.type == KeyEventType.KeyDown) open()
            asked
        }) { content(open) }
    }
}

/** What can be done with a title, in the order and words of the Android app. [recent]: it stands in a row of played titles. */
internal fun titleActions(state: AppState, item: MediaEntry, recent: Boolean = false, open: () -> Unit): List<ContextMenuItem> = buildList {
    val memory = state.player.memory
    val live = item.kind == Kind.LIVE
    val episode = item.parentId.isNotBlank()
    fun add(words: String, action: () -> Unit) { add(ContextMenuItem(words, action)) }
    when {
        live -> add("Watch full screen", open)
        item.kind == Kind.SERIES && !episode -> add("Open", open)
        memory.resume(item) > 0 -> { add("Resume") { state.player.play(item) }; add("Play from the beginning") { state.player.play(item, fromStart = true) } }
        else -> add("Play") { state.player.play(item) }
    }
    if (item.kind == Kind.MOVIE && state.pages.none { it is TitlePage && it.item == item }) add("Details") { state.open(TitlePage(item)) }
    if (!episode) add(if (state.isFavourite(item)) "Remove from favourites" else "Add to favourites") { state.toggleFavourite(item) }
    if (!live && !episode) add(if (state.isLater(item)) "Remove from Watch later" else "Add to Watch later") { state.toggleLater(item) }
    if (item.kind == Kind.MOVIE || episode) state.downloads.of(item).let { when (it?.state) {
        null -> add("Download") { state.download(item) }
        Download.State.DONE -> add("Delete download") { state.deleting = it }
        else -> add("Cancel download") { state.removeDownload(it) }
    } }
    if (!live) memory.isWatched(item).let { add(if (it) "Mark as not watched" else "Mark as watched") { state.setWatched(item, !it) } }
    if (recent) add("Remove from Recently played") { state.removeRecent(item) }
    if (!episode) {
        add(if (live) "Hide this channel" else "Hide this title") { state.hide(item) }
        if (item.categoryId.isNotBlank()) add("Hide category · ${item.categoryName.ifBlank { "Current category" }}") { state.hide(HiddenEntry(item.sourceId, item.kind, item.categoryId, item.categoryName.ifBlank { "Category" }, true)) }
    }
}

/** Asks first: a whole category disappears everywhere. */
@Composable
internal fun HideCategory(state: AppState, category: Category, close: () -> Unit) = Question("Hide ${category.name}?",
    "Its titles won't appear in lists, search or Home. You can show it again in Settings › Hidden content.", "Hide", close) {
    state.hide(HiddenEntry(category.sourceId, category.kind, category.id, category.name, true)); close()
}

@Composable
internal fun BoxScope.NoticeNote(state: AppState) {
    val notice = state.notice ?: return
    LaunchedEffect(notice) { delay(if (notice.undo != null) 8_000 else 3_000); if (state.notice === notice) state.notice = null }
    Row(Modifier.align(Alignment.BottomCenter).padding(24.dp).widthIn(max = 560.dp).background(Colors.PanelRaised, RoundedCornerShape(14.dp)).border(1.dp, Colors.Line, RoundedCornerShape(14.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Label(notice.text, Modifier.weight(1f, fill = false), maxLines = 2)
        notice.undo?.let { undo -> TextButton(notice.button) { state.notice = null; undo() } }
    }
}
