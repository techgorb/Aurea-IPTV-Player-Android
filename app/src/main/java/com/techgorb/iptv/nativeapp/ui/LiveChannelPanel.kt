package com.techgorb.iptv.nativeapp.ui

import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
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
 * Full-screen Live player: the channel list with a category choice at the top, and the
 * selected channel's programmes (now, next) in a second box beside it. Shared by both players.
 * Light on a TV box: details are read only for the channel the remote rests on.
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
            open("Channels", "${channels.size} channels")
            val details = DetailsPane(activity)
            var detailsJob: Job? = null
            fun showDetails(channel: MediaEntry, number: Int) {
                details.setChannel(number, channel.name)
                if ((details.view.parent as? View)?.isAttachedToWindow != true) sheet.showSidePane(details.view)
                detailsJob?.cancel()
                detailsJob = activity.lifecycleScope.launch {
                    delay(250)   // scrolling quickly: only the name changes
                    val (now, next) = runCatching { EpisodeNavigator.nowNext(db, source, channel) }.getOrDefault(null to null)
                    details.setProgrammes(now, next)
                }
            }
            val items = ArrayList<PlayerActionSheet.Item>()
            // Category, like a drop-down: opens the list of categories; choosing one shows its channels.
            items += PlayerActionSheet.Item("Category: $categoryName  ▾", "Choose another category", action = {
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
                    onFocus = { showDetails(channel, number) }, action = { onPick(channel, categoryId) })
            }
            sheet.addItems(items)
            (channels.firstOrNull { it.uid == currentUid } ?: channels.firstOrNull())?.let { ch ->
                showDetails(ch, channels.indexOf(ch) + 1)
            }
        }
    }

    private class DetailsPane(activity: AppCompatActivity) {
        private val clock = DateFormat.getTimeInstance(DateFormat.SHORT)
        val view = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        private val name = MobileUi.text(activity, "", 13f, true).apply { setTextColor(MobileUi.ACCENT); maxLines = 1 }
        private val title = MobileUi.text(activity, "", 19f, true).apply { maxLines = 2 }
        private val time = MobileUi.text(activity, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT_STRONG)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF); visibility = View.INVISIBLE
        }
        private val desc = MobileUi.text(activity, "", 13f).apply { setTextColor(0xFFC4CED8.toInt()); maxLines = 8 }
        private val nextLabel = MobileUi.label(activity, "NEXT")
        private val next = MobileUi.text(activity, "", 13f, true).apply { maxLines = 2 }
        private val nextTime = MobileUi.text(activity, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        init {
            fun dp(v: Int) = MobileUi.dp(activity, v)
            view.addView(name)
            view.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            view.addView(time, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            view.addView(progress, LinearLayout.LayoutParams(dp(180), dp(4)).apply { topMargin = dp(6) })
            view.addView(desc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            view.addView(nextLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            view.addView(next, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            view.addView(nextTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }
        fun setChannel(number: Int, channel: String) {
            name.text = "$number   $channel"
            title.text = "…"; time.text = ""; desc.text = ""; next.text = ""; nextTime.text = ""
            progress.visibility = View.INVISIBLE; nextLabel.visibility = View.GONE
        }
        fun setProgrammes(now: EpgProgram?, after: EpgProgram?) {
            val t = System.currentTimeMillis()
            title.text = now?.title?.ifBlank { null } ?: "No programme information"
            time.text = now?.let { "${clock.format(Date(it.startMs))} – ${clock.format(Date(it.endMs))}  ·  ${((it.endMs - t) / 60_000L).coerceAtLeast(0)} min left" }.orEmpty()
            if (now != null && now.endMs > now.startMs) {
                progress.visibility = View.VISIBLE
                progress.progress = (((t - now.startMs) * 1000L) / (now.endMs - now.startMs)).toInt().coerceIn(0, 1000)
            } else progress.visibility = View.INVISIBLE
            desc.text = now?.description.orEmpty()
            nextLabel.visibility = if (after != null) View.VISIBLE else View.GONE
            next.text = after?.title.orEmpty()
            nextTime.text = after?.let { "${clock.format(Date(it.startMs))} – ${clock.format(Date(it.endMs))}" }.orEmpty()
        }
    }
}
