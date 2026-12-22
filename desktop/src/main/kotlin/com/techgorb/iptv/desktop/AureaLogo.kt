package com.techgorb.iptv.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The same drawing as the Android launcher icon (ic_launcher_foreground.xml), without its margins. */
val AureaLogo: ImageVector by lazy {
    ImageVector.Builder("Aurea", 72.dp, 72.dp, viewportWidth = 72f, viewportHeight = 72f).apply {
        addGroup(translationX = -18f, translationY = -21f)
        for (line in listOf(
            "M42,38 L35,31 M66,38 L73,31",
            "M33,40 H75 C80.52,40 85,44.48 85,50 V73 C85,78.52 80.52,83 75,83 H33 C27.48,83 23,78.52 23,73 V50 C23,44.48 27.48,40 33,40 Z",
        )) addPath(
            addPathNodes(line), stroke = SolidColor(AureaColors.Accent), strokeLineWidth = 6f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
        addPath(addPathNodes("M45,52 L45,72 L64,62 Z"), fill = SolidColor(AureaColors.Cream))
        clearGroup()
    }.build()
}

object AureaColors {
    val Background = Color(0xFF0B0D10)
    val Accent = Color(0xFF18D6A1)
    val Cream = Color(0xFFF4F0DF)
    val TextMuted = Color(0xFFA7B0BA)
}
