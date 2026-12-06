package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.techgorb.iptv.nativeapp.data.FeaturePreferences

/**
 * "Skip intro" for series episodes.
 *
 * IPTV providers publish no intro markers, so nothing is guessed:
 *  - The button never appears for a series until you have skipped its intro once
 *    yourself (seek forward 20 s – 3 min from somewhere in the first 3 minutes).
 *  - From the next episode on, "Skip intro" appears before that point and jumps
 *    exactly to where you landed. Long-press the button to forget the marker.
 */
class IntroSkipper(private val context: Context, root: FrameLayout) {
    private val button: TextView = TextView(context).apply {
        text = "Skip intro  ›"
        textSize = 14f
        setTextColor(Color.WHITE)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(0xCC1E1E28.toInt())
            setStroke(dp(1), 0x66FFFFFF)
        }
        visibility = View.GONE
        isFocusable = true
    }
    private var lastPosition = -1L
    private var skippedByButton = false
    private var seriesKey = ""
    private var sessionStartedAt = 0L

    init {
        root.addView(button, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(20), dp(96))
        })
    }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density + 0.5f).toInt()
    private fun prefs() = context.getSharedPreferences("aurea_intro_markers_v2", Context.MODE_PRIVATE)

    /** Call from the player's periodic timeline update. */
    fun update(isSeries: Boolean, sourceId: Long, parentId: String, positionMs: Long, durationMs: Long, seek: (Long) -> Unit) {
        val enabled = isSeries && parentId.isNotBlank() && FeaturePreferences.skipIntro(context) && durationMs > 10 * 60_000L
        val key = "$sourceId:$parentId"
        if (key != seriesKey || positionMs < 1_500L && lastPosition > 10_000L) {
            // New series/episode: the player's own jump to a resume point must not be
            // mistaken for the user skipping an intro.
            seriesKey = key; lastPosition = -1L; sessionStartedAt = android.os.SystemClock.elapsedRealtime()
        }
        if (!enabled) { button.visibility = View.GONE; lastPosition = positionMs; return }

        // Learn from an early manual skip forward (20 s .. 4 min jump inside the first 6 min).
        if (lastPosition in 0L until 3 * 60_000L) {
            val jump = positionMs - lastPosition
            val settled = android.os.SystemClock.elapsedRealtime() - sessionStartedAt > 12_000L
            if (settled && lastPosition >= 2_000L && jump in 20_000L..3 * 60_000L && positionMs < 5 * 60_000L && !skippedByButton) {
                prefs().edit().putLong(key, positionMs).apply()
            }
        }
        skippedByButton = false
        lastPosition = positionMs

        val learned = prefs().getLong(key, 0L)
        val show = learned > 0L && positionMs in 3_000L until (learned - 3_000L)
        button.visibility = if (show) View.VISIBLE else View.GONE
        button.setOnClickListener {
            skippedByButton = true
            seek(learned.coerceAtMost(durationMs - 5_000L))
            button.visibility = View.GONE
        }
        button.setOnLongClickListener {
            prefs().edit().remove(key).apply()
            button.visibility = View.GONE
            android.widget.Toast.makeText(context, "Intro marker cleared for this series", android.widget.Toast.LENGTH_SHORT).show()
            true
        }
    }

    fun hide() { button.visibility = View.GONE }
}
