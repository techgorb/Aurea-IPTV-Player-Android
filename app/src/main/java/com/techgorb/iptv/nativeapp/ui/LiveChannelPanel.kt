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
            open("Channels", "${channels.size} channels · Right for the schedule")
            val schedule = SchedulePane(activity, source) { channel -> onPick(channel, categoryId) }
            var scheduleJob: Job? = null
            var shownUid: String? = null
            fun showSchedule(channel: MediaEntry, number: Int) {
                // The remote came back from the programmes to the same channel: keep what's there.
                schedule.returnTo = activity.currentFocus
                if (shownUid == channel.uid && (schedule.view.parent as? View)?.isAttachedToWindow == true) return
                shownUid = channel.uid
                schedule.setChannel(number, channel)
                if ((schedule.view.parent as? View)?.isAttachedToWindow != true) sheet.showSidePane(schedule.view)
                scheduleJob?.cancel()
                scheduleJob = activity.lifecycleScope.launch {
                    delay(250)   // scrolling quickly: only the name changes
                    val programmes = withContext(Dispatchers.IO) {
                        try {
                            if (source.type == SourceType.STALKER) EpgRepository(db).schedule(source, channel) else db.epg(source.id, channel.id)
                        } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Exception) { emptyList() }
                    }
                    if (shownUid == channel.uid) schedule.setProgrammes(programmes)
                }
            }
            val items = ArrayList<PlayerActionSheet.Item>()
            // Category, like a drop-down: opens the list of categories; choosing one shows its channels.
            items += PlayerActionSheet.Item("Category: $categoryName  ▾", "Choose another category", action = {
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
                    onFocus = { showSchedule(channel, number) }, action = { onPick(channel, categoryId) })
            }
            sheet.addItems(items)
            (channels.firstOrNull { it.uid == currentUid } ?: channels.firstOrNull())?.let { ch ->
                showSchedule(ch, channels.indexOf(ch) + 1)
            }
        }
    }

    /** The schedule box: the channel's programmes from the one on now, each a stop for the remote. */
    private class SchedulePane(private val activity: AppCompatActivity, private val source: Source,
                               private val playChannel: (MediaEntry) -> Unit) {
        private val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        private val day = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
        /** The channel row to go back to with Left. */
        var returnTo: View? = null
        private var channel: MediaEntry? = null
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
        private fun dp(v: Int) = MobileUi.dp(activity, v)
        init {
            view.addView(name)
            view.addView(detailTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            view.addView(detailTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            view.addView(progress, LinearLayout.LayoutParams(dp(180), dp(4)).apply { topMargin = dp(6) })
            view.addView(detailDesc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            view.addView(MobileUi.label(activity, "SCHEDULE"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            view.addView(scroll, LinearLayout.LayoutParams(-1, dp(240)).apply { topMargin = dp(6) })
        }

        fun setChannel(number: Int, entry: MediaEntry) {
            channel = entry
            name.text = "$number   ${entry.name}"
            rows.removeAllViews()
            showDetail(null)
            detailTitle.text = "…"
        }

        private fun showDetail(p: EpgProgram?) {
            val t = System.currentTimeMillis()
            detailTitle.text = p?.title?.ifBlank { null } ?: "No programme information"
            detailTime.text = p?.let {
                val when_ = if (it.startMs <= t && it.endMs > t) "Now · ${((it.endMs - t) / 60_000L).coerceAtLeast(0)} min left"
                    else day.format(Date(it.startMs))
                "${clock.format(Date(it.startMs))} – ${clock.format(Date(it.endMs))}  ·  $when_"
            }.orEmpty()
            if (p != null && p.startMs <= t && p.endMs > t && p.endMs > p.startMs) {
                progress.visibility = View.VISIBLE
                progress.progress = (((t - p.startMs) * 1000L) / (p.endMs - p.startMs)).toInt().coerceIn(0, 1000)
            } else progress.visibility = View.GONE
            detailDesc.text = p?.description.orEmpty()
            detailDesc.visibility = if (detailDesc.text.isNullOrBlank()) View.GONE else View.VISIBLE
        }

        fun setProgrammes(all: List<EpgProgram>) {
            val t = System.currentTimeMillis()
            val list = all.sortedBy { it.startMs }.filter { it.endMs > t }.take(24)
            rows.removeAllViews()
            showDetail(list.firstOrNull { it.startMs <= t })
            if (list.isEmpty()) {
                rows.addView(MobileUi.text(activity, "No schedule for this channel", 12.5f).apply { setTextColor(MobileUi.MUTED) })
                return
            }
            list.forEach { p ->
                val now = p.startMs <= t
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(if (now) 0x33253747 else MobileUi.PANEL_ALT); cornerRadius = dp(10).toFloat()
                    }
                    isFocusable = true; isClickable = true
                    contentDescription = "${clock.format(Date(p.startMs))} ${p.title}" + if (now) ", on now" else ""
                    setOnFocusChangeListener { _, has -> if (has) showDetail(p) }
                    setOnKeyListener { _, code, event ->
                        if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.action == android.view.KeyEvent.ACTION_DOWN) {
                            returnTo?.takeIf { it.isAttachedToWindow }?.requestFocus() ?: return@setOnKeyListener false
                            true
                        } else false
                    }
                    setOnClickListener {
                        val ch = channel ?: return@setOnClickListener
                        if (now || p.startMs <= System.currentTimeMillis()) playChannel(ch)
                        else {
                            LiveTvScheduler.scheduleReminder(activity, source.id, ch, p.title, p.startMs)
                            Toast.makeText(activity, "Reminder set for ${p.title.ifBlank { ch.name }} at ${clock.format(Date(p.startMs))}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                row.addView(MobileUi.text(activity, if (now) "NOW" else clock.format(Date(p.startMs)), 12f, true).apply {
                    setTextColor(if (now) MobileUi.ACCENT else MobileUi.MUTED); maxLines = 1
                }, LinearLayout.LayoutParams(dp(58), -2))
                row.addView(MobileUi.text(activity, p.title.ifBlank { "Programme" }, 13f, now).apply {
                    maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                rows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
        }
    }
}
