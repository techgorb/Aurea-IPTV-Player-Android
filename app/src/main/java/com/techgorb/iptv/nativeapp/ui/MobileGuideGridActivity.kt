package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.ChannelCustomizations
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.EpgRepository
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.LiveBrowsePreferences
import com.techgorb.iptv.nativeapp.data.LiveTvScheduler
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The TV guide grid: every channel of the sources shown in Live TV down the side,
 * the next day across the top. Channels are read from the local index in pages and
 * guide data only for the rows on screen, so it opens instantly on any playlist size.
 */
class MobileGuideGridActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_SOURCES = "guide_source_ids"
        const val EXTRA_PLAYING_UID = "guide_playing_uid"
        const val RESULT_SOURCE = "guide_result_source"
        const val RESULT_CHANNEL = "guide_result_channel"
        const val RESULT_ACTION = "guide_result_action"
        const val ACTION_WATCH = "watch"
        const val ACTION_GUIDE = "guide"
        private const val PAGE = 300

        fun intent(context: Context, sourceIds: List<Long>, playingUid: String) =
            Intent(context, MobileGuideGridActivity::class.java)
                .putExtra(EXTRA_SOURCES, sourceIds.toLongArray())
                .putExtra(EXTRA_PLAYING_UID, playingUid)
    }

    private lateinit var db: CatalogDatabase
    private lateinit var grid: GuideGridView
    private lateinit var status: TextView
    private lateinit var favouritesButton: TextView
    private var sources: List<Source> = emptyList()
    private val repository by lazy { EpgRepository(db) }
    private val network = Semaphore(3)
    private val rows = ArrayList<GuideGridView.Row>()
    private val requested = HashSet<String>()
    private var favouritesOnly = false
    private var sourceIndex = 0
    private var sourceOffset = 0
    private var exhausted = false
    private var loadingChannels = false
    private var generation = 0
    private val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayClock = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        val ids = intent.getLongArrayExtra(EXTRA_SOURCES)?.toSet().orEmpty()
        sources = SourceSelection.enabled(this, db.sources()).filter { ids.isEmpty() || it.id in ids }
        if (sources.isEmpty()) { Toast.makeText(this, "No source selected", Toast.LENGTH_SHORT).show(); finish(); return }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
            fitsSystemWindows = true
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileGuideGridActivity, 8), MobileUi.dp(this@MobileGuideGridActivity, 4), MobileUi.dp(this@MobileGuideGridActivity, 8), MobileUi.dp(this@MobileGuideGridActivity, 4))
        }
        header.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back", paddingDp = 11) { finish() }, LinearLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 42)))
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileGuideGridActivity, 6), 0, 0, 0) }
        heading.addView(MobileUi.text(this, "TV GUIDE", 10.5f, true).apply { setTextColor(MobileUi.ACCENT); letterSpacing = 0.08f })
        status = MobileUi.text(this, "Loading channels…", 12f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 }
        heading.addView(status)
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        fun control(label: String, click: () -> Unit) = MobileUi.button(this, label, click).apply {
            textSize = 13f
            background = MobileUi.card(this@MobileGuideGridActivity, 10)
            isFocusable = true
            setPadding(MobileUi.dp(this@MobileGuideGridActivity, 10), 0, MobileUi.dp(this@MobileGuideGridActivity, 10), 0)
        }
        val lp = { LinearLayout.LayoutParams(-2, MobileUi.dp(this, 36)).apply { marginStart = MobileUi.dp(this@MobileGuideGridActivity, 6) } }
        header.addView(control("‹ 2h") { grid.jumpHours(-2) }, lp())
        header.addView(control("Now") { grid.scrollToNow() }, lp())
        header.addView(control("2h ›") { grid.jumpHours(2) }, lp())
        favouritesButton = control("♡ All") { toggleFavourites() }
        header.addView(favouritesButton, lp())
        root.addView(header, LinearLayout.LayoutParams(-1, -2))
        // TV: the playing channel in a preview window above the grid (TiviMate-style).
        LivePreviewHandoff.player?.takeIf { TvFocus.isTv(this) }?.let { lent ->
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(MobileUi.dp(this@MobileGuideGridActivity, 16), MobileUi.dp(this@MobileGuideGridActivity, 4), MobileUi.dp(this@MobileGuideGridActivity, 16), MobileUi.dp(this@MobileGuideGridActivity, 8))
            }
            val box = android.widget.FrameLayout(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(android.graphics.Color.BLACK); cornerRadius = MobileUi.dp(this@MobileGuideGridActivity, 10).toFloat()
                }
                clipToOutline = true
            }
            val view = (layoutInflater.inflate(com.techgorb.iptv.nativeapp.R.layout.aurea_live_preview_player, box, false) as androidx.media3.ui.PlayerView).apply {
                useController = false
                isFocusable = false
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                player = lent
            }
            box.addView(view, android.widget.FrameLayout.LayoutParams(-1, -1))
            guidePreviewView = view
            top.addView(box, LinearLayout.LayoutParams(MobileUi.dp(this, 256), MobileUi.dp(this, 144)))
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileGuideGridActivity, 18), MobileUi.dp(this@MobileGuideGridActivity, 6), 0, 0) }
            info.addView(MobileUi.text(this, "NOW WATCHING", 10.5f, true).apply { setTextColor(MobileUi.ACCENT); letterSpacing = 0.08f })
            info.addView(MobileUi.text(this, LivePreviewHandoff.title, 20f, true).apply { maxLines = 1 })
            info.addView(MobileUi.text(this, "Choose a channel and press OK to watch it full screen. Back returns to Live TV.", 12.5f).apply {
                setTextColor(MobileUi.MUTED); maxLines = 2
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileGuideGridActivity, 6) })
            top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            root.addView(top, LinearLayout.LayoutParams(-1, -2))
        }

        grid = GuideGridView(this).apply {
            playingUid = intent.getStringExtra(EXTRA_PLAYING_UID).orEmpty()
            onVisibleRows = { first, last -> loadVisible(first, last) }
            onChannel = { row -> finishWith(row.channel, ACTION_WATCH) }
            onProgramme = { row, programme, time -> programmeChosen(row, programme, time) }
        }
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        grid.contentDescription = "TV guide"
        // TV: the remote starts in the programme grid, not on Back.
        if (TvFocus.isTv(this)) {
            grid.isFocusable = true
            grid.post { grid.requestFocus() }
            val openedAt = android.os.SystemClock.uptimeMillis()
            grid.postDelayed({ if (!isFinishing && !grid.hasFocus() && TvFocus.lastUserKeyAt <= openedAt) grid.requestFocus() }, 400)
        }
        reload()
    }

    private var guidePreviewView: androidx.media3.ui.PlayerView? = null

    override fun onResume() {
        super.onResume()
        if (::grid.isInitialized) grid.recordings = LiveTvScheduler.planned(this)
        // Home pressed in the guide, then back: the lent preview plays again.
        if (LivePreviewHandoff.pausedByGuide) LivePreviewHandoff.player?.play()
        LivePreviewHandoff.pausedByGuide = false
        guidePreviewView?.let { if (it.player == null) it.player = LivePreviewHandoff.player }
    }

    override fun onPause() {
        // Let the Live screen take its player back.
        guidePreviewView?.player = null
        super.onPause()
    }

    override fun onStop() {
        // Leaving for another app (not back to Live): no sound behind the TV's home screen.
        if (!isFinishing) LivePreviewHandoff.player?.let { if (it.isPlaying) { it.pause(); LivePreviewHandoff.pausedByGuide = true } }
        super.onStop()
    }

    private fun toggleFavourites() {
        favouritesOnly = !favouritesOnly
        favouritesButton.text = if (favouritesOnly) "♥\uFE0E Favourites" else "♡ All"
        reload()
    }

    private fun reload() {
        generation++
        rows.clear(); requested.clear()
        sourceIndex = 0; sourceOffset = 0; exhausted = false; loadingChannels = false
        grid.rows = emptyList()
        loadMoreChannels()
    }

    /** Next page of channels, in the same order and with the same filters as Live TV. */
    private fun loadMoreChannels() {
        if (loadingChannels || exhausted) return
        loadingChannels = true
        val myGeneration = generation
        lifecycleScope.launch {
            val page = withContext(Dispatchers.IO) {
                val out = ArrayList<MediaEntry>()
                val ctx = this@MobileGuideGridActivity
                val numberedKeys = ChannelCustomizations.numberedKeys(ctx)
                if (rows.isEmpty() && sourceIndex == 0 && sourceOffset == 0 && numberedKeys.isNotEmpty()) {
                    val favourites = if (favouritesOnly) sources.associate { it.id to db.favoriteIds(it.id, Kind.LIVE) } else emptyMap()
                    out += ChannelCustomizations.numberedChannels(ctx, db, sources.map { it.id }.toSet()).filter { item ->
                        val selected = LiveBrowsePreferences.selectedCategoryIds(ctx, item.sourceId)
                        (selected == null || item.categoryId in selected) && (!favouritesOnly || item.uid in favourites[item.sourceId].orEmpty())
                    }
                }
                while (out.size < 60 && sourceIndex < sources.size) {
                    val source = sources[sourceIndex]
                    val raw = db.media(source.id, Kind.LIVE, null, null, onlyFavorites = favouritesOnly, limit = PAGE, offset = sourceOffset)
                    val selected = LiveBrowsePreferences.selectedCategoryIds(this@MobileGuideGridActivity, source.id)
                    out += raw.filter { (selected == null || it.categoryId in selected) && ChannelCustomizations.key(it.sourceId, it.uid) !in numberedKeys }
                    if (raw.size < PAGE) { sourceIndex++; sourceOffset = 0 } else sourceOffset += PAGE
                }
                ChannelCustomizations.apply(ctx, HiddenContentStore.visible(ctx, out))
            }
            if (myGeneration != generation || isFinishing) return@launch
            if (sourceIndex >= sources.size) exhausted = true
            val base = rows.size
            page.forEachIndexed { i, entry ->
                rows += GuideGridView.Row(entry, base + i + 1)
            }
            grid.rows = ArrayList(rows)
            loadingChannels = false
            updateStatus()
            if (rows.isEmpty() && exhausted) {
                status.text = if (favouritesOnly) "No favourite channels yet. Select ♡ on a channel in Live TV." else "No channels. Refresh the source."
            }
        }
    }

    private fun updateStatus() {
        val sourceLabel = if (sources.size == 1) sources.first().name else "${sources.size} sources"
        status.text = "$sourceLabel · ${rows.size}${if (exhausted) "" else "+"} channels"
    }

    /** Guide data for the rows on screen plus a screen's worth around them. */
    private fun loadVisible(first: Int, last: Int) {
        if (!exhausted && last >= rows.size - 20) loadMoreChannels()
        val span = (last - first + 1).coerceAtLeast(8)
        val from = (first - span).coerceAtLeast(0)
        val to = (last + span).coerceAtMost(rows.lastIndex)
        if (from > to) return
        val myGeneration = generation
        val windowStart = grid.startMs
        val windowEnd = grid.endMs
        val sourcesById = sources.associateBy { it.id }
        // Nearest rows first.
        val order = (from..to).sortedBy { if (it in first..last) 0 else 1 }
        for (index in order) {
            val row = rows.getOrNull(index) ?: continue
            val key = "${row.channel.sourceId}:${row.channel.uid}"
            if (row.programmes != null || !requested.add(key)) continue
            val source = sourcesById[row.channel.sourceId] ?: continue
            lifecycleScope.launch {
                val list = try {
                    withContext(Dispatchers.IO) { guideFor(source, row.channel, windowStart, windowEnd) }
                } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
                if (myGeneration != generation) return@launch
                row.programmes = list
                grid.invalidate()
            }
        }
    }

    private suspend fun guideFor(source: Source, channel: MediaEntry, from: Long, to: Long): List<EpgProgram> {
        // Imported XMLTV or provider guides: matched by tvg-id first, then the channel id.
        val ids = listOf(channel.epgId, channel.id).filter { it.isNotBlank() }.distinct()
        for (id in ids) {
            val cached = db.epgWindow(source.id, id, from, to)
            if (cached.isNotEmpty()) return cached
        }
        if (source.type == SourceType.STALKER) {
            // The portal sends a short guide per channel; keep a few requests at a time.
            return network.withPermit { repository.schedule(source, channel) }.filter { it.endMs > from && it.startMs < to }
        }
        return emptyList()
    }

    private fun programmeChosen(row: GuideGridView.Row, programme: EpgProgram?, time: Long) {
        val channel = row.channel
        val now = System.currentTimeMillis()
        if (programme == null) {
            if (time <= now + 60_000L) finishWith(channel, ACTION_WATCH)
            else Toast.makeText(this, "No guide information for this time", Toast.LENGTH_SHORT).show()
            return
        }
        val options = ArrayList<Pair<String, () -> Unit>>()
        val when_ = "${dayClock.format(Date(programme.startMs))}–${clock.format(Date(programme.endMs))}"
        when {
            programme.startMs <= now && programme.endMs > now -> {
                options += "▶\uFE0E  Watch ${channel.name}" to { finishWith(channel, ACTION_WATCH) }
                options += "●  Record until it ends" to {
                    LiveTvScheduler.scheduleRecording(this, channel.sourceId, channel, programme.title, now, programme.endMs)
                    Toast.makeText(this, "Recording started. Find it in Downloads › Live TV recordings. If your account allows one stream at a time, watching another channel from it can stop the recording.", Toast.LENGTH_LONG).show()
                    grid.recordings = LiveTvScheduler.planned(this)
                }
            }
            programme.startMs > now -> {
                options += "◷  Remind me 2 minutes before" to {
                    LiveTvScheduler.scheduleReminder(this, channel.sourceId, channel, programme.title, programme.startMs)
                    Toast.makeText(this, "Reminder set for ${clock.format(Date(programme.startMs))}", Toast.LENGTH_SHORT).show()
                }
                options += "●  Record this programme" to {
                    LiveTvScheduler.scheduleRecording(this, channel.sourceId, channel, programme.title, programme.startMs, programme.endMs)
                    Toast.makeText(this, "Recording set. It starts automatically. If your account allows one stream at a time, watching another channel from it can stop the recording.", Toast.LENGTH_LONG).show()
                    grid.recordings = LiveTvScheduler.planned(this)
                }
                options += "✕  Cancel reminder / recording" to {
                    LiveTvScheduler.cancel(this, channel.sourceId, channel.uid, programme.startMs)
                    Toast.makeText(this, "Cancelled", Toast.LENGTH_SHORT).show()
                    grid.recordings = LiveTvScheduler.planned(this)
                }
                options += "▶\uFE0E  Watch ${channel.name} now" to { finishWith(channel, ACTION_WATCH) }
            }
            else -> {
                options += "⟲  Catch-up / full channel guide" to { finishWith(channel, ACTION_GUIDE) }
                options += "▶\uFE0E  Watch ${channel.name} live" to { finishWith(channel, ACTION_WATCH) }
            }
        }
        val description = programme.description.take(220).let { if (it.isBlank()) "" else "\n\n$it" }
        TvAlertBuilder(this)
            .setTitle("${programme.title}\n$when_$description")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton("Back", null)
            .show()
    }

    private fun finishWith(channel: MediaEntry, action: String) {
        setResult(Activity.RESULT_OK, Intent()
            .putExtra(RESULT_SOURCE, channel.sourceId)
            .putExtra(RESULT_CHANNEL, channel.uid)
            .putExtra(RESULT_ACTION, action))
        finish()
    }
}
