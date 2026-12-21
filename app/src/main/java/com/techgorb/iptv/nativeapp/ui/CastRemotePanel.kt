package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import com.techgorb.iptv.nativeapp.R

/**
 * Phone remote shown over the video area while casting. Built to fit the short portrait
 * preview (about 200dp) as well as full screen:
 *
 *   [TV  Playing on Living Room ……]          [CC Subtitles] [Sync]
 *              [−10]      ( ▶\uFE0E / ⏸ )      [+10]
 *   0:12 ━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━ 1:45:00
 *   (vol−) ▬▬▬▬▬▬▬ (vol+)                         [■ Stop casting]
 *
 * Every control acts on the Cast session; the phone plays nothing itself.
 */
class CastRemotePanel(
    context: Context,
    private val controller: () -> AureaCastController?,
    private val isLive: () -> Boolean,
    private val onSubtitles: (() -> Unit)? = null,
    private val onSync: (() -> Unit)? = null,
    /** Previous (-1) / next (+1) episode or channel; null hides the buttons. */
    private val onStep: ((Int) -> Unit)? = null,
    private val canStep: () -> Boolean = { onStep != null },
    private val onStop: () -> Unit
) : FrameLayout(context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val title = TextView(context).apply {
        textSize = 13f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private val subtitlesButton = pill(R.drawable.ic_ui_subtitles, "Subtitles", "Subtitles on the TV") { onSubtitles?.invoke() }
    private val syncButton = pill(R.drawable.ic_ui_timer, "Sync", "Subtitle timing") { onSync?.invoke() }
    private val playPause = roundIcon(R.drawable.ic_ui_pause, 56, 30, MobileUi.ACCENT, "Pause") {
        controller()?.togglePlayback(); mainHandler.postDelayed({ tick() }, 300L)
    }
    private val back = roundIcon(R.drawable.ic_ui_rewind10, 46, 26, 0x26FFFFFF, "Back 10 seconds") { seekBy(-10_000L) }
    private val forward = roundIcon(R.drawable.ic_ui_forward10, 46, 26, 0x26FFFFFF, "Forward 10 seconds") { seekBy(10_000L) }
    private val previousItem = roundIcon(R.drawable.ic_ui_prev, 40, 22, 0x26FFFFFF, "Previous") { onStep?.invoke(-1) }
    private val nextItem = roundIcon(R.drawable.ic_ui_next, 40, 22, 0x26FFFFFF, "Next") { onStep?.invoke(1) }
    private val elapsed = timeLabel()
    private val duration = timeLabel()
    private val seek = SeekBar(context).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(MobileUi.ACCENT)
        thumbTintList = ColorStateList.valueOf(MobileUi.ACCENT)
        progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
    }
    private val volumeBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(Color.WHITE)
        progressBackgroundTintList = ColorStateList.valueOf(0x44FFFFFF)
        contentDescription = "TV volume"
    }
    private val seekRow: LinearLayout
    private var dragging = false
    private val ticker = object : Runnable {
        override fun run() { tick(); mainHandler.postDelayed(this, 1000L) }
    }

    init {
        setBackgroundColor(0xF20B0D10.toInt())
        isClickable = true // swallow taps meant for the (stopped) local player
        visibility = View.GONE
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        // Top: where it plays + subtitle controls (always visible, never pushed off-screen).
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_ui_cast); imageTintList = ColorStateList.valueOf(MobileUi.ACCENT)
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
        top.addView(subtitlesButton, LinearLayout.LayoutParams(-2, dp(32)))
        top.addView(syncButton, LinearLayout.LayoutParams(-2, dp(32)).apply { marginStart = dp(6) })
        column.addView(top, LinearLayout.LayoutParams(-1, -2))

        // Middle: transport.
        val controls = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        controls.addView(previousItem, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(14) })
        controls.addView(back)
        controls.addView(playPause, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(22); marginEnd = dp(22) })
        controls.addView(forward)
        controls.addView(nextItem, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(14) })
        column.addView(controls, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4); bottomMargin = dp(4) })

        // Seek bar.
        seekRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        seekRow.addView(elapsed)
        seekRow.addView(seek, LinearLayout.LayoutParams(0, -2, 1f))
        seekRow.addView(duration)
        column.addView(seekRow, LinearLayout.LayoutParams(-1, -2))

        // Bottom: TV volume and stop.
        val bottom = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bottom.addView(roundIcon(R.drawable.ic_ui_volume_down, 34, 18, 0x26FFFFFF, "TV volume down") { changeVolume(-0.05) })
        bottom.addView(volumeBar, LinearLayout.LayoutParams(dp(72), dp(4)).apply { marginStart = dp(8); marginEnd = dp(8) })
        bottom.addView(roundIcon(R.drawable.ic_ui_volume_up, 34, 18, 0x26FFFFFF, "TV volume up") { changeVolume(0.05) })
        bottom.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        bottom.addView(pill(R.drawable.ic_ui_stop, "Stop casting", "Stop casting") { onStop() }, LinearLayout.LayoutParams(-2, dp(34)))
        column.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })

        addView(column, LayoutParams(-1, -1))
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = format(progress * total() / 1000L)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                dragging = false
                controller()?.seekTo((bar?.progress ?: 0) * total() / 1000L)
            }
        })
    }

    fun show() {
        if (visibility != View.VISIBLE) { visibility = View.VISIBLE; bringToFront() }
        mainHandler.removeCallbacks(ticker); mainHandler.post(ticker)
    }

    fun hide() { visibility = View.GONE; mainHandler.removeCallbacks(ticker) }

    override fun onDetachedFromWindow() { mainHandler.removeCallbacks(ticker); super.onDetachedFromWindow() }

    private fun total(): Long = controller()?.durationMs()?.coerceAtLeast(0L) ?: 0L

    private fun seekBy(delta: Long) {
        val c = controller() ?: return
        val target = c.positionMs() + delta
        val d = total()
        c.seekTo(if (d > 0) target.coerceIn(0L, d) else target.coerceAtLeast(0L))
        tick()
    }

    private fun changeVolume(step: Double) {
        controller()?.adjustVolume(step)
        mainHandler.postDelayed({ tick() }, 250L)
    }

    private fun tick() {
        val c = controller() ?: return
        title.text = "Playing on ${c.deviceName()}"
        val playing = c.isPlaying()
        (playPause.getChildAt(0) as? ImageView)?.setImageResource(if (playing) R.drawable.ic_ui_pause else R.drawable.ic_ui_play)
        playPause.contentDescription = if (playing) "Pause" else "Play"
        val live = isLive()
        // Subtitles are for movies and episodes; the buttons stay put otherwise.
        val subtitles = !live && onSubtitles != null
        subtitlesButton.visibility = if (subtitles) View.VISIBLE else View.GONE
        syncButton.visibility = if (subtitles && onSync != null) View.VISIBLE else View.GONE
        val step = onStep != null && canStep()
        previousItem.visibility = if (step) View.VISIBLE else View.GONE
        nextItem.visibility = previousItem.visibility
        previousItem.contentDescription = if (live) "Previous channel" else "Previous episode"
        nextItem.contentDescription = if (live) "Next channel" else "Next episode"
        val d = total()
        val seekable = !live && d > 0
        back.visibility = if (seekable) View.VISIBLE else View.INVISIBLE
        forward.visibility = back.visibility
        seekRow.visibility = if (seekable) View.VISIBLE else View.INVISIBLE
        if (seekable && !dragging) {
            val p = c.positionMs()
            seek.progress = ((p * 1000L) / d).toInt().coerceIn(0, 1000)
            elapsed.text = format(p)
            duration.text = format(d)
        }
        volumeBar.progress = (c.volume() * 100).toInt().coerceIn(0, 100)
    }

    private fun format(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun timeLabel() = TextView(context).apply {
        textSize = 11.5f; setTextColor(0xCCFFFFFF.toInt()); setPadding(dp(2), 0, dp(2), 0)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }

    /** A round icon button of [sizeDp] with an [iconDp] icon on a [fill] circle. */
    private fun roundIcon(icon: Int, sizeDp: Int, iconDp: Int, fill: Int, description: String, action: () -> Unit) =
        FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }
            addView(ImageView(context).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(Color.WHITE)
            }, LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER))
            isClickable = true; isFocusable = true
            contentDescription = description
            foreground = android.util.TypedValue().let { tv ->
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                runCatching { context.getDrawable(tv.resourceId) }.getOrNull()
            }
            setOnClickListener { action() }
        }

    /** A rounded "icon + label" button. */
    private fun pill(icon: Int, label: String, description: String, action: () -> Unit) =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(12), 0)
            background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(16).toFloat() }
            addView(ImageView(context).apply {
                setImageResource(icon); imageTintList = ColorStateList.valueOf(Color.WHITE)
            }, LinearLayout.LayoutParams(dp(16), dp(16)))
            addView(TextView(context).apply {
                text = label; textSize = 12.5f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            isClickable = true; isFocusable = true
            contentDescription = description
            setOnClickListener { action() }
        }
}
