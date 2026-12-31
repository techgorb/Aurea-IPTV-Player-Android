package com.techgorb.iptv.nativeapp.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Full-screen Live player: the channel list on the left with a category choice at the top,
 * and the selected channel's schedule in a second box beside it. Right goes from a channel
 * into its programmes, Left comes back; OK on the programme on now plays the channel, OK on
 * a later one sets a reminder. Shared by both players.
 * Light on a TV box: the schedule is read only for the channel the remote rests on.
 */
object LiveChannelPanel {
    fun show(
        activity: AppCompatActivity,
        sheet: PlayerActionSheet,
        open: (title: String, detail: String) -> LinearLayout,
        db: CatalogDatabase,
        source: Source,
        currentUid: String,
        categoryId: String?,
        onPick: (channel: MediaEntry, categoryId: String?) -> Unit
    ) {
        sheet.atStart = true
        open("Channels", "Loading…")
        activity.lifecycleScope.launch {
            val (channels, categories) = withContext(Dispatchers.IO) {
                runCatching {
                    ChannelCustomizations.apply(activity,
                        HiddenContentStore.visible(activity, db.media(source.id, Kind.LIVE, categoryId, null, limit = 400))) to
                        db.categories(source.id, Kind.LIVE).filterNot { HiddenContentStore.isCategoryHidden(activity, source.id, Kind.LIVE, it.id, it.name) }
                }.getOrDefault(emptyList<MediaEntry>() to emptyList())
            }
            if (activity.isFinishing || activity.isDestroyed || !sheet.isShowing) return@launch
            val categoryName = categories.firstOrNull { it.id == categoryId }?.name ?: if (categoryId == null) "All channels" else "This category"
            sheet.atStart = true
            val list = open("Channels", "${channels.size} channels · Right for the schedule")
            // The list goes round: Up on the top row goes to the last channel, Down on the last
            // channel to the top (they used to fall sideways into the schedule).
            fun endRow(first: Boolean): View? = (0 until list.childCount).map { list.getChildAt(it) }
                .filter { it.isFocusable && it.isShown }.let { if (first) it.firstOrNull() else it.lastOrNull() }
            fun goRound(first: Boolean): Boolean { val row = endRow(first) ?: return false; row.requestFocus(); return true }
            val schedule = SchedulePane(activity, source, onClose = { sheet.dismiss() }) { channel -> onPick(channel, categoryId) }
            var scheduleJob: Job? = null
            var shownUid: String? = null
            fun showSchedule(channel: MediaEntry, number: Int) {
                // The remote came back from the programmes to the same channel: keep what's there.
                schedule.returnTo = activity.currentFocus
                if (shownUid == channel.uid && (schedule.view.parent as? View)?.isAttachedToWindow == true) return
                shownUid = channel.uid
                schedule.setChannel(number, channel)
                if ((schedule.view.parent as? View)?.isAttachedToWindow != true) sheet.showSidePane(schedule.view, seeThrough = true)
                scheduleJob?.cancel()
                scheduleJob = activity.lifecycleScope.launch {
                    delay(250)   // scrolling quickly: only the name changes
                    val programmes = withContext(Dispatchers.IO) {
                        try { ProgrammeActions.rows(db, source, channel) }
                        catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Exception) { emptyList() }
                    }
                    if (shownUid == channel.uid) schedule.setProgrammes(programmes)
                }
            }
            val items = ArrayList<PlayerActionSheet.Item>()
            // Category, like a drop-down: opens the list of categories; choosing one shows its channels.
            items += PlayerActionSheet.Item("Category: $categoryName  ▾", "Choose another category",
                onKey = { code -> code == android.view.KeyEvent.KEYCODE_DPAD_UP && channels.isNotEmpty() && goRound(first = false) },
                action = {
                sheet.atStart = true
                open("Categories", "")
                sheet.addItems((listOf<Pair<String?, String>>(null to "All channels") + categories.map { it.id to it.name }).map { (id, name) ->
                    PlayerActionSheet.Item(name, selected = id == categoryId, action = {
                        sheet.dismiss()
                        show(activity, sheet, open, db, source, currentUid, id, onPick)
                    })
                })
            })
            if (channels.isEmpty()) items += PlayerActionSheet.Item("No channels found") { }
            channels.forEachIndexed { index, channel ->
                val number = index + 1
                items += PlayerActionSheet.Item("$number   ${channel.name}", selected = channel.uid == currentUid,
                    onFocus = { showSchedule(channel, number) },
                    // Right: into this channel's programmes, on the one on now.
                    onKey = { code -> (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && schedule.focusNow()) ||
                        (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN && index == channels.lastIndex && goRound(first = true)) },
                    action = { onPick(channel, categoryId) })
            }
            sheet.addItems(items)
            (channels.firstOrNull { it.uid == currentUid } ?: channels.firstOrNull())?.let { ch ->
                showSchedule(ch, channels.indexOf(ch) + 1)
            }
        }
    }

    /**
     * The schedule box: the channel's programmes, past (catch-up when the provider keeps them),
     * now and later, each a stop for the remote. OK: on now plays the channel, a past one plays
     * from the archive, a later one sets a reminder. Hold OK: every option (record, remind,
     * start over, watch). Left goes back to the channel.
     */
    private class SchedulePane(private val activity: AppCompatActivity, private val source: Source,
                               private val onClose: () -> Unit, private val playChannel: (MediaEntry) -> Unit) {
        private val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        private val day = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
        /** The channel row to go back to with Left. */
        var returnTo: View? = null
        private var channel: MediaEntry? = null
        private var nowRow: View? = null
        val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val name = MobileUi.text(activity, "", 13f, true).apply { setTextColor(MobileUi.ACCENT); maxLines = 1 }
        private val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val scroll = android.widget.ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(rows)
        }
        private val detailTitle = MobileUi.text(activity, "", 15f, true).apply { maxLines = 2 }
        private val detailTime = MobileUi.text(activity, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT_STRONG)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF); visibility = View.GONE
        }
        private val detailDesc = MobileUi.text(activity, "", 12.5f).apply { setTextColor(0xFFC4CED8.toInt()); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }
        private val hint = MobileUi.text(activity, "OK: watch / remind  ·  Hold OK: record, catch-up, more", 10.5f).apply { setTextColor(MobileUi.MUTED) }
        private fun dp(v: Int) = MobileUi.dp(activity, v)
        init {
            view.addView(name)
            view.addView(detailTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            view.addView(detailTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            view.addView(progress, LinearLayout.LayoutParams(dp(180), dp(4)).apply { topMargin = dp(6) })
            view.addView(detailDesc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            view.addView(MobileUi.label(activity, "SCHEDULE"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            view.addView(scroll, LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(6) })
            view.addView(hint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        /** Right from the channel: select the programme on now (or the first one). */
        fun focusNow(): Boolean {
            val target = nowRow?.takeIf { it.isAttachedToWindow } ?: (if (rows.childCount > 0) rows.getChildAt(0) else null)
            if (target == null || !target.isFocusable) return false
            target.requestFocus(); return true
        }

        fun setChannel(number: Int, entry: MediaEntry) {
            channel = entry
            name.text = "$number   ${entry.name}"
            rows.removeAllViews(); nowRow = null
            showDetail(null)
            detailTitle.text = "…"
        }

        private fun showDetail(p: ProgrammeActions.Row?) {
            val t = System.currentTimeMillis()
            detailTitle.text = p?.title?.ifBlank { null } ?: "No programme information"
            detailTime.text = p?.let {
                val whenText = when {
                    it.startMs <= t && it.endMs > t -> "Now · ${((it.endMs - t) / 60_000L).coerceAtLeast(0)} min left"
                    it.endMs <= t -> if (ProgrammeActions.canWatchPast(source, it)) "${day.format(Date(it.startMs))} · catch-up available" else day.format(Date(it.startMs))
                    else -> day.format(Date(it.startMs))
                }
                "${clock.format(Date(it.startMs))} – ${clock.format(Date(it.endMs))}  ·  $whenText"
            }.orEmpty()
            if (p != null && p.startMs <= t && p.endMs > t && p.endMs > p.startMs) {
                progress.visibility = View.VISIBLE
                progress.progress = (((t - p.startMs) * 1000L) / (p.endMs - p.startMs)).toInt().coerceIn(0, 1000)
            } else progress.visibility = View.GONE
            detailDesc.text = p?.description.orEmpty()
            detailDesc.visibility = if (detailDesc.text.isNullOrBlank()) View.GONE else View.VISIBLE
        }

        fun setProgrammes(list: List<ProgrammeActions.Row>) {
            val t = System.currentTimeMillis()
            rows.removeAllViews(); nowRow = null
            val current = list.firstOrNull { it.startMs <= t && it.endMs > t }
            showDetail(current ?: list.firstOrNull { it.startMs > t })
            if (list.isEmpty()) {
                rows.addView(MobileUi.text(activity, "No schedule for this channel", 12.5f).apply { setTextColor(MobileUi.MUTED) })
                return
            }
            list.forEach { p ->
                val now = p.startMs <= t && p.endMs > t
                val past = p.endMs <= t
                val catchup = past && ProgrammeActions.canWatchPast(source, p)
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(if (now) 0x44F2B640 else 0x22FFFFFF); cornerRadius = dp(10).toFloat()
                    }
                    alpha = if (past && !catchup) 0.55f else 1f
                    isFocusable = true; isClickable = true; isLongClickable = true
                    contentDescription = "${clock.format(Date(p.startMs))} ${p.title}" + when {
                        now -> ", on now"; catchup -> ", catch-up available"; else -> "" }
                    setOnFocusChangeListener { _, has -> if (has) showDetail(p) }
                    setOnKeyListener { self, code, event ->
                        // Up / Down step through the schedule and stop at its ends, held or not:
                        // never out to the channels or the categories.
                        if (code == android.view.KeyEvent.KEYCODE_DPAD_UP || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) {
                            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                                val i = rows.indexOfChild(self) + if (code == android.view.KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1
                                rows.getChildAt(i)?.takeIf { it.isFocusable }?.let { next ->
                                    next.requestFocus()
                                    val r = android.graphics.Rect(); next.getDrawingRect(r); next.requestRectangleOnScreen(r, true)
                                }
                            }
                            return@setOnKeyListener true
                        }
                        if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.action == android.view.KeyEvent.ACTION_DOWN) {
                            returnTo?.takeIf { it.isAttachedToWindow }?.requestFocus() ?: return@setOnKeyListener false
                            true
                        } else false
                    }
                    setOnClickListener {
                        val ch = channel ?: return@setOnClickListener
                        val tNow = System.currentTimeMillis()
                        when {
                            p.startMs <= tNow && p.endMs > tNow -> playChannel(ch)
                            p.endMs <= tNow -> if (ProgrammeActions.canWatchPast(source, p)) { onClose(); ProgrammeActions.playCatchup(activity, source, ch, p, p.endMs) }
                                else Toast.makeText(activity, "This programme is not in the provider's catch-up archive", Toast.LENGTH_SHORT).show()
                            else -> ProgrammeActions.remind(activity, source, ch, p)
                        }
                    }
                    setOnLongClickListener {
                        val ch = channel ?: return@setOnLongClickListener true
                        ProgrammeActions.showMenu(activity, source, ch, p, watchLive = { playChannel(ch) }, beforePlayback = onClose)
                        true
                    }
                }
                row.addView(MobileUi.text(activity, when { now -> "NOW"; else -> clock.format(Date(p.startMs)) }, 12f, true).apply {
                    setTextColor(if (now) MobileUi.ACCENT else MobileUi.MUTED); maxLines = 1
                }, LinearLayout.LayoutParams(dp(58), -2))
                row.addView(MobileUi.text(activity, (if (catchup) "▶\uFE0E " else "") + p.title.ifBlank { "Programme" }, 13f, now).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                if (now || (nowRow == null && p.startMs > t)) { if (nowRow == null || now) nowRow = row }
            }
            // Show the programme on now near the top, with a little of what came before.
            nowRow?.let { target -> scroll.post { scroll.scrollTo(0, (target.top - dp(48)).coerceAtLeast(0)) } }
        }
    }
}
