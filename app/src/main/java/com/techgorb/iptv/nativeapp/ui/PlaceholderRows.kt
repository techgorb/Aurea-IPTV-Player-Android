package com.techgorb.iptv.nativeapp.ui

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * Grey placeholder tiles/rows shown while a catalogue page loads, instead of a
 * "Loading…" message. One cheap alpha pulse runs only while visible.
 */
class PlaceholderRows private constructor(context: Context, poster: Boolean, columns: Int) : LinearLayout(context) {
    private var pulse: ObjectAnimator? = null

    init {
        orientation = VERTICAL
        visibility = View.GONE
        val gap = MobileUi.dp(context, 8)
        fun block(radius: Int) = View(context).apply {
            background = GradientDrawable().apply { setColor(MobileUi.PANEL_ALT); cornerRadius = MobileUi.dp(context, radius).toFloat() }
        }
        if (poster) {
            val width = context.resources.displayMetrics.widthPixels - MobileUi.dp(context, 36)
            val tileH = ((width / columns) * 1.5f).toInt()
            repeat(2) {
                val row = LinearLayout(context).apply { orientation = HORIZONTAL }
                repeat(columns) { c ->
                    row.addView(block(14), LayoutParams(0, tileH, 1f).apply { if (c > 0) marginStart = gap })
                }
                addView(row, LayoutParams(-1, -2).apply { topMargin = gap })
            }
        } else {
            repeat(7) {
                val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
                row.addView(block(10), LayoutParams(MobileUi.dp(context, 46), MobileUi.dp(context, 34)))
                val lines = LinearLayout(context).apply { orientation = VERTICAL }
                lines.addView(block(5), LayoutParams(-1, MobileUi.dp(context, 11)).apply { marginEnd = MobileUi.dp(context, 60) })
                lines.addView(block(5), LayoutParams(-1, MobileUi.dp(context, 9)).apply { topMargin = gap; marginEnd = MobileUi.dp(context, 120) })
                row.addView(lines, LayoutParams(0, -2, 1f).apply { marginStart = MobileUi.dp(context, 12) })
                addView(row, LayoutParams(-1, MobileUi.dp(context, 58)))
            }
        }
    }

    fun show() {
        visibility = View.VISIBLE
        if (pulse == null) pulse = ObjectAnimator.ofFloat(this, "alpha", 1f, 0.45f).apply {
            duration = 750; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
        }
        if (pulse?.isStarted != true) pulse?.start()
    }

    fun hide() {
        pulse?.cancel()
        alpha = 1f
        visibility = View.GONE
    }

    override fun onDetachedFromWindow() { pulse?.cancel(); super.onDetachedFromWindow() }

    companion object {
        /** Inserts placeholders right after [anchor] in the same parent. */
        fun after(anchor: View, poster: Boolean, columns: Int = 2): PlaceholderRows {
            val view = PlaceholderRows(anchor.context, poster, columns.coerceIn(2, 6))
            (anchor.parent as? ViewGroup)?.let { p ->
                p.addView(view, p.indexOfChild(anchor) + 1,
                    if (p is LinearLayout) LayoutParams(-1, -2) else ViewGroup.LayoutParams(-1, -2))
            }
            return view
        }
    }
}
