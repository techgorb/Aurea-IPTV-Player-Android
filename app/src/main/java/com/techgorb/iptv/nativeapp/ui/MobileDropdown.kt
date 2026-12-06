package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

/** Consistent rounded, in-app dropdown used by phone catalogue, Live TV and season controls. */
object MobileDropdown {
    data class Option(
        val title: String,
        val detail: String = "",
        val selected: Boolean = false,
        /** Touch and hold, e.g. a category's hide / parental-lock menu. */
        val onLongPress: (() -> Unit)? = null
    )

    fun show(
        activity: Activity,
        anchor: View,
        title: String,
        options: List<Option>,
        maxWidthDp: Int = 360,
        maxHeightDp: Int = 420,
        showAboveAnchor: Boolean = false,
        onSelected: (Int) -> Unit
    ): PopupWindow? {
        if (options.isEmpty()) return null

        val dp = { value: Int -> MobileUi.dp(activity, value) }
        val shell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(0xF511151A.toInt())
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), 0x5528313A)
            }
        }
        shell.addView(TextView(activity).apply {
            text = title.uppercase(java.util.Locale.ROOT)
            textSize = 10.5f
            letterSpacing = 0.08f
            setTextColor(MobileUi.MUTED)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), dp(4), dp(11), dp(9))
        }, LinearLayout.LayoutParams(-1, -2))

        var popup: PopupWindow? = null
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { index, option ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(10), dp(7))
                background = GradientDrawable().apply {
                    setColor(if (option.selected) 0x33253747 else Color.TRANSPARENT)
                    cornerRadius = dp(10).toFloat()
                }
                isClickable = true
                isFocusable = true
                minimumHeight = dp(if (option.detail.isBlank()) 46 else 58)
                contentDescription = buildString {
                    append(option.title)
                    if (option.detail.isNotBlank()) append(", ").append(option.detail)
                    if (option.selected) append(", selected")
                }
                setOnClickListener {
                    popup?.dismiss()
                    onSelected(index)
                }
                option.onLongPress?.let { action ->
                    setOnLongClickListener { popup?.dismiss(); action(); true }
                }
            }
            val labels = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            labels.addView(TextView(activity).apply {
                text = option.title
                textSize = 14f
                setTextColor(if (option.selected) MobileUi.ACCENT else MobileUi.TEXT)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2))
            if (option.detail.isNotBlank()) labels.addView(TextView(activity).apply {
                text = option.detail
                textSize = 10.5f
                setTextColor(MobileUi.MUTED)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(activity).apply {
                text = if (option.selected) "✓" else "›"
                textSize = if (option.selected) 16f else 20f
                setTextColor(if (option.selected) MobileUi.ACCENT else MobileUi.MUTED)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(26), -1))
            rows.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (index != options.lastIndex) rows.addView(View(activity).apply {
                setBackgroundColor(0x3328313A)
            }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(rows)
        }
        // Constrain the popup to the usable app window, not the full device display.
        // This keeps menus usable in landscape, split-screen and foldable windows.
        val rootView = anchor.rootView
        val rootLocation = IntArray(2)
        rootView.getLocationOnScreen(rootLocation)
        val anchorLocation = IntArray(2)
        anchor.getLocationOnScreen(anchorLocation)
        val viewportLeft = rootLocation[0]
        val viewportTop = rootLocation[1]
        val viewportWidth = rootView.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val viewportHeight = rootView.height.takeIf { it > 0 } ?: activity.resources.displayMetrics.heightPixels
        val spaceBelow = viewportTop + viewportHeight - (anchorLocation[1] + anchor.height) - dp(16)
        val spaceAbove = anchorLocation[1] - viewportTop - dp(16)
        val openAbove = showAboveAnchor || (spaceBelow < dp(180) && spaceAbove > spaceBelow)
        val availablePopupHeight = (if (openAbove) spaceAbove else spaceBelow).coerceAtLeast(dp(1))
        val maxContentHeight = (availablePopupHeight - dp(44)).coerceAtLeast(dp(1))
        val contentHeight = options.sumOf { dp(if (it.detail.isBlank()) 47 else 59) } + dp(22)
        val height = minOf(dp(maxHeightDp), contentHeight, maxContentHeight)
        shell.addView(scroll, LinearLayout.LayoutParams(-1, height))

        // Use the window bounds so the menu cannot extend beyond the physical app viewport.
        val availableWidth = (viewportWidth - dp(32)).coerceAtLeast(dp(1))
        val anchorWidth = anchor.width.takeIf { it > 0 } ?: dp(maxWidthDp)
        val preferredWidth = minOf(dp(maxWidthDp), maxOf(dp(240).coerceAtMost(availableWidth), anchorWidth))
        val width = preferredWidth.coerceAtMost(availableWidth)
        val popupHeight = height + dp(44)
        val minLeft = viewportLeft + dp(16)
        val maxLeft = (viewportLeft + viewportWidth - width - dp(16)).coerceAtLeast(minLeft)
        val clampedLeft = anchorLocation[0].coerceIn(minLeft, maxLeft)
        val xOffset = clampedLeft - anchorLocation[0]
        val yOffset = if (openAbove) -anchor.height - popupHeight - dp(5) else dp(5)
        popup = PopupWindow(shell, width, -2, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            elevation = dp(20).toFloat()
            isOutsideTouchable = true
            showAsDropDown(anchor, xOffset, yOffset)
        }
        TvFocus.attachWindow(shell)
        TvFocus.centredMenu(scroll)
        return popup
    }
}
