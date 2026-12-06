package com.techgorb.iptv.nativeapp.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Wraps a list row so it can be swiped left to reveal a red "Delete" layer.
 * Past ~35% of the width [onSwiped] runs with a callback that restores the row
 * (e.g. when the user cancels a confirmation). Taps still reach the row.
 */
object SwipeToDelete {
    @SuppressLint("ClickableViewAccessibility")
    fun wrap(context: Context, row: View, label: String = "Delete", onSwiped: (restore: () -> Unit) -> Unit): FrameLayout {
        val frame = FrameLayout(context)
        val behind = TextView(context).apply {
            text = label
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 13f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, 0, MobileUi.dp(context, 22), 0)
            background = GradientDrawable().apply {
                setColor(MobileUi.DANGER)
                cornerRadius = MobileUi.dp(context, 14).toFloat()
            }
            alpha = 0f
        }
        frame.addView(behind, FrameLayout.LayoutParams(-1, -1))
        frame.addView(row, FrameLayout.LayoutParams(-1, -2))
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f; var downY = 0f; var swiping = false
        fun restore() {
            row.animate().translationX(0f).setDuration(160).start()
            behind.animate().alpha(0f).setDuration(160).start()
        }
        row.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; swiping = false; false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!swiping && dx < -slop && abs(dx) > abs(dy) * 1.5f) {
                        swiping = true
                        v.isPressed = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        v.cancelLongPress()
                    }
                    if (swiping) {
                        val x = dx.coerceAtMost(0f)
                        v.translationX = x
                        behind.alpha = (abs(x) / (v.width * 0.35f)).coerceIn(0f, 1f)
                        true
                    } else false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!swiping) return@setOnTouchListener false
                    swiping = false
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    if (e.actionMasked == MotionEvent.ACTION_UP && abs(v.translationX) > v.width * 0.35f) {
                        v.animate().translationX(-v.width.toFloat()).setDuration(150)
                            .withEndAction { onSwiped(::restore) }.start()
                    } else restore()
                    true
                }
                else -> false
            }
        }
        return frame
    }
}
