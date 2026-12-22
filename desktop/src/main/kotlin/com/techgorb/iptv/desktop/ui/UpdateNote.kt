package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.platform.Updates
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** In the corner of the window: a new version, how far its download is, and the restart. Never over a film. */
@Composable
internal fun UpdateNote(state: AppState) {
    val updates = state.updates ?: return
    val now by updates.state.collectAsState()
    var loading by remember { mutableStateOf<Job?>(null) }
    val (title, text) = when (val it = now) {
        is Updates.State.Found -> "Aurea ${it.release.version} is available" to it.release.notes
        is Updates.State.Downloading -> "Downloading Aurea ${it.release.version}…  ${it.percent}%" to "You can go on using Aurea."
        is Updates.State.Ready -> "Aurea ${it.release.version} is ready" to "Aurea closes for a moment and opens again. Your sources and settings stay."
        is Updates.State.Problem -> if (it.loud) "Update" to it.words else return
        else -> return
    }
    Box(Modifier.fillMaxSize().padding(24.dp), Alignment.BottomEnd) {
        Column(Modifier.width(430.dp).background(Colors.PanelRaised, RoundedCornerShape(16.dp)).border(1.dp, Colors.Line, RoundedCornerShape(16.dp)).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Label(title, size = 17.sp, weight = FontWeight.SemiBold)
            Label(text, Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()), 13.sp, Colors.Muted, lineHeight = 19.sp)
            when (val it = now) {
                is Updates.State.Downloading -> {
                    Box(Modifier.fillMaxWidth().height(4.dp).background(Colors.Line, CircleShape)) { Box(Modifier.fillMaxHeight().fillMaxWidth(it.percent / 100f).background(Colors.Accent, CircleShape)) }
                    TextButton("Cancel") { loading?.cancel() }
                }
                is Updates.State.Found -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) {
                    TextButton("Skip this version") { updates.skip(it.release) }
                    TextButton("Later", onClick = updates::later)
                    if (updates.canInstall) Button("Update", primary = true) { loading = state.scope.launch { updates.download(it.release) } }
                    // In a folder that Aurea can't write, such as Program Files.
                    else Button("Open download page", primary = true) { state.pc.openPage("https://github.com/${Updates.REPO}/releases/tag/${Updates.TAG}${it.release.version}"); updates.later() }
                }
                is Updates.State.Problem -> TextButton("Close", onClick = updates::later)
                is Updates.State.Ready -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) {
                    TextButton("Later", onClick = updates::later)
                    Button("Restart and update", primary = true) { if (updates.startInstall()) state.pc.quit() }
                }
                else -> Unit
            }
        }
    }
}

@Composable
internal fun UpdateSettings(state: AppState) {
    val updates = state.updates ?: return
    val now by updates.state.collectAsState()
    var automatic by remember { mutableStateOf(updates.automatic) }
    Label("Updates", Modifier.padding(top = 8.dp), 19.sp, weight = FontWeight.SemiBold)
    Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Switch(automatic, "Look for updates when Aurea opens") { automatic = it; updates.automatic = it }
        Label("Look for updates when Aurea opens", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Button("Check for updates") { state.scope.launch { updates.check(asked = true) } }
        when (val it = now) {
            Updates.State.Checking -> Label("Checking…", size = 13.sp, color = Colors.Muted)
            Updates.State.Newest -> Label("You have the newest version.", size = 13.sp, color = Colors.Muted)
            is Updates.State.Problem -> if (!it.loud) Label(it.words, Modifier.weight(1f, fill = false), 13.sp, Colors.Danger)
            else -> Unit
        }
    }
}
