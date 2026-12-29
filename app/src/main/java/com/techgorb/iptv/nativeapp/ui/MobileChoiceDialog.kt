package com.techgorb.iptv.nativeapp.ui

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView

/** Lightweight AUREA-themed single-choice dialog for settings and picker menus. */
object MobileChoiceDialog {
    fun show(
        context: Context,
        title: String,
        subtitle: String,
        options: List<String>,
        selectedIndex: Int,
        onSelected: (Int) -> Unit
    ) {
        if (options.isEmpty()) return
        val dialog = Dialog(context).also { TvPanels.watch(it) }   // TV: one highlight; back on its row after
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(context, 16), MobileUi.dp(context, 14), MobileUi.dp(context, 16), MobileUi.dp(context, 14))
            background = GradientDrawable().apply {
                setColor(0xF5141920.toInt())
                cornerRadius = MobileUi.dp(context, 20).toFloat()
                setStroke(MobileUi.dp(context, 1), MobileUi.STROKE)
            }
            elevation = MobileUi.dp(context, 22).toFloat()
        }
        val heading = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val titleBlock = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleBlock.addView(MobileUi.text(context, title, 17f, true).apply { setTextColor(MobileUi.TEXT) })
        if (subtitle.isNotBlank()) titleBlock.addView(MobileUi.text(context, subtitle, 11f).apply {
            setTextColor(MobileUi.MUTED); maxLines = 2
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(context, 3) })
        heading.addView(titleBlock, LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(MobileUi.button(context, "×") { dialog.dismiss() }.apply {
            textSize = 21f; setTextColor(MobileUi.TEXT); setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                setColor(MobileUi.PANEL_RAISED); cornerRadius = MobileUi.dp(context, 10).toFloat()
                setStroke(MobileUi.dp(context, 1), MobileUi.STROKE.toInt())
            }
        }, LinearLayout.LayoutParams(MobileUi.dp(context, 36), MobileUi.dp(context, 34)))
        card.addView(heading)
        card.addView(View(context).apply { setBackgroundColor(0x3326303B) },
            LinearLayout.LayoutParams(-1, MobileUi.dp(context, 1)).apply {
                topMargin = MobileUi.dp(context, 12); bottomMargin = MobileUi.dp(context, 8)
            })
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(context, 13), MobileUi.dp(context, 12), MobileUi.dp(context, 12), MobileUi.dp(context, 12))
                background = GradientDrawable().apply {
                    setColor(if (selected) 0x33F2B640 else MobileUi.PANEL_ALT)
                    cornerRadius = MobileUi.dp(context, 12).toFloat()
                    setStroke(MobileUi.dp(context, 1), if (selected) MobileUi.ACCENT else MobileUi.STROKE)
                }
                isClickable = true; isFocusable = true
                setOnClickListener { dialog.dismiss(); onSelected(index) }
            }
            row.addView(MobileUi.text(context, label, 13f, true).apply {
                setTextColor(if (selected) MobileUi.ACCENT else MobileUi.TEXT)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(MobileUi.text(context, if (selected) "✓" else "○", 16f, true).apply {
                setTextColor(if (selected) MobileUi.CYAN else MobileUi.MUTED); gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(MobileUi.dp(context, 26), -2))
            rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (index == 0) MobileUi.dp(context, 2) else MobileUi.dp(context, 7)
            })
        }
        val scroll = ScrollView(context).apply { isFillViewport = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(rows) }
        card.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { weight = 0f })
        dialog.setContentView(card)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.72f)
        }
        dialog.show()
        TvFocus.attachWindow(dialog.window?.decorView)
        dialog.window?.setLayout(
            minOf(MobileUi.dp(context, 420), context.resources.displayMetrics.widthPixels - MobileUi.dp(context, 32)),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        dialog.window?.setGravity(Gravity.CENTER)
        if (TvFocus.isTvContextPublic(context)) {
            // TV: a full-height panel on the right, not a box in the middle.
            card.background = null; card.elevation = 0f
            TvPanels.dock(dialog)
        }
    }
}
