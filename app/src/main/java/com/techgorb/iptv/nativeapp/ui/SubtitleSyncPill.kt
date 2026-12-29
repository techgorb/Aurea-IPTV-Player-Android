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
 * Small subtitle timing control at the right edge of the video:
 *   [ + ]
 *   +0.3 s
 *   [ − ]
 *   [ ▶ / ❚❚ ]  12:34
 * + / − (or Up / Down on a remote) = 100 ms, hold = 500 ms, OK on the value = back to 0.
 * It stays until you close it (×, or Back on a remote): checking the timing takes a while.
 * While it's open you can still pause / play (its button, OK on it, or the remote's Play key)
 * and skip back or forward 5 s (Left / Right, or the remote's rewind / fast-forward keys).
 */
class SubtitleSyncPill(
    private val host: FrameLayout,
    private val currentMs: () -> Long,
    private val adjust: (deltaMs: Long) -> Long?, // returns new offset, null = unsupported
    private val playback: Playback? = null
) {
    /** The video, controlled from the panel. */
    interface Playback {
        fun isPlaying(): Boolean
        fun toggle()
        fun seekBy(ms: Long)
        fun positionMs(): Long
    }

    private val ctx = host.context
    private val mainHandler = Handler(Looper.getMainLooper())
    private var before: java.lang.ref.WeakReference<View>? = null
    private val ticker = object : Runnable {
        override fun run() { renderPlayback(); if (isShowing) mainHandler.postDelayed(this, 1000) }
    }
    private val closeButton = label("✕", 13f).apply {
        contentDescription = "Close subtitle timing"
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x26FFFFFF) }
        setOnClickListener { close() }
    }
    private val playButton = label("❚❚", 13f).apply {
        contentDescription = "Pause"
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33F2B640) }
        setOnClickListener { playback?.toggle(); mainHandler.postDelayed({ renderPlayback() }, 150) }
    }
    private val time = label("", 10f).apply { isFocusable = false; isClickable = false; setTextColor(0xB3FFFFFF.toInt()) }
    private val value = label("", 15f).apply {
        minWidth = dp(76); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
        contentDescription = "Subtitle timing. Up: later, Down: earlier, OK: reset"
    }
    private val view: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = GradientDrawable().apply { setColor(0xE6101418.toInt()); cornerRadius = dp(24).toFloat() }
        setPadding(dp(6), dp(8), dp(6), dp(8))
        visibility = View.GONE
        elevation = dp(6).toFloat()
        addView(closeButton, LinearLayout.LayoutParams(dp(30), dp(30)).apply { bottomMargin = dp(4) })
        addView(label("SUBTITLES", 9.5f).apply { isFocusable = false; isClickable = false; setTextColor(0xB3FFFFFF.toInt()) },
            LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(4) })
        addView(step("+", 100L, 500L), LinearLayout.LayoutParams(dp(48), dp(44)))
        addView(value.apply { setOnClickListener { change(-currentMs()) } }, LinearLayout.LayoutParams(-2, dp(44)))
        addView(step("−", -100L, -500L), LinearLayout.LayoutParams(dp(48), dp(44)))
        if (playback != null) {
            addView(playButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { topMargin = dp(8) })
            addView(time, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3) })
        }
    }

    init {
        // Remote: Up / Down change the timing from anywhere in the control, Back closes it.
        val keys = View.OnKeyListener { _, keyCode, event ->
            val down = event.action == android.view.KeyEvent.ACTION_DOWN
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, android.view.KeyEvent.KEYCODE_SPACE -> {
                    if (down && event.repeatCount == 0) { playback?.toggle(); mainHandler.postDelayed({ renderPlayback() }, 150) }
                    playback != null
                }
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND, android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val back = keyCode == android.view.KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT
                    if (down) { playback?.seekBy(if (back) -5_000L else 5_000L); mainHandler.postDelayed({ renderPlayback() }, 150) }
                    true
                }
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN)
                        change(if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP) (if (event.repeatCount > 3) 500L else 100L)
                               else (if (event.repeatCount > 3) -500L else -100L))
                    true
                }
                android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_ESCAPE -> {
                    if (event.action == android.view.KeyEvent.ACTION_UP) close(); true
                }
                else -> false
            }
        }
        for (i in 0 until view.childCount) view.getChildAt(i).setOnKeyListener(keys)
    }

    val isShowing: Boolean get() = view.visibility == View.VISIBLE
    /** Showing and selected: the remote's keys belong to it. */
    val hasFocus: Boolean get() = isShowing && view.hasFocus()

    fun show() {
        if (view.parent == null) host.addView(view, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(24)
        })
        render(currentMs())
        view.animate().cancel()
        view.alpha = 1f
        view.visibility = View.VISIBLE
        view.bringToFront()
        // The remote is on the control at once (it couldn't be reached before).
        if (!value.isFocused) before = host.rootView.findFocus()?.let { java.lang.ref.WeakReference(it) }
        value.post { value.requestFocus() }
        mainHandler.removeCallbacks(ticker); mainHandler.post(ticker)
    }

    fun close() {
        mainHandler.removeCallbacks(ticker)
        if (view.visibility != View.VISIBLE) return
        val hadFocus = view.hasFocus()
        view.animate().alpha(0f).setDuration(160).withEndAction { view.visibility = View.GONE }.start()
        if (hadFocus) before?.get()?.takeIf { it.isAttachedToWindow && it.isShown }?.requestFocus()
        before = null
    }

    private fun change(delta: Long) {
        val next = adjust(delta)
        if (next == null) { value.text = "n/a"; return }
        render(next)
    }

    private fun render(ms: Long) {
        value.text = when {
            ms == 0L -> "0.0 s"
            ms > 0L -> "+" + String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
            else -> String.format(java.util.Locale.US, "%.1f s", ms / 1000.0)
        }
    }

    private fun renderPlayback() {
        val p = playback ?: return
        val playing = runCatching { p.isPlaying() }.getOrDefault(false)
        playButton.text = if (playing) "❚❚" else "▶"
        playButton.contentDescription = if (playing) "Pause" else "Play"
        val s = (runCatching { p.positionMs() }.getOrDefault(0L) / 1000L).coerceAtLeast(0L)
        time.text = if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
            else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }

    private fun step(text: String, small: Long, big: Long) = label(text, 22f).apply {
        typeface = Typeface.DEFAULT_BOLD
        contentDescription = if (small < 0) "Subtitles earlier" else "Subtitles later"
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x26FFFFFF) }
        setOnClickListener { change(small) }
        setOnLongClickListener { change(big); true }
    }

    private fun label(text: String, size: Float) = TextView(ctx).apply {
        this.text = text; textSize = size; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
}
