package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Small floating sync control over the playing video (VLC-style):
 *   [ − ]  Subtitles +300 ms  [ + ]  ✕
 * Tap ± = 100 ms, long-press ± = 500 ms, tap the value = reset to 0.
 * Playback keeps running; the pill hides itself after a few idle seconds.
 */
class SubtitleSyncPill(
    private val host: FrameLayout,
    private val currentMs: () -> Long,
    private val adjust: (deltaMs: Long) -> Long? // returns new offset, null = unsupported
) {
    private val ctx = host.context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hide = Runnable { view.animate().alpha(0f).setDuration(180).withEndAction { view.visibility = View.GONE }.start() }
    private val value = label("", 14f).apply { minWidth = dp(150); gravity = Gravity.CENTER }
    private val view: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(0xE6101418.toInt()); cornerRadius = dp(28).toFloat() }
        setPadding(dp(6), dp(4), dp(6), dp(4))
        visibility = View.GONE
        elevation = dp(6).toFloat()
        addView(step("−", -100L, -500L), LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(value.apply { setOnClickListener { change(-currentMs()) } }, LinearLayout.LayoutParams(-2, dp(48)))
        addView(step("+", 100L, 500L), LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(label("✕", 16f).apply { setOnClickListener { hide.run() }; contentDescription = "Close subtitle sync" },
            LinearLayout.LayoutParams(dp(40), dp(48)))
    }

    fun show() {
        if (view.parent == null) host.addView(view, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(96)
        })
        render(currentMs())
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        view.bringToFront()
        bump()
    }

    private fun change(delta: Long) {
        val next = adjust(delta)
        if (next == null) { value.text = "Sync not available"; bump(); return }
        render(next); bump()
    }

    private fun render(ms: Long) {
        value.text = when {
            ms == 0L -> "Subtitles · in sync"
            ms > 0L -> "Subtitles +$ms ms (later)"
            else -> "Subtitles $ms ms (earlier)"
        }
    }

    private fun bump() { mainHandler.removeCallbacks(hide); mainHandler.postDelayed(hide, 5_000L) }

    private fun step(text: String, small: Long, big: Long) = label(text, 24f).apply {
        typeface = Typeface.DEFAULT_BOLD
        contentDescription = if (small < 0) "Subtitles earlier" else "Subtitles later"
        setOnClickListener { change(small) }
        setOnLongClickListener { change(big); true }
    }

    private fun label(text: String, size: Float) = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
}
