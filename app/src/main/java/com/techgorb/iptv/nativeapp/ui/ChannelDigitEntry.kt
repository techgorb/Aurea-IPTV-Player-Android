package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Remote number keys for Live TV: digits show in the top-right corner and the channel
 * is tuned a moment after the last digit (or at once with OK), like a TV set.
 */
class ChannelDigitEntry(private val activity: Activity, private val onNumber: (Int) -> Unit) {
    private var digits = ""
    private var label: TextView? = null
    private val commit = Runnable { finish() }

    /** The digit for a number key (top row or keypad), or null for any other key. */
    fun digitOf(keyCode: Int): Int? = when (keyCode) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
        else -> null
    }

    val active: Boolean get() = digits.isNotEmpty()

    /** Handles a key; true when it was a digit (or OK while digits are shown). */
    fun onKey(keyCode: Int): Boolean {
        val digit = digitOf(keyCode)
        if (digit == null) {
            if (active && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                finish(); return true
            }
            if (active && keyCode == KeyEvent.KEYCODE_BACK) { cancel(); return true }
            return false
        }
        if (digits.isEmpty() && digit == 0) return true   // a leading 0 means nothing
        digits = (digits + digit).takeLast(4)
        show()
        val view = label ?: return true
        view.removeCallbacks(commit)
        view.postDelayed(commit, 1_500L)
        return true
    }

    fun cancel() {
        label?.removeCallbacks(commit)
        digits = ""
        label?.visibility = View.GONE
    }

    private fun finish() {
        val number = digits.toIntOrNull()
        cancel()
        if (number != null && number > 0) onNumber(number)
    }

    private fun show() {
        val view = label ?: TextView(activity).apply {
            setTextColor(Color.WHITE)
            textSize = 34f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad * 2, pad, pad * 2, pad)
            background = GradientDrawable().apply { setColor(0xD90B0D10.toInt()); cornerRadius = pad.toFloat() }
            elevation = pad.toFloat()
            val content = activity.findViewById<FrameLayout>(android.R.id.content)
            val margin = (28 * resources.displayMetrics.density).toInt()
            content?.addView(this, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = margin; rightMargin = margin
                // TV screens with the floating clock in that corner: just below it.
                if (TvFocus.isTv(activity) && activity.javaClass.simpleName !in setOf("MobilePlayerActivity", "VlcFallbackActivity"))
                    topMargin += (40 * resources.displayMetrics.density).toInt()
            })
            label = this
        }
        view.text = digits
        view.visibility = View.VISIBLE
        view.bringToFront()
    }
}
