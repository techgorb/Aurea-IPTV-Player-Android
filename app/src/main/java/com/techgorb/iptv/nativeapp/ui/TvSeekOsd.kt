package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * TV full screen: a slim bar at the bottom for remote seeking and pause (TiviMate-style), so
 * ⏪ ⏩, Left / Right and Play / Pause act at once without bringing up the player controls.
 */
class TvSeekOsd(private val host: FrameLayout) {
    private val context = host.context
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    private var root: LinearLayout? = null
    private lateinit var label: TextView
    private lateinit var times: TextView
    private lateinit var fill: View
    private lateinit var track: FrameLayout
    private var paused = false
    private val hide = Runnable { if (!paused) root?.visibility = View.GONE }

    private fun ensure(): LinearLayout {
        root?.let { return it }
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(14))
            // See-through: no box over the picture, only a faint shade at the very bottom for
            // the text; the words carry their own shadow.
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x66000000, 0x00000000)).apply { cornerRadius = dp(14).toFloat() }
            isFocusable = false
            visibility = View.GONE
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        label = TextView(context).apply { setTextColor(Color.WHITE); textSize = 15f; typeface = android.graphics.Typeface.DEFAULT_BOLD; setShadowLayer(8f, 0f, 1f, 0xE6000000.toInt()) }
        times = TextView(context).apply { setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.END; setShadowLayer(8f, 0f, 1f, 0xE6000000.toInt()) }
        top.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(times, LinearLayout.LayoutParams(-2, -2))
        bar.addView(top)
        track = FrameLayout(context).apply {
            background = GradientDrawable().apply { setColor(0x55FFFFFF); cornerRadius = dp(2).toFloat() }
        }
        fill = View(context).apply {
            background = GradientDrawable().apply { setColor(MobileUi.ACCENT_STRONG); cornerRadius = dp(2).toFloat() }
        }
        track.addView(fill, FrameLayout.LayoutParams(0, -1))
        bar.addView(track, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(9) })
        host.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            leftMargin = dp(48); rightMargin = dp(48); bottomMargin = dp(32)
        })
        root = bar
        return bar
    }

    /** After a seek: "⏩ +10 s" with the new position on the bar. */
    fun showSeek(deltaMs: Long, positionMs: Long, durationMs: Long) {
        val secs = kotlin.math.abs(deltaMs) / 1000
        val amount = if (secs < 60) "$secs s" else format(secs * 1000)
        show((if (deltaMs < 0) "⏪  −" else "⏩  +") + amount, positionMs, durationMs, keep = false)
    }

    /** Paused stays on screen until playback resumes; playing shows briefly. */
    fun showPlayState(playing: Boolean, positionMs: Long, durationMs: Long) {
        paused = !playing
        show(if (playing) "▶  Playing" else "❚❚  Paused", positionMs, durationMs, keep = !playing)
    }

    fun dismiss() {
        paused = false
        root?.removeCallbacks(hide)
        root?.visibility = View.GONE
    }

    private fun show(text: String, positionMs: Long, durationMs: Long, keep: Boolean) {
        val bar = ensure()
        label.text = text
        val live = durationMs <= 0L
        times.text = if (live) "LIVE" else "${format(positionMs)} / ${format(durationMs)}"
        track.visibility = if (live) View.GONE else View.VISIBLE
        bar.visibility = View.VISIBLE
        bar.bringToFront()
        if (!live) track.post {
            val fraction = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
            fill.layoutParams = (fill.layoutParams as FrameLayout.LayoutParams).apply { width = (track.width * fraction).toInt() }
        }
        bar.removeCallbacks(hide)
        if (!keep) bar.postDelayed(hide, 1_800L)
    }

    private fun format(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(java.util.Locale.ROOT, "%d:%02d", m, s)
    }
}
