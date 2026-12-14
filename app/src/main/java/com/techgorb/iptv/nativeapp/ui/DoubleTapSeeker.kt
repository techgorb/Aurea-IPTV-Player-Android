package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * YouTube-style double-tap seeking for VOD: double-tap a side to jump 10 s, keep
 * tapping the same side to add 10 s per tap. A bubble shows the running total.
 */
class DoubleTapSeeker(private val surface: View, private val seek: (Long) -> Unit) {
    private var streakUntil = 0L
    private var streakForward = true
    private var streakSeconds = 0
    private var skipNextDown = false
    private var bubble: TextView? = null
    private val hideBubble = Runnable { bubble?.animate()?.alpha(0f)?.setDuration(180)?.start(); streakSeconds = 0 }

    /** Called from GestureDetector.onDoubleTap for a left/right zone on VOD. */
    fun doubleTap(forward: Boolean) {
        skipNextDown = true
        if (SystemClock.uptimeMillis() > streakUntil || forward != streakForward) streakSeconds = 0
        step(forward)
    }

    /** Called from onDown: extra taps during a streak keep seeking immediately. */
    fun onDown(e: MotionEvent) {
        if (skipNextDown) { skipNextDown = false; return }
        if (SystemClock.uptimeMillis() > streakUntil) return
        val forward = when {
            e.x > surface.width * 0.6f -> true
            e.x < surface.width * 0.4f -> false
            else -> return
        }
        if (forward == streakForward) step(forward)
    }

    /** True for a short time after seeking: swallow the single tap so controls don't flicker. */
    fun recentlySeeking(): Boolean = SystemClock.uptimeMillis() < streakUntil + 350L

    private fun step(forward: Boolean) {
        streakForward = forward
        streakSeconds += 10
        streakUntil = SystemClock.uptimeMillis() + 700L
        seek(if (forward) 10_000L else -10_000L)
        showBubble(forward)
    }

    private fun showBubble(forward: Boolean) {
        val host = surface.parent as? ViewGroup ?: return
        val ctx = surface.context
        val view = bubble ?: TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            val p = MobileUi.dp(ctx, 16)
            setPadding(p, p / 2, p, p / 2)
            background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = MobileUi.dp(ctx, 26).toFloat() }
            isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            bubble = this
        }
        if (view.parent == null) host.addView(view, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
        (view.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.gravity = Gravity.CENTER_VERTICAL or if (forward) Gravity.END else Gravity.START
            val m = MobileUi.dp(ctx, 48)
            it.marginStart = m; it.marginEnd = m
            view.layoutParams = it
        }
        view.text = if (forward) "+${streakSeconds}s  »" else "«  −${streakSeconds}s"
        view.animate().cancel()
        view.alpha = 1f
        view.bringToFront()
        view.removeCallbacks(hideBubble)
        view.postDelayed(hideBubble, 800L)
    }
}
