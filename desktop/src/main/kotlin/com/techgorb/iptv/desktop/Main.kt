package com.techgorb.iptv.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.techgorb.iptv.core.AppInfo
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import java.awt.Dimension

fun main() {
    CorePlatform.install(DesktopCorePlatform)
    application { AureaWindow(::exitApplication) }
}

@Composable
private fun AureaWindow(onClose: () -> Unit) {
    val state = rememberWindowState(
        size = DpSize(1280.dp, 760.dp),
        position = WindowPosition(Alignment.Center),
    )
    Window(
        onCloseRequest = onClose,
        state = state,
        title = AppInfo.NAME,
        icon = rememberVectorPainter(AureaLogo),
    ) {
        LaunchedEffect(Unit) { window.minimumSize = Dimension(1024, 640) }
        // The packaged Aurea.exe passes its version in; there is none when run from the code.
        WelcomeScreen(AppInfo.versionLabel(System.getProperty("jpackage.app-version")))
    }
}

@Composable
private fun WelcomeScreen(version: String) {
    Column(
        Modifier.fillMaxSize().background(AureaColors.Background).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(rememberVectorPainter(AureaLogo), contentDescription = null, Modifier.size(120.dp))
        Spacer(Modifier.height(24.dp))
        BasicText("Hello from Aurea", style = TextStyle(Color.White, 34.sp, FontWeight.SemiBold))
        Spacer(Modifier.height(8.dp))
        BasicText("The Windows app is on its way. $version", style = TextStyle(AureaColors.Accent, 16.sp))
        Spacer(Modifier.height(28.dp))
        BasicText(
            AppInfo.DISCLAIMER_SHORT,
            Modifier.widthIn(max = 520.dp),
            style = TextStyle(AureaColors.TextMuted, 14.sp, textAlign = TextAlign.Center),
        )
    }
}
