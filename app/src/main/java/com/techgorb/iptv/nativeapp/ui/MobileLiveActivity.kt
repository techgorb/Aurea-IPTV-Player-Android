package com.techgorb.iptv.nativeapp.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import coil.dispose
import coil.load
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.SourceMediaResolver
import com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import com.techgorb.iptv.nativeapp.provider.XmltvImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Phone-first Live TV: inline player, category dropdown, searchable channel list,
 * and per-channel programme schedules. In landscape the channel-name column is
 * fixed while its six-hour programme timeline scrolls horizontally.
 */
@OptIn(UnstableApi::class)
class MobileLiveActivity : AppCompatActivity(), MobileNavigation.TvMenuLeft, MobileNavigation.TvMenuReturn {
    override fun menuLeft(): Boolean { if (categoryPaneList == null) return false; focusSelectedCategory(); return true }

    private lateinit var db: CatalogDatabase
    /** Current provider context for guide/import actions; every row retains its own sourceId. */
    private lateinit var source: Source
    private var availableSources: List<Source> = emptyList()
    private var visibleSources: List<Source> = emptyList()
    private var visibleSourceIds: MutableSet<Long> = mutableSetOf()
    private var categoriesBySource: Map<Long, List<Category>> = emptyMap()
    private var channelPane: LinearLayout? = null
    // Landscape opens with the channel list showing; it used to start hidden, which
    // looked like a blank screen with no category/source controls.
    private var channelPaneOpen = true
    private var backgroundServiceStarted = false
    /** A full-player Activity is taking over this exact preview player. */
    private var handingOffToFullPlayer = false
    private var previewResolvedUrl = ""
    private var previewMimeType = ""
    private lateinit var root: LinearLayout
    private lateinit var previewPlayerView: PlayerView
    private lateinit var previewStatus: TextView
    private lateinit var categoryButton: TextView
    private lateinit var channels: RecyclerView
    private lateinit var adapter: ChannelAdapter
    private lateinit var search: EditText
    private var tvSearch: TvClockSearch? = null
    private lateinit var status: TextView
    private lateinit var empty: TextView
    private lateinit var skeleton: PlaceholderRows
    private lateinit var bottomNavigation: View
    private var categoryRows: List<Category> = emptyList()
    private var selectedChannel: MediaEntry? = null
    private var selectedPrograms: List<EpgProgram> = emptyList()
    private var currentCategory: String? = null
    private var query = ""
    private var offset = 0
    private var revision = 0
    private var hasMore = true
    private var loading = false
    private var loadJob: Job? = null
    private var epgJob: Job? = null
    private var previewJob: Job? = null
    // Kept independent of the Activity lifecycle so a started Live foreground
    // service can finish resolving its channel URL after the screen is covered.
    private val previewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var previewPlayer: ExoPlayer? = null
    private var previewUiListener: Player.Listener? = null
    private var requestToken = 0
    private var previewToken = 0
    private val pageSize = 150
    private val liveCounts = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private var horizontalGuide = false
    private var suppressSearchWatcher = false
    private var stalkerCategoryRecoveryJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Preview window: a channel "buffering" with many seconds already downloaded has a stuck
     *  decoder; reload it (at most once every 20 s). Checked every second while this screen shows. */
    private var previewStalledSince = 0L
    private var previewLastReloadAt = 0L
    private val previewStallTask = object : Runnable {
        override fun run() {
            val p = previewPlayer
            if (p != null && !handingOffToFullPlayer && !lentToGuide) {
                val ahead = p.bufferedPosition - p.currentPosition
                val stuck = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING && ahead > 8_000L
                val now = android.os.SystemClock.elapsedRealtime()
                if (!stuck) previewStalledSince = 0L
                else if (previewStalledSince == 0L) previewStalledSince = now
                else if (now - previewStalledSince >= 4_000L && now - previewLastReloadAt > 20_000L) {
                    previewStalledSince = 0L; previewLastReloadAt = now
                    PlaybackDiagnostics.record(this@MobileLiveActivity, "LIVE_PREVIEW_STALL_RELOAD", source.type.name, Kind.LIVE.name,
                        p.currentPosition, p.bufferedPosition.coerceAtLeast(0L), 0, null, "aheadMs=$ahead")
                    p.stop(); p.prepare(); p.play()
                }
            }
            mainHandler.postDelayed(this, 1_000L)
        }
    }
    private val clock by lazy { UiTime.format(this) }
    private val searchTask = Runnable {
        query = search.text.toString().trim()
        reload()
    }
    private val guideRefresh = object : Runnable {
        override fun run() {
            if (!isFinishing && selectedChannel != null && !tvGuide) {
                adapter.refreshSelectedSchedule(selectedPrograms)
            }
            if (!isFinishing) refreshTvGuide()
            mainHandler.postDelayed(this, 60_000L)
        }
    }

    private var backToTop = false

    /** Remote keys on the Live screen (TV): Back from the list goes to the top controls first. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!TvFocus.isTv(this) || !::channels.isInitialized) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) { mainHandler.removeCallbacks(autoFullTask); autoFullScreen = false }
        val inList = currentFocus?.let { channels.findContainingItemView(it) } != null
        // Guide: Right goes into the channel's programmes, Left/Right steps through them,
        // OK on a later programme shows its details, Back leaves the programmes.
        // Left from the channels (not inside a channel's programmes): the categories.
        if (inList && tvCatColumn != null && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && guideCursorMs == null) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) focusSelectedCategory()
            return true
        }
        if (tvGuide && inList) {
            val down = event.action == KeyEvent.ACTION_DOWN
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) { guideStep(+1); return true }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (guideCursorMs != null) { if (down) guideStep(-1); return true }
                KeyEvent.KEYCODE_BACK -> if (guideCursorMs != null) { if (down) leaveProgrammes(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    val later = selectedProgramme()?.takeIf { it.startMs > System.currentTimeMillis() }
                    if (later != null) { if (event.action == KeyEvent.ACTION_UP) showProgrammeDetails(later); return true }
                }
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && inList && categoryPaneList != null) {
                backToTop = true; focusSelectedCategory(); return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && inList && categoryButton.isShown) {
                backToTop = true; categoryButton.requestFocus(); return true
            }
            if (event.action == KeyEvent.ACTION_UP && backToTop) { backToTop = false; return true }
        }
        // Number keys: go to that channel (your own channel numbers, else the position in this list).
        if (event.action == KeyEvent.ACTION_DOWN && currentFocus !is android.widget.EditText &&
            (channelDigits.digitOf(event.keyCode) != null || channelDigits.active) && channelDigits.onKey(event.keyCode)) return true
        if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { zap(-1); return true }
            KeyEvent.KEYCODE_LAST_CHANNEL -> { previousChannel?.let { selectChannel(it) }; return true }
            KeyEvent.KEYCODE_GUIDE -> { openGuideGrid(); return true }
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT -> { zap(1); return true }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                previewPlayer?.let { p ->
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY -> p.play()
                        KeyEvent.KEYCODE_MEDIA_PAUSE -> p.pause()
                        else -> if (p.isPlaying) p.pause() else p.play()
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private val channelDigits by lazy {
        ChannelDigitEntry(this) { number ->
            lifecycleScope.launch {
                // Channel numbers are the list order: 1, 2, 3 … from the top.
                val target = adapter.entryAt(number - 1)
                if (target == null) { Toast.makeText(this@MobileLiveActivity, "No channel $number", Toast.LENGTH_SHORT).show(); return@launch }
                selectChannel(target)
                adapter.positionOf(target.sourceId, target.uid).takeIf { it >= 0 }?.let { channels.scrollToPosition(it) }
            }
        }
    }

    /** Next/previous channel in the list, wrapping round at the ends. */
    private fun zap(step: Int) {
        val count = adapter.itemCount
        if (count == 0) return
        val now = adapter.indexOfSelected()
        val next = if (now < 0) 0 else ((now + step) % count + count) % count
        adapter.entryAt(next)?.let { selectChannel(it); channels.scrollToPosition(next) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("live_channel_pane_open", channelPaneOpen)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        channelPaneOpen = savedInstanceState?.getBoolean("live_channel_pane_open", true) ?: true
        db = CatalogDatabase(this)
        availableSources = SourceSelection.enabled(this, db.sources())
        if (availableSources.isEmpty()) {
            Toast.makeText(this, "Enable an IPTV source before opening Live TV.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val requestedSourceId = intent.getLongExtra("sourceId", -1L)
        source = availableSources.firstOrNull { it.id == requestedSourceId } ?: availableSources.first()
        visibleSourceIds = LiveBrowsePreferences.visibleSourceIds(this, availableSources.map { it.id }.toSet()).toMutableSet()
        visibleSources = availableSources.filter { it.id in visibleSourceIds }
        buildScreen()
        loadCategories()
        reload()
        if (savedInstanceState == null && intent.getBooleanExtra("autoplay_last", false)) {
            autoFullScreen = intent.getBooleanExtra("autoplay_full", false)
            playLastWatchedChannel()
        }
    }

    /** Set by the TV guide grid or "Start with the TV": open the player as soon as the channel is ready. */
    private var autoFullScreen = false

    /** "Start with the TV": the last channel watched on a visible source. */
    private fun playLastWatchedChannel() {
        lifecycleScope.launch {
            val ids = visibleSources.map { it.id }.toSet()
            val channel = withContext(Dispatchers.IO) {
                WatchHistory.list(this@MobileLiveActivity).asSequence()
                    .filter { it.kind == Kind.LIVE.name && it.sourceId in ids }
                    .sortedByDescending { it.watchedAt }
                    .firstNotNullOfOrNull { h -> runCatching { db.mediaById(h.sourceId, Kind.LIVE, h.id) }.getOrNull() }
                    ?.takeIf { HiddenContentStore.visible(this@MobileLiveActivity, listOf(it)).isNotEmpty() }
            }
            if (channel == null || isFinishing) { autoFullScreen = false; return@launch }
            selectChannel(channel)
        }
    }

    private fun buildScreen() {
        horizontalGuide = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
            setPadding(MobileUi.dp(this@MobileLiveActivity, 12), MobileUi.dp(this@MobileLiveActivity, 7), MobileUi.dp(this@MobileLiveActivity, 12), 0)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (horizontalGuide) {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0xDD0B0D10.toInt(), 0x660B0D10, Color.TRANSPARENT))
                setPadding(MobileUi.dp(this@MobileLiveActivity, 12), MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 10), MobileUi.dp(this@MobileLiveActivity, 8))
            }
        }
        header.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back", paddingDp = 11) { finish() }, LinearLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 42)))
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileLiveActivity, 10), 0, 0, 0)
        }
        heading.addView(MobileUi.text(this, "LIVE TV", 10.5f, true).apply { setTextColor(MobileUi.ACCENT); letterSpacing = 0.08f })
        heading.addView(MobileUi.text(this, if (visibleSources.size == 1) visibleSources.first().name else "${visibleSources.size} sources selected", 18f, true).apply { maxLines = 1 })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        // TV: this screen is the guide itself (programmes on every channel row), so no guide-grid button.
        if (!tvGuide) header.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_guide, "TV guide grid", paddingDp = 11) { openGuideGrid() }
            .also { it.id = View.generateViewId(); guideGridButtonId = it.id },
            LinearLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@MobileLiveActivity, 8) })
        lateinit var guideMenu: View
        guideMenu = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_more, "Programme guide settings", paddingDp = 11) { showGuideMenu(guideMenu) }
        if (tvGuide) { guideMenu.id = View.generateViewId(); guideGridButtonId = guideMenu.id }
        header.addView(guideMenu, LinearLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 42)))

        val preview = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = if (horizontalGuide) 0f else MobileUi.dp(this@MobileLiveActivity, 15).toFloat()
                if (!horizontalGuide) setStroke(MobileUi.dp(this@MobileLiveActivity, 1), MobileUi.STROKE)
            }
            clipToOutline = !horizontalGuide
        }
        // TextureView preview: it is drawn inside the view hierarchy, so it follows the rounded
        // card and cannot be left offset (blank strip at the top) after the full-screen player
        // rotates the screen to landscape and back, which a SurfaceView could on real phones.
        previewPlayerView = (layoutInflater.inflate(com.techgorb.iptv.nativeapp.R.layout.aurea_live_preview_player, preview, false) as PlayerView).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
            previewPlayer?.let { retained -> player = retained }
        }
        preview.addView(previewPlayerView, FrameLayout.LayoutParams(-1, -1))
        previewStatus = MobileUi.text(this, "Choose a channel below to start watching", 13f, true).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(MobileUi.dp(this@MobileLiveActivity, 14), MobileUi.dp(this@MobileLiveActivity, 9), MobileUi.dp(this@MobileLiveActivity, 14), MobileUi.dp(this@MobileLiveActivity, 9))
            setBackgroundColor(0x990B0D10.toInt())
        }
        // TV: the hint sits bottom-right, clear of the category and channel panes.
        if (TvFocus.isTv(this)) {
            previewStatus.text = "Choose a channel and press OK"
            previewStatus.textSize = 12f
            preview.addView(previewStatus, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        } else preview.addView(previewStatus, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        // ⛶ always opens the full player (brightness/volume gestures, track menus).
        val fullscreen = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_fullscreen, "Open full-screen player",
            fill = 0xCC141920.toInt(), stroke = false) { openFullScreenPlayer() }
        // ‹ › step through the channel list shown below, like channel up / down.
        fun stepButton(res: Int, description: String, direction: Int) =
            MobileUi.iconButton(this, res, description, Color.WHITE, 11) { stepPreviewChannel(direction) }.apply {
                MobileUi.setIconBackground(this, res, Color.WHITE, 11, 0x80000000.toInt())
            }
        // TV: the remote's channel keys do this; no buttons hidden under the panes.
        if (!TvFocus.isTv(this)) preview.addView(stepButton(com.techgorb.iptv.nativeapp.R.drawable.ic_ui_prev, "Previous channel", -1),
            FrameLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 44), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                leftMargin = MobileUi.dp(this@MobileLiveActivity, 8)
            })
        if (!TvFocus.isTv(this)) preview.addView(stepButton(com.techgorb.iptv.nativeapp.R.drawable.ic_ui_next, "Next channel", 1),
            FrameLayout.LayoutParams(MobileUi.dp(this, 44), MobileUi.dp(this, 44), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                rightMargin = MobileUi.dp(this@MobileLiveActivity, 8)
            })
        // ⇄ jumps back to the previous channel.
        lastChannelButton = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_swap, "Last watched channel",
            fill = 0x80000000.toInt(), stroke = false) { previousChannel?.let { selectChannel(it) } }.apply {
            visibility = if (previousChannel != null) View.VISIBLE else View.GONE
        }
        if (TvFocus.isTv(this)) {
            // TV: OK opens full screen, the remote's keys change channel; no buttons on the preview.
        } else if (horizontalGuide) {
            // Landscape: top-right row  ⇄  ☷  ⛶  (the channel list sits on the left).
            preview.addView(lastChannelButton, FrameLayout.LayoutParams(MobileUi.dp(this, 46), MobileUi.dp(this, 44), Gravity.TOP or Gravity.END).apply {
                topMargin = MobileUi.dp(this@MobileLiveActivity, 58); rightMargin = MobileUi.dp(this@MobileLiveActivity, 112)
            })
            val paneToggle = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_list, "Show or hide channel list",
                fill = 0xCC141920.toInt(), stroke = false) { toggleChannelPane() }
            preview.addView(paneToggle, FrameLayout.LayoutParams(MobileUi.dp(this, 46), MobileUi.dp(this, 44), Gravity.TOP or Gravity.END).apply {
                topMargin = MobileUi.dp(this@MobileLiveActivity, 58); rightMargin = MobileUi.dp(this@MobileLiveActivity, 60)
            })
        } else {
            preview.addView(lastChannelButton, FrameLayout.LayoutParams(MobileUi.dp(this, 46), MobileUi.dp(this, 44), Gravity.TOP or Gravity.START).apply {
                topMargin = MobileUi.dp(this@MobileLiveActivity, 8)
                leftMargin = MobileUi.dp(this@MobileLiveActivity, 8)
            })
        }
        if (!TvFocus.isTv(this)) preview.addView(fullscreen, FrameLayout.LayoutParams(MobileUi.dp(this, 46), MobileUi.dp(this, 44), Gravity.TOP or Gravity.END).apply {
            topMargin = MobileUi.dp(this@MobileLiveActivity, if (horizontalGuide) 58 else 8)
            rightMargin = MobileUi.dp(this@MobileLiveActivity, 8)
        })

        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        search = MobileUi.input(this, "Search channels in selected categories…")
        filterRow.addView(search, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 44)))
        categoryButton = MobileUi.button(this, categoryButtonLabel()) { showLiveCategoryMenu() }.apply {
            gravity = Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(MobileUi.dp(this@MobileLiveActivity, 14), 0, MobileUi.dp(this@MobileLiveActivity, 14), 0)
            background = MobileUi.card(this@MobileLiveActivity, 12)
            contentDescription = "Choose visible Live TV sources and provider categories"
        }
        status = MobileUi.text(this, "Channels", 10.5f).apply { setTextColor(MobileUi.MUTED) }
        empty = MobileUi.text(this, "Loading channels…", 13f).apply {
            gravity = Gravity.CENTER
            setTextColor(MobileUi.MUTED)
            isClickable = true
            isFocusable = true
            setOnClickListener { reload() }
        }
        adapter = ChannelAdapter()
        channels = RecyclerView(this).apply {
            if (TvFocus.isTv(this@MobileLiveActivity)) TvFocus.holdFocusAtEnds(this, centre = true,
                // Up on the first channel goes to the last one (once the whole list is loaded);
                // Left opens the categories, like a TV guide.
                canWrap = { !hasMore }, onLeft = { showLiveCategoryMenu(); true },
                // Up on the first channel while more are still to load: load them all, then go to the last.
                onTopUp = { if (hasMore) { jumpToLastChannel(); true } else false })
            layoutManager = LinearLayoutManager(this@MobileLiveActivity)
            adapter = this@MobileLiveActivity.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            // No change animations (a row re-marked as playing cross-faded) and a few spare rows ready.
            itemAnimator = null
            setItemViewCacheSize(10)
            clipToPadding = false
            setPadding(0, MobileUi.dp(this@MobileLiveActivity, 5), 0, MobileUi.dp(this@MobileLiveActivity, if (horizontalGuide) 12 else 70))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val manager = recyclerView.layoutManager as LinearLayoutManager
                    val itemCount = this@MobileLiveActivity.adapter.itemCount
                    if (itemCount > 0 && manager.findLastVisibleItemPosition() >= (itemCount - 18).coerceAtLeast(0)) loadMore()
                }
            })
        }

        val shell = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        if (tvGuide) {
            buildTvGuideScreen(shell, header, preview, filterRow)
        } else if (horizontalGuide) {
            // In landscape the selected channel fills the display. The channel list
            // is a translucent left drawer; its search and category controls remain
            // fixed while only the channel/EPG collection scrolls.
            val landscapeRoot = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
            if (!TvFocus.isTv(this)) landscapeRoot.addView(preview, FrameLayout.LayoutParams(-1, -1))
            landscapeRoot.addView(header, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            val pane = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(MobileUi.dp(this@MobileLiveActivity, 10), MobileUi.dp(this@MobileLiveActivity, 8), MobileUi.dp(this@MobileLiveActivity, 10), MobileUi.dp(this@MobileLiveActivity, 8))
                background = GradientDrawable().apply {
                    setColor(0xE6141920.toInt())
                    cornerRadius = MobileUi.dp(this@MobileLiveActivity, 14).toFloat()
                    setStroke(MobileUi.dp(this@MobileLiveActivity, 1), 0x88F5C668.toInt())
                }
                elevation = MobileUi.dp(this@MobileLiveActivity, 12).toFloat()
            }
            pane.addView(filterRow, LinearLayout.LayoutParams(-1, -2))
            pane.addView(categoryButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 7) })
            pane.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 6); leftMargin = MobileUi.dp(this@MobileLiveActivity, 3) })
            pane.addView(empty, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 38)))
            pane.addView(channels, LinearLayout.LayoutParams(-1, 0, 1f))
            val paneWidthDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density * 0.43f).toInt().coerceIn(270, 360)
            // TV: categories in their own column left of the channels (TiviMate-style), not a pop-up.
            var channelLeftDp = 8
            if (TvFocus.isTv(this)) {
                val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileLiveActivity, 4), MobileUi.dp(this@MobileLiveActivity, 6), MobileUi.dp(this@MobileLiveActivity, 4), MobileUi.dp(this@MobileLiveActivity, 6)) }
                val catScroll = android.widget.ScrollView(this).apply {
                    isVerticalScrollBarEnabled = false
                    addView(list, FrameLayout.LayoutParams(-1, -2))
                    background = GradientDrawable().apply {
                        setColor(MobileUi.PANEL_OVERLAY)
                        cornerRadius = MobileUi.dp(this@MobileLiveActivity, 14).toFloat()
                    }
                    elevation = MobileUi.dp(this@MobileLiveActivity, 12).toFloat()
                }
                // (No wrap-round here: Up from the first category goes to the header.)
                TvFocus.centred(catScroll)
                categoryPaneList = list
                categoryPaneScroll = catScroll
                landscapeRoot.addView(catScroll, FrameLayout.LayoutParams(MobileUi.dp(this, 210), -1, Gravity.START).apply {
                    leftMargin = MobileUi.dp(this@MobileLiveActivity, 8)
                    topMargin = MobileUi.dp(this@MobileLiveActivity, 58)
                    bottomMargin = MobileUi.dp(this@MobileLiveActivity, 8)
                })
                catScroll.visibility = if (channelPaneOpen) View.VISIBLE else View.GONE
                channelLeftDp = 8 + 210 + 8
                // The pane replaces the category button.
                categoryButton.visibility = View.GONE
                renderCategoryPane()
            } else {
                categoryPaneList = null; categoryPaneScroll = null
            }
            landscapeRoot.addView(pane, FrameLayout.LayoutParams(MobileUi.dp(this, paneWidthDp), -1, Gravity.START).apply {
                leftMargin = MobileUi.dp(this@MobileLiveActivity, channelLeftDp)
                topMargin = MobileUi.dp(this@MobileLiveActivity, 58)
                bottomMargin = MobileUi.dp(this@MobileLiveActivity, 8)
            })
            channelPane = pane
            pane.visibility = if (channelPaneOpen) View.VISIBLE else View.GONE
            if (TvFocus.isTv(this)) {
                // TiviMate-style preview window top-right, with the channel and programme under it.
                val screenDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
                val left = channelLeftDp + paneWidthDp + 14
                val width = (screenDp - left - 16).coerceAtLeast(200)
                val height = width * 9 / 16
                (preview.background as? GradientDrawable)?.apply {
                    cornerRadius = MobileUi.dp(this@MobileLiveActivity, 12).toFloat()
                    setColor(0xFF06080A.toInt())
                    setStroke(MobileUi.dp(this@MobileLiveActivity, 1), 0x66F5C668)
                }
                preview.clipToOutline = true
                landscapeRoot.addView(preview, FrameLayout.LayoutParams(MobileUi.dp(this, width), MobileUi.dp(this, height), Gravity.TOP or Gravity.START).apply {
                    leftMargin = MobileUi.dp(this@MobileLiveActivity, left); topMargin = MobileUi.dp(this@MobileLiveActivity, 58)
                })
                tvPreviewInfo = MobileUi.text(this, "", 13f).apply {
                    setTextColor(0xFFD7E0E8.toInt()); maxLines = 6
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                landscapeRoot.addView(tvPreviewInfo, FrameLayout.LayoutParams(MobileUi.dp(this, width), -2, Gravity.TOP or Gravity.START).apply {
                    leftMargin = MobileUi.dp(this@MobileLiveActivity, left + 2); topMargin = MobileUi.dp(this@MobileLiveActivity, 58 + height + 12)
                })
            }
            bottomNavigation = View(this).apply { visibility = View.GONE }
            shell.addView(landscapeRoot, FrameLayout.LayoutParams(-1, -1))
            setLiveSystemBars(fullscreen = true)
        } else {
            root.addView(header)
            root.addView(preview, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 196)).apply {
                topMargin = MobileUi.dp(this@MobileLiveActivity, 7)
            })
            recentStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            root.addView(recentStrip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 6) })
            renderRecentChannels()
            root.addView(filterRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 7) })
            root.addView(categoryButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 4) })
            root.addView(status, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = MobileUi.dp(this@MobileLiveActivity, 4)
                leftMargin = MobileUi.dp(this@MobileLiveActivity, 3)
            })
            root.addView(empty, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 42)))
            root.addView(channels, LinearLayout.LayoutParams(-1, 0, 1f))
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, MobileUi.dp(this, 60))
            bottomNavigation = MobileNavigation.create(this, "Live", source.id)
            channels.setPadding(0, MobileUi.dp(this, 5), 0, MobileUi.dp(this, 70))
            shell.addView(root, FrameLayout.LayoutParams(-1, -1))
            shell.addView(bottomNavigation, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            MobileNavigation.keepRoomBelow(bottomNavigation, channels, 10)
            MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
            channelPane = null
            setLiveSystemBars(fullscreen = false)
        }
        if (horizontalGuide) setContentView(shell) else setContentView(edgeToEdge(shell))
        // TV: open on the channel list (TiviMate), not on a header button.
        // TV: the top menu (Home, Movies, Series, Settings…) floats over Live TV on Back / Up.
        if (TvFocus.isTv(this) && horizontalGuide) MobileNavigation.create(this, "Live", source.id)
        val openedAt = android.os.SystemClock.uptimeMillis()
        if (TvFocus.isTv(this) && horizontalGuide) channels.postDelayed({
            // The viewer already pressed a key here: leave the selection where they put it.
            if (TvFocus.lastUserKeyAt > openedAt) return@postDelayed
            val f = currentFocus
            val inLists = f != null && (channels.findContainingItemView(f) != null ||
                categoryPaneList?.let { list -> generateSequence(f as View?) { it.parent as? View }.any { it === list } } == true)
            if (isFinishing) return@postDelayed
            // Live opens with the category list out, on the category last watched (else All).
            if (tvCatColumn != null) { focusSelectedCategory(); return@postDelayed }
            if (!inLists) (channels.getChildAt(0) ?: categoryPaneList?.getChildAt(0))?.requestFocus()
        }, 700)
        androidx.core.view.ViewCompat.requestApplyInsets(window.decorView)
        skeleton = PlaceholderRows.after(empty, false, 2)
        if (tvSearch == null) RecentSearches.attach(search, "live")   // TV guide: TvClockSearch attaches them

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressSearchWatcher) return
                mainHandler.removeCallbacks(searchTask)
                mainHandler.postDelayed(searchTask, if (TvFocus.isTv(this@MobileLiveActivity)) 450L else 300L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    /** Portrait wrapper: pads for status/navigation bars and the keyboard from current insets. */
    private fun edgeToEdge(content: View): FrameLayout {
        val edge = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        (content.parent as? android.view.ViewGroup)?.removeView(content)
        edge.addView(content, FrameLayout.LayoutParams(-1, -1))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(edge) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        return edge
    }

    /**
     * The window always draws edge-to-edge; portrait pads itself from the live
     * insets. Toggling decorFitsSystemWindows/FLAG_FULLSCREEN on rotation left a
     * stale blank strip at the top when coming back from full screen.
     */
    private fun setLiveSystemBars(fullscreen: Boolean) {
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        val controller = androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
        if (fullscreen) {
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars() or androidx.core.view.WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(androidx.core.view.WindowInsetsCompat.Type.statusBars() or androidx.core.view.WindowInsetsCompat.Type.navigationBars())
        }
        controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    // ---- TV: Live TV and the TV guide on one screen (TiviMate-style) ----

    /** TV: every channel row carries its programmes for the next hours; details and preview on top. */
    private val tvGuide: Boolean get() = horizontalGuide && TvFocus.isTv(this)
    private val rowGuides = HashMap<String, List<EpgProgram>>()
    private val rowGuideRequested = HashSet<String>()
    private val guideNetwork = kotlinx.coroutines.sync.Semaphore(3)
    private var tvRuler: LinearLayout? = null
    private var tvRulerStart = 0L
    private var tvInfoName: TextView? = null
    private var tvInfoTitle: TextView? = null
    private var tvInfoTime: TextView? = null
    private var tvInfoProgress: android.widget.ProgressBar? = null
    private var tvInfoDesc: TextView? = null
    private var tvInfoNext: TextView? = null
    private var focusedGuideChannel: MediaEntry? = null
    private val guideNameColumnDp = 250
    private val guideSpanMs = 3 * 3_600_000L

    private fun guideWindowStart(now: Long = System.currentTimeMillis()) = Math.floorDiv(now, 1_800_000L) * 1_800_000L
    /** Start of the hours shown: now, or later when the remote has moved along the programmes. */
    private fun guideViewStart() = guideWindowStart() + guideShiftMs
    private var guideShiftMs = 0L
    /** The time the remote is on in the programmes; null while on the channel names. */
    private var guideCursorMs: Long? = null

    private fun programmesOf(item: MediaEntry?): List<EpgProgram> =
        item?.let { rowGuides[guideKey(it)] }.orEmpty().sortedBy { it.startMs }

    private fun selectedProgramme(): EpgProgram? {
        val at = guideCursorMs ?: return null
        return programmesOf(focusedGuideChannel).firstOrNull { it.startMs <= at && it.endMs > at }
    }

    private fun guideStep(direction: Int) {
        val channel = focusedGuideChannel ?: return
        val list = programmesOf(channel)
        val now = System.currentTimeMillis()
        val half = 1_800_000L
        val cursor = guideCursorMs
        val next: Long? = if (direction > 0) {
            if (cursor == null) now
            else {
                val here = list.firstOrNull { it.startMs <= cursor && it.endMs > cursor }
                val after = here?.endMs ?: (Math.floorDiv(cursor, half) + 1) * half
                // Nothing later in this channel's guide (or no guide at all): stay put. Moving on
                // through empty hours changed nothing on screen, so the remote seemed stuck, and
                // every press had to be undone with Left.
                if (list.none { it.endMs > after }) null
                else (list.firstOrNull { it.startMs >= after }?.startMs?.takeIf { it - after < half } ?: after)
                    .takeIf { it <= now + 24 * 3_600_000L }
            }
        } else {
            // Nothing earlier (still on) in this channel's guide: straight back to the channel names.
            if (cursor == null || cursor <= now || list.none { it.startMs < cursor && it.endMs > now }) null
            else {
                val here = list.firstOrNull { it.startMs <= cursor && it.endMs > cursor }
                val before = (here?.startMs ?: cursor) - 1
                val prev = list.firstOrNull { it.startMs <= before && it.endMs > before }
                maxOf(prev?.startMs ?: Math.floorDiv(before, half) * half, now)
            }
        }
        if (direction < 0 && next == null) { leaveProgrammes(); return }
        if (next == null) return
        guideCursorMs = next
        keepCursorInView()
        showGuideInfo(channel)
    }

    private fun leaveProgrammes() {
        guideCursorMs = null
        val shifted = guideShiftMs != 0L
        guideShiftMs = 0L
        redrawGuideRows(shifted)
        focusedGuideChannel?.let { showGuideInfo(it) }
    }

    /** Moves the hours shown so the selected programme is on screen. */
    private fun keepCursorInView() {
        val at = guideCursorMs ?: return
        val half = 1_800_000L
        val before = guideShiftMs
        val start = guideViewStart()
        if (at >= start + guideSpanMs - half) guideShiftMs = (Math.floorDiv(at, half) * half - half - guideWindowStart()).coerceAtLeast(0L)
        else if (at < start) guideShiftMs = (Math.floorDiv(at, half) * half - guideWindowStart()).coerceAtLeast(0L)
        redrawGuideRows(guideShiftMs != before)
    }

    /** Programme strips on screen: all of them when the hours moved, else just the selected row. */
    private fun redrawGuideRows(all: Boolean) {
        if (all) { renderGuideRuler(force = true); positionNowLine() }
        for (i in 0 until channels.childCount) {
            val holder = channels.getChildViewHolder(channels.getChildAt(i)) as? ChannelAdapter.Holder ?: continue
            val entry = adapter.entryAt(holder.bindingAdapterPosition) ?: continue
            if (all || entry.let(::guideKey) == focusedGuideChannel?.let(::guideKey)) renderGuideStrip(holder.guide, entry)
        }
    }

    private fun showProgrammeDetails(programme: EpgProgram) {
        val channel = focusedGuideChannel ?: return
        val day = SimpleDateFormat("EEE d MMM", Locale.getDefault())
        TvAlertBuilder(this)
            .setTitle(programme.title.ifBlank { "Programme" })
            .setMessage("${channel.name}\n${day.format(Date(programme.startMs))}  ${clock.format(Date(programme.startMs))} – ${clock.format(Date(programme.endMs))}" +
                if (programme.description.isNotBlank()) "\n\n${programme.description}" else "")
            .setPositiveButton("Watch ${channel.name} now") { _, _ -> leaveProgrammes(); selectChannel(channel) }
            .setNeutralButton("Remind me") { _, _ ->
                com.techgorb.iptv.nativeapp.data.LiveTvScheduler.scheduleReminder(this, channel.sourceId, channel, programme.title, programme.startMs)
                Toast.makeText(this, "Reminder set for ${clock.format(Date(programme.startMs))}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }
    private fun guideKey(e: MediaEntry) = "${e.sourceId}:${e.uid}"

    private fun buildTvGuideScreen(shell: FrameLayout, header: LinearLayout, preview: FrameLayout, filterRow: LinearLayout) {
        val dm = resources.displayMetrics
        val screenDp = (dm.widthPixels / dm.density).toInt()
        fun dp(v: Int) = MobileUi.dp(this, v)
        val root = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        // Categories: a full-height column on the left.
        val catW = 196
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(6), dp(4), dp(6)) }
        val catScroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(list, FrameLayout.LayoutParams(-1, -2))
        }
        TvFocus.centred(catScroll)
        categoryPaneList = list
        categoryPaneScroll = catScroll
        // The search box sits at the top of the category column (as on Movies / Series), so the
        // top-right corner stays free for the clock and the top menu has room above the screen.
        // Hidden while the channels are selected (the guide uses the full width); Left from the
        // channels slides it out over the left of the screen, beside the slim menu.
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFA0F1318.toInt(), 0xF20F1318.toInt()))
            setPadding(dp(8), dp(10), dp(8), 0)
            elevation = dp(8).toFloat()
            visibility = View.GONE
        }
        tvCatColumn = column
        (search.parent as? android.view.ViewGroup)?.removeView(search)
        search.hint = "Search channels"
        column.addView(catScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(2) })
        categoryButton.visibility = View.GONE
        // Preview window at the top, next to the categories.
        val contentLeft = 12
        val previewW = (screenDp * 0.34f).toInt().coerceIn(240, 500)
        val previewH = previewW * 9 / 16
        (preview.background as? GradientDrawable)?.apply {
            cornerRadius = dp(12).toFloat(); setColor(0xFF06080A.toInt()); setStroke(dp(1), 0x66F5C668)
        }
        preview.clipToOutline = true
        root.addView(preview, FrameLayout.LayoutParams(dp(previewW), dp(previewH), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(contentLeft); topMargin = dp(10)
        })
        // Right of the preview: back / search / menu, then the selected programme.
        val infoLeft = contentLeft + previewW + 16
        val infoW = (screenDp - infoLeft - 12).coerceAtLeast(200)
        header.background = null
        header.setPadding(0, 0, 0, 0)
        header.getChildAt(0)?.visibility = View.GONE   // Back: the remote's Back key does it
        header.getChildAt(1)?.visibility = View.GONE   // "LIVE TV / source" title: the screen says it already
        // Top right, as on Home, Movies and Series: the guide options (⋮), then the magnifying
        // glass beside the clock, which grows into the channel search box.
        (header.getChildAt(header.childCount - 1))?.let { TvClockSearch.pill(it, resources.displayMetrics.density) }
        TvClockSearch.install(this, search, listOf(header), "live") { found ->
            tvSearch = found
            // Up from the search goes round to the last category, as the channel list wraps.
            val upToLastCategory = View.OnKeyListener { _, keyCode, event ->
                keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP && event.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.repeatCount == 0 && focusLastCategory()
            }
            found.glass.setOnKeyListener(upToLastCategory)
            found.box.setOnKeyListener(upToLastCategory)
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvInfoName = MobileUi.text(this, "", 13f, true).apply { setTextColor(MobileUi.ACCENT); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        tvInfoTitle = MobileUi.text(this, "Choose a channel", 20f, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        tvInfoTime = MobileUi.text(this, "", 12.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 }
        tvInfoProgress = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT_STRONG)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x33FFFFFF); visibility = View.INVISIBLE
        }
        tvInfoDesc = MobileUi.text(this, "", 12.5f).apply { setTextColor(0xFFC4CED8.toInt()); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        tvInfoNext = MobileUi.text(this, "", 12f).apply { setTextColor(MobileUi.MUTED); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        info.addView(tvInfoName)
        info.addView(tvInfoTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        info.addView(tvInfoTime, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        info.addView(tvInfoProgress, LinearLayout.LayoutParams(dp(200), dp(4)).apply { topMargin = dp(5) })
        info.addView(tvInfoDesc, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        info.addView(tvInfoNext, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        root.addView(info, FrameLayout.LayoutParams(dp(infoW - 4), -2, Gravity.TOP or Gravity.START).apply { leftMargin = dp(infoLeft + 4); topMargin = dp(60) })
        // The guide under the preview: time row, then channel rows with their programmes and a "now" line.
        val pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ruler = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvRuler = ruler
        pane.addView(ruler, LinearLayout.LayoutParams(-1, dp(24)))
        pane.addView(empty, LinearLayout.LayoutParams(-1, dp(38)))
        val listFrame = FrameLayout(this)
        listFrame.addView(channels, FrameLayout.LayoutParams(-1, -1))
        val nowLine = View(this).apply { setBackgroundColor(MobileUi.ACCENT); alpha = 0.8f; isFocusable = false }
        listFrame.addView(nowLine, FrameLayout.LayoutParams(dp(2), -1))
        tvNowLine = nowLine
        listFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionNowLine() }
        pane.addView(listFrame, LinearLayout.LayoutParams(-1, 0, 1f))
        channels.setPadding(0, dp(2), 0, dp(10))
        root.addView(pane, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(8); rightMargin = dp(10); topMargin = dp(10 + previewH + 8); bottomMargin = dp(4)
        })
        channelPane = pane
        root.addView(column, FrameLayout.LayoutParams(dp(catW + 40), -1, Gravity.START))   // flush left: no strip gap
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
            if (new == null || column.visibility != View.VISIBLE || MobileNavigation.isTvMenuOpen(this)) return@addOnGlobalFocusChangeListener
            var v: View? = new
            while (v != null) { if (v === column) return@addOnGlobalFocusChangeListener; v = v.parent as? View }
            column.visibility = View.GONE
            MobileNavigation.showTvStrip(this, false)
        }
        renderGuideRuler(force = true)
        renderCategoryPane()
        bottomNavigation = View(this).apply { visibility = View.GONE }
        shell.addView(root, FrameLayout.LayoutParams(-1, -1))
        setLiveSystemBars(fullscreen = true)
    }

    private var tvNowLine: View? = null
    private var tvRulerClock: TextView? = null
    private val rulerDay by lazy { UiTime.format(this, "EEE, MMM d, ") }

    /** The "now" line across the programme rows. */
    private fun positionNowLine() {
        val line = tvNowLine ?: return
        val frame = line.parent as? View ?: return
        val stripStart = MobileUi.dp(this, guideNameColumnDp + 9 + 6).toFloat()
        val stripWidth = frame.width - stripStart - MobileUi.dp(this, 9)
        if (stripWidth <= 0f) return
        val raw = (System.currentTimeMillis() - guideViewStart()).toFloat() / guideSpanMs
        line.visibility = if (raw in 0f..1f) View.VISIBLE else View.INVISIBLE
        val fraction = raw.coerceIn(0f, 1f)
        line.translationX = stripStart + stripWidth * fraction
    }

    /** Times across the top of the guide rows (half-hour steps from the current half hour). */
    private fun renderGuideRuler(force: Boolean = false) {
        val ruler = tvRuler ?: return
        val start = guideViewStart()
        if (!force && start == tvRulerStart) return
        tvRulerStart = start
        ruler.removeAllViews()
        // Today's date and the time over the name column, then one label per half hour.
        val day = MobileUi.text(this, rulerDay.format(Date()), 12f, true).apply { setTextColor(MobileUi.ACCENT); maxLines = 1 }
        tvRulerClock = day
        ruler.addView(day, LinearLayout.LayoutParams(MobileUi.dp(this, guideNameColumnDp + 9 + 6), -2).apply { leftMargin = MobileUi.dp(this@MobileLiveActivity, 4) })
        val steps = (guideSpanMs / 1_800_000L).toInt()
        for (i in 0 until steps) {
            ruler.addView(MobileUi.text(this, clock.format(Date(start + i * 1_800_000L)), 11f, true).apply {
                setTextColor(MobileUi.MUTED); setPadding(MobileUi.dp(this@MobileLiveActivity, 4), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        ruler.addView(View(this), LinearLayout.LayoutParams(MobileUi.dp(this, 9), 1))
    }

    /** The programmes of one channel row, sized by duration across the guide window. */
    private fun renderGuideStrip(container: LinearLayout, item: MediaEntry, allowPick: Boolean = true) {
        container.removeAllViews()
        val start = guideViewStart()
        val now = System.currentTimeMillis()
        val programmes = rowGuides[guideKey(item)]
        val selectedAt = guideCursorMs?.takeIf { allowPick && focusedGuideChannel?.let(::guideKey) == guideKey(item) }
        fun block(text: String, current: Boolean, known: Boolean, picked: Boolean = false) = MobileUi.text(this, text, 12.5f, current || picked).apply {
            setTextColor(if (picked) Color.WHITE else if (!known) 0xFF6F7C88.toInt() else if (current) Color.WHITE else 0xFFC4CED8.toInt())
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(MobileUi.dp(this@MobileLiveActivity, 8), 0, MobileUi.dp(this@MobileLiveActivity, 6), 0)
            background = GradientDrawable().apply {
                cornerRadius = MobileUi.dp(this@MobileLiveActivity, 7).toFloat()
                setColor(if (picked) 0xFF4F6A82.toInt() else if (current) 0xFF243444.toInt() else 0xFF161C22.toInt())
            }
        }
        if (programmes == null) {
            requestRowGuide(item)
            container.addView(block("", false, false), LinearLayout.LayoutParams(0, -1, 1f))
            return
        }
        val segments = EpgTimeline.segments(programmes, start, (guideSpanMs / 3_600_000L).toInt())
        segments.forEachIndexed { index, seg ->
            val current = seg.hasProgramme && seg.startMs <= now && seg.endMs > now
            val text = if (seg.hasProgramme) seg.title else if (programmes.isEmpty() && index == 0) "No programme information" else ""
            val picked = selectedAt != null && seg.startMs <= selectedAt && seg.endMs > selectedAt
            container.addView(block(text, current, seg.hasProgramme, picked), LinearLayout.LayoutParams(0, -1, (seg.durationMs / 60_000f).coerceAtLeast(1f)).apply {
                if (index > 0) marginStart = MobileUi.dp(this@MobileLiveActivity, 2)
            })
        }
    }

    /** Guide data for a row on screen: imported XMLTV / provider guide first, Stalker asked a few at a time. */
    private fun requestRowGuide(item: MediaEntry) {
        val key = guideKey(item)
        if (rowGuides.containsKey(key) || !rowGuideRequested.add(key)) return
        val src = availableSources.firstOrNull { it.id == item.sourceId } ?: run { rowGuideRequested.remove(key); return }
        val from = guideWindowStart() - 3_600_000L
        val to = from + 26 * 3_600_000L
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { rowGuideFor(src, item, from, to) }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
            if (list == null) { rowGuideRequested.remove(key); return@launch }   // scrolled away: ask again when shown
            rowGuides[key] = list
            val pos = adapter.positionOf(item.sourceId, item.uid)
            (channels.findViewHolderForAdapterPosition(pos) as? ChannelAdapter.Holder)?.let { renderGuideStrip(it.guide, item) }
            if (focusedGuideChannel?.let(::guideKey) == key) showGuideInfo(item)
        }
    }

    private suspend fun rowGuideFor(source: Source, channel: MediaEntry, from: Long, to: Long): List<EpgProgram>? {
        val ids = listOf(channel.epgId, channel.id).filter { it.isNotBlank() }.distinct()
        for (id in ids) {
            val cached = db.epgWindow(source.id, id, from, to)
            if (cached.isNotEmpty()) return cached
        }
        // Xtream: ask the panel for this row's guide
        // when no imported guide covers it, a few rows at a time, as TiviMate does.
        val xtream = if (source.type == SourceType.XTREAM) source else null
        if (source.type != SourceType.STALKER && xtream == null) return emptyList()
        if (xtream != null && db.epgFresh(source.id, channel.id)) return emptyList()
        return guideNetwork.withPermit {
            // Only rows still on (or near) the screen: fast scrolling must not queue the whole list.
            val near = withContext(Dispatchers.Main) {
                val lm = channels.layoutManager as? LinearLayoutManager
                val p = adapter.positionOf(channel.sourceId, channel.uid)
                lm != null && p >= 0 && p >= lm.findFirstVisibleItemPosition() - 8 && p <= lm.findLastVisibleItemPosition() + 8
            }
            if (!near) null
            else if (xtream != null) {
                val list = runCatching { XtreamProvider(xtream).shortEpg(channel.id) }.getOrDefault(emptyList())
                db.replaceEpg(source.id, channel.id, list)
                list.filter { it.endMs > from && it.startMs < to }
            }
            else EpgRepository(db).schedule(source, channel).filter { it.endMs > from && it.startMs < to }
        }
    }

    private fun clearGuideInfo() {
        focusedGuideChannel = null
        tvInfoName?.text = ""
        tvInfoTitle?.text = if (tvInfoTitle != null) "Choose a channel" else ""
        tvInfoTime?.text = ""; tvInfoDesc?.text = ""; tvInfoNext?.text = ""
        tvInfoProgress?.visibility = View.INVISIBLE
    }

    /** The focused row's programme (now / next) above the guide. */
    private fun showGuideInfo(item: MediaEntry) {
        if (!tvGuide) return
        focusedGuideChannel = item
        val pos = adapter.positionOf(item.sourceId, item.uid)
        tvInfoName?.text = (if (pos >= 0) "${pos + 1}   " else "") + item.name
        val programmes = rowGuides[guideKey(item)]
        val now = System.currentTimeMillis()
        val picked = guideCursorMs?.let { at -> programmes?.firstOrNull { it.startMs <= at && it.endMs > at } }
        val current = picked ?: programmes?.let { EpgTimeline.current(it, now) }
        val next = programmes?.let { list -> EpgTimeline.next(list, maxOf(now, (current?.endMs ?: now) - 1)) }
        tvInfoTitle?.text = current?.title ?: if (programmes == null) item.name else "No programme information"
        tvInfoTime?.text = current?.let {
            val span = "${clock.format(Date(it.startMs))} – ${clock.format(Date(it.endMs))}"
            if (it.startMs > now) {
                val mins = ((it.endMs - it.startMs) / 60_000L)
                val dayLabel = if (Math.floorDiv(it.startMs + java.util.TimeZone.getDefault().getOffset(it.startMs), 86_400_000L) !=
                    Math.floorDiv(now + java.util.TimeZone.getDefault().getOffset(now), 86_400_000L)) SimpleDateFormat("EEE  ", Locale.getDefault()).format(Date(it.startMs)) else ""
                "$dayLabel$span  ·  $mins min  ·  OK for details"
            } else "$span  ·  ${((it.endMs - now) / 60_000L).coerceAtLeast(0L)} min left"
        } ?: ""
        tvInfoProgress?.let { bar ->
            if (current != null && current.endMs > current.startMs && current.startMs <= now) {
                bar.visibility = View.VISIBLE
                bar.progress = (((now - current.startMs) * 1000L) / (current.endMs - current.startMs)).toInt().coerceIn(0, 1000)
            } else bar.visibility = View.INVISIBLE
        }
        tvInfoDesc?.text = current?.description.orEmpty()
        tvInfoNext?.text = next?.let { "Next  ${clock.format(Date(it.startMs))}   ${it.title}" } ?: ""
    }

    /** Every minute: the time ruler moves on each half hour; the rows on screen and the details follow. */
    private fun refreshTvGuide() {
        if (!tvGuide || !::channels.isInitialized) return
        val moved = guideViewStart() != tvRulerStart
        renderGuideRuler()
        tvRulerClock?.text = rulerDay.format(Date())
        positionNowLine()
        if (moved) for (i in 0 until channels.childCount) {
            val holder = channels.getChildViewHolder(channels.getChildAt(i)) as? ChannelAdapter.Holder ?: continue
            val entry = adapter.entryAt(holder.bindingAdapterPosition) ?: continue
            renderGuideStrip(holder.guide, entry)
        }
        focusedGuideChannel?.let { showGuideInfo(it) }
    }

    private fun toggleChannelPane() {
        channelPaneOpen = !channelPaneOpen
        channelPane?.visibility = if (channelPaneOpen) View.VISIBLE else View.GONE
        categoryPaneScroll?.visibility = if (channelPaneOpen) View.VISIBLE else View.GONE
    }

    private fun categoryButtonLabel(): String {
        if (currentCategory == "__recent__") return "Recently played  ▾"
        if (currentCategory == "__favorites__") return "Favourites  ▾"
        val visible = availableSources.filter { it.id in visibleSourceIds }
        val restricted = visible.mapNotNull { p -> LiveBrowsePreferences.selectedCategoryIds(this, p.id)?.let { p to it } }
        if (restricted.isEmpty()) return "All channels  ▾"
        val single = restricted.flatMap { (p, ids) -> ids.map { p.id to it } }
        if (single.size == 1) {
            val (pid, cid) = single.first()
            categoriesBySource[pid]?.firstOrNull { it.id == cid }?.name?.let { return "$it  ▾" }
        }
        return "Categories  ▾"
    }

    private fun showGuideMenu(anchor: View) {
        MobileDropdown.show(this, anchor, "Programme guide", listOf(
            MobileDropdown.Option("Set XMLTV guide URL", "Configure this source's guide"),
            MobileDropdown.Option("Import programme guide", "Refresh programme information")
        ), maxWidthDp = 300, maxHeightDp = 180) { index ->
            when (index) {
                0 -> configureEpgUrl()
                1 -> importEpg()
            }
        }
    }

    private fun renderCategoryTabs() {
        renderCategoryPane()
        categoryButton.text = categoryButtonLabel()
        categoryButton.contentDescription = "Choose Live TV sources and categories. ${categoryButtonLabel()}"
    }

    /**
     * One tap = one category. "All channels" clears the filter. When more than one
     * provider is enabled, each provider header has a switch to hide/show it.
     */
    private fun showLiveCategoryMenu() {
        // TV: the categories are a pane beside the channels; Left goes there instead.
        if (categoryPaneList != null) { focusSelectedCategory(); return }
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8)) }
        val scroll = android.widget.ScrollView(this).apply { addView(content, android.widget.FrameLayout.LayoutParams(-1, -2)) }
        val dialog = TvAlertBuilder(this).setView(scroll).create()
        TvFocus.centredMenu(scroll)
        fillCategoryList(content, compact = false) { dialog.dismiss() }
        dialog.setOnShowListener {
            dialog.window?.setLayout(dp(380).coerceAtMost(resources.displayMetrics.widthPixels - dp(32)),
                dp(580).coerceAtMost(resources.displayMetrics.heightPixels - dp(80)))
            TvFocus.attachWindow(dialog.window?.decorView)
        }
        dialog.show()
    }

    /** TV category pane (TiviMate-style column left of the channels). */
    private var categoryPaneList: LinearLayout? = null
    private var categoryPaneScroll: android.widget.ScrollView? = null

    private var guideGridButtonId = View.NO_ID
    /** TV: channel name and Now / Next under the preview window. */
    private var tvPreviewInfo: TextView? = null
    /** TV: staying on a channel you picked for a few seconds goes full screen (TiviMate). */
    private val autoFullTask = Runnable {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@Runnable
        if (selectedChannel == null) return@Runnable
        val ready = previewPlayer?.playbackState == Player.STATE_READY
        if (ready) openFullScreenPlayer() else autoFullScreen = true
    }
    private fun scheduleAutoFull() {
        if (!TvFocus.isTv(this)) return
        mainHandler.removeCallbacks(autoFullTask)
        mainHandler.postDelayed(autoFullTask, 5_000L)
    }

    private fun renderCategoryPane() {
        val list = categoryPaneList ?: return
        // Rebuilt in place: the remote stays on the same row and the pane keeps its scroll.
        TvFocus.rebuildKeepingPlace(list, categoryPaneScroll) {
            list.removeAllViews()
            // OK on a category: open it and go straight into its channels (once they're loaded).
            fillCategoryList(list, compact = true) { renderCategoryPane(); focusChannelsWhenLoaded() }
        }
        // TV: Down on the last category goes round to the first. Left opens the side menu (this
        // is the left-most list). Right goes into the channel list.
        val rows = (0 until list.childCount).map { list.getChildAt(it) }.filter { it.isFocusable }
        rows.forEachIndexed { index, row ->
            row.setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    // Up from the first category: the search box above it (TV guide), else the top
                    // menu. Up from the search box opens the menu.
                    android.view.KeyEvent.KEYCODE_DPAD_UP ->
                        if (index == 0) {
                            if (tvGuide) tvSearch?.focusEntry()
                            true
                        } else false
                    // Down on the last category goes round to the search at the top (TV guide).
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN ->
                        if (index == rows.size - 1 && rows.size > 1) {
                            if (tvGuide && tvSearch != null) tvSearch?.focusEntry() ?: false else rows.first().requestFocus()
                        } else false
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (event.repeatCount == 0) MobileNavigation.openTvMenu(this); true }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> focusChannelList()
                    else -> false
                }
            }
        }
    }

    private var channelFocusTries = 0
    private val channelFocusRetry = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            // Never pull the viewer into the channels once they've moved somewhere else.
            if (currentFocus !== channelFocusFrom?.get()) return
            if (!focusChannelList() && --channelFocusTries > 0) mainHandler.postDelayed(this, 120L)
        }
    }
    private var channelFocusFrom: java.lang.ref.WeakReference<View>? = null
    private fun focusChannelsWhenLoaded() {
        if (!TvFocus.isTv(this)) return
        channelFocusFrom = java.lang.ref.WeakReference(currentFocus)
        mainHandler.removeCallbacks(channelFocusRetry)
        channelFocusTries = 30
        mainHandler.postDelayed(channelFocusRetry, 80L)
    }

    /** TV: into the channel list, on the playing channel if it is on screen, else the first one shown. */
    private fun focusChannelList(): Boolean {
        if (!::channels.isInitialized || channels.childCount == 0) return false
        val selected = adapter.indexOfSelected()
        val holder = if (selected >= 0) channels.findViewHolderForAdapterPosition(selected)?.itemView else null
        val target = holder?.takeIf { it.isShown } ?: (0 until channels.childCount).map { channels.getChildAt(it) }
            .firstOrNull { it.isShown && it.isFocusable }
        return target?.requestFocus() ?: false
    }

    private var tvCatColumn: View? = null

    // Coming back from the side menu: the category list it was opened from.
    override fun focusFromMenu(): Boolean { focusSelectedCategory(); return currentFocus != null }

    /** TV: the last category, when the category column is on screen. */
    private fun focusLastCategory(): Boolean {
        val list = categoryPaneList ?: return false
        if (!list.isShown) return false
        val target = (0 until list.childCount).map { list.getChildAt(it) }.lastOrNull { it.isFocusable } ?: return false
        categoryPaneScroll?.let { TvFocus.centreNow(it, target) }
        return target.requestFocus()
    }

    private fun focusSelectedCategory() {
        val list = categoryPaneList ?: return
        tvCatColumn?.let { if (it.visibility != View.VISIBLE) { it.visibility = View.VISIBLE; MobileNavigation.showTvStrip(this, false) } }
        val target = (0 until list.childCount).map { list.getChildAt(it) }
            .firstOrNull { it.isFocusable && it.tag == "selected" } ?: (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.isFocusable }
        // In the middle at once (where it stays while browsing), then select it: no jump.
        target?.let { t -> categoryPaneScroll?.let { TvFocus.centreNow(it, t) } }
        target?.requestFocus()
    }

    /** The category rows (All, Favourites, Recently played, then each provider's categories). */
    private fun fillCategoryList(content: LinearLayout, compact: Boolean, close: () -> Unit) {
        val enabledIds = availableSources.map { it.id }.toSet()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        fun isOnlySelected(pid: Long, cid: String): Boolean =
            currentCategory != "__recent__" && currentCategory != "__favorites__" && LiveBrowsePreferences.selectedCategoryIds(this, pid) == setOf(cid) &&
                availableSources.filter { it.id != pid && it.id in visibleSourceIds }
                    .all { LiveBrowsePreferences.selectedCategoryIds(this, it.id)?.isEmpty() == true }
        val allSelected = currentCategory != "__recent__" && currentCategory != "__favorites__" &&
            availableSources.filter { it.id in visibleSourceIds }.all { LiveBrowsePreferences.selectedCategoryIds(this, it.id) == null }

        fun row(label: String, selected: Boolean, indent: Int = 0, onLongPress: (() -> Unit)? = null, onTap: () -> Unit) {
            content.addView(MobileUi.text(this, (if (selected && !compact) "✓  " else "") + label, if (compact) 13f else 14f, selected).apply {
                setTextColor(if (selected) MobileUi.ACCENT_STRONG else MobileUi.TEXT)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12 + indent), 0, dp(12), 0)
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                if (compact && selected) background = GradientDrawable().apply { setColor(MobileUi.ACCENT_SOFT); cornerRadius = dp(10).toFloat() }
                tag = if (selected) "selected" else null
                foreground = MobileUi.touchForeground(this@MobileLiveActivity)
                isClickable = true; isFocusable = true
                setOnClickListener { onTap(); close() }
                onLongPress?.let { action -> setOnLongClickListener { close(); action(); true } }
            }, LinearLayout.LayoutParams(-1, dp(if (compact) 42 else 46)))
        }
        fun applyAndReload() { renderCategoryTabs(); reload() }

        row("All channels", allSelected) {
            currentCategory = null
            LiveBrowsePreferences.showAllCategories(this, enabledIds)
            applyAndReload()
        }
        row("Favourites", currentCategory == "__favorites__") { currentCategory = "__favorites__"; applyAndReload() }
        row("Recently played", currentCategory == "__recent__") { currentCategory = "__recent__"; applyAndReload() }

        val multiple = availableSources.size > 1
        availableSources.forEach { provider ->
            val visible = provider.id in visibleSourceIds
            if (multiple) {
                val header = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(4), 0)
                }
                header.addView(MobileUi.text(this, provider.name.uppercase(), 11f, true).apply { setTextColor(MobileUi.MUTED); letterSpacing = 0.08f },
                    LinearLayout.LayoutParams(0, -2, 1f))
                header.addView(android.widget.Switch(this).apply {
                    isChecked = visible
                    contentDescription = "Show ${provider.name} in Live TV"
                    MobileUi.styleSwitch(this)
                    setOnCheckedChangeListener { _, on ->
                        if (on) visibleSourceIds.add(provider.id) else visibleSourceIds.remove(provider.id)
                        LiveBrowsePreferences.setVisibleSourceIds(this@MobileLiveActivity, enabledIds, visibleSourceIds)
                        visibleSources = availableSources.filter { it.id in visibleSourceIds }
                        close(); applyAndReload()
                    }
                })
                content.addView(header, LinearLayout.LayoutParams(-1, -2))
            } else {
                content.addView(View(this).apply { setBackgroundColor(MobileUi.STROKE) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
            }
            if (!visible) return@forEach
            // Loaded in the background for every source when the screen opens; reading them here
            // ran on the main thread and froze the pane for up to 9 s while a refresh was saving.
            val categories = categoriesBySource[provider.id].orEmpty()
            val orderedCategories = ChannelCustomizations.orderCategories(this, provider.id, categories)
            if (categories.isEmpty()) {
                content.addView(MobileUi.text(this, "Categories appear after the first refresh.", 11f).apply {
                    setTextColor(MobileUi.MUTED); setPadding(dp(24), dp(6), 0, dp(6)) })
            }
            orderedCategories.forEach { category ->
                row(CategoryActions.label(this, provider.id, Kind.LIVE, category.id, category.name),
                    isOnlySelected(provider.id, category.id), if (multiple) 8 else 0,
                    // Touch and hold: hide the category or lock it with the parental PIN.
                    onLongPress = {
                        CategoryActions.show(this, provider.id, Kind.LIVE, category.id, category.name) {
                            if (HiddenContentStore.isCategoryHidden(this, provider.id, Kind.LIVE, category.id)) {
                                categoriesBySource = categoriesBySource + (provider.id to categoriesBySource[provider.id].orEmpty().filterNot { it.id == category.id })
                                if (isOnlySelected(provider.id, category.id)) {
                                    currentCategory = null
                                    LiveBrowsePreferences.showAllCategories(this, enabledIds)
                                }
                            }
                            applyAndReload()
                        }
                    }) {
                    CategoryActions.open(this, provider.id, Kind.LIVE, category.id) {
                        currentCategory = null
                        LiveBrowsePreferences.setSelectedCategoryIds(this, provider.id, setOf(category.id))
                        availableSources.filter { it.id != provider.id && it.id in visibleSourceIds }
                            .forEach { LiveBrowsePreferences.setSelectedCategoryIds(this, it.id, emptySet()) }
                        source = provider
                        applyAndReload()
                    }
                }
            }
        }
    }

    override fun onResume() {
        mainHandler.removeCallbacks(previewStallTask); mainHandler.postDelayed(previewStallTask, 1_000L)
        super.onResume()
        if (lentToGuide) {
            // Back from the TV guide: the preview comes home (and plays again if Home paused it).
            lentToGuide = false
            if (LivePreviewHandoff.pausedByGuide) previewPlayer?.play()
            LivePreviewHandoff.clear()
        }
        // Live TV owns its inline preview while this screen is visible. The compact
        // navigation mini-player is reserved for when another screen covers it.
        PlayerBackgroundRuntime.setPlayerUiVisible(true)
        // Back from the landscape full player: re-read the status/navigation bar insets once
        // the window has settled, so portrait never keeps padding measured mid-rotation.
        if (!horizontalGuide) window.decorView.post { androidx.core.view.ViewCompat.requestApplyInsets(window.decorView) }
        val refreshed = SourceSelection.enabled(this, db.sources())
        if (refreshed.isEmpty()) {
            mainHandler.removeCallbacks(guideRefresh)
            Toast.makeText(this, "All IPTV sources are disabled. Enable a source in Manage Sources to browse Live TV.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val sourcesChanged = availableSources.map { it.id }.toSet() != refreshed.map { it.id }.toSet()
        availableSources = refreshed
        visibleSourceIds = LiveBrowsePreferences.visibleSourceIds(this, refreshed.map { it.id }.toSet()).toMutableSet()
        visibleSources = refreshed.filter { it.id in visibleSourceIds }
        // A source was enabled/disabled in Manage Sources: rebuild its category list
        // and the channel list now (previously this needed a full refresh).
        if (sourcesChanged) lifecycleScope.launch { publishLiveCategories(); reload() }
        if (selectedChannel != null && refreshed.none { it.id == selectedChannel!!.sourceId }) {
            selectedChannel = null
            selectedPrograms = emptyList()
        }
        if (refreshed.none { it.id == source.id }) source = refreshed.first()
        renderCategoryTabs()
        // Reattach a retained Live session after returning from Home or another
        // Activity. The service/runtime remains the owner while the screen is away.
        // Changed channel in full screen: come back on the channel that was playing there,
        // not on the one first opened (and re-tune that one below if the player was released).
        val returned = PlayerBackgroundRuntime.takeLastLiveChannel()?.takeIf { back ->
            handingOffToFullPlayer && refreshed.any { it.id == back.sourceId } &&
                (back.uid != selectedChannel?.uid || back.sourceId != selectedChannel?.sourceId)
        }
        if (returned != null) {
            previousChannel = selectedChannel?.also { lastChannelButton?.visibility = View.VISIBLE }
            selectedChannel = returned
            selectedPrograms = emptyList()
            source = refreshed.firstOrNull { it.id == returned.sourceId } ?: source
            adapter.setSelected(returned.sourceId, returned.uid, emptyList())
            loadSchedule(returned)
            adapter.positionOf(returned.sourceId, returned.uid).takeIf { it >= 0 }?.let { channels.scrollToPosition(it) }
        }
        val retained = PlayerBackgroundRuntime.snapshot()?.takeIf { snapshot ->
            snapshot.kind == Kind.LIVE && snapshot.source.id in refreshed.map { it.id } &&
                (selectedChannel == null || (snapshot.item.uid == selectedChannel?.uid &&
                    snapshot.source.id == selectedChannel?.sourceId))
        }
        if (retained != null && previewPlayer !== retained.player) {
            previewPlayerView.player = null
            previewPlayer = retained.player
            previewPlayerView.player = retained.player
            selectedChannel = retained.item
            source = retained.source
            previewResolvedUrl = retained.resolvedUrl
            previewMimeType = retained.mimeType
            backgroundServiceStarted = true
            PlayerBackgroundRuntime.setPlayerUiVisible(true)
            previewStatus.visibility = if (retained.player.playbackState == Player.STATE_READY) View.GONE else View.VISIBLE
            adapter.setSelected(retained.item.sourceId, retained.item.uid, selectedPrograms)
            attachPreviewUiListener(retained.player, retained.item, previewToken)
        } else if (previewPlayer != null) {
            if (PlayerBackgroundRuntime.player() === previewPlayer || !handingOffToFullPlayer) {
                previewPlayerView.player = previewPlayer
                if (returned != null) previewPlayer?.let { attachPreviewUiListener(it, returned, previewToken) }
            } else {
                // Full Player released an ineligible foreground session on exit.
                // Re-tune the selected channel rather than attaching a stale player.
                previewPlayerView.player = null
                previewPlayer = null
                backgroundServiceStarted = false
                handingOffToFullPlayer = false
                selectedChannel?.let { tunePreview(it) }
            }
        }
        // The hand-off has ended once this Activity is visible again, regardless
        // of whether the same session was retained for background playback.
        handingOffToFullPlayer = false
        loadCategories()
        mainHandler.removeCallbacks(guideRefresh)
        mainHandler.postDelayed(guideRefresh, 60_000L)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // The activity declares orientation/screenSize/keyboardHidden handling;
        // retain the preview ExoPlayer and attach it to the newly sized PlayerView.
        val retainedQuery=query
        // Detach the old SurfaceView before a new PlayerView takes the same
        // ExoPlayer output. This keeps decoding active without two competing
        // video surfaces during an orientation relayout.
        if (::previewPlayerView.isInitialized) previewPlayerView.player = null
        buildScreen()
        suppressSearchWatcher=true
        search.setText(retainedQuery)
        suppressSearchWatcher=false
        query=retainedQuery
        renderCategoryTabs()
        loadCategories()
        reload()
        selectedChannel?.let { channel ->
            when(previewPlayer?.playbackState) {
                Player.STATE_READY -> previewStatus.visibility=View.GONE
                Player.STATE_BUFFERING -> {
                    previewStatus.text="Buffering ${channel.name}…"
                    previewStatus.visibility=View.VISIBLE
                }
                Player.STATE_ENDED -> {
                    previewStatus.text="Stream ended"
                    previewStatus.visibility=View.VISIBLE
                }
                else -> {
                    previewStatus.text="Tuning ${channel.name}…"
                    previewStatus.visibility=View.VISIBLE
                }
            }
        }
    }

    override fun onPause() {
        mainHandler.removeCallbacks(previewStallTask)
        mainHandler.removeCallbacks(guideRefresh)
        super.onPause()
    }

    private fun loadCategories() {
        stalkerCategoryRecoveryJob?.cancel()
        stalkerCategoryRecoveryJob = lifecycleScope.launch {
            // Show what is already indexed straight away; a slow or offline Stalker
            // portal must never leave the category menu empty.
            publishLiveCategories()
            // Keep each provider's category directory separate. Older Stalker
            // databases are repaired independently so one portal cannot overwrite
            // or merge another portal's genre IDs.
            availableSources.filter { it.type == SourceType.STALKER }.forEach { provider ->
                recoverStalkerLiveCategories(provider)
            }
            publishLiveCategories()
        }
    }

    private suspend fun recoverStalkerLiveCategories(providerSource: Source) {
        val prefs = getSharedPreferences("native_tv_sources", MODE_PRIVATE)
        val repairKey = "stalker_live_categories_repaired_v2_${providerSource.id}"
        // Re-run when the genre list has gone missing (older builds let the Movies/Series
        // directory refresh wipe it), not only once per source.
        if (prefs.getBoolean(repairKey, false) &&
            withContext(Dispatchers.IO) { db.categories(providerSource.id, Kind.LIVE).isNotEmpty() }) return
        try {
            if (!isFinishing) status.text = "Checking ${providerSource.name} Live TV categories…"
            val (provider, directory) = withContext(Dispatchers.IO) {
                val activeProvider = StalkerProvider.shared(providerSource)
                activeProvider.authenticate()
                val categories = try { activeProvider.liveCategories() }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { emptyList() }
                if (categories.isNotEmpty()) db.putLiveCategories(providerSource.id, categories)
                activeProvider to categories
            }
            val channels = withContext(Dispatchers.IO) {
                provider.channels(directory).also { rows -> rows.chunked(200).forEach { batch -> db.putMedia(batch) } }
            }
            val recovered = directory.isNotEmpty() || channels.any {
                it.categoryId.isNotBlank() && it.categoryId != "0" && it.categoryId != "*"
            }
            if (recovered) {
                prefs.edit().putBoolean(repairKey, true).apply()
                status.text = "${providerSource.name} Live TV categories refreshed"
                reload()
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Preserve the source's previous directory if its genre endpoint is offline.
            status.text = "Refresh failed. Channels kept."
        }
    }

    private suspend fun publishLiveCategories() {
        categoriesBySource = withContext(Dispatchers.IO) {
            availableSources.associate { provider ->
                provider.id to db.categories(provider.id, Kind.LIVE).filterNot { category ->
                    HiddenContentStore.isCategoryHidden(this@MobileLiveActivity, provider.id, Kind.LIVE, category.id, category.name)
                }
            }
        }
        categoryRows = categoriesBySource.values.flatten()
        if (repairStaleLiveFilters()) { renderCategoryTabs(); reload(); return }
        renderCategoryTabs()
    }

    /**
     * Self-heal for "no channels" after a provider refresh: a saved category pick whose
     * IDs no longer exist (Stalker portals renumber genres), or filters that leave
     * nothing visible at all, are reset to All channels. Returns true if anything changed.
     */
    private fun repairStaleLiveFilters(): Boolean {
        var changed = false
        val enabledIds = availableSources.map { it.id }.toSet()
        if (enabledIds.isNotEmpty() && visibleSourceIds.none { it in enabledIds }) {
            visibleSourceIds = enabledIds.toMutableSet()
            LiveBrowsePreferences.setVisibleSourceIds(this, enabledIds, visibleSourceIds)
            changed = true
        }
        availableSources.forEach { p ->
            val stored = LiveBrowsePreferences.selectedCategoryIds(this, p.id) ?: return@forEach
            val current = categoriesBySource[p.id].orEmpty().map { it.id }.toSet()
            if (stored.isNotEmpty() && current.isNotEmpty() && stored.none { it in current }) {
                LiveBrowsePreferences.showAllCategories(this, p.id); changed = true
            }
        }
        val visible = availableSources.filter { it.id in visibleSourceIds }
        if (visible.isNotEmpty() && visible.all { LiveBrowsePreferences.selectedCategoryIds(this, it.id)?.isEmpty() == true }) {
            LiveBrowsePreferences.showAllCategories(this, visible.map { it.id }); changed = true
        }
        if (changed) com.techgorb.iptv.nativeapp.data.AppLog.record(this, "LIVE", "FILTER_REPAIRED", "Saved Live TV filter no longer matched; reset to All channels")
        return changed
    }

    private fun reload() {
        revision++
        loadJob?.cancel()
        loading = false
        offset = 0
        hasMore = true
        // Search, category changes and paging are list operations, not playback
        // operations. Preserve the selected channel and running preview player.
        // TV: the list is about to empty; keep the remote on the chosen category, not the top of the screen.
        if (TvFocus.isTv(this) && channels.hasFocus() && categoryPaneList != null) focusSelectedCategory()
        adapter.replace(emptyList())
        channels.visibility = View.GONE
        empty.visibility = View.VISIBLE
        empty.visibility = View.GONE
        skeleton.show()
        loadJob = lifecycleScope.launch { loadPage(revision) }
    }

    /** Loads the rest of the channel list and selects its last channel (Up from the first one). */
    private fun jumpToLastChannel() {
        val myRevision = revision
        lifecycleScope.launch {
            var pages = 0
            while (hasMore && myRevision == revision && pages < 400 && !isFinishing) {
                if (loading) { kotlinx.coroutines.delay(50); continue }
                loadPage(myRevision); pages++
            }
            if (myRevision != revision || isFinishing) return@launch
            val last = adapter.itemCount - 1
            if (last < 0) return@launch
            (channels.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(last, channels.height / 2 - MobileUi.dp(this@MobileLiveActivity, 30))
            channels.post { channels.findViewHolderForAdapterPosition(last)?.itemView?.requestFocus() }
        }
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        lifecycleScope.launch { loadPage(revision) }
    }

    private suspend fun loadPage(myRevision: Int) {
        if (loading || !hasMore) return
        loading = true
        try {
            data class PageResult(val rows: List<MediaEntry>, val more: Boolean, val indexed: Long)
            val page = withContext(Dispatchers.IO) {
                val rows = ArrayList<MediaEntry>()
                var more = false
                var indexed = 0L
                if (currentCategory == "__favorites__") {
                    val favouriteRows = db.favoriteMedia(visibleSources.map { it.id }, Kind.LIVE)
                        .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
                    rows.addAll(favouriteRows.drop(offset).take(pageSize))
                    more = favouriteRows.size > offset + pageSize
                    indexed = favouriteRows.size.toLong()
                } else if (currentCategory == "__recent__") {
                    val visibleIds = visibleSources.map { it.id }.toSet()
                    val historyRows = WatchHistory.list(this@MobileLiveActivity).asSequence()
                        .filter { it.sourceId in visibleIds && it.kind == Kind.LIVE.name }
                        .sortedByDescending { it.watchedAt }
                        .distinctBy { "${it.sourceId}:${it.id}" }
                        .mapNotNull { history -> db.mediaById(history.sourceId, Kind.LIVE, history.id) }
                        .filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
                        .filter { item ->
                            val selected = LiveBrowsePreferences.selectedCategoryIds(this@MobileLiveActivity, item.sourceId)
                            selected == null || item.categoryId in selected
                        }.toList()
                    rows.addAll(historyRows.drop(offset).take(pageSize))
                    more = historyRows.size > offset + pageSize
                    indexed = historyRows.size.toLong()
                } else {
                    // Channels the user numbered come first, in number order (Channel management).
                    val numberedKeys = ChannelCustomizations.numberedKeys(this@MobileLiveActivity)
                    if (offset == 0 && query.isBlank() && numberedKeys.isNotEmpty()) {
                        rows.addAll(ChannelCustomizations.numberedChannels(this@MobileLiveActivity, db, visibleSources.map { it.id }.toSet())
                            .filter { item ->
                                val selected = LiveBrowsePreferences.selectedCategoryIds(this@MobileLiveActivity, item.sourceId)
                                selected == null || item.categoryId in selected
                            })
                    }
                    visibleSources.forEach { provider ->
                        if (query.length >= 2 && XtreamM3uApiCapability.providerSource(this@MobileLiveActivity, provider) != null) {
                            try {
                                val apiSource = XtreamM3uApiCapability.providerSource(this@MobileLiveActivity, provider)
                                if (apiSource != null) {
                                    val found = XtreamProvider(apiSource).searchItems(Kind.LIVE, query)
                                    if (found.isNotEmpty()) db.putMedia(found)
                                }
                            } catch (cancel: CancellationException) { throw cancel }
                              catch (_: Exception) { /* Local channel index remains the fallback. */ }
                        }
                        val selectedCategories = LiveBrowsePreferences.selectedCategoryIds(this@MobileLiveActivity, provider.id)
                        // A source set to show none of its categories: nothing to read.
                        if (selectedCategories != null && selectedCategories.isEmpty()) return@forEach
                        val raw = if (selectedCategories != null && selectedCategories.size <= 400)
                            db.mediaInCategories(provider.id, Kind.LIVE, selectedCategories, query.takeIf { it.isNotBlank() }, pageSize, offset)
                        else db.media(provider.id, Kind.LIVE, null, query.takeIf { it.isNotBlank() }, limit = pageSize, offset = offset)
                        if (offset == 0) liveCounts[provider.id] = db.count(provider.id, Kind.LIVE).toLong()
                        indexed += liveCounts[provider.id] ?: 0L
                        if (raw.size == pageSize) more = true
                        rows.addAll(raw.filter { item -> (selectedCategories == null || item.categoryId in selectedCategories) &&
                            (query.isNotBlank() || ChannelCustomizations.key(item.sourceId, item.uid) !in numberedKeys) })
                    }
                }
                PageResult(ChannelCustomizations.apply(this@MobileLiveActivity, HiddenContentStore.visible(this@MobileLiveActivity, rows)), more, indexed)
            }
            // Favourite marks, read here in the background instead of while drawing each row.
            val needFavs = page.rows.map { it.sourceId }.distinct().filterNot { adapter.knowsFavorites(it) }
            if (needFavs.isNotEmpty()) withContext(Dispatchers.IO) {
                needFavs.associateWith { runCatching { db.favoriteIds(it, Kind.LIVE) }.getOrDefault(emptySet()) }
            }.forEach { (id, ids) -> adapter.putFavorites(id, ids) }
            if (myRevision != revision || isFinishing) return
            if (offset == 0) {
                adapter.replace(page.rows)
                selectedChannel?.takeIf { selected -> page.rows.any { it.sourceId == selected.sourceId && it.uid == selected.uid } }?.let { selected ->
                    adapter.setSelected(selected.sourceId, selected.uid, selectedPrograms)
                }
            } else adapter.append(page.rows)
            offset += pageSize
            hasMore = page.more
            if (page.rows.isEmpty() && page.more) channels.post { loadMore() }
            channels.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
            skeleton.hide()
            empty.visibility = if (adapter.itemCount > 0) View.GONE else View.VISIBLE
            // No channels shown (e.g. a search with no matches): the info above the guide must not
            // keep describing the channel that was selected before.
            if (adapter.itemCount == 0) clearGuideInfo()
            empty.text = when {
                visibleSources.isEmpty() -> "No source selected."
                query.isNotBlank() -> "No matching channels. Try another channel name or category."
                else -> "No channels yet. Refresh the source."
            }
            val total = if (page.indexed > 0L) page.indexed else withContext(Dispatchers.IO) { visibleSources.sumOf { runCatching { db.count(it.id, Kind.LIVE).toLong() }.getOrDefault(0L) } }
            status.text = "${visibleSources.size} ${if (visibleSources.size == 1) "source" else "sources"} · $total channels indexed · ${adapter.itemCount} shown"
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            empty.visibility = View.VISIBLE
            skeleton.hide()
            empty.text = "Could not load channels. Select to retry."
        } finally {
            if (myRevision == revision) loading = false
        }
    }

    /** Transfer the current preview player into the full-screen native player without opening a second stream. */
    private fun openFullScreenPlayer() {
        // Already opening: a second OK (double press) must not start a second full-screen player,
        // which would take the stream from the first and drop back to this screen.
        if (handingOffToFullPlayer) return
        val channel = selectedChannel
        if (channel == null) {
            Toast.makeText(this, "Choose a channel first", Toast.LENGTH_SHORT).show()
            return
        }
        val activeSource = availableSources.firstOrNull { it.id == channel.sourceId }
            ?: db.source(channel.sourceId)
        if (activeSource == null) {
            Toast.makeText(this, "This channel's source is no longer available", Toast.LENGTH_LONG).show()
            return
        }
        source = activeSource
        val active = previewPlayer
        if (active == null) {
            Toast.makeText(this, "The channel is still loading. Try again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }
        // Register the in-app player even when background playback is disabled:
        // this is a foreground hand-off, not permission to keep playing after exit.
        PlayerBackgroundRuntime.keep(active, activeSource, channel, previewResolvedUrl, previewMimeType)
        PlayerBackgroundRuntime.lastLiveChannel = null
        handingOffToFullPlayer = true
        LivePreviewHandoff.channelOrder = adapter.snapshot()
        // The full player owns playback now: this screen must not react to its buffering, errors
        // or READY (a backup-channel switch or a second full-screen open would take the player away).
        autoFullScreen = false
        mainHandler.removeCallbacks(autoFullTask)
        startActivity(Intent(this, MobilePlayerActivity::class.java)
            .putExtra("sourceId", activeSource.id)
            .putExtra("itemId", channel.uid)
            .putExtra("kind", Kind.LIVE.name)
            .putExtra("title", channel.name)
            .putExtra("categoryId", channel.categoryId)
            .putExtra("sourceType", activeSource.type.name)
            .putExtra(MobilePlayerActivity.EXTRA_FROM_LIVE_PREVIEW, true))
    }

    private var previousChannel: MediaEntry? = null
    private var lastChannelButton: View? = null
    private var recentStrip: HorizontalScrollView? = null


    /** Result of the full-screen TV guide grid: the channel (and action) the viewer picked. */
    private val guideGridLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@registerForActivityResult
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val sourceId = data.getLongExtra(MobileGuideGridActivity.RESULT_SOURCE, -1L)
        val uid = data.getStringExtra(MobileGuideGridActivity.RESULT_CHANNEL).orEmpty()
        val action = data.getStringExtra(MobileGuideGridActivity.RESULT_ACTION)
        lifecycleScope.launch {
            val channel = withContext(Dispatchers.IO) { db.mediaById(sourceId, Kind.LIVE, uid) } ?: return@launch
            if (isFinishing) return@launch
            if (action == MobileGuideGridActivity.ACTION_GUIDE) { selectChannel(channel); showProgrammeGuide(channel); return@launch }
            // Watching from the guide goes full screen, like a TV guide.
            val same = selectedChannel?.let { it.sourceId == channel.sourceId && it.uid == channel.uid } == true
            val ready = previewPlayer?.let { it.playbackState == Player.STATE_READY && it.isPlaying } == true
            if (same && ready) { selectChannel(channel); openFullScreenPlayer() }
            else { autoFullScreen = true; selectChannel(channel) }
        }
    }

    /** The full channels × time guide. */
    /** TV: the preview keeps playing while the guide is open (it shows it in its own window). */
    private var lentToGuide = false

    private fun openGuideGrid() {
        val ids = visibleSources.ifEmpty { availableSources }.map { it.id }
        if (TvFocus.isTv(this) && previewPlayer != null) {
            lentToGuide = true
            LivePreviewHandoff.player = previewPlayer
            LivePreviewHandoff.title = selectedChannel?.name.orEmpty()
        }
        guideGridLauncher.launch(MobileGuideGridActivity.intent(this, ids, selectedChannel?.uid.orEmpty()))
    }

    /** Last 10 channels watched (any visible source), as tap-to-play chips. */
    private fun renderRecentChannels() {
        val strip = recentStrip ?: return
        val ids = availableSources.map { it.id }.toSet()
        val recent = WatchHistory.list(this).filter { it.kind == Kind.LIVE.name && it.sourceId in ids }
            .sortedByDescending { it.watchedAt }.distinctBy { "${it.sourceId}:${it.id}" }.take(10)
        if (recent.isEmpty()) { strip.visibility = View.GONE; return }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        recent.forEach { h ->
            row.addView(MobileUi.text(this, h.title, 12f, true).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = MobileUi.dp(this@MobileLiveActivity, if (TvFocus.isTv(this@MobileLiveActivity)) 240 else 150)
                background = MobileUi.card(this@MobileLiveActivity, 14)
                setPadding(MobileUi.dp(this@MobileLiveActivity, 12), MobileUi.dp(this@MobileLiveActivity, 7), MobileUi.dp(this@MobileLiveActivity, 12), MobileUi.dp(this@MobileLiveActivity, 7))
                isClickable = true
                setOnClickListener {
                    lifecycleScope.launch {
                        val ch = withContext(Dispatchers.IO) { db.mediaById(h.sourceId, Kind.LIVE, h.id) }
                        if (ch != null) selectChannel(ch) else Toast.makeText(this@MobileLiveActivity, "Channel no longer in this source", Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = MobileUi.dp(this@MobileLiveActivity, 6) })
        }
        strip.removeAllViews(); strip.addView(row); strip.visibility = View.VISIBLE
    }

    /** Preview ‹ ›: the channel above / below in the list, wrapping at the ends. */
    private fun stepPreviewChannel(direction: Int) {
        val current = selectedChannel
        val target = adapter.neighbor(current?.sourceId ?: -1L, current?.uid.orEmpty(), direction)
        if (target == null) {
            Toast.makeText(this, "No channels in this list", Toast.LENGTH_SHORT).show()
            return
        }
        selectChannel(target)
        adapter.positionOf(target.sourceId, target.uid).takeIf { it >= 0 }?.let { position ->
            runCatching { channels.scrollToPosition(position) }
        }
    }

    private fun selectChannel(channel: MediaEntry) {
        val same = selectedChannel?.let { it.sourceId == channel.sourceId && it.uid == channel.uid } == true
        if (!same) selectedChannel?.let { previousChannel = it; lastChannelButton?.visibility = View.VISIBLE }
        selectedChannel = channel
        source = availableSources.firstOrNull { it.id == channel.sourceId } ?: db.source(channel.sourceId) ?: source
        selectedPrograms = emptyList()
        adapter.setSelected(channel.sourceId, channel.uid, emptyList())
        val previewState = previewPlayer?.playbackState
        if (!same || previewPlayer == null || previewState == Player.STATE_IDLE || previewState == Player.STATE_ENDED) tunePreview(channel)
        loadSchedule(channel)
    }

    private fun loadSchedule(channel: MediaEntry) {
        val token = ++requestToken
        epgJob?.cancel()
        val programmeSource = source
        epgJob = lifecycleScope.launch {
            try {
                val programmes = withContext(Dispatchers.IO) {
                    if (programmeSource.type == SourceType.STALKER) EpgRepository(db).schedule(programmeSource, channel)
                    else db.epg(programmeSource.id, channel.id)
                }
                if (token != requestToken || isFinishing) return@launch
                selectedPrograms = programmes
                adapter.setSelected(channel.sourceId, channel.uid, programmes)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (token == requestToken) {
                    selectedPrograms = emptyList()
                    adapter.setSelected(channel.sourceId, channel.uid, emptyList())
                    Toast.makeText(this@MobileLiveActivity, "Programme information is unavailable for this channel", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun attachPreviewUiListener(active: ExoPlayer, channel: MediaEntry, token: Int) {
        previewUiListener?.let { old -> previewPlayer?.removeListener(old) }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (token != previewToken || isDestroyed || handingOffToFullPlayer) return
                when (state) {
                    Player.STATE_BUFFERING -> {
                        previewStatus.text = "Buffering ${channel.name}…"; previewStatus.visibility = View.VISIBLE
                    }
                    Player.STATE_READY -> {
                        previewStatus.visibility = View.GONE
                        if (autoFullScreen) { autoFullScreen = false; openFullScreenPlayer() }
                    }
                    Player.STATE_ENDED -> { previewStatus.text = "Stream ended"; previewStatus.visibility = View.VISIBLE }
                    Player.STATE_IDLE -> Unit
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (token != previewToken || isDestroyed || handingOffToFullPlayer) return
                previewStatus.text = "Can’t play ${channel.name}."
                previewStatus.visibility = View.VISIBLE
            }
        }
        previewUiListener = listener
        active.addListener(listener)
    }

    private fun tunePreview(channel: MediaEntry) {
        val token = ++previewToken
        previewJob?.cancel()
        releasePreviewPlayer(stopBackground = true)
        val activeSource = availableSources.firstOrNull { it.id == channel.sourceId }
            ?: db.source(channel.sourceId) ?: run {
                previewStatus.text = "This channel's source is no longer available"
                previewStatus.visibility = View.VISIBLE
                return
            }
        source = activeSource
        val backgroundAllowed = BackgroundPlaybackPreferences.enabled(this, activeSource.id, Kind.LIVE, channel.categoryId)
        previewStatus.text = "Tuning ${channel.name}…"
        previewStatus.visibility = View.VISIBLE

        // Start the Media3 player/session service while the Live screen is visible,
        // before provider URL resolution can suspend and the user can leave the app.
        val active = IptvPlaybackFactory.create(
            applicationContext, activeSource.id, true, activeSource.allowInsecureHttp,
            backgroundAllowed = backgroundAllowed
        )
        previewPlayer = active
        previewResolvedUrl = ""
        previewMimeType = channel.extension
        // A different channel: drop the previous channel's last picture (it stayed on screen
        // while the new one buffered). Coming back from full screen still keeps its picture.
        previewPlayerView.setKeepContentOnPlayerReset(false)
        previewPlayerView.player = active
        previewPlayerView.setKeepContentOnPlayerReset(true)
        if (backgroundAllowed) {
            PlayerBackgroundRuntime.keep(active, activeSource, channel, "", channel.extension)
            try {
                backgroundServiceStarted = PlaybackKeepAliveService.start(this, active)
                if (!backgroundServiceStarted) {
                    PlayerBackgroundRuntime.clearIf(active)
                    previewStatus.text = "Background play unavailable."
                    previewStatus.visibility = View.VISIBLE
                }
                PlaybackDiagnostics.record(
                    this, "LIVE_PREVIEW_BACKGROUND_SERVICE_START_REQUESTED", activeSource.type.name,
                    Kind.LIVE.name, 0L, 0L, 0, null,
                    "categoryEnabled=true sourceId=${activeSource.id}"
                )
            } catch (failure: Exception) {
                backgroundServiceStarted = false
                PlayerBackgroundRuntime.clearIf(active)
                PlaybackDiagnostics.record(
                    this, "LIVE_PREVIEW_BACKGROUND_SERVICE_START_FAILED", activeSource.type.name,
                    Kind.LIVE.name, 0L, 0L, 1, failure, "sourceId=${activeSource.id}"
                )
                Toast.makeText(this, "Live background service could not start. Playback will remain in the app.", Toast.LENGTH_LONG).show()
            }
        } else {
            backgroundServiceStarted = false
        }

        previewJob = previewScope.launch {
            try {
                val url = withContext(Dispatchers.IO) {
                    SourceMediaResolver.resolve(this@MobileLiveActivity, activeSource, channel)
                }
                val stillOwned = previewPlayer === active ||
                    (backgroundAllowed && backgroundServiceStarted && PlayerBackgroundRuntime.player() === active)
                if (token != previewToken || !stillOwned) return@launch
                if (url.isBlank()) error("No playable stream URL")
                val playbackUrl = PlaylistUrls.parse(url).url
                if (playbackUrl.startsWith("http://", true) && !activeSource.allowInsecureHttp) {
                    error("This source returned HTTP. Approve unencrypted HTTP in source settings first.")
                }
                previewResolvedUrl = url
                if ((backgroundAllowed && backgroundServiceStarted) || handingOffToFullPlayer) {
                    PlayerBackgroundRuntime.keep(active, activeSource, channel, url, channel.extension)
                }
                PlaybackRecoveryManager.attach(this@MobileLiveActivity, active, activeSource, channel, url, channel.extension, offline = false)
                if (!isDestroyed) attachPreviewUiListener(active, channel, token)
                val mediaItem = IptvPlaybackFactory.mediaItem(active, playbackUrl, activeSource.server)
                    .buildUpon().setMediaMetadata(PlaybackMediaMetadata.forEntry(activeSource, channel)).build()
                active.setMediaItem(mediaItem)
                active.prepare()
                active.playWhenReady = true
                WatchHistory.save(this@MobileLiveActivity, WatchHistory.Entry(
                    sourceId = activeSource.id, id = channel.uid, kind = Kind.LIVE.name,
                    title = channel.name, position = 0L, duration = 0L,
                    watchedAt = System.currentTimeMillis(), categoryId = channel.categoryId
                ), legacyId = channel.id)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (token == previewToken) {
                    if (!isDestroyed) {
                        previewStatus.text = UserError.text(error, "Unable to start this channel")
                        previewStatus.visibility = View.VISIBLE
                    }
                    if (backgroundServiceStarted && PlayerBackgroundRuntime.player() === active) {
                        PlaybackKeepAliveService.stop(this@MobileLiveActivity)
                    } else {
                        PlayerBackgroundRuntime.clearIf(active)
                        active.release()
                    }
                    previewPlayer = null
                    backgroundServiceStarted = false
                }
            }
        }
    }

    private fun releasePreviewPlayer(stopBackground: Boolean = true) {
        if (::previewPlayerView.isInitialized) previewPlayerView.player = null
        val active = previewPlayer
        if (active != null) {
            previewUiListener?.let(active::removeListener)
            previewUiListener = null
            if (PlayerBackgroundRuntime.player() === active) {
                if (stopBackground) PlaybackKeepAliveService.stop(this)
            } else {
                PlaybackRecoveryManager.detach(active)
                runCatching { active.release() }
            }
        }
        previewPlayer = null
        previewResolvedUrl = ""
        previewMimeType = ""
        backgroundServiceStarted = false
    }

    private fun renderTimeline(container: LinearLayout, programmes: List<EpgProgram>) {
        container.removeAllViews()
        val start = EpgTimeline.windowStart(System.currentTimeMillis())
        val widthPerHourDp = if (horizontalGuide) 150 else 120
        val timeline = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val ruler = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        repeat(6) { hour ->
            ruler.addView(MobileUi.text(this, clock.format(Date(start + hour * EpgTimeline.HOUR_MS)), 9.5f, true).apply {
                setTextColor(MobileUi.MUTED)
            }, LinearLayout.LayoutParams(MobileUi.dp(this@MobileLiveActivity, widthPerHourDp), -2))
        }
        timeline.addView(ruler)

        val track = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val segments = EpgTimeline.segments(programmes, start, 6)
        val totalWidth = MobileUi.dp(this, widthPerHourDp * 6)
        var usedWidth = 0
        segments.forEachIndexed { index, segment ->
            val width = if (index == segments.lastIndex) (totalWidth - usedWidth).coerceAtLeast(1)
            else (segment.durationMs.toDouble() / (6 * EpgTimeline.HOUR_MS) * totalWidth).toInt().coerceAtLeast(1)
            usedWidth += width
            val block = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                background = MobileUi.card(this@MobileLiveActivity, 8).apply {
                    setColor(if (segment.hasProgramme) MobileUi.PANEL_ALT else MobileUi.PANEL_ALT)
                }
                setPadding(MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 4), MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 4))
            }
            block.addView(MobileUi.text(this, segment.title, 9.5f, segment.hasProgramme).apply { maxLines = 2 })
            if (segment.hasProgramme) {
                block.addView(MobileUi.text(this, "${clock.format(Date(segment.startMs))}–${clock.format(Date(segment.endMs))}", 8f).apply { setTextColor(MobileUi.MUTED) })
            }
            val frame = FrameLayout(this).apply {
                addView(block, FrameLayout.LayoutParams(-1, -1).apply {
                    val inset = MobileUi.dp(this@MobileLiveActivity, 1)
                    setMargins(inset, inset, inset, inset)
                })
            }
            track.addView(frame, LinearLayout.LayoutParams(width, MobileUi.dp(this, 58)))
        }
        timeline.addView(track, LinearLayout.LayoutParams(-2, MobileUi.dp(this, 60)))
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = true
            isFillViewport = false
            addView(timeline)
        }
        container.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        container.addView(MobileUi.button(this, "Full guide · Catch-up · Record · Remind  ›") {
            selectedChannel?.let { showProgrammeGuide(it) }
        }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 38)).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 6) })
    }

    /** Full channel guide: past programmes (catch-up), now, and upcoming (remind / record). */
    private fun showProgrammeGuide(channel: MediaEntry) {
        val src = availableSources.firstOrNull { it.id == channel.sourceId } ?: db.source(channel.sourceId) ?: return
        Toast.makeText(this, "Loading guide…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val rows = withContext(Dispatchers.IO) { ProgrammeActions.rows(db, src, channel, pastHours = 7 * 24) }
            if (isFinishing) return@launch
            if (rows.isEmpty()) {
                Toast.makeText(this@MobileLiveActivity, "No programme guide is available for this channel", Toast.LENGTH_LONG).show()
                return@launch
            }
            val day = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault())
            val labels = rows.map { r ->
                val tag = when {
                    r.startMs <= now && r.endMs > now -> "●  NOW  "
                    r.endMs <= now && ProgrammeActions.canWatchPast(src, r) -> "▶\uFE0E  "
                    r.startMs > now -> "◷  "
                    else -> "     "
                }
                "$tag${day.format(Date(r.startMs))} ${clock.format(Date(r.startMs))}  ${r.title}"
            }
            val nowIndex = rows.indexOfFirst { it.endMs > now }.coerceAtLeast(0)
            val dialog = TvAlertBuilder(this@MobileLiveActivity)
                .setTitle(channel.name + if (rows.any { ProgrammeActions.canWatchPast(src, it) }) " · ▶\uFE0E = catch-up available" else "")
                .setItems(labels.toTypedArray()) { _, which ->
                    ProgrammeActions.showMenu(this@MobileLiveActivity, src, channel, rows[which],
                        watchLive = { selectChannel(channel) }, beforePlayback = { releasePreviewPlayer(stopBackground = true) })
                }
                .setNegativeButton("Close", null)
                .show()
            dialog.listView?.setSelection((nowIndex - 2).coerceAtLeast(0))
        }
    }

    private fun guidePrefs() = getSharedPreferences("native_tv_epg", MODE_PRIVATE)
    private fun guideUrl(): String = runCatching {
        CredentialVault.decrypt(guidePrefs().getString("xmltv_${source.id}", "").orEmpty())
    }.getOrDefault("")

    private fun configureEpgUrl() {
        val input = MobileUi.input(this, "https://provider.example/guide.xml").apply { setText(guideUrl()) }
        TvAlertBuilder(this)
            .setTitle("XMLTV guide URL")
            .setMessage("Optional XMLTV guide for this source.")
            .setView(input)
            .setNeutralButton("Clear") { _, _ ->
                guidePrefs().edit().remove("xmltv_${source.id}").apply()
                Toast.makeText(this, "Guide URL cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty() && !com.techgorb.iptv.nativeapp.provider.Network.validHttp(value)) {
                    Toast.makeText(this, "Enter a complete HTTP or HTTPS URL", Toast.LENGTH_LONG).show()
                } else {
                    guidePrefs().edit().putString("xmltv_${source.id}", if (value.isBlank()) "" else CredentialVault.encrypt(value)).apply()
                    Toast.makeText(this, "Guide URL saved", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    private fun importEpg() {
        val url = guideUrl()
        if (url.isBlank()) { configureEpgUrl(); return }
        if (url.startsWith("http://", ignoreCase = true) && !source.allowInsecureHttp) {
            Toast.makeText(this, "This guide uses HTTP. Edit this source and explicitly approve unencrypted HTTP before importing.", Toast.LENGTH_LONG).show()
            return
        }
        if (!com.techgorb.iptv.nativeapp.provider.Network.validHttp(url)) {
            Toast.makeText(this, "The saved XMLTV URL is invalid. Update it in EPG setup.", Toast.LENGTH_LONG).show()
            return
        }
        status.text = "Importing XMLTV programme guide…"
        lifecycleScope.launch {
            try {
                val count = XmltvImporter.import(source, db, url)
                status.text = "${db.count(source.id, Kind.LIVE)} channels indexed · $count EPG entries imported"
                selectedChannel?.let { selectChannel(it) }
                Toast.makeText(this@MobileLiveActivity, "Imported $count programme entries", Toast.LENGTH_LONG).show()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                status.text = "EPG import failed; the previous guide was preserved"
                Toast.makeText(this@MobileLiveActivity, "TV guide import failed: ${UserError.text(error, "try again later")}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun shouldRetainLivePreviewInBackground(): Boolean {
        val active = previewPlayer ?: return false
        val channel = selectedChannel ?: return false
        val activeSource = availableSources.firstOrNull { it.id == channel.sourceId }
            ?: db.source(channel.sourceId) ?: return false
        return backgroundServiceStarted &&
            PlayerBackgroundRuntime.player() === active &&
            BackgroundPlaybackPreferences.enabled(this, activeSource.id, Kind.LIVE, channel.categoryId) &&
            runCatching { active.playbackState != Player.STATE_ENDED }.getOrDefault(false)
    }

    override fun onStop() {
        PlayerBackgroundRuntime.setPlayerUiVisible(false)
        // Handed to the full-screen player: it owns the player now, even if it already took it out of
        // the background runtime (TV, or background play off). Never release it from here.
        if (handingOffToFullPlayer && previewPlayer != null) {
            if (::previewPlayerView.isInitialized) previewPlayerView.player = null
            PlaybackDiagnostics.record(
                this, "LIVE_PREVIEW_HANDED_TO_FULL_PLAYER",
                source.type.name, Kind.LIVE.name, 0L, 0L, 0, null,
                "sourceId=${source.id} serviceStarted=$backgroundServiceStarted"
            )
        } else if (lentToGuide && previewPlayer != null) {
            // The TV guide shows this player in its preview window.
            if (::previewPlayerView.isInitialized) previewPlayerView.player = null
        } else if (shouldRetainLivePreviewInBackground()) {
            // A Live session whose category allows background audio is already
            // owned by the foreground service. Do not cancel URL resolution or
            // release its player just because Home/another Activity covers us.
            if (::previewPlayerView.isInitialized) previewPlayerView.player = null
            PlaybackDiagnostics.record(
                this, "LIVE_PREVIEW_TRANSFERRED_TO_BACKGROUND",
                source.type.name, Kind.LIVE.name, 0L, 0L, 0, null,
                "serviceStarted=true sourceId=${source.id}"
            )
        } else {
            previewToken++
            previewJob?.cancel()
            releasePreviewPlayer()
        }
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        loadJob?.cancel()
        epgJob?.cancel()
        PlayerBackgroundRuntime.setPlayerUiVisible(false)
        val retainBackground = shouldRetainLivePreviewInBackground() ||
            (handingOffToFullPlayer && previewPlayer != null)
        previewUiListener?.let { listener -> previewPlayer?.removeListener(listener) }
        previewUiListener = null
        if (!retainBackground) {
            previewToken++
            previewJob?.cancel()
            previewScope.cancel()
            releasePreviewPlayer()
        } else {
            // Do not clear the player reference or cancel the resolver here. It
            // may still be finishing the URL request while the service owns the
            // Media3 instance. The UI surface is detached to avoid retaining it.
            if (::previewPlayerView.isInitialized) previewPlayerView.player = null
        }
        super.onDestroy()
    }

    private inner class ChannelAdapter : RecyclerView.Adapter<ChannelAdapter.Holder>() {
        private val rows = ArrayList<MediaEntry>()
        // Stable ids: a list refresh keeps each channel's row, so the selection stays on it
        // (it used to drop to the guide's ⋮ button at the top for a moment).
        private val stableIds = HashMap<String, Long>()
        private val rowIds = ArrayList<Long>()
        private val seenInList = HashSet<String>()
        init { setHasStableIds(true) }
        override fun getItemId(position: Int): Long = rowIds.getOrNull(position) ?: RecyclerView.NO_ID
        private fun idsFor(items: List<MediaEntry>) = items.forEach { e ->
            val key = "${e.sourceId}:${e.uid}"
            // A channel listed twice gets a fresh id for its second row (ids must be unique).
            rowIds += if (seenInList.add(key)) stableIds.getOrPut(key) { stableIds.size.toLong() + 1L } else -(rowIds.size.toLong() + 1L)
        }
        private val favoritesBySource = HashMap<Long, MutableSet<String>>()
        fun knowsFavorites(sourceId: Long) = favoritesBySource.containsKey(sourceId)
        fun putFavorites(sourceId: Long, ids: Set<String>) { favoritesBySource.getOrPut(sourceId) { ids.toMutableSet() } }
        private var selectedSourceId = -1L
        private var selectedUid = ""
        private var programmes: List<EpgProgram> = emptyList()

        fun positionOf(sourceId: Long, uid: String): Int = rows.indexOfFirst { it.sourceId == sourceId && it.uid == uid }

        fun neighbor(sourceId: Long, uid: String, direction: Int): MediaEntry? {
            if (rows.isEmpty()) return null
            val index = positionOf(sourceId, uid)
            if (index < 0) return rows.first()
            if (rows.size == 1) return null
            return rows[(index + direction).mod(rows.size)]
        }

        private val favoritesLoading = mutableSetOf<Long>()
        /** Never reads the database while drawing a row (it froze the list for 5 s while a refresh
         *  was saving): an unknown source shows no hearts, loads in the background and redraws. */
        private fun favoritesFor(sourceId: Long): Set<String> {
            favoritesBySource[sourceId]?.let { return it }
            if (favoritesLoading.add(sourceId)) lifecycleScope.launch {
                val ids = withContext(Dispatchers.IO) { runCatching { db.favoriteIds(sourceId, Kind.LIVE) }.getOrDefault(emptySet()) }
                favoritesLoading.remove(sourceId)
                putFavorites(sourceId, ids)
                notifyDataSetChanged()
            }
            return emptySet()
        }

        inner class Holder(
            val root: LinearLayout,
            val name: TextView,
            val meta: TextView,
            val favorite: TextView,
            val programmeInfo: TextView,
            val guide: LinearLayout,
            val logo: android.widget.ImageView? = null
        ) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = LinearLayout(this@MobileLiveActivity).apply {
                orientation = if (horizontalGuide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                background = MobileUi.card(this@MobileLiveActivity, 12)
                setPadding(MobileUi.dp(this@MobileLiveActivity, 9), MobileUi.dp(this@MobileLiveActivity, 8), MobileUi.dp(this@MobileLiveActivity, 9), MobileUi.dp(this@MobileLiveActivity, 8))
                isClickable = true
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(-1, -2).apply {
                    setMargins(0, MobileUi.dp(this@MobileLiveActivity, 3), 0, MobileUi.dp(this@MobileLiveActivity, 5))
                }
            }
            val namePanel = LinearLayout(this@MobileLiveActivity).apply { orientation = LinearLayout.VERTICAL }
            val titleRow = LinearLayout(this@MobileLiveActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val name = MobileUi.text(this@MobileLiveActivity, "", 14f, true).apply { maxLines = 2 }
            val favorite = MobileUi.button(this@MobileLiveActivity, "♡") { }
            favorite.textSize = 17f
            // TV: Up/Down select the channel, not this small button (favourites are in the OK-hold menu).
            if (TvFocus.isTvContextPublic(this@MobileLiveActivity)) favorite.isFocusable = false
            favorite.setPadding(MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 3), MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 3))
            // TV: the channel's logo before its name, as on TV guides.
            val logo = if (TvFocus.isTvContextPublic(this@MobileLiveActivity)) android.widget.ImageView(this@MobileLiveActivity).apply {
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                titleRow.addView(this, LinearLayout.LayoutParams(MobileUi.dp(this@MobileLiveActivity, 38), MobileUi.dp(this@MobileLiveActivity, 26)).apply {
                    marginEnd = MobileUi.dp(this@MobileLiveActivity, 8)
                })
            } else null
            titleRow.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            titleRow.addView(favorite, LinearLayout.LayoutParams(MobileUi.dp(this@MobileLiveActivity, 32), MobileUi.dp(this@MobileLiveActivity, 32)))
            namePanel.addView(titleRow)
            val meta = MobileUi.text(this@MobileLiveActivity, "", 10.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 2 }
            namePanel.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 2) })
            val programmeInfo = MobileUi.text(this@MobileLiveActivity, "", 10.5f).apply { setTextColor(MobileUi.ACCENT); maxLines = 2 }
            val guide = LinearLayout(this@MobileLiveActivity).apply { orientation = LinearLayout.VERTICAL }
            if (tvGuide) {
                // TV guide row: number and name, then this channel's programmes across the time window.
                card.gravity = Gravity.CENTER_VERTICAL
                card.setPadding(MobileUi.dp(this@MobileLiveActivity, 9), MobileUi.dp(this@MobileLiveActivity, 5), MobileUi.dp(this@MobileLiveActivity, 9), MobileUi.dp(this@MobileLiveActivity, 5))
                (card.layoutParams as? RecyclerView.LayoutParams)?.setMargins(0, MobileUi.dp(this@MobileLiveActivity, 2), 0, MobileUi.dp(this@MobileLiveActivity, 2))
                name.maxLines = 1; name.ellipsize = android.text.TextUtils.TruncateAt.END
                meta.visibility = View.GONE
                guide.orientation = LinearLayout.HORIZONTAL
                card.addView(namePanel, LinearLayout.LayoutParams(MobileUi.dp(this@MobileLiveActivity, guideNameColumnDp), -2).apply { marginEnd = MobileUi.dp(this@MobileLiveActivity, 6) })
                card.addView(guide, LinearLayout.LayoutParams(0, MobileUi.dp(this@MobileLiveActivity, 36), 1f))
            } else if (horizontalGuide) {
                card.gravity = Gravity.CENTER_VERTICAL
                // TV: the name gets the room it needs (one line), the schedule shares what is left.
                val tvRow = TvFocus.isTv(this@MobileLiveActivity)
                card.addView(namePanel, (if (tvRow) LinearLayout.LayoutParams(0, -2, 1f) else LinearLayout.LayoutParams(MobileUi.dp(this@MobileLiveActivity, 160), -2)).apply { marginEnd = MobileUi.dp(this@MobileLiveActivity, 8) })
                val schedulePanel = LinearLayout(this@MobileLiveActivity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
                schedulePanel.addView(programmeInfo, LinearLayout.LayoutParams(-1, -2))
                schedulePanel.addView(guide, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 4) })
                card.addView(schedulePanel, LinearLayout.LayoutParams(0, -2, 1f))
            } else {
                card.addView(namePanel, LinearLayout.LayoutParams(-1, -2))
                card.addView(programmeInfo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 4) })
                card.addView(guide, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLiveActivity, 5) })
            }
            return Holder(card, name, meta, favorite, programmeInfo, guide, logo)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
            val selected = item.sourceId == selectedSourceId && item.uid == selectedUid
            val providerName = availableSources.firstOrNull { it.id == item.sourceId }?.name ?: "Source"
            val channelNumber = position + 1
            holder.logo?.let { logo ->
                logo.dispose()
                val url = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                if (url == null) logo.setImageDrawable(null)
                else logo.load(url) {
                    size(MobileUi.dp(this@MobileLiveActivity, 76), MobileUi.dp(this@MobileLiveActivity, 52))
                    crossfade(0)
                    error(android.graphics.drawable.ColorDrawable(0))
                }
            }
            holder.name.text = android.text.SpannableString("$channelNumber   ${item.name}").apply {
                setSpan(android.text.style.ForegroundColorSpan(MobileUi.ACCENT), 0, channelNumber.toString().length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            holder.meta.text = "$providerName · ${item.categoryName.ifBlank { "Live channel" }}" +
                if (item.epgId.isNotBlank() && !TvFocus.isTv(this@MobileLiveActivity)) " · EPG ${item.epgId}" else ""
            holder.root.background = MobileUi.card(this@MobileLiveActivity, 12).apply {
                setColor(if (selected) MobileUi.ACCENT_SOFT else MobileUi.PANEL)
            }
            val favorites = favoritesFor(item.sourceId)
            val isFavorite = item.uid in favorites
            holder.favorite.text = if (isFavorite) "♥\uFE0E" else "♡"
            TvFocus.favouriteBadge(holder.favorite, isFavorite)
            holder.favorite.setTextColor(if (isFavorite) MobileUi.ACCENT else Color.WHITE)
            holder.favorite.contentDescription = if (isFavorite) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites"
            holder.favorite.setOnClickListener {
                lifecycleScope.launch {
                    val added = withContext(Dispatchers.IO) { db.toggleFavorite(item) }
                    favoritesBySource[item.sourceId]?.let { if (added) it.add(item.uid) else it.remove(item.uid) }
                    holder.favorite.text = if (added) "♥\uFE0E" else "♡"
                    holder.favorite.setTextColor(if (added) MobileUi.ACCENT else Color.WHITE)
                }
            }
            holder.programmeInfo.visibility = if (selected || horizontalGuide) View.VISIBLE else View.GONE
            // TV rows: Now / Next is under the preview window, so the name has the whole row.
            if (horizontalGuide && TvFocus.isTv(this@MobileLiveActivity))
                (holder.programmeInfo.parent as? View)?.visibility = View.GONE
            // TV: the schedule is under the preview window; rows stay one size.
            holder.guide.visibility = if (selected && !TvFocus.isTv(this@MobileLiveActivity)) View.VISIBLE else View.GONE
            if (selected) {
                val now = System.currentTimeMillis()
                val current = EpgTimeline.current(programmes, now)
                val next = EpgTimeline.next(programmes, now)
                holder.programmeInfo.text = buildString {
                    append(current?.let { "Now · ${clock.format(Date(it.startMs))} · ${it.title}" } ?: "Now · No programme information")
                    if (next != null) append("\nNext · ${clock.format(Date(next.startMs))} · ${next.title}")
                }
                if (!tvGuide) renderTimeline(holder.guide, programmes)
                tvPreviewInfo?.text = "${position + 1}  ${item.name}\n${holder.programmeInfo.text}"
            } else {
                holder.programmeInfo.text = when {
                    !horizontalGuide -> ""
                    TvFocus.isTv(this@MobileLiveActivity) -> ""
                    else -> "Select channel to load schedule"
                }
                holder.guide.removeAllViews()
            }
            holder.root.setOnClickListener {
                // Tapping (OK on TV) the channel that is already playing opens it full screen.
                val chosen = item.sourceId == selectedSourceId && item.uid == selectedUid
                val playing = chosen && previewPlayer?.playbackState == Player.STATE_READY
                if (playing) openFullScreenPlayer()
                else if (chosen && TvFocus.isTv(this@MobileLiveActivity)) autoFullScreen = true   // OK twice: full screen as soon as it plays
                else { selectChannel(item); scheduleAutoFull() }
            }
            holder.root.setOnLongClickListener {
                ContentActions.show(this@MobileLiveActivity, item, includeRecentRemoval = currentCategory == "__recent__") { reload() }
                true
            }
            if (tvGuide) {
                holder.meta.visibility = View.GONE
                holder.guide.visibility = View.VISIBLE
                renderGuideStrip(holder.guide, item)
                holder.root.setOnFocusChangeListener { _, has ->
                    if (has) showGuideInfo(item)
                    // The selected programme moves with the row (same time, next channel).
                    if (guideCursorMs != null) renderGuideStrip(holder.guide, item, allowPick = has)
                }
            }
            holder.root.contentDescription = if (selected) "$providerName · ${item.name}, selected and playing. Programme schedule below." else "$providerName · ${item.name}. " + if (TvFocus.isTv(this@MobileLiveActivity)) "Press OK to watch." else "Select to tune and view the programme schedule."
        }

        override fun getItemCount() = rows.size
        fun replace(items: List<MediaEntry>) {
            rows.clear(); rowIds.clear(); seenInList.clear()
            rows.addAll(items); idsFor(items); programmes = emptyList(); notifyDataSetChanged()
        }
        fun append(items: List<MediaEntry>) {
            if (items.isEmpty()) return
            val start = rows.size
            rows.addAll(items); idsFor(items)
            notifyItemRangeInserted(start, items.size)
        }
        fun indexOfSelected(): Int = rows.indexOfFirst { it.sourceId == selectedSourceId && it.uid == selectedUid }
        fun entryAt(index: Int): MediaEntry? = rows.getOrNull(index)
        fun snapshot(): List<MediaEntry> = ArrayList(rows)
        fun setSelected(sourceId: Long, uid: String, schedule: List<EpgProgram>) {
            val old = rows.indexOfFirst { it.sourceId == selectedSourceId && it.uid == selectedUid }
            val next = rows.indexOfFirst { it.sourceId == sourceId && it.uid == uid }
            selectedSourceId = sourceId
            selectedUid = uid
            programmes = schedule
            if (old >= 0) notifyItemChanged(old)
            if (next >= 0 && next != old) notifyItemChanged(next)
        }
        fun refreshSelectedSchedule(schedule: List<EpgProgram>) {
            programmes = schedule
            val selected = rows.indexOfFirst { it.sourceId == selectedSourceId && it.uid == selectedUid }
            if (selected >= 0) notifyItemChanged(selected)
        }
    }
}
