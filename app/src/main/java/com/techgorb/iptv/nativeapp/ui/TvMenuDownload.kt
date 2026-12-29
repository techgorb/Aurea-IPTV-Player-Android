package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.techgorb.iptv.nativeapp.data.OfflineDownloadManager
import com.techgorb.iptv.nativeapp.data.OfflineDownloadProgressStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TV side menu, at the bottom: the download in progress, like a browser's download bubble.
 * A ring with the percentage (always, also in the slim icon strip); with the menu open, the
 * title, speed and time left, and Pause / Resume and Stop.
 *
 * Shown only while there is a download (running, queued or paused). Reads the progress once
 * a second while one runs; nothing at all otherwise.
 */
class TvMenuDownload(private val activity: AppCompatActivity, private val onUpFromButtons: () -> Unit,
                     private val onRight: () -> Unit) {
    private fun dp(v: Int) = MobileUi.dp(activity, v)
    private val ring = Ring(activity)
    private val ringLabel = TextView(activity).apply {
        textSize = 7.5f; setTextColor(MobileUi.TEXT); gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val title = MobileUi.text(activity, "", 11.5f, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val detail = MobileUi.text(activity, "", 9.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private val pauseButton = roundButton("❚❚", "Pause download")
    private val stopButton = roundButton("■", "Stop download")
    private val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    val buttonViews: List<View> get() = listOf(pauseButton, stopButton)

    val view: LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        setPadding(dp(4), dp(10), dp(4), dp(4))
    }

    private var expanded = false
    private var work: WorkInfo? = null
    private var paused = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refreshProgress()
            if (view.isAttachedToWindow && work?.state == WorkInfo.State.RUNNING) handler.postDelayed(this, 1000)
        }
    }

    init {
        val top = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val ringBox = android.widget.FrameLayout(activity)
        ringBox.addView(ring, android.widget.FrameLayout.LayoutParams(-1, -1))
        ringBox.addView(ringLabel, android.widget.FrameLayout.LayoutParams(-1, -1))
        // One line: ring · title and speed · small Pause / Stop beside them.
        top.addView(ringBox, LinearLayout.LayoutParams(dp(28), dp(28)))
        texts.addView(title); texts.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
        top.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) })
        buttons.addView(pauseButton, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(6) })
        buttons.addView(stopButton, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(5) })
        buttons.gravity = Gravity.CENTER_VERTICAL
        top.addView(buttons, LinearLayout.LayoutParams(-2, -2))
        view.addView(top, LinearLayout.LayoutParams(-1, -2))
        pauseButton.setOnClickListener { act(if (paused) Action.RESUME else Action.PAUSE) }
        stopButton.setOnClickListener { act(Action.STOP) }
        val keys = View.OnKeyListener { v, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener code in setOf(KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { onUpFromButtons(); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> true
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (v === stopButton) pauseButton.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (v === pauseButton) stopButton.requestFocus() else if (event.repeatCount == 0) onRight(); true }
                else -> false
            }
        }
        pauseButton.setOnKeyListener(keys); stopButton.setOnKeyListener(keys)

        WorkManager.getInstance(activity.applicationContext)
            .getWorkInfosByTagLiveData(OfflineDownloadManager.TAG_ALL)
            .observe(activity) { infos -> choose(infos.orEmpty()) }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { handler.removeCallbacks(tick); handler.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { handler.removeCallbacks(tick) }
        })
    }

    fun setExpanded(open: Boolean) {
        expanded = open
        texts.visibility = if (open) View.VISIBLE else View.GONE
        buttons.visibility = if (open && work != null) View.VISIBLE else View.GONE
        buttonViews.forEach { it.isFocusable = open && view.visibility == View.VISIBLE }
    }

    /** Down from the last menu option: the download's buttons, when there is one. */
    fun focusButtons(): Boolean = view.visibility == View.VISIBLE && expanded && pauseButton.requestFocus()

    /** After Stop: the title with "Cancelled" stays a few seconds, then the bubble goes. */
    private var holdUntil = 0L
    private var lastInfos: List<WorkInfo> = emptyList()

    private fun choose(infos: List<WorkInfo>) {
        lastInfos = infos
        val now = android.os.SystemClock.uptimeMillis()
        if (now < holdUntil) { handler.postDelayed({ choose(lastInfos) }, holdUntil - now + 50); return }
        val ctx = activity
        fun pausedOf(w: WorkInfo): Boolean {
            val m = OfflineDownloadManager.metadataFor(ctx, w) ?: return false
            return OfflineDownloadManager.isPaused(ctx, m.sourceId, m.kind, m.uid)
        }
        val pick = infos.firstOrNull { it.state == WorkInfo.State.RUNNING }
            ?: infos.firstOrNull { (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED) }
            ?: infos.firstOrNull { it.state == WorkInfo.State.CANCELLED && pausedOf(it) }
        work = pick
        if (pick == null) {
            view.visibility = View.GONE
            buttonViews.forEach { it.isFocusable = false }
            return
        }
        paused = pausedOf(pick)
        view.visibility = View.VISIBLE
        setExpanded(expanded)
        title.text = OfflineDownloadManager.metadataFor(ctx, pick)?.title?.ifBlank { null } ?: "Download"
        pauseButton.text = if (paused) "▶" else "❚❚"
        pauseButton.contentDescription = if (paused) "Resume download" else "Pause download"
        refreshProgress()
        handler.removeCallbacks(tick)
        if (pick.state == WorkInfo.State.RUNNING) handler.postDelayed(tick, 1000)
    }

    private fun refreshProgress() {
        val w = work ?: return
        val m = OfflineDownloadManager.metadataFor(activity, w) ?: return
        val p = OfflineDownloadProgressStore.get(activity, m.sourceId, m.kind, m.uid)
        val percent = when {
            p == null -> 0
            p.percent in 0..100 -> p.percent
            p.totalBytes > 0L -> ((p.downloadedBytes * 100) / p.totalBytes).toInt().coerceIn(0, 100)
            else -> -1
        }
        ring.fraction = if (percent >= 0) percent / 100f else -1f
        ringLabel.text = if (percent >= 0) "$percent%" else "…"
        detail.text = when {
            paused -> "Paused" + if (percent >= 0) " · $percent%" else ""
            w.state != WorkInfo.State.RUNNING -> "Waiting to start"
            else -> listOfNotNull(
                p?.speedBytesPerSecond?.takeIf { it > 0L }?.let { speed(it) },
                p?.etaSeconds?.takeIf { it >= 0L }?.let { eta(it) }
            ).joinToString(" · ").ifBlank {
                p?.downloadedBytes?.takeIf { it > 0L }?.let { "%.0f MB saved".format(it / 1_000_000.0) } ?: "Downloading…"
            }
        }
        view.contentDescription = "Downloading ${title.text}, ${detail.text}"
    }

    private enum class Action { PAUSE, RESUME, STOP }

    private fun act(action: Action) {
        val w = work ?: return
        // Shown at once; WorkManager catches up.
        when (action) {
            Action.PAUSE -> { paused = true; pauseButton.text = "▶"; detail.text = "Paused" }
            Action.RESUME -> { paused = false; pauseButton.text = "❚❚"; detail.text = "Resuming…" }
            Action.STOP -> {
                holdUntil = android.os.SystemClock.uptimeMillis() + 3_000L
                handler.removeCallbacks(tick)
                work = null
                detail.text = "Cancelled"; detail.setTextColor(MobileUi.DANGER)
                ring.fraction = 0f; ringLabel.text = "✕"
                onUpFromButtons()
                buttons.visibility = View.GONE; buttonViews.forEach { it.isFocusable = false }
                handler.postDelayed({ detail.setTextColor(MobileUi.MUTED); choose(lastInfos) }, 3_050L)
            }
        }
        activity.lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    when (action) {
                        Action.PAUSE -> OfflineDownloadManager.pause(activity, w)
                        Action.RESUME -> OfflineDownloadManager.resume(activity, w)
                        Action.STOP -> OfflineDownloadManager.cancel(activity, w)
                    }
                }
            }
        }
    }

    private fun roundButton(glyph: String, description: String) = TextView(activity).apply {
        text = glyph; textSize = 9f; gravity = Gravity.CENTER; setTextColor(MobileUi.TEXT)
        contentDescription = description
        isClickable = true; isFocusable = false
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33FFFFFF) }
    }

    private fun speed(bytesPerSecond: Long): String = when {
        bytesPerSecond >= 1_000_000L -> "%.1f MB/s".format(bytesPerSecond / 1_000_000.0)
        else -> "${(bytesPerSecond / 1000L).coerceAtLeast(1L)} KB/s"
    }

    private fun eta(seconds: Long): String = when {
        seconds < 60 -> "${seconds}s left"
        seconds < 3600 -> "${seconds / 60} min left"
        else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min left"
    }

    /** Thin circular progress, in the app's accent colour. */
    private class Ring(context: Context) : View(context) {
        var fraction = 0f; set(v) { field = v; invalidate() }
        private val d = context.resources.displayMetrics.density
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d; color = 0x33FFFFFF }
        private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 2.2f * d; color = MobileUi.ACCENT; strokeCap = Paint.Cap.ROUND
        }
        private val box = RectF()
        override fun onDraw(canvas: Canvas) {
            val inset = 1.6f * d
            box.set(inset, inset, width - inset, height - inset)
            canvas.drawOval(box, track)
            if (fraction >= 0f) canvas.drawArc(box, -90f, 360f * fraction.coerceIn(0f, 1f), false, arc)
            else canvas.drawArc(box, -90f, 90f, false, arc)
        }
    }
}
