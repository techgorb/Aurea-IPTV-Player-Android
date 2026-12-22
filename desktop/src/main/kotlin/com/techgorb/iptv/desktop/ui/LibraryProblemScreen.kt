package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techgorb.iptv.desktop.platform.LibraryProblem

/** Shown instead of the app when the library doesn't open at start. */
@Composable
fun LibraryProblemScreen(problem: LibraryProblem, retry: () -> Unit, startEmpty: () -> Unit, copy: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 620.dp), Arrangement.spacedBy(18.dp), Alignment.CenterHorizontally) {
        Heading("Your library can't be opened")
        Label(problem.message, size = 15.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button("Try again", primary = true, onClick = retry)
            Button(if (copied) "Copied" else "Copy details") { copy(); copied = true }
            if (problem.damaged) Button("Start with an empty library", onClick = startEmpty)
        }
        if (problem.damaged) Label("Starting empty keeps the old library file, but you add your sources again.", size = 13.sp, color = Colors.Muted)
        Label(problem.details, size = 12.sp, color = Colors.Muted)
    }
}
