package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** Brief centred on-screen text (VLC-style), e.g. "Fill" after tapping the aspect icon. */
object PlayerOsd {
    private const val TAG = "aurea_osd"

    fun show(host: FrameLayout, text: String, durationMs: Long = 1_100L) {
        val ctx = host.context
        val view = (host.findViewWithTag<TextView>(TAG)) ?: TextView(ctx).apply {
            tag = TAG
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            val p = (16 * ctx.resources.displayMetrics.density).toInt()
            setPadding(p * 2, p / 2 + 4, p * 2, p / 2 + 4)
            background = GradientDrawable().apply { setColor(0xB3000000.toInt()); cornerRadius = p * 1.5f }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            host.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        view.text = text
        view.announceForAccessibility(text)
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        view.bringToFront()
        view.animate().alpha(0f).setStartDelay(durationMs).setDuration(250).withEndAction { view.visibility = View.GONE }.start()
    }
}
