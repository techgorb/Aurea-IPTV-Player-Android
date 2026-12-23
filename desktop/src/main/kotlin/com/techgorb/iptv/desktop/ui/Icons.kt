package com.techgorb.iptv.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The Android apps' own line icons (ic_nav_*) and a few in the same style. */
object Icons {
    val Home = icon("M3,10.8 L12,3.5 L21,10.8 M5.5,9.5 V20 H18.5 V9.5 M9.5,20 V14 H14.5 V20")
    val Live = icon("M12,3.5 A8.5,8.5 0,1 0,12.01 3.5 M12,8.2 A3.8,3.8 0,1 0,12.01 8.2 M12,12 H12.01")
    val Movies = icon("M4,5.5 H20 V18.5 H4 Z M4,9 H20 M8,5.5 V9 M16,5.5 V9 M10,12 L15,14.5 L10,17 Z")
    val Series = icon("M5,4.5 H19 V8.5 H5 Z M5,10 H19 V14 H5 Z M5,15.5 H19 V19.5 H5 Z M8,6.5 H8.01 M8,12 H8.01 M8,17.5 H8.01")
    val Settings = icon("M12,8.3 A3.7,3.7 0,1 0,12.01 8.3 M12,2.8 V4.3 M12,19.7 V21.2 M21.2,12 H19.7 M4.3,12 H2.8 M18.5,5.5 L17.4,6.6 M6.6,17.4 L5.5,18.5 M18.5,18.5 L17.4,17.4 M6.6,6.6 L5.5,5.5")
    val Close = icon("M6,6 L18,18 M18,6 L6,18")
    val Add = icon("M12,5 V19 M5,12 H19")
    val Refresh = icon("M19.5,12 A7.5,7.5 0,1 1,17.3 6.7 M17.6,3 V7 H13.6")
    val Edit = icon("M4.5,19.5 L5.5,15.5 L16,5 L19,8 L8.5,18.5 Z M13.8,7.2 L16.8,10.2")
    val Delete = icon("M5,7 H19 M9.5,7 V4.5 H14.5 V7 M7,7 L7.8,19.5 H16.2 L17,7 M10.3,10.5 V16 M13.7,10.5 V16")

    val Play = icon("M8,5 L19,12 L8,19 Z")
    val Pause = icon("M8.5,5.5 V18.5 M15.5,5.5 V18.5")
    val Next = icon("M6,5.5 L15,12 L6,18.5 Z M18.5,5.5 V18.5")
    val Previous = icon("M18,5.5 L9,12 L18,18.5 Z M5.5,5.5 V18.5")
    val Back10 = icon("M12,5 A7.5,7.5 0,1 1,4.8 10.4 M12,2 L8.8,5 L12,8")
    val Forward10 = icon("M12,5 A7.5,7.5 0,1 0,19.2 10.4 M12,2 L15.2,5 L12,8")
    val Sound = icon("M4,9.5 H7.5 L12,5.5 V18.5 L7.5,14.5 H4 Z M15.5,9 A4.2,4.2 0,0 1,15.5 15 M18,6.5 A7.8,7.8 0,0 1,18 17.5")
    val Muted = icon("M4,9.5 H7.5 L12,5.5 V18.5 L7.5,14.5 H4 Z M16,9.5 L21,14.5 M21,9.5 L16,14.5")
    val Subtitles = icon("M3.5,5.5 H20.5 V18.5 H3.5 Z M7,12 H11 M14,12 H17 M7,15 H9.5 M12.5,15 H17")
    val Tune = icon("M4,7 H13 M17,7 H20 M15,5 V9 M4,12 H7 M11,12 H20 M9,10 V14 M4,17 H14 M18,17 H20 M16,15 V19")
    val List = icon("M8.5,6 H20 M8.5,12 H20 M8.5,18 H20 M4,6 H4.01 M4,12 H4.01 M4,18 H4.01")
    val FullScreen = icon("M4,9 V4 H9 M15,4 H20 V9 M20,15 V20 H15 M9,20 H4 V15")
    val Window = icon("M9,4 V9 H4 M20,9 H15 V4 M15,20 V15 H20 M4,15 H9 V20")
    val Mini = icon("M20.5,11 V5 H3.5 V19 H10 M13,14 H20.5 V19.5 H13 Z")
    val Camera = icon("M4,7.5 H8 L9.5,5 H14.5 L16,7.5 H20 V19 H4 Z M12,9.8 A3.2,3.2 0,1 0,12.01 9.8")
    val Size = icon("M3.5,5.5 H20.5 V18.5 H3.5 Z M7,11.5 V9 H9.5 M17,12.5 V15 H14.5")
    val Swap = icon("M4,8.5 H19 M15.5,5 L19,8.5 L15.5,12 M20,15.5 H5 M8.5,12 L5,15.5 L8.5,19")
    val Download = icon("M12,4 V15 M7,10.5 L12,15.5 L17,10.5 M5,19.5 H19")
    val Folder = icon("M3.5,6 H9.5 L11.5,8.5 H20.5 V18.5 H3.5 Z")
    val Heart = icon("M12,19.5 C4,14.5 3.5,10.5 3.5,9 A4.3,4.3 0,0 1,12 7.2 A4.3,4.3 0,0 1,20.5 9 C20.5,10.5 20,14.5 12,19.5 Z")
    val Guide = icon("M3.5,5 H20.5 V19 H3.5 Z M3.5,9.5 H20.5 M9,9.5 V19 M9,14.2 H20.5 M14.5,9.5 V14.2")
    val Bell = icon("M6,16.5 V11 A6,6 0,0 1,18 11 V16.5 L19.5,18 H4.5 Z M10.3,20.5 H13.7")
    val Back = icon("M19.5,12 H5 M11,5.5 L4.5,12 L11,18.5")
    val More = icon("M6,12 H6.01 M12,12 H12.01 M18,12 H18.01")
    val Clock = icon("M12,3.8 A8.2,8.2 0,1 0,12.01 3.8 M12,7.5 V12 L15.2,14.2")
    val Forward = icon("M4.5,12 H19 M13,5.5 L19.5,12 L13,18.5")
    val Check = icon("M5,12.5 L10,17.5 L19.5,7")

    private fun icon(path: String) = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(addPathNodes(path), stroke = SolidColor(Color.White), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()
}
