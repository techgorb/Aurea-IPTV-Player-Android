package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/**
 * YouTube-style phone remote shown over the video area while casting: device name,
 * big −10 / play-pause / +10, a seek bar, TV volume and Stop casting. All controls act
 * on the Cast session; the phone plays nothing itself.
 */
class CastRemotePanel(
    context: Context,
    private val controller: () -> AureaCastController?,
    private val isLive: () -> Boolean,
    private val onSubtitles: (() -> Unit)? = null,
    private val onSync: (() -> Unit)? = null,
    private val onStop: () -> Unit
) : FrameLayout(context) {
    private val handler = Handler(Looper.getMainLooper())
    private val title = text("", 13f, MobileUi.MUTED)
    private val playPause = button("⏸", 30f) { controller()?.togglePlayback(); tick() }
    private val back = button("⟲ 10", 15f) { seekBy(-10_000L) }
    private val forward = button("10 ⟳", 15f) { seekBy(10_000L) }
    private val elapsed = text("0:00", 12f, Color.WHITE)
    private val duration = text("", 12f, MobileUi.MUTED)
    private val seek = SeekBar(context).apply {
        max = 1000
        progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
        thumbTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
    }
    private val seekRow: LinearLayout
    private var dragging = false
    private val ticker = object : Runnable {
        override fun run() { tick(); handler.postDelayed(this, 1000L) }
    }

    init {
        setBackgroundColor(0xF20B0D10.toInt())
        isClickable = true // swallow taps meant for the (stopped) local player
        visibility = View.GONE
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        column.addView(text("📺", 34f, Color.WHITE).apply { gravity = Gravity.CENTER })
        column.addView(title.apply { gravity = Gravity.CENTER })
        val controls = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        controls.addView(back, LinearLayout.LayoutParams(dp(72), dp(56)))
        controls.addView(playPause, LinearLayout.LayoutParams(dp(84), dp(72)).apply { marginStart = dp(16); marginEnd = dp(16) })
        controls.addView(forward, LinearLayout.LayoutParams(dp(72), dp(56)))
        column.addView(controls, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        seekRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        seekRow.addView(elapsed)
        seekRow.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        seekRow.addView(duration)
        column.addView(seekRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); marginStart = dp(18); marginEnd = dp(18) })
        val bottom = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        bottom.addView(button("🔉", 18f) { controller()?.adjustVolume(-0.05) }, LinearLayout.LayoutParams(dp(52), dp(44)))
        bottom.addView(button("🔊", 18f) { controller()?.adjustVolume(0.05) }, LinearLayout.LayoutParams(dp(52), dp(44)).apply { marginStart = dp(6) })
        bottom.addView(button("Stop casting", 13f) { onStop() }.apply {
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(20).toFloat() }
            setPadding(dp(16), 0, dp(16), 0)
        }, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(14) })
        column.addView(bottom, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
        if (onSubtitles != null || onSync != null) {
            // Subtitles on the TV: choose / download, and fix their timing.
            val subs = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            fun pill(label: String, description: String, action: () -> Unit) = button(label, 13f) { action() }.apply {
                background = GradientDrawable().apply { setColor(0x22FFFFFF); cornerRadius = dp(20).toFloat() }
                setPadding(dp(16), 0, dp(16), 0)
                contentDescription = description
            }
            onSubtitles?.let { subs.addView(pill("CC  Subtitles", "Subtitles on the TV", it), LinearLayout.LayoutParams(-2, dp(40))) }
            onSync?.let { subs.addView(pill("⏱  Sync", "Subtitle timing", it), LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(10) }) }
            column.addView(subs, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        }
        addView(column, LayoutParams(-1, -2, Gravity.CENTER))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = format(progress * total() / 1000L)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                dragging = false
                val target = (bar?.progress ?: 0) * total() / 1000L
                controller()?.seekTo(target)
            }
        })
    }

    fun show() {
        if (visibility != View.VISIBLE) { visibility = View.VISIBLE; bringToFront() }
        handler.removeCallbacks(ticker); handler.post(ticker)
    }

    fun hide() { visibility = View.GONE; handler.removeCallbacks(ticker) }

    override fun onDetachedFromWindow() { handler.removeCallbacks(ticker); super.onDetachedFromWindow() }

    private fun total(): Long = controller()?.durationMs()?.coerceAtLeast(0L) ?: 0L

    private fun seekBy(delta: Long) {
        val c = controller() ?: return
        val target = c.positionMs() + delta
        val d = total()
        c.seekTo(if (d > 0) target.coerceIn(0L, d) else target.coerceAtLeast(0L))
        tick()
    }

    private fun tick() {
        val c = controller() ?: return
        title.text = "Playing on ${c.deviceName()}"
        playPause.text = if (c.isPlaying()) "⏸" else "▶"
        val live = isLive()
        val d = total()
        val seekable = !live && d > 0
        back.visibility = if (seekable) View.VISIBLE else View.INVISIBLE
        forward.visibility = back.visibility
        seekRow.visibility = if (seekable) View.VISIBLE else View.GONE
        if (seekable && !dragging) {
            val p = c.positionMs()
            seek.progress = ((p * 1000L) / d).toInt().coerceIn(0, 1000)
            elapsed.text = format(p)
            duration.text = format(d)
        }
    }

    private fun format(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun text(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value; textSize = size; setTextColor(color)
        setPadding(dp(6), dp(2), dp(6), dp(2))
    }

    private fun button(label: String, size: Float, action: () -> Unit) = TextView(context).apply {
        text = label; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        isClickable = true; isFocusable = true
        contentDescription = label
        setOnClickListener { action() }
    }
}
