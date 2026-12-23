package com.techgorb.iptv.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/** The colours of the Android apps (MobileUi). */
object Colors {
    val Background = Color(0xFF0A0D12)
    val Panel = Color(0xFF141920)
    val PanelAlt = Color(0xFF1A2029)
    val PanelRaised = Color(0xFF222A34)
    val Text = Color(0xFFF2F4F7)
    val Muted = Color(0xFFA9B2BD)
    val Accent = Color(0xFFF2B640)
    val AccentSoft = Color(0xFF3A2F17)
    val Success = Color(0xFF87BDA6)
    val Danger = Color(0xFFE09A9A)
    val Line = Color(0xFF26303B)
    val PrimaryButton = Color(0xFFF2B640)
    val PrimaryInk = Color(0xFF16120A)
    val SwitchOn = Color(0xFF2FBF71)
    val Ring = Color.White
}

private val Rounded = RoundedCornerShape(14.dp)

@Composable
fun Label(
    text: String, modifier: Modifier = Modifier, size: TextUnit = 14.sp, color: Color = Colors.Text,
    weight: FontWeight = FontWeight.Normal, maxLines: Int = Int.MAX_VALUE, lineHeight: TextUnit = TextUnit.Unspecified,
) = BasicText(text, modifier, TextStyle(color, size, weight, lineHeight = lineHeight), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Label(text, modifier, 26.sp, weight = FontWeight.SemiBold)

@Composable
fun Icon(icon: ImageVector, tint: Color, size: Dp = 22.dp) =
    Image(rememberVectorPainter(icon), null, Modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Hover shade and hand pointer for the mouse; a light ring for the keyboard. */
fun Modifier.pressable(shape: Shape = Rounded, enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    clip(shape).focusRing(source, shape)
        .background(if (hovered && enabled) Color.White.copy(alpha = 0.07f) else Color.Transparent)
        .clickable(source, null, enabled, role = Role.Button, onClick = onClick)
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
}

private fun Modifier.focusRing(source: MutableInteractionSource, shape: Shape): Modifier = composed {
    val focused by source.collectIsFocusedAsState()
    if (focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard) border(2.dp, Colors.Ring, shape) else this
}

@Composable
fun Button(text: String, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.alpha(if (enabled) 1f else 0.45f)
            .background(if (primary) Colors.PrimaryButton else Colors.PanelRaised, CircleShape)
            .border(1.dp, if (primary) Color.Transparent else Colors.Line, CircleShape)
            .pressable(CircleShape, enabled, onClick).height(42.dp).padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Label(text, color = if (primary) Colors.PrimaryInk else if (danger) Colors.Danger else Colors.Text,
            weight = if (primary) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun IconButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = Colors.Muted, onClick: () -> Unit) =
    Tooltip(name, modifier) {
        Box(Modifier.size(40.dp).alpha(if (enabled) 1f else 0.4f).pressable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = name }, contentAlignment = Alignment.Center) { Icon(icon, tint, 20.dp) }
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tooltip(text: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) = TooltipArea(
    tooltip = {
        Box(Modifier.background(Colors.PanelRaised, RoundedCornerShape(8.dp)).border(1.dp, Colors.Line, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)) { Label(text, size = 12.sp) }
    },
    modifier = modifier, content = content,
)

@Composable
fun Switch(on: Boolean, name: String, onChange: (Boolean) -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(46.dp, 26.dp).clip(CircleShape).background(if (on) Colors.SwitchOn else Color(0xFF3A444E))
            .focusRing(source, CircleShape)
            .toggleable(on, source, null, role = Role.Switch, onValueChange = onChange)
            .pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = name }.padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) { Box(Modifier.size(20.dp).background(if (on) Color.White else Color(0xFF9AA4AE), CircleShape)) }
}

/** One of a few choices, side by side. */
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, enabled: Boolean = true, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Colors.PanelAlt, Rounded).padding(4.dp), Arrangement.spacedBy(4.dp)) {
        options.forEach { (value, name) ->
            val active = value == selected
            Box(Modifier.weight(1f).background(if (active) Colors.AccentSoft else Color.Transparent, RoundedCornerShape(9.dp))
                .pressable(RoundedCornerShape(9.dp), enabled) { onSelect(value) }.height(36.dp)
                .semantics { this.contentDescription = if (active) "$name, selected" else name }, contentAlignment = Alignment.Center) {
                Label(name, size = 13.sp, color = if (active) Colors.Text else Colors.Muted, weight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

@Composable
fun Field(
    name: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String = "", enabled: Boolean = true,
    secret: Boolean = false, onEnter: () -> Unit = {}, trailing: @Composable (RowScope.() -> Unit)? = null,
) {
    var shown by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(modifier, Arrangement.spacedBy(7.dp)) {
        Label(name, size = 13.sp, color = Colors.Muted)
        Row(
            Modifier.fillMaxWidth().height(46.dp).background(Colors.PanelAlt, Rounded)
                .border(if (focused) 1.5.dp else 1.dp, if (focused) Colors.Accent else Colors.Line, Rounded).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value, { onChange(it.replace("\r", "").replace("\n", "")) }, Modifier.weight(1f).semantics { contentDescription = name },
                enabled = enabled, textStyle = TextStyle(Colors.Text, 14.sp), singleLine = true, cursorBrush = SolidColor(Colors.Accent), interactionSource = source,
                keyboardActions = KeyboardActions { onEnter() },
                visualTransformation = if (secret && !shown) PasswordVisualTransformation() else VisualTransformation.None,
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Label(hint, color = Color(0xFF7F8A96), maxLines = 1)
                        inner()
                    }
                },
            )
            if (secret) TextButton(if (shown) "Hide" else "Show") { shown = !shown }
            trailing?.invoke(this)
        }
    }
}

/** Search in a list: no label above it, × or Esc empties it. */
@Composable
fun SearchBox(value: String, modifier: Modifier = Modifier, hint: String = "Search", onChange: (String) -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(modifier.height(40.dp).background(Colors.PanelAlt, CircleShape).border(1.dp, if (focused) Colors.Accent else Colors.Line, CircleShape).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(value, onChange, Modifier.weight(1f).semantics { contentDescription = "Search" }
            .onPreviewKeyEvent { if (it.key == Key.Escape && value.isNotEmpty()) { if (it.type == KeyEventType.KeyDown) onChange(""); true } else false },
            textStyle = TextStyle(Colors.Text, 14.sp), singleLine = true, cursorBrush = SolidColor(Colors.Accent), interactionSource = source,
            decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (value.isEmpty()) Label(hint, color = Color(0xFF7F8A96), maxLines = 1); inner() } })
        if (value.isNotEmpty()) Box(Modifier.size(32.dp).pressable(CircleShape) { onChange("") }.semantics { contentDescription = "Clear search" }, contentAlignment = Alignment.Center) { Icon(Icons.Close, Colors.Muted, 14.dp) }
    }
}

/** One of a few choices in a small menu that opens under the button. */
@Composable
fun <T> Pick(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.background(Colors.PanelAlt, CircleShape).border(1.dp, Colors.Line, CircleShape).pressable(CircleShape) { open = true }.height(40.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Label(options.first { it.first == selected }.second + "  ▾", size = 13.sp, maxLines = 1)
        }
        if (open) Popup(Alignment.TopEnd, IntOffset(0, with(LocalDensity.current) { 46.dp.roundToPx() }), { open = false }, PopupProperties(focusable = true)) {
            Column(Modifier.width(180.dp).heightIn(max = 340.dp).background(Colors.PanelRaised, Rounded).border(1.dp, Colors.Line, Rounded).verticalScroll(rememberScrollState()).padding(6.dp)) {
                options.forEach { (value, name) ->
                    Box(Modifier.fillMaxWidth().pressable(RoundedCornerShape(9.dp)) { open = false; onSelect(value) }.height(38.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
                        Label(name, color = if (value == selected) Colors.Accent else Colors.Text, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun TextButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Box(Modifier.pressable(RoundedCornerShape(9.dp), enabled, onClick).height(36.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Label(text, size = 13.sp, color = Colors.Accent, weight = FontWeight.Medium, maxLines = 1)
    }

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.background(Colors.Panel, RoundedCornerShape(16.dp)).border(1.dp, Colors.Line, RoundedCornerShape(16.dp)).padding(18.dp)) { content() }

/** A short question in the middle of the window. Esc is the same as [onDismiss]; null = it must be answered. */
@Composable
fun Question(title: String, text: String, confirm: String, onDismiss: (() -> Unit)?, danger: Boolean = false, dismiss: String = "Cancel", top: @Composable () -> Unit = {}, onConfirm: () -> Unit) {
    Dialog({ onDismiss?.invoke() }, DialogProperties(dismissOnBackPress = onDismiss != null, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Column(
            Modifier.padding(24.dp).widthIn(max = 540.dp).background(Colors.Panel, RoundedCornerShape(20.dp)).border(1.dp, Colors.Line, RoundedCornerShape(20.dp)).padding(28.dp),
            Arrangement.spacedBy(16.dp),
        ) {
            top()
            Label(title, size = 21.sp, weight = FontWeight.SemiBold)
            Label(text, Modifier.weight(1f, fill = false).heightIn(max = 380.dp).verticalScroll(rememberScrollState()), color = Colors.Muted, lineHeight = 21.sp)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
                if (onDismiss != null) Button(dismiss, onClick = onDismiss)
                Button(confirm, primary = !danger, danger = danger, onClick = onConfirm)
            }
        }
    }
}

/** Menus and forms: a panel on the right side of the window. Closed with × or Esc, never by a stray click. */
@Composable
fun SidePanel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onClose, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.width(480.dp).fillMaxHeight().background(Colors.Panel).padding(start = 28.dp, end = 20.dp, top = 20.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(title, Modifier.weight(1f), 21.sp, weight = FontWeight.SemiBold)
                    IconButton(Icons.Close, "Close", onClick = onClose)
                }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(end = 8.dp, top = 14.dp, bottom = 28.dp)) { content() }
            }
        }
    }
}
