package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.AureaLogo
import com.techgorb.iptv.desktop.data.SourceForm
import java.text.NumberFormat

/** What you were watching, your own lists, and your library at a glance. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(state: AppState) {
    val sources by state.sources.sources.collectAsState()
    val list = sources ?: return
    if (list.isEmpty()) return Welcome(state)
    val shown = list.filter { it.enabled }
    Column(Modifier.fillMaxSize()) {
    Column(Modifier.padding(start = 32.dp, top = 28.dp, end = 32.dp), Arrangement.spacedBy(12.dp)) {
        SearchBox(state.homeSearch, Modifier.widthIn(max = 900.dp).fillMaxWidth(), "Search movies, series and channels…") { state.homeSearch = it }
        if (state.homeSearch.isBlank() && state.recentSearches.isNotEmpty()) RecentSearches(state)
    }
    if (state.homeSearch.isNotBlank()) Everything(state, shown.map { it.source })
    else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.spacedBy(22.dp)) {
        HomeRows(state, shown.map { it.source.id }, shown.map { it.source.id to it.refreshedAt })
        Heading("Your library")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Screen.entries.forEach { screen ->
                val kind = screen.kind ?: return@forEach
                Column(
                    Modifier.width(230.dp).background(Colors.Panel, RoundedCornerShape(16.dp))
                        .pressable(RoundedCornerShape(16.dp)) { state.screen = screen }.padding(20.dp),
                    Arrangement.spacedBy(10.dp),
                ) {
                    Icon(screen.icon, Colors.Accent, 28.dp)
                    Label(shown.sumOf { it.count(kind) }.let { sum -> (if (shown.any { kind in it.estimated }) "~" else "") + NumberFormat.getIntegerInstance().format(sum) }.let { if (it == "~0") "counting…" else it }, size = 28.sp, weight = FontWeight.SemiBold)
                    Label(if (screen == Screen.LIVE) "Live channels" else screen.label, color = Colors.Muted)
                }
            }
        }
        Label("Sources", Modifier.padding(top = 10.dp), 19.sp, weight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { list.forEach { SourceCard(state, it) } }
        Button("Add source") { state.form = SourceForm() }
    }
    }
}

@Composable
fun Welcome(state: AppState) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Column(Modifier.widthIn(max = 520.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Image(rememberVectorPainter(AureaLogo), null, Modifier.size(112.dp))
        Heading("Welcome to Aurea")
        Label("Add your playlist or provider to start.", size = 15.sp, color = Colors.Muted)
        Button("Add your first source", Modifier.padding(top = 6.dp), primary = true) { state.form = SourceForm() }
    }
}
