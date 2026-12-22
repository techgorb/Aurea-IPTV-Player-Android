package com.techgorb.iptv.nativeapp.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.OverScroller
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.MediaEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Channels × time programme grid, drawn on one canvas so thousands of channels cost
 * no more than the dozen rows on screen. Drag and fling both ways; tap a programme or a channel.
 */
class GuideGridView(context: Context) : View(context) {
    class Row(val channel: MediaEntry, val number: Int) {
        /** null while loading, empty when the channel has no guide. */
        @Volatile var programmes: List<EpgProgram>? = null
    }

    var rows: List<Row> = emptyList()
        set(value) { field = value; clamp(); reportVisible(); invalidate() }
    var startMs = 0L
        private set
    var endMs = 0L
        private set
    /** Rows on screen changed (first, last inclusive), to load their guide. */
    var onVisibleRows: ((Int, Int) -> Unit)? = null
    /** A programme cell (or an empty slot: programme null, at [timeMs]) was chosen. */
    var onProgramme: ((Row, EpgProgram?, Long) -> Unit)? = null
    var onChannel: ((Row) -> Unit)? = null
    /** Uid of the channel playing in Live TV, marked in the channel column. */
    var playingUid: String = ""
    /** Set or running recordings (red dot on the programmes they cover). */
    var recordings: List<com.techgorb.iptv.nativeapp.data.LiveTvScheduler.Planned> = emptyList()
        set(value) { field = value; invalidate() }

    private val density = resources.displayMetrics.density
    private fun px(dp: Float) = dp * density
    private val wide = resources.configuration.screenWidthDp >= 600
    private val rowH = px(if (wide) 60f else 56f)
    private val headerH = px(32f)
    // Wide enough for long channel names (and four-digit numbers) on one line on a TV.
    private val labelW = px(if (wide) 260f else 128f)
    private val pxPerMin = px(if (wide) 5f else 4f)
    private val gap = px(2f)

    private var sx = 0f
    private var sy = 0f
    private var lastFirst = -1
    private var lastLast = -1

    private val REC = 0xFFE5484D.toInt()
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val day = SimpleDateFormat("EEE d", Locale.getDefault())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = MobileUi.TEXT; textSize = px(13.5f); typeface = Typeface.DEFAULT_BOLD }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = MobileUi.MUTED; textSize = px(11f) }
    private val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = MobileUi.MUTED; textSize = px(11f); typeface = Typeface.DEFAULT_BOLD }
    private val rect = RectF()
    private val tri = Path()

    private val scroller = OverScroller(context)
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            // Lock to the dominant direction at the start of a drag, like most guide apps.
            if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) sx += dx else sy += dy
            clamp(); reportVisible(); invalidate(); return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val horizontal = kotlin.math.abs(vx) > kotlin.math.abs(vy)
            scroller.fling(sx.toInt(), sy.toInt(), if (horizontal) -vx.toInt() else 0, if (horizontal) 0 else -vy.toInt(),
                0, maxSx().toInt(), 0, maxSy().toInt())
            postInvalidateOnAnimation(); return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean { tap(e.x, e.y); return true }
    })

    init {
        setBackgroundColor(MobileUi.BG)
        setWindow(System.currentTimeMillis())
    }

    /** Half an hour back to a day ahead, starting on the half hour. */
    fun setWindow(now: Long) {
        val half = 30 * 60_000L
        startMs = Math.floorDiv(now, half) * half - half
        endMs = startMs + 26 * 60 * 60_000L
    }

    fun scrollToNow() {
        val x = minToPx(System.currentTimeMillis()) - px(40f)
        sx = x; clamp(); invalidate()
    }

    fun jumpHours(hours: Int) {
        sx += hours * 60 * pxPerMin
        clamp(); invalidate()
    }

    /** The time at the left edge of the programme area. */
    fun leftEdgeMs(): Long = startMs + (sx / pxPerMin * 60_000f).toLong()

    private fun minToPx(ms: Long) = (ms - startMs) / 60_000f * pxPerMin
    private fun maxSx() = (minToPx(endMs) - (width - labelW)).coerceAtLeast(0f)
    private fun maxSy() = (rows.size * rowH - (height - headerH)).coerceAtLeast(0f)
    private fun clamp() { sx = sx.coerceIn(0f, maxSx()); sy = sy.coerceIn(0f, maxSy()) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw == 0) scrollToNow()
        clamp(); reportVisible(force = true)
    }

    private fun reportVisible(force: Boolean = false) {
        if (rows.isEmpty() || height == 0) return
        val first = (sy / rowH).toInt().coerceIn(0, rows.lastIndex)
        val last = ((sy + height - headerH) / rowH).toInt().coerceIn(0, rows.lastIndex)
        if (!force && first == lastFirst && last == lastLast) return
        lastFirst = first; lastLast = last
        onVisibleRows?.invoke(first, last)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            sx = scroller.currX.toFloat(); sy = scroller.currY.toFloat()
            clamp(); reportVisible(); postInvalidateOnAnimation()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    private fun tap(x: Float, y: Float) {
        if (y < headerH) return
        val index = ((y - headerH + sy) / rowH).toInt()
        val row = rows.getOrNull(index) ?: return
        if (x < labelW) { onChannel?.invoke(row); invalidate(); return }
        val time = startMs + ((x - labelW + sx) / pxPerMin * 60_000f).toLong()
        invalidate()
        onProgramme?.invoke(row, programmeAt(row, time), time)
    }

    private fun programmeAt(row: Row, time: Long) = row.programmes?.firstOrNull { time >= it.startMs && time < it.endMs }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val now = System.currentTimeMillis()
        val leftMs = leftEdgeMs()
        val rightMs = leftMs + ((w - labelW) / pxPerMin * 60_000f).toLong()
        val first = (sy / rowH).toInt().coerceAtLeast(0)
        val last = ((sy + h - headerH) / rowH).toInt().coerceAtMost(rows.lastIndex)

        // Programme cells.
        canvas.save()
        canvas.clipRect(labelW, headerH, w, h)
        for (i in first..last) {
            val row = rows[i]
            val top = headerH + i * rowH - sy
            val list = row.programmes
            if (list == null || list.isEmpty()) {
                rect.set(labelW + gap, top + gap, w - gap, top + rowH - gap)
                fill.color = MobileUi.PANEL
                canvas.drawRoundRect(rect, px(10f), px(10f), fill)
                drawText(canvas, if (list == null) "Loading guide…" else row.channel.name + " · no guide information", subPaint,
                    rect.left + px(10f), top + rowH / 2 + px(4f), rect.width() - px(20f))
                continue
            }
            var cursor = startMs
            for (p in list) {
                if (p.endMs <= leftMs - 60_000L || p.startMs >= rightMs + 60_000L) { cursor = maxOf(cursor, p.endMs); continue }
                // Gap before this programme.
                if (p.startMs > cursor) drawGap(canvas, cursor, p.startMs, top)
                drawProgramme(canvas, row, p, top, now)
                cursor = maxOf(cursor, p.endMs)
            }
            if (cursor < rightMs) drawGap(canvas, cursor, minOf(endMs, rightMs + 60_000L), top)
        }
        // Now line.
        val nowX = labelW + minToPx(now) - sx
        if (nowX > labelW && nowX < w) {
            fill.color = MobileUi.ACCENT
            canvas.drawRect(nowX - px(1f), headerH, nowX + px(1f), h, fill)
        }
        canvas.restore()

        // Channel column.
        fill.color = MobileUi.PANEL
        canvas.drawRect(0f, headerH, labelW, h, fill)
        canvas.save()
        canvas.clipRect(0f, headerH, labelW, h)
        for (i in first..last) {
            val row = rows[i]
            val top = headerH + i * rowH - sy
            val playing = row.channel.uid == playingUid
            if (playing) {
                fill.color = if (playing) MobileUi.ACCENT_SOFT else MobileUi.PANEL_ALT
                canvas.drawRect(0f, top, labelW, top + rowH, fill)
            }
            fill.color = MobileUi.STROKE
            canvas.drawRect(0f, top + rowH - px(1f), labelW, top + rowH, fill)
            val numW = maxOf(px(30f), numPaint.measureText(row.number.toString()) + px(10f))
            drawText(canvas, row.number.toString(), numPaint, px(8f), top + rowH / 2 + px(4f), numW - px(4f))
            val nameX = px(8f) + numW
            val nameW = labelW - nameX - px(6f)
            val name = row.channel.name
            val firstLine = TextUtils.ellipsize(name, titlePaint, nameW, TextUtils.TruncateAt.END).toString()
            if (firstLine == name || nameW < px(60f)) {
                drawText(canvas, name, titlePaint, nameX, top + rowH / 2 + px(5f), nameW)
            } else {
                // Two lines for long channel names.
                val cut = titlePaint.breakText(name, true, nameW, null).coerceAtLeast(1)
                val space = name.lastIndexOf(' ', cut).takeIf { it > 0 } ?: cut
                drawText(canvas, name.substring(0, space), titlePaint, nameX, top + rowH / 2 - px(3f), nameW)
                drawText(canvas, name.substring(space).trim(), titlePaint, nameX, top + rowH / 2 + px(14f), nameW)
            }
        }
        canvas.restore()
        fill.color = MobileUi.STROKE
        canvas.drawRect(labelW - px(1f), headerH, labelW, h, fill)

        // Time header.
        fill.color = MobileUi.BG
        canvas.drawRect(0f, 0f, w, headerH, fill)
        drawText(canvas, day.format(Date(maxOf(leftMs, startMs))), numPaint.apply { color = MobileUi.ACCENT }, px(8f), headerH / 2 + px(4f), labelW - px(12f))
        numPaint.color = MobileUi.MUTED
        canvas.save()
        canvas.clipRect(labelW, 0f, w, headerH)
        val half = 30 * 60_000L
        var t = Math.floorDiv(leftMs, half) * half
        while (t < rightMs + half) {
            val x = labelW + minToPx(t) - sx
            fill.color = MobileUi.STROKE
            canvas.drawRect(x, headerH - px(8f), x + px(1f), headerH, fill)
            subPaint.color = MobileUi.MUTED
            canvas.drawText(clock.format(Date(t)), x + px(5f), headerH / 2 + px(4f), subPaint)
            t += half
        }
        if (nowX > labelW && nowX < w) {
            fill.color = MobileUi.ACCENT
            tri.reset()
            tri.moveTo(nowX - px(5f), headerH - px(7f)); tri.lineTo(nowX + px(5f), headerH - px(7f)); tri.lineTo(nowX, headerH); tri.close()
            canvas.drawPath(tri, fill)
        }
        canvas.restore()
        fill.color = MobileUi.STROKE
        canvas.drawRect(0f, headerH - px(1f), w, headerH, fill)
    }

    private fun drawProgramme(canvas: Canvas, row: Row, p: EpgProgram, top: Float, now: Long) {
        val left = labelW + minToPx(maxOf(p.startMs, startMs)) - sx
        val right = labelW + minToPx(minOf(p.endMs, endMs)) - sx
        rect.set(left + gap, top + gap, right - gap, top + rowH - gap)
        if (rect.width() <= 0f) return
        val airing = now >= p.startMs && now < p.endMs
        val past = p.endMs <= now
        fill.color = when { airing -> MobileUi.ACCENT_SOFT; past -> MobileUi.PANEL; else -> MobileUi.PANEL_ALT }
        canvas.drawRoundRect(rect, px(10f), px(10f), fill)
        if (airing) {
            // Progress bar along the bottom of what's on now.
            val frac = ((now - p.startMs).toFloat() / (p.endMs - p.startMs)).coerceIn(0f, 1f)
            fill.color = MobileUi.ACCENT
            canvas.drawRect(rect.left + px(6f), rect.bottom - px(4f), rect.left + px(6f) + (rect.width() - px(12f)) * frac, rect.bottom - px(2f), fill)
        }
        // Keep the title readable when the programme started before the left edge.
        val textLeft = maxOf(rect.left, labelW) + px(8f)
        var textW = rect.right - textLeft - px(6f)
        if (recordings.isNotEmpty() && recordings.any { it.channelUid == row.channel.uid && it.sourceId == row.channel.sourceId &&
                it.startMs < p.endMs - 60_000L && it.endMs > p.startMs + 60_000L }) {
            // Red dot: this programme will be (or is being) recorded.
            fill.color = REC
            val r = px(4.5f)
            canvas.drawCircle(rect.right - px(10f), rect.top + px(10f), r, fill)
            textW -= px(14f)
        }
        if (textW < px(14f)) return
        titlePaint.color = if (past) MobileUi.MUTED else MobileUi.TEXT
        drawText(canvas, p.title, titlePaint, textLeft, top + rowH / 2 - px(1f), textW)
        titlePaint.color = MobileUi.TEXT
        drawText(canvas, "${clock.format(Date(p.startMs))}–${clock.format(Date(p.endMs))}", subPaint, textLeft, top + rowH / 2 + px(15f), textW)
    }

    private fun drawGap(canvas: Canvas, from: Long, to: Long, top: Float) {
        val left = labelW + minToPx(maxOf(from, startMs)) - sx
        val right = labelW + minToPx(minOf(to, endMs)) - sx
        rect.set(left + gap, top + gap, right - gap, top + rowH - gap)
        if (rect.width() <= px(4f)) return
        fill.color = MobileUi.PANEL
        canvas.drawRoundRect(rect, px(10f), px(10f), fill)
        val textLeft = maxOf(rect.left, labelW) + px(8f)
        val textW = rect.right - textLeft - px(6f)
        if (textW > px(30f)) drawText(canvas, "No information", subPaint, textLeft, top + rowH / 2 + px(4f), textW)
    }

    private fun drawText(canvas: Canvas, text: String, paint: TextPaint, x: Float, baseline: Float, maxW: Float) {
        if (maxW <= 0f || text.isEmpty()) return
        val shown = TextUtils.ellipsize(text, paint, maxW, TextUtils.TruncateAt.END)
        canvas.drawText(shown, 0, shown.length, x, baseline, paint)
    }
}
