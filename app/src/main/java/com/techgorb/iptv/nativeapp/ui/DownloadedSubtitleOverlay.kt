package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player
import com.techgorb.iptv.nativeapp.data.DownloadedSubtitleParser

/**
 * Renders app-downloaded subtitles over the existing video surface. It does not change
 * the current MediaItem, prepare the player, or alter the playback position, so choosing
 * or downloading a subtitle cannot interrupt the stream.
 */
class DownloadedSubtitleOverlay(
    context: Context,
    parent: FrameLayout,
    private val playerProvider: () -> Player?
) {
    private val appContext = context
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cues: List<DownloadedSubtitleParser.Cue> = emptyList()
    private var active = false
    private var tickerRunning = false
    private var lastRenderedText = ""
    val isActive: Boolean get() = active

    private val label = TextView(context).apply {
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        setTextColor(Color.WHITE)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        maxLines = 4
        maxWidth = (context.resources.displayMetrics.widthPixels - dp(52)).coerceAtLeast(dp(180))
        setLineSpacing(dp(2).toFloat(), 1.0f)
        // default caption style: no solid rectangle behind captions, just a subtle
        // shadow for contrast. User-selected colour/opacity is applied on show().
        setPadding(dp(7), dp(3), dp(7), dp(3))
        setShadowLayer(2.5f, 0f, 1.5f, Color.BLACK)
        isClickable = false
        isFocusable = false
        visibility = View.GONE
        elevation = dp(18).toFloat()
        contentDescription = "Downloaded subtitle"
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!active || !tickerRunning) return
            val currentPlayer = playerProvider()
            if (currentPlayer == null) {
                hide()
                return
            }
            // Activity stop/release can race one already-posted overlay tick. A stale
            // ExoPlayer access must never crash the Activity or interrupt its service.
            val snapshot = runCatching {
                currentPlayer.currentPosition.coerceAtLeast(0L) to currentPlayer.isPlaying
            }.getOrNull() ?: run {
                hide()
                return
            }
            val cue = DownloadedSubtitleParser.cueAt(cues, snapshot.first)
            val nextText = cue?.text.orEmpty()
            if (nextText != lastRenderedText) {
                lastRenderedText = nextText
                label.text = nextText
                label.visibility = if (nextText.isBlank()) View.GONE else View.VISIBLE
                if (nextText.isNotBlank()) label.bringToFront()
            }
            mainHandler.postDelayed(this, if (snapshot.second) 100L else 180L)
        }
    }

    init {
        applyAppearance()
        parent.addView(label, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            // Keep captions close to the bottom edge, clear of the player's centre.
            bottomMargin = dp(28)
        })
    }

    /** Raised above the player controls / episode row while they show, and drawn under them. */
    fun setLift(px: Int) {
        label.translationY = -px.toFloat()
        label.elevation = if (px > 0) 0f else dp(18).toFloat()
    }

    fun refreshAppearance() = applyAppearance()

    private fun applyAppearance() {
        val appearance = SubtitleAppearanceSettings.load(appContext)
        label.textSize = appearance.fontSizeSp
        label.setTextColor(appearance.textColor)
        label.background = GradientDrawable().apply {
            setColor(appearance.backgroundArgb)
            cornerRadius = dp(4).toFloat()
        }
        label.setShadowLayer(2.5f, 0f, 1.5f, Color.BLACK)
    }

    fun show(parsedCues: List<DownloadedSubtitleParser.Cue>): Boolean {
        hide()
        if (parsedCues.isEmpty()) return false
        applyAppearance()
        cues = parsedCues
        active = true
        lastRenderedText = "\u0000"
        label.bringToFront()
        startTicker()
        return true
    }

    /** Stops UI work while the owning Activity is backgrounded, without discarding cues. */
    fun pause() {
        tickerRunning = false
        mainHandler.removeCallbacks(ticker)
        label.visibility = View.GONE
        lastRenderedText = "\u0000"
    }

    /** Restarts caption rendering when the player Activity returns to the foreground. */
    fun resume() {
        if (active) startTicker()
    }

    private fun startTicker() {
        if (!active || tickerRunning) return
        tickerRunning = true
        mainHandler.post(ticker)
    }

    fun hide() {
        active = false
        tickerRunning = false
        mainHandler.removeCallbacks(ticker)
        cues = emptyList()
        lastRenderedText = ""
        label.text = ""
        label.visibility = View.GONE
    }

    fun release() {
        hide()
        (label.parent as? android.view.ViewGroup)?.removeView(label)
    }

    private fun dp(value: Int): Int = (value * appContext.resources.displayMetrics.density + 0.5f).toInt()
}
