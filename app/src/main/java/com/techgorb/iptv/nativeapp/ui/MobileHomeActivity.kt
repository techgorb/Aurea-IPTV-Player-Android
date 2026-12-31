package com.techgorb.iptv.nativeapp.ui

import android.widget.FrameLayout

import android.graphics.drawable.GradientDrawable

import android.graphics.Color

import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.EditText
import android.widget.Toast
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.widget.ImageView
import android.widget.ProgressBar
import coil.load
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Phone-first OTT landing page with source management kept secondary. */
class MobileHomeActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var body: LinearLayout
    private lateinit var homeScroll: ScrollView
    private val homeRailScrollPositions = mutableMapOf<String, Int>()
    private lateinit var homeSearch: EditText
    private val searchHandler = Handler(Looper.getMainLooper())
    private var searchJob: Job? = null
    private var activeSearch = ""
    private val searchDebounce = Runnable {
        val term = homeSearch.text.toString().trim()
        activeSearch = term
        if (term.isBlank() && TvFocus.isTvContextPublic(this) && tvSearchOpen) {
            // TV: the search box was emptied. Only the results go; the box stays where it is,
            // selected, ready for new words (rebuilding Home here took the box away and the
            // selection jumped elsewhere). Home comes back when the search closes.
            searchJob?.cancel()
            smartResult = null; lastSearchRender = null; smartPendingFor = null
            val resultsStart = resultsStartIndex()
            while (body.childCount > resultsStart) body.removeViewAt(resultsStart)
            homeRailsGone = true
        } else if (term.isBlank()) render() else {
            // Results (or none): the backdrop of the title selected before the search goes.
            spotlightFrame?.visibility = View.GONE; spotlightShown = null
            searchHome(term)
        }
    }
    /** TV: Home's rows were replaced by search results; they're rebuilt when the search closes. */
    private var homeRailsGone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        homeScroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(MobileUi.BG) }
        body = MobileUi.vertical(this, if (TvFocus.isTv(this)) 32 else 20)   // TV: more breathing room
        homeScroll.addView(body)
        val shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        if (TvFocus.isTv(this)) shell.addView(buildSpotlight(), LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.40f).toInt()))
        shell.addView(homeScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val bottomNavigation = MobileNavigation.create(this, "Home")
        shell.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(shell)
        if (TvFocus.isTv(this)) window.decorView.post { addClockSearchButton() }
        trackTiles()
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        onBackPressedDispatcher.addCallback(this, tvSearchBack)
        render()
        AppDisclaimer.showOnce(this)
        ProfileStartup.onAppStart(this, onChanged = { render() }, onReady = { handleAutostart(intent); handleSearchTab(intent) })
        // Look for new seasons/episodes of watched and followed series (at most every few hours).
        com.techgorb.iptv.nativeapp.data.FollowedSeries.checkSoon(this)
        AppUpdater.checkAutomatically(this)
    }

    override fun onResume() {
        super.onResume()
        // TV: keep the home screen's Continue watching row in step (profile or sources may have changed).
        WatchNextSync.request(this)
        // Coming back from a title opened from search results: keep the results (and the
        // selection on that title) instead of rebuilding Home and losing the search.
        // The first resume follows onCreate's own draw: drawing Home twice at launch made it slow
        // to open and moved the remote's focus while it settled.
        if (firstResume) { firstResume = false; return }
        // Back from a title: Home is redrawn and the selection goes back to that same title.
        if (::body.isInitialized && (activeSearch.isBlank() || !::homeSearch.isInitialized || homeSearch.text.isNullOrBlank())) renderKeepingSpot()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutostart(intent)
        handleSearchTab(intent)
        handleMenuHome(intent)
    }

    /** TV menu's Home: start at the top of Home (the menu was used to go "home", not back to a row). */
    /** When the remote last sent a key (uptime ms). */
    private var lastKeyAt = 0L

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN) lastKeyAt = android.os.SystemClock.uptimeMillis()
        // TV: Left on the first poster of any row opens the side menu (never a poster in
        // the row above or below).
        if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT && TvFocus.isTv(this) &&
            !MobileNavigation.isTvMenuOpen(this) && firstInRow(currentFocus)) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) MobileNavigation.openTvMenu(this)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** The first tile of a Home row (a horizontal list inside a sideways-scrolling row). */
    private fun firstInRow(focus: View?): Boolean {
        if (focus == null || !::body.isInitialized) return false
        var child: View = focus
        var parent = child.parent as? android.view.ViewGroup
        while (parent != null && parent !== body) {
            val row = parent
            if (row is LinearLayout && row.orientation == LinearLayout.HORIZONTAL &&
                row.parent is android.widget.HorizontalScrollView) {
                val at = row.indexOfChild(child)
                return (0 until at).none { i -> row.getChildAt(i).let { c -> c.isShown && c.isFocusable } }
            }
            child = parent; parent = parent.parent as? android.view.ViewGroup
        }
        return false
    }

    private fun handleMenuHome(start: Intent?) {
        if (start?.getBooleanExtra(EXTRA_FROM_MENU, false) != true) return
        start.removeExtra(EXTRA_FROM_MENU)
        if (!::body.isInitialized) return
        // Home from the menu during a search (an AI search too): the search ends and Home comes
        // back (it used to stay on the results, so choosing Home seemed to do nothing).
        val searching = activeSearch.isNotBlank() || homeSearch.text.isNotBlank() ||
            tvClock?.box?.text?.isNotBlank() == true || tvSearchOpen || smartPendingFor != null
        if (searching) {
            searchJob?.cancel(); searchHandler.removeCallbacks(searchDebounce)
            forceAiFor = null; smartPendingFor = null; smartResult = null; lastSearchRender = null
            tvClock?.box?.setText("")
            homeSearch.setText("")
            searchHandler.removeCallbacks(searchDebounce)
            activeSearch = ""
            closeTvSearch()
            spotlightFrame?.visibility = View.GONE; spotlightShown = null
            if (!TvFocus.isTvContextPublic(this)) {
                currentFocus?.let { f -> (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(f.windowToken, 0) }
                homeSearch.clearFocus()
            }
            render()
            homeScroll.scrollTo(0, 0)
        }
        if (!TvFocus.isTvContextPublic(this)) return
        lastTileKey = null; lastTileIndex = 0
        body.setTag(com.techgorb.iptv.nativeapp.R.id.tv_last_focus, java.lang.ref.WeakReference<View>(null))
        // Twice: Home redraws as it comes back, which can drop the selection onto the menu.
        // Never once the viewer has pressed a key (Left had just opened the menu, and this
        // closed it again).
        val arrivedAt = android.os.SystemClock.uptimeMillis()
        fun toTop(again: Boolean): Unit { window.decorView.postDelayed({
            if (isFinishing || isDestroyed || activeSearch.isNotBlank()) return@postDelayed
            if (lastKeyAt >= arrivedAt) return@postDelayed
            val f = currentFocus
            val onScreen = f != null && generateSequence(f as View?) { it.parent as? View }.any { it === body }
            if (!again || !onScreen) {
                MobileNavigation.closeTvMenu(this)
                homeScroll.scrollTo(0, 0)
                body.getFocusables(View.FOCUS_DOWN).firstOrNull { it.isShown }?.requestFocus()
            }
            if (!again) toTop(true)
        }, if (again) 450L else 350L) }
        toTop(false)
    }

    /** TV menu's Search tab opened Home: go to the search box. */
    private fun handleSearchTab(start: Intent?) {
        if (start?.getBooleanExtra(EXTRA_SEARCH, false) != true) return
        start.removeExtra(EXTRA_SEARCH)
        window.decorView.postDelayed({ if (!isFinishing && !isDestroyed) focusSearchBox() }, 250)
    }

    /** Selects the search box and opens the keyboard (TV menu's Search tab). */
    private var homeSearchAvailable = false
    private var tvSearchOpen = false

    /** TV: the empty search box slides away again and the spotlight returns. */
    private fun closeTvSearch() {
        if (!TvFocus.isTvContextPublic(this) || !tvSearchOpen) return
        tvSearchOpen = false
        tvSearchBack.isEnabled = false
        if (tvClock == null) homeSearch.visibility = View.GONE
        tvClock?.close()
        if (spotlightShown != null && activeSearch.isBlank() && homeSearch.text.isNullOrBlank()) spotlightFrame?.visibility = View.VISIBLE
        if (homeRailsGone) { homeRailsGone = false; if (homeSearch.text.isNullOrBlank()) render() }
    }

    /** TV: Back while searching clears the search and returns to Home (not the menu). */
    private val tvSearchBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val box = tvClock?.box ?: homeSearch
            if (box.text.isNullOrBlank()) { closeTvSearch(); homeScroll.scrollTo(0, 0); body.post { TvFocus.ensureInitialFocus(this@MobileHomeActivity) }; return }
            box.setText("")   // the results go; the box stays, ready for a new search
            box.requestFocus()
        }
    }

    /**
     * TV: a magnifying glass to the left of the clock, in the clock's style. OK opens the search
     * box at the top of Home (the glass fades as the bar slides in).
     */
    /**
     * TV: the same search as Movies, Series and Live TV: the magnifying glass left of the clock
     * grows into a small search box there. Home's own (hidden) box takes its words, so the
     * results work as before.
     */
    private var tvClock: TvClockSearch? = null

    private fun addClockSearchButton() {
        if (tvClock != null) return
        val box = MobileUi.input(this, "Search movies, series and channels")
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (::homeSearch.isInitialized && homeSearch.text.toString() != s.toString()) homeSearch.setText(s)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        box.setOnFocusChangeListener { _, has ->
            if (has) { spotlightFrame?.visibility = View.GONE; homeScroll.scrollTo(0, 0) }
        }
        TvClockSearch.install(this, box, emptyList(), "home") { clock ->
            tvClock = clock
            clock.glass.contentDescription = "Search movies, series and channels"
            clock.glass.setOnClickListener { if (homeSearchAvailable) focusSearchBox() }
            clock.onClosed = { closeTvSearch() }
        }
    }

    /** The search box has the selection (the clock bar's on TV). */
    private fun searchFocused(): Boolean =
        (::homeSearch.isInitialized && homeSearch.hasFocus()) || tvClock?.box?.hasFocus() == true

    fun focusSearchBox() {
        if (!::homeSearch.isInitialized || !homeSearchAvailable) return
        tvClock?.let { clock ->
            tvSearchOpen = true
            tvSearchBack.isEnabled = true
            spotlightFrame?.visibility = View.GONE
            homeScroll.scrollTo(0, 0)
            clock.open()
            TvFocus.noFullscreenKeyboard(clock.box)
            clock.box.post {
                (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.showSoftInput(clock.box, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            return
        }
        if (TvFocus.isTvContextPublic(this) && homeSearch.visibility != View.VISIBLE) {
            // From the menu's magnifying glass: the box slides in at the top (a short, cheap fade).
            tvSearchOpen = true
            tvSearchBack.isEnabled = true
            spotlightFrame?.visibility = View.GONE
            homeSearch.visibility = View.VISIBLE
            homeSearch.alpha = 0f; homeSearch.translationY = -MobileUi.dp(this, 24).toFloat()
            homeSearch.animate().alpha(1f).translationY(0f).setDuration(160).start()
        }
        TvFocus.noFullscreenKeyboard(homeSearch)
        homeSearch.requestFocus()
        homeSearch.post {
            (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.showSoftInput(homeSearch, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Opened by "Start with the TV": go straight to Live TV when that's the choice. */
    private fun handleAutostart(start: Intent?) {
        val open = start?.getStringExtra(com.techgorb.iptv.nativeapp.data.AutoStart.EXTRA_OPEN) ?: return
        start.removeExtra(com.techgorb.iptv.nativeapp.data.AutoStart.EXTRA_OPEN)
        if (open == com.techgorb.iptv.nativeapp.data.AutoStart.OPEN_HOME) return
        if (runCatching { db.sources() }.getOrDefault(emptyList()).isEmpty()) return
        startActivity(Intent(this, MobileLiveActivity::class.java)
            .putExtra("autoplay_last", true)
            .putExtra("autoplay_full", open == com.techgorb.iptv.nativeapp.data.AutoStart.OPEN_LIVE_FULL))
    }

    private var firstResume = true

    /**
     * Redraws Home (e.g. back from a title) with the remote on the same row and poster as before.
     * Everything Home shows is read on a background thread first (history, favourites, downloads,
     * the catalogue); the main thread only draws, so opening Home and coming back to it never stutters.
     */
    private var renderJob: Job? = null
    private fun render() {
        renderJob?.cancel()
        renderJob = lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) { runCatching { loadHomeData() }.getOrNull() } ?: return@launch
            if (isFinishing || isDestroyed || activeSearch.isNotBlank()) return@launch
            TvFocus.rebuildKeepingPlace(body, homeScroll) { renderContent(data) }
            restoreTile()
        }
    }

    /**
     * TV: the title selected last on Home, by row and title (not by position: rows come and go,
     * e.g. a watched title leaves Continue watching). After every redraw (back from a title,
     * Mark as watched…) the selection goes back to that same title, so the arrows carry on from it.
     */
    private var lastTileKey: String? = null
    private var lastTileIndex = 0
    private fun tileKey(row: String, item: MediaEntry) = "$row|${item.sourceId}:${item.kind.name}:${item.uid}"
    private fun trackTiles() {
        if (!TvFocus.isTvContextPublic(this)) return
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
            var v: View? = new
            while (v != null && v.getTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key) == null) v = v.parent as? View
            val key = v?.getTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key) as? String ?: return@addOnGlobalFocusChangeListener
            lastTileKey = key
            lastTileIndex = (v.parent as? android.view.ViewGroup)?.indexOfChild(v) ?: 0
        }
    }
    private fun findTile(root: View, match: (String) -> Boolean): List<View> {
        val out = ArrayList<View>()
        fun walk(v: View) {
            (v.getTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key) as? String)?.let { if (match(it) && v.isShown) out += v }
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return out
    }
    private fun restoreTile() {
        if (!TvFocus.isTvContextPublic(this)) return
        val key = lastTileKey ?: return
        // The viewer is elsewhere (search box, top menu): leave them there.
        val now = currentFocus
        if (now != null && generateSequence(now as View?) { it.parent as? View }.none { it === body }) return
        val target = findTile(body) { it == key }.firstOrNull()
            ?: findTile(body) { it.substringBefore('|') == key.substringBefore('|') }.let { same -> same.getOrNull(lastTileIndex.coerceAtMost(same.size - 1)) }
            ?: return
        if (target !== currentFocus) target.requestFocus()
        homeScroll.post {
            if (isFinishing) return@post
            if (target.isAttachedToWindow && currentFocus !== target) target.requestFocus()
            val r = android.graphics.Rect(); target.getDrawingRect(r)
            target.requestRectangleOnScreen(r, true)
            // Only the selected title keeps the outline (a redraw left one on the old tile).
            TvFocus.clearStaleMarks(window.decorView)
        }
    }

    /**
     * After an action on a title (mark as watched, favourite, hide…): Home is redrawn and the
     * selection goes back to the same row and position, found by the row's heading (rows
     * can appear or go, e.g. Continue watching), instead of jumping elsewhere.
     */
    private fun renderKeepingSpot() = render()

    /** What Home shows, read together off the main thread. */
    private class HomeData(
        val watchedKeys: Set<String>,
        val allSources: List<com.techgorb.iptv.nativeapp.data.Source>,
        val sources: List<com.techgorb.iptv.nativeapp.data.Source>,
        val kids: Boolean,
        val newEpisodes: List<MediaEntry>,
        val newBadges: Map<String, String>,
        val continueWatching: List<Pair<WatchHistory.Entry, MediaEntry>>,
        val watchLater: List<MediaEntry>,
        val offlineAttention: Int,
        val offline: List<MediaEntry>,
        val favourites: List<MediaEntry>,
        val recentlyPlayed: List<MediaEntry>,
        val favouriteIds: Map<String, Set<String>>
    )

    private fun loadHomeData(): HomeData {
        val c = this
        val allSources = runCatching { db.sources() }.getOrElse { emptyList() }
        // Disabled sources must disappear from every user-facing rail and search,
        // but remain in source management so the user can enable them again.
        val sources = SourceSelection.enabled(c, allSources)
        val ids = sources.map { it.id }
        val idSet = ids.toSet()
        // New episodes of watched / followed series.
        val badges = HashMap<String, String>()
        val newEpisodes = runCatching { com.techgorb.iptv.nativeapp.data.FollowedSeries.updates(c) }.getOrDefault(emptyList())
            .filter { it.sourceId in idSet }.take(12).map { u ->
                val series = db.mediaById(u.sourceId, Kind.SERIES, u.seriesId)
                    ?: MediaEntry(u.sourceId, u.seriesId, Kind.SERIES, u.categoryId, "Series", u.name, artwork = u.artwork, uid = u.seriesUid)
                val count = u.newEpisodeUids.size
                badges["${series.sourceId}:${series.uid}"] = when {
                    u.newSeason > 0 -> "Season ${u.newSeason} is here"
                    count == 1 -> "New episode"
                    else -> "$count new episodes"
                }
                series
            }
        val history = runCatching { WatchHistory.list(c) }.getOrDefault(emptyList())
        val continueWatching = WatchHistory.toContinue(history.filter { it.sourceId in idSet && it.kind != Kind.LIVE.name })
            .take(12).mapNotNull { h ->
                val kind = runCatching { Kind.valueOf(h.kind) }.getOrNull() ?: return@mapNotNull null
                val item = runCatching { db.mediaById(h.sourceId, kind, h.id) }.getOrNull() ?: return@mapNotNull null
                h to item
            }
        val recentlyPlayed = HiddenContentStore.visible(c, WatchHistory.latestPerTitle(history.filter { it.sourceId in idSet })
            .mapNotNull { h -> runCatching { WatchHistory.resolveTitle(db, h) }.getOrNull() }
            .distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" }.take(12))
        // Downloads stay visible even when their source is off.
        val attention = runCatching { OfflineContentStore.unavailableRecords(c).size }.getOrDefault(0)
        val offline = runCatching {
            val records = OfflineContentStore.records(c)
            val entries = OfflineContentStore.libraryEntries(c, Kind.MOVIE) + OfflineContentStore.libraryEntries(c, Kind.SERIES)
            val completedAt = records.associateBy { OfflineContentStore.keyFor(it.sourceId, it.kind, it.uid) }
            HiddenContentStore.visible(c, entries.distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" })
                .sortedByDescending { entry ->
                    completedAt[OfflineContentStore.keyFor(entry.sourceId, entry.kind, entry.uid)]?.completedAt
                        ?: records.filter { it.sourceId == entry.sourceId && (it.parentSeriesTitle == entry.name || it.title == entry.name) }.maxOfOrNull { it.completedAt } ?: 0L
                }.take(14)
        }.getOrDefault(emptyList())
        val favourites = HiddenContentStore.visible(c, runCatching { db.favoritesFromSources(ids, 40) }.getOrDefault(emptyList())).take(12)
        val watchLater = runCatching { WatchLater.entries(c, db, ids) }.getOrDefault(emptyList())
        // Favourite marks for every poster, one read per source and type.
        val favouriteIds = HashMap<String, Set<String>>()
        for (id in ids) for (kind in listOf(Kind.MOVIE, Kind.SERIES, Kind.LIVE))
            favouriteIds["$id:${kind.name}"] = runCatching { db.favoriteIds(id, kind) }.getOrDefault(emptySet())
        // Warm the artwork look-ups the posters will make while being drawn.
        (newEpisodes + continueWatching.map { it.second } + watchLater + offline + favourites + recentlyPlayed)
            .forEach { runCatching { TmdbClient.cachedArtwork(c, it) } }
        return HomeData(
            watchedKeys = runCatching { WatchedMarks.all(c) }.getOrDefault(emptySet()),
            allSources = allSources, sources = sources, kids = ProfileStore.isKids(c),
            newEpisodes = HiddenContentStore.visible(c, newEpisodes), newBadges = badges,
            continueWatching = continueWatching, watchLater = watchLater,
            offlineAttention = attention, offline = offline, favourites = favourites,
            recentlyPlayed = recentlyPlayed, favouriteIds = favouriteIds
        )
    }

    // ---- TV spotlight: the selected title's backdrop and details above the rows ----
    private var spotlightBackdrop: ImageView? = null
    private var spotlightTitle: TextView? = null
    private var spotlightMeta: TextView? = null
    private var spotlightPlot: TextView? = null
    private var spotlightShown: MediaEntry? = null
    private var spotlightDefault: MediaEntry? = null
    private var spotlightJob: Job? = null
    private var spotlightFrame: View? = null

    private fun buildSpotlight(): View {
        // Hidden until there is a title to show: no empty black band over an empty Home.
        val frame = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG); visibility = View.GONE }
        spotlightFrame = frame
        val w = resources.displayMetrics.widthPixels
        spotlightBackdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.7f }
        frame.addView(spotlightBackdrop, FrameLayout.LayoutParams(w, -1, Gravity.END))
        frame.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(MobileUi.BG, 0xD90B0D10.toInt(), 0x400B0D10, 0x000B0D10)) },
            FrameLayout.LayoutParams(w, -1, Gravity.END))
        frame.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(MobileUi.BG, 0x000B0D10)) },
            FrameLayout.LayoutParams(-1, MobileUi.dp(this, 70), Gravity.BOTTOM))
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileHomeActivity, 32), MobileUi.dp(this@MobileHomeActivity, 36), 0, 0) }
        spotlightTitle = MobileUi.text(this, "", TvType.DISPLAY - 6f, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        spotlightMeta = MobileUi.text(this, "", TvType.CAPTION).apply { setTextColor(0xFFB8C2CC.toInt()); maxLines = 1 }
        spotlightPlot = MobileUi.text(this, "", TvType.BODY - 1f).apply { setTextColor(0xFFD5DDE4.toInt()); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        text.addView(spotlightTitle)
        text.addView(spotlightMeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 6) })
        text.addView(spotlightPlot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 8) })
        frame.addView(text, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * 0.5f).toInt(), -1))
        return frame
    }

    /** Shows a title in the spotlight: saved details at once, looked up after a short pause if missing. */
    private fun showSpotlight(item: MediaEntry) {
        if (!tvSearchOpen && spotlightShown != null) spotlightFrame?.visibility = View.VISIBLE
        if (spotlightShown?.let { it.sourceId == item.sourceId && it.uid == item.uid } == true) return
        spotlightShown = item
        spotlightTitle?.text = item.name
        if (!tvSearchOpen) spotlightFrame?.visibility = View.VISIBLE
        spotlightJob?.cancel()
        spotlightJob = lifecycleScope.launch {
            kotlinx.coroutines.delay(120)   // moving quickly along a row: only the title changes
            var meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.cachedMatch(this@MobileHomeActivity, item) }.getOrNull() }
            fillSpotlight(item, meta)
            if (meta == null && item.kind != Kind.LIVE && TmdbSettings.enabled(this@MobileHomeActivity) && TmdbSettings.apiKey(this@MobileHomeActivity).isNotBlank()) {
                kotlinx.coroutines.delay(700)
                meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.lookup(this@MobileHomeActivity, item) }.getOrNull() }
                if (meta != null) fillSpotlight(item, meta)
            }
        }
    }

    private fun fillSpotlight(item: MediaEntry, meta: TmdbClient.Metadata?) {
        spotlightTitle?.text = item.name
        spotlightMeta?.text = listOfNotNull(
            when (item.kind) { Kind.MOVIE -> "Movie"; Kind.SERIES -> "Series"; Kind.LIVE -> "Live" },
            meta?.releaseDate?.take(4)?.takeIf { it.isNotBlank() },
            meta?.runtime?.takeIf { it.isNotBlank() },
            meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
            meta?.genres?.takeIf { it.isNotBlank() }
        ).joinToString("  ·  ")
        spotlightPlot?.text = meta?.overview.orEmpty()
        val art = meta?.backdropUrl?.takeIf { it.isNotBlank() }
            ?: item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (art != null) spotlightBackdrop?.load(art) { crossfade(180) } else spotlightBackdrop?.setImageDrawable(null)
    }

    // The featured card and the "Recently added" rails load in the background. They are drawn
    // into these slots when ready, so Home isn't rebuilt (and the remote's focus doesn't jump).
    private var railTarget: LinearLayout? = null
    private var heroSlot: LinearLayout? = null
    private var recentSlot: LinearLayout? = null
    private var slotSources: List<Long> = emptyList()

    private fun fillRecentSlots() {
        val hero = heroSlot ?: return
        val recent = recentSlot ?: return
        if (hero.parent == null || recent.parent == null) return
        TvFocus.rebuildKeepingPlace(hero, null) {
            hero.removeAllViews()
            railTarget = hero
            try { renderHero(slotSources) } finally { railTarget = null }
        }
        TvFocus.rebuildKeepingPlace(recent, null) {
            recent.removeAllViews()
            railTarget = recent
            try {
                addContentRail("Recently added movies", recentlyAdded(slotSources, Kind.MOVIE).take(14))
                addContentRail("Recently added series", recentlyAdded(slotSources, Kind.SERIES).take(14))
            } finally { railTarget = null }
            // TV, first load: hold the rows' place until they arrive.
            if (recent.childCount == 0 && spotlightTitle != null && recentlyAddedJob?.isActive == true &&
                !recentlyAddedCache.containsKey(recentlyAddedKey(slotSources, Kind.MOVIE))) recent.addView(skeletonRail())
        }
        restoreTile()
    }

    // One favourites read per source and kind per Home draw, instead of three queries per poster.
    private val favouriteCache = HashMap<String, Set<String>>()
    private fun isFavourite(item: MediaEntry): Boolean =
        item.uid in favouriteCache.getOrPut("${item.sourceId}:${item.kind.name}") {
            runCatching { db.favoriteIds(item.sourceId, item.kind) }.getOrDefault(emptySet())
        }

    private fun renderContent(data: HomeData) {
        favouriteCache.clear()
        favouriteCache.putAll(data.favouriteIds)
        val previousScroll = if (::homeScroll.isInitialized) homeScroll.scrollY else 0
        searchJob?.cancel()
        searchHandler.removeCallbacks(searchDebounce)
        activeSearch = ""
        body.removeAllViews()
        watchedKeysCache = data.watchedKeys
        val allSources = data.allSources
        val sources = data.sources
        val sourceIds = sources.map { it.id }

        // OTT-first landing page: source administration is deliberately secondary.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(MobileUi.label(this, "AUREA  ·  IPTV"))
        brand.addView(MobileUi.text(this, if (ProfileStore.isKids(this)) "Hi, ${ProfileStore.active(this).name}" else "Discover", 24f, true))
        val tvHeader = TvFocus.isTvContextPublic(this)
        // TV: the spotlight above already says where you are; no brand/"Discover" heading, and
        // "What should I watch?" is a small pill at the start of the row instead of a lone icon.
        if (tvHeader && !ProfileStore.isKids(this)) {
            header.addView(MobileUi.button(this, "✦  What should I watch?") { askWhatToWatch() }.apply { textSize = 13f }, LinearLayout.LayoutParams(-2, MobileUi.dp(this, 40)))
            header.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
        } else if (!tvHeader || ProfileStore.isKids(this)) header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        // ✨ What should I watch? (mood → type → language) and 🎤 voice search.
        if (!tvHeader && !ProfileStore.isKids(this)) header.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_sparkle, "What should I watch?") { askWhatToWatch() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@MobileHomeActivity, 7) })
        val tvHome = TvFocus.isTvContextPublic(this)
        // TV: fewer buttons up top. Voice search is on the remote's own mic button (the search
        // box takes it), and Downloads is in Settings.
        if (!tvHome) header.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_mic, "Search by voice") { startVoiceSearch() },
            LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)).apply { marginEnd = MobileUi.dp(this@MobileHomeActivity, 7) })
        val downloadsButton = MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_download, "My downloads") {
            startActivity(Intent(this, DownloadsActivity::class.java))
        }
        // Settings is in the navigation menu; no second Settings button up here.
        if (!tvHome) header.addView(downloadsButton, LinearLayout.LayoutParams(MobileUi.dp(this, 42), MobileUi.dp(this, 42)))
        body.addView(header)
        homeSearch = MobileUi.input(this, "Search movies, series and channels…")
        homeSearch.setSingleLine(true)
        homeSearchAvailable = sources.isNotEmpty()
        // TV: search lives in the top menu; the box only appears (at the top) while searching.
        // TV with the clock search: this box stays hidden (it holds the clock box's words).
        tvClock?.box?.text?.toString()?.takeIf { it.isNotBlank() }?.let { homeSearch.setText(it) }
        homeSearch.visibility = if (sources.isEmpty() || (tvHome && (tvClock != null || !tvSearchOpen))) View.GONE else View.VISIBLE
        body.addView(homeSearch, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 48)).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 12) })
        RecentSearches.attach(homeSearch, "home")
        // TV: Down from the top buttons lands on the search box (not past it), Up from below returns to it.
        if (TvFocus.isTvContextPublic(this) && homeSearch.visibility == View.VISIBLE) {
            homeSearch.id = View.generateViewId()
            for (i in 0 until header.childCount) header.getChildAt(i).nextFocusDownId = homeSearch.id
            header.getChildAt(header.childCount - 1)?.takeIf { it.isFocusable }?.let { last ->
                homeSearch.nextFocusUpId = last.id.takeIf { it != View.NO_ID } ?: View.generateViewId().also { last.id = it }
            }
        }
        // TV: while typing, the search box goes to the top of the screen (the spotlight steps
        // aside) so the results fill the space beside and above the keyboard.
        if (TvFocus.isTvContextPublic(this) && homeSearchAvailable) {
            val earlier = homeSearch.onFocusChangeListener
            homeSearch.setOnFocusChangeListener { v, has ->
                earlier?.onFocusChange(v, has)
                if (has) {
                    spotlightFrame?.visibility = View.GONE
                    homeScroll.post { homeScroll.scrollTo(0, (homeSearch.top - MobileUi.dp(this, 8)).coerceAtLeast(0)) }
                } else if (homeSearch.text.isNullOrBlank()) {
                    closeTvSearch()
                }
            }
        }
        homeSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchHandler.removeCallbacks(searchDebounce)
                searchJob?.cancel()
                activeSearch = s?.toString()?.trim().orEmpty()
                searchHandler.postDelayed(searchDebounce, if (TvFocus.isTvContextPublic(this@MobileHomeActivity)) 500L else 280L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        if (allSources.isEmpty()) {
            val welcome = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = MobileUi.card(this@MobileHomeActivity, 22)
                setPadding(MobileUi.dp(this@MobileHomeActivity, 22), MobileUi.dp(this@MobileHomeActivity, 24), MobileUi.dp(this@MobileHomeActivity, 22), MobileUi.dp(this@MobileHomeActivity, 24))
            }
            welcome.addView(MobileUi.label(this, "WELCOME"))
            welcome.addView(MobileUi.text(this, "A better way to watch", 25f, true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 8) })
            welcome.addView(MobileUi.text(this, "Add an M3U, Xtream or Stalker source to start.", 14f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 9) })
            val addFirst = MobileUi.primaryButton(this, "＋  Add your first source") { startActivity(Intent(this, MobileSourceActivity::class.java)) }
            welcome.addView(addFirst, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 20) })
            // TV: the remote starts on the one thing to do here.
            if (TvFocus.isTvContextPublic(this)) { addFirst.isFocusable = true; addFirst.post { addFirst.requestFocus() } }
            body.addView(welcome, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 25) })
            renderOfflineContent(data)
            homeScroll.post { homeScroll.scrollTo(0, previousScroll) }
            return
        }
        if (sources.isEmpty()) {
            homeSearch.visibility = View.GONE
            body.addView(MobileUi.text(this, "All sources are turned off. Turn one on in Settings.", 14f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 22) })
            renderOfflineContent(data)
            homeScroll.post { homeScroll.scrollTo(0, previousScroll) }
            return
        }

        // Primary destinations are kept in the persistent bottom navigation.
        // Avoid duplicating Home/Live/Movies/Series as a second row on the landing page.

        if (data.kids) { renderKidsHome(sourceIds, data); homeScroll.post { homeScroll.scrollTo(0, previousScroll) }; return }

        slotSources = sourceIds
        newBadges = data.newBadges
        if (tvHome) {
            // TV: Continue watching first, then what's personal, then what's new. The spotlight
            // at the top shows whatever is selected (no separate featured card).
            renderContinueWatching(data.continueWatching)
            heroSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }
            ensureRecentlyAdded(sourceIds)
            if (data.newEpisodes.isNotEmpty()) addContentRail("New episodes for you", data.newEpisodes)
            addContentRail("Watch later", data.watchLater)
            renderYouMayLike(sourceIds)
            recentSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }
            fillRecentSlots()
            renderTmdbRails(sourceIds)
            if (data.favourites.isNotEmpty()) addContentRail("Favourites", data.favourites)
            if (data.recentlyPlayed.isNotEmpty()) addContentRail("Recently played", data.recentlyPlayed)
            renderOfflineContent(data)
            homeScroll.post { homeScroll.scrollTo(0, previousScroll) }
            return
        }
        heroSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        ensureRecentlyAdded(sourceIds)
        if (data.newEpisodes.isNotEmpty()) addContentRail("New episodes for you", data.newEpisodes)
        renderContinueWatching(data.continueWatching)
        addContentRail("Watch later", data.watchLater)
        renderOfflineContent(data)
        recentSlot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also { body.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        fillRecentSlots()
        renderYouMayLike(sourceIds)   // personal picks first
        renderTmdbRails(sourceIds)
        if (data.favourites.isNotEmpty()) addContentRail("Favourites", data.favourites)
        if (data.recentlyPlayed.isNotEmpty()) addContentRail("Recently played", data.recentlyPlayed)
        homeScroll.post { homeScroll.scrollTo(0, previousScroll) }
    }

    // "Recently added" sorts the whole catalogue (slow on 100k-title portals), so it
    // is read once on a background thread and kept until the catalogue changes.
    private val recentlyAddedCache = HashMap<String, List<MediaEntry>>()
    private var recentlyAddedStamp = ""
    private var recentlyAddedJob: kotlinx.coroutines.Job? = null

    private fun recentlyAddedKey(sourceIds: List<Long>, kind: Kind) = sourceIds.sorted().joinToString(",") + ":" + kind.name

    private fun recentlyAdded(sourceIds: List<Long>, kind: Kind): List<MediaEntry> =
        recentlyAddedCache[recentlyAddedKey(sourceIds, kind)].orEmpty()

    private fun ensureRecentlyAdded(sourceIds: List<Long>) {
        if (sourceIds.isEmpty() || recentlyAddedJob?.isActive == true) return
        val haveKeys = recentlyAddedCache.containsKey(recentlyAddedKey(sourceIds, Kind.MOVIE))
        recentlyAddedJob = lifecycleScope.launch {
            val loaded: Triple<String, List<MediaEntry>, List<MediaEntry>> = withContext<Triple<String, List<MediaEntry>, List<MediaEntry>>?>(Dispatchers.IO) {
                val stamp = db.catalogStamp()
                if (haveKeys && stamp == recentlyAddedStamp) return@withContext null
                // A provider often adds one title in several versions (4K, HD, English, Hindi…):
                // the row shows each title once (read more, then keep the first of each).
                Triple(stamp,
                    runCatching { com.techgorb.iptv.nativeapp.data.TitleVariants.unique(db.mediaFromSources(sourceIds, Kind.MOVIE, limit = 120, sort = VodSort.RECENTLY_LOADED)).take(24) }.getOrDefault(emptyList()),
                    runCatching { com.techgorb.iptv.nativeapp.data.TitleVariants.unique(db.mediaFromSources(sourceIds, Kind.SERIES, limit = 70, sort = VodSort.RECENTLY_LOADED)).take(14) }.getOrDefault(emptyList()))
            } ?: return@launch
            val movieKey = recentlyAddedKey(sourceIds, Kind.MOVIE)
            val seriesKey = recentlyAddedKey(sourceIds, Kind.SERIES)
            val changed = recentlyAddedCache[movieKey]?.map { it.uid } != loaded.second.map { it.uid } ||
                recentlyAddedCache[seriesKey]?.map { it.uid } != loaded.third.map { it.uid }
            recentlyAddedStamp = loaded.first
            recentlyAddedCache[movieKey] = loaded.second
            recentlyAddedCache[seriesKey] = loaded.third
            if (changed && !isFinishing && !isDestroyed && activeSearch.isBlank()) fillRecentSlots()
        }
    }

    /** Wide featured card: TMDB backdrop when known, title over a soft gradient. */
    private fun renderHero(sourceIds: List<Long>) {
        val recent = runCatching {
            HiddenContentStore.visible(this, recentlyAdded(sourceIds, Kind.MOVIE).take(24)) +
                HiddenContentStore.visible(this, recentlyAdded(sourceIds, Kind.SERIES).take(12))
        }.getOrDefault(emptyList())
        if (recent.isEmpty()) return
        // TV: the spotlight at the top does the featured card's job (and follows the selection).
        if (spotlightTitle != null) {
            val featured = recent.firstOrNull { TmdbClient.cachedMatch(this, it)?.backdropUrl?.isNotBlank() == true } ?: recent.first()
            spotlightDefault = featured
            if (spotlightShown == null) showSpotlight(featured)
            return
        }
        val withBackdrop = recent.firstNotNullOfOrNull { item ->
            TmdbClient.cachedMatch(this, item)?.backdropUrl?.takeIf { it.isNotBlank() }?.let { item to it }
        }
        val featured = withBackdrop?.first ?: recent.first()
        val art = withBackdrop?.second
            ?: featured.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: TmdbClient.cachedArtwork(this, featured).takeIf { it.isNotBlank() }
        val width = resources.displayMetrics.widthPixels - MobileUi.dp(this, 36)
        val hero = android.widget.FrameLayout(this).apply {
            background = MobileUi.card(this@MobileHomeActivity, 20); clipToOutline = true
            isClickable = true; isFocusable = true
            contentDescription = "Featured ${featured.name}"
            if (::homeSearch.isInitialized && homeSearch.id != View.NO_ID) nextFocusUpId = homeSearch.id
            setOnClickListener { openMedia(featured) }
            setTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key, tileKey("Featured", featured))
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(MobileUi.PANEL_ALT)
        }
        if (art != null) image.load(art) { crossfade(true) }
        hero.addView(image, android.widget.FrameLayout.LayoutParams(-1, -1))
        hero.addView(android.view.View(this).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xEE0B0D10.toInt(), 0x660B0D10, 0x000B0D10))
        }, android.widget.FrameLayout.LayoutParams(-1, (width * 0.36f).toInt(), android.view.Gravity.BOTTOM))
        val caption = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileHomeActivity, 16), 0, MobileUi.dp(this@MobileHomeActivity, 16), MobileUi.dp(this@MobileHomeActivity, 14))
        }
        caption.addView(MobileUi.label(this, "NEW  ·  ${if (featured.kind == Kind.SERIES) "SERIES" else "MOVIE"}"))
        caption.addView(MobileUi.text(this, featured.name, 20f, true).apply {
            setTextColor(android.graphics.Color.WHITE); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setShadowLayer(8f, 0f, 2f, 0xAA000000.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 3) })
        hero.addView(caption, android.widget.FrameLayout.LayoutParams(-1, -2, android.view.Gravity.BOTTOM))
        // On a TV the phone proportions would fill the whole screen and hide the search box.
        val heroHeight = if (TvFocus.isTvContextPublic(this)) (resources.displayMetrics.heightPixels * 0.40f).toInt() else (width * 0.56f).toInt()
        (railTarget ?: body).addView(hero, LinearLayout.LayoutParams(-1, heroHeight).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 14) })
    }

    private val voiceSearch = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (spoken.isNotBlank() && ::homeSearch.isInitialized) { homeSearch.setText(spoken); homeSearch.setSelection(spoken.length) }
    }

    /** Android's own speech recogniser: no extra permission, nothing sent by AUREA. */
    private fun startVoiceSearch() {
        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say a title, actor, or what you feel like watching")
        runCatching { voiceSearch.launch(intent) }
            .onFailure { Toast.makeText(this, "Voice search isn't available on this device", Toast.LENGTH_SHORT).show() }
    }

    /** Three quick choices become one sentence; AI search answers it (or smart search without AI). */
    private fun askWhatToWatch() {
        val moods = listOf("Light and funny", "Thrilling and suspenseful", "Emotional drama", "Romantic", "Scary", "Mind-bending sci-fi", "Action packed", "Family friendly", "Based on a true story")
        val kinds = listOf("Movie", "Series")
        val languages = listOf("Any language", "Hindi", "English", "Tamil", "Telugu", "Malayalam", "Korean", "Spanish")
        TvAlertBuilder(this).setTitle("What's the mood?").setItems(moods.toTypedArray()) { _, m ->
            TvAlertBuilder(this).setTitle("Movie or series?").setItems(kinds.toTypedArray()) { _, k ->
                TvAlertBuilder(this).setTitle("Language").setItems(languages.toTypedArray()) { _, l ->
                    val lang = if (l == 0) "" else languages[l] + " "
                    val sentence = "${moods[m].lowercase()} ${lang}${if (k == 0) "movies" else "series"} to watch tonight"
                    if (!GeminiAi.available(this)) Toast.makeText(this, "Tip: add a free Gemini key in Settings for better picks", Toast.LENGTH_SHORT).show()
                    forceAiFor = sentence
                    // TV: the search box shows (with the words), so Back clears the results like any search.
                    if (TvFocus.isTvContextPublic(this)) focusSearchBox()
                    homeSearch.setText(sentence)
                    homeSearch.setSelection(sentence.length)
                }.setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
        }.setNegativeButton("Cancel", null).show()
    }

    private val kidsTmdbRequested = HashSet<String>()

    /** Kids profile: only children's rows (provider kids categories, plus TMDB family rows when set up). */
    private fun renderKidsHome(sourceIds: List<Long>, data: HomeData) {
        body.addView(MobileUi.text(this, "Kids", 13f, true).apply { setTextColor(MobileUi.ACCENT) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 10) })
        renderContinueWatching(data.continueWatching)
        val tmdb = if (KidsHome.tmdbAvailable(this)) KidsHome.cachedTmdb(this, db, sourceIds) else emptyList()
        tmdb.forEach { addContentRail(it.title, it.entries) }
        val provider = runCatching { KidsHome.providerRails(this, db, sourceIds) }.getOrDefault(emptyList())
        provider.forEach { addContentRail(it.title, it.entries) }
        if (data.favourites.isNotEmpty()) addContentRail("Favourites", data.favourites)
        if (tmdb.isEmpty() && provider.isEmpty()) {
            body.addView(MobileUi.text(this, "No kids categories found in your sources yet. Use search, or ask a parent to add a TMDB key in Settings for family picks.", 14f).apply {
                setTextColor(MobileUi.MUTED)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 22) })
        }
        val setKey = sourceIds.sorted().joinToString(",")
        if (!KidsHome.tmdbAvailable(this) || KidsHome.isFresh(this, sourceIds) || setKey in kidsTmdbRequested) return
        kidsTmdbRequested += setKey
        lifecycleScope.launch {
            val rails = withContext(Dispatchers.IO) { runCatching { KidsHome.buildTmdb(this@MobileHomeActivity, db, sourceIds) }.getOrDefault(emptyList()) }
            if (rails.isNotEmpty() && !isFinishing && !isDestroyed && activeSearch.isBlank()) render()
        }
    }

    private val tmdbRailsRequested = HashSet<String>()

    /** Trending / new releases / top rated from TMDB, limited to titles in your sources. */
    private var tmdbSlot: LinearLayout? = null
    private var tmdbMemo: Pair<String, List<TmdbHomeRails.Rail>>? = null

    /** Draws rails into a slot of Home without rebuilding the rest of it. */
    /**
     * TV: a grey row the size of a real one, shown where a row is still loading, so the rows
     * below don't jump when it arrives. Replaced (or removed) when the row is drawn.
     */
    private fun skeletonRail(): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; alpha = 0.6f; isFocusable = false }
        fun block(w: Int, h: Int, r: Int) = View(this).apply {
            background = GradientDrawable().apply { setColor(MobileUi.PANEL_ALT); cornerRadius = MobileUi.dp(this@MobileHomeActivity, r).toFloat() }
        }.also { it.layoutParams = LinearLayout.LayoutParams(MobileUi.dp(this, w), MobileUi.dp(this, h)) }
        box.addView(block(150, 16, 6), LinearLayout.LayoutParams(MobileUi.dp(this, 150), MobileUi.dp(this, 16)).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 26) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val count = (resources.displayMetrics.widthPixels / MobileUi.dp(this, 121)).coerceIn(3, 12)
        repeat(count) { row.addView(block(112, 200, 13), LinearLayout.LayoutParams(MobileUi.dp(this, 112), MobileUi.dp(this, 200)).apply { marginEnd = MobileUi.dp(this@MobileHomeActivity, 9) }) }
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 12) })
        return box
    }

    private fun fillSlot(slot: LinearLayout?, rails: List<Pair<String, List<MediaEntry>>>) {
        if (slot == null || slot.parent == null) return
        // Rebuilt in place: the remote stays on the same row and poster.
        TvFocus.rebuildKeepingPlace(slot, null) {
            slot.removeAllViews()
            railTarget = slot
            try { rails.forEach { addContentRail(it.first, it.second) } } finally { railTarget = null }
        }
    }

    private fun renderTmdbRails(sourceIds: List<Long>) {
        // The languages chosen in Settings are part of the rows (a change rebuilds them).
        val setKey = sourceIds.sorted().joinToString(",") + "|" + com.techgorb.iptv.nativeapp.data.ContentLanguages.signature(this)
        val slot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(slot, LinearLayout.LayoutParams(-1, -2))
        tmdbSlot = slot
        // Last rows drawn straight away; the saved rows are read from the database off the main thread.
        tmdbMemo?.takeIf { it.first == setKey }?.let { memo -> fillSlot(slot, memo.second.map { it.title to it.entries }) }
            ?: run { if (spotlightTitle != null && TmdbSettings.enabled(this)) slot.addView(skeletonRail()) }
        fun reload() {
            lifecycleScope.launch {
                val rails = withContext(Dispatchers.IO) { runCatching { TmdbHomeRails.cached(this@MobileHomeActivity, db, sourceIds) }.getOrNull() }.orEmpty()
                if (isFinishing || isDestroyed) return@launch
                val before = tmdbMemo?.takeIf { it.first == setKey }?.second
                tmdbMemo = setKey to rails
                if (before?.map { it.title to it.entries.map { e -> e.uid } } == rails.map { it.title to it.entries.map { e -> e.uid } } || activeSearch.isNotBlank()) return@launch
                // Rows already on screen are never redrawn under the viewer: the new rows wait in
                // tmdbMemo and appear the next time Home is drawn (back from a title, reopened).
                // Off screen, or nothing shown yet, they're drawn now.
                val slot = tmdbSlot
                val shown = !before.isNullOrEmpty() && slot != null && slot.childCount > 0 &&
                    slot.getGlobalVisibleRect(android.graphics.Rect())
                if (!shown) fillSlot(slot, rails.map { it.title to it.entries })
            }
        }
        reload()
        if (TmdbHomeRails.isFresh(this, sourceIds)) return
        // One rebuild per set of enabled sources (switching one back on rebuilds).
        if (setKey in tmdbRailsRequested || !TmdbSettings.enabled(this)) return
        tmdbRailsRequested += setKey
        lifecycleScope.launch {
            waitForStartUp()
            withContext(Dispatchers.IO) {
                runCatching {
                    TmdbHomeRails.build(this@MobileHomeActivity, db, sourceIds) {
                        // Show each row as it's ready.
                        withContext(Dispatchers.Main) { if (!isFinishing && !isDestroyed) reload() }
                    }
                }
            }
            if (!isFinishing && !isDestroyed) reload()
        }
    }

    /** Background TMDB rows wait until the app has been open ~6 s: their library and portal
     * lookups (1-2.7 s reads, a 2 s portal search) competed with the first screen you open.
     * Saved rows still show at once; only rows that must be worked out again wait. */
    private suspend fun waitForStartUp() {
        val open = android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()
        if (open < 6_000L) kotlinx.coroutines.delay(6_000L - open)
    }

    private val youMayLikeRequested = HashSet<String>()
    private var youMayLikeSlot: LinearLayout? = null

    private fun renderYouMayLike(sourceIds: List<Long>) {
        val slot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(slot, LinearLayout.LayoutParams(-1, -2))
        youMayLikeSlot = slot
        YouMayLike.cachedFor(this, sourceIds)?.let { rails -> likeNotes = rails.flatMap { it.notes.entries }.associate { it.key to it.value }
            fillSlot(slot, rails.map { it.title to it.entries }); return }
        val setKey = sourceIds.sorted().joinToString(",")
        if (setKey in youMayLikeRequested || !TmdbSettings.enabled(this)) return
        youMayLikeRequested += setKey
        if (spotlightTitle != null) slot.addView(skeletonRail())
        lifecycleScope.launch {
            waitForStartUp()
            val picks = withContext(Dispatchers.IO) { runCatching { YouMayLike.compute(this@MobileHomeActivity, db, sourceIds) }.getOrDefault(emptyList()) }
            if (isFinishing || isDestroyed) return@launch
            if (picks.isNotEmpty() && activeSearch.isBlank()) {
                likeNotes = picks.flatMap { it.notes.entries }.associate { it.key to it.value }
                fillSlot(youMayLikeSlot, picks.map { it.title to it.entries })
            }
            else if (picks.isEmpty()) youMayLikeSlot?.removeAllViews()
        }
    }

    private fun searchHome(term: String) {
        searchJob?.cancel()
        val configured = SourceSelection.enabled(this, db.sources())
        val ids = configured.map { it.id }
        // Keep the header and the same search EditText alive. Replace only views
        // after the search field so debouncing never steals focus or leaves stale rails.
        val resultsStart = resultsStartIndex()
        while (body.childCount > resultsStart) body.removeViewAt(resultsStart)
        homeRailsGone = true
        if (ids.isEmpty()) {
            body.addView(MobileUi.text(this, "Enable a source to search its catalogue.", 14f).apply { setTextColor(MobileUi.MUTED) })
            return
        }
        val token = term.trim()
        smartResult = null
        lastSearchRender = null
        expandedGrids.clear()
        searchJob = lifecycleScope.launch {
            // Smart search (rules + TMDB) and, when that doesn't understand the words,
            // AI search (Gemini) run alongside the normal search and add a row on top.
            val forceAi = forceAiFor == token
            val wordCount = token.split(Regex("\\s+")).count { it.isNotBlank() }
            val aiPossible = GeminiAi.available(this@MobileHomeActivity) && (forceAi || wordCount >= 3)
            val smartWanted = TmdbSettings.enabled(this@MobileHomeActivity) && (forceAi || SmartSearch.looksSmart(token) || aiPossible)
            smartPendingFor = if (smartWanted) token else null
            if (smartWanted) launch {
                val found = withContext(Dispatchers.IO) {
                    runCatching {
                        val plan = if (!forceAi && SmartSearch.looksSmart(token)) SmartSearch.plan(this@MobileHomeActivity, token) else null
                        val budget = ProviderTitleLookup.Budget(45, interactive = true, label = if (plan != null) "smart_search" else "ai_search")
                        val hits = ArrayList<MediaEntry>()
                        val numbers = HashMap<String, Int>()
                        // (title, year, type) to look for, in order.
                        val wanted: List<Triple<String, String, String>>
                        val label: String
                        val ordered: Boolean
                        // Actor/director searches: a same-title film whose provider cast
                        // doesn't name this person is a different film.
                        val person = plan?.personName.orEmpty()
                        if (plan != null) {
                            val (planLabel, planTitles) = SmartSearch.resolve(this@MobileHomeActivity, plan)
                            wanted = planTitles.map { Triple(it.title, it.year, it.mediaType) }
                            label = planLabel; ordered = plan.ordered
                        } else {
                            if (!aiPossible) return@runCatching null
                            // Only the typed words go to Gemini.
                            val answer = GeminiAi.search(this@MobileHomeActivity, token)
                                ?: return@runCatching ("AI · " + (GeminiAi.lastError ?: "no suggestions")) to emptyList<MediaEntry>()
                            wanted = answer.picks.map { Triple(it.title, it.year, it.mediaType) }
                            label = "AI picks" + if (answer.label.isNotBlank()) " · ${answer.label}" else ""
                            ordered = Regex("(?i)\\b(order|sequence|chronolog)").containsMatchIn(token)
                        }
                        // Show matches as they arrive: local ones at once, portal ones one by one.
                        // New finds are added at the end so tiles already on screen never
                        // move; franchises ("in order") stay in part order, as they're numbered.
                        val byIndex: MutableMap<Int, MediaEntry> = if (ordered) java.util.TreeMap() else LinkedHashMap()
                        var lastShown = 0L
                        val want = wanted.map { Triple(if (it.third == "tv") Kind.SERIES else Kind.MOVIE, it.first, it.second) }
                        ProviderTitleLookup.findEach(this@MobileHomeActivity, db, configured, want, budget, 40, person) { index, hit ->
                            byIndex[index] = hit
                            if (ordered) numbers["${hit.sourceId}:${hit.uid}"] = index + 1 // part number in the franchise
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastShown > 400L) {
                                lastShown = now
                                val snapshot = byIndex.values.toList(); val nums = HashMap(numbers)
                                withContext(Dispatchers.Main) { showSmartPartial(token, label, snapshot, nums) }
                            }
                        }
                        hits += byIndex.values
                        smartNumbers = numbers
                        budget.report(this@MobileHomeActivity)
                        label to hits
                    }.getOrNull()
                }
                if (smartPendingFor == token) smartPendingFor = null
                // The search box is the truth: show the row whenever it still holds these words.
                val stillShowing = !isFinishing && !isDestroyed && homeSearch.text.toString().trim() == token
                when {
                    found == null -> AppLog.record(this@MobileHomeActivity, "SEARCH", "SMART_NOT_UNDERSTOOD")
                    !stillShowing -> AppLog.record(this@MobileHomeActivity, "SEARCH", "SMART_ROW_SKIPPED", "reason=search_changed results=${found.second.size}")
                    else -> {
                        activeSearch = token
                        smartResult = Triple(token, found.first, found.second)
                        val r = lastSearchRender
                        if (r != null) renderHomeSearchResults(token, r.movies, r.series, r.channels, r.status)
                        else renderHomeSearchResults(token, emptyList(), emptyList(), emptyList(), "Searching connected providers…")
                        AppLog.record(this@MobileHomeActivity, "SEARCH", "SMART_ROW_SHOWN", "results=${found.second.size}")
                    }
                }
            }
            try {
                // Show the indexed results immediately while provider requests run.
                val local = withContext(Dispatchers.IO) {
                    Triple(
                        HiddenContentStore.visible(this@MobileHomeActivity, db.mediaFromSources(ids, Kind.MOVIE, limit = 240, query = token)),
                        HiddenContentStore.visible(this@MobileHomeActivity, db.mediaFromSources(ids, Kind.SERIES, limit = 240, query = token)),
                        HiddenContentStore.visible(this@MobileHomeActivity, db.mediaFromSources(ids, Kind.LIVE, limit = 500, query = token))
                    )
                }
                val movieRows = LinkedHashMap<String, MediaEntry>().apply { local.first.forEach { put("${it.sourceId}:${it.kind}:${it.uid}", it) } }
                val seriesRows = LinkedHashMap<String, MediaEntry>().apply { local.second.forEach { put("${it.sourceId}:${it.kind}:${it.uid}", it) } }
                // Spelling-tolerant extras when the exact search finds little ("pathan" → "Pathaan").
                if (local.first.size + local.second.size < 5 && token.replace(" ", "").length >= 4) {
                    val (fm, fs) = withContext(Dispatchers.IO) {
                        HiddenContentStore.visible(this@MobileHomeActivity, LibraryMatch.fuzzySearch(db, ids, Kind.MOVIE, token)) to
                            HiddenContentStore.visible(this@MobileHomeActivity, LibraryMatch.fuzzySearch(db, ids, Kind.SERIES, token))
                    }
                    fm.forEach { movieRows.putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                    fs.forEach { seriesRows.putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                }
                var channelRows = LinkedHashMap<String, MediaEntry>().apply { local.third.forEach { put("${it.sourceId}:${it.kind}:${it.uid}", it) } }
                renderHomeSearchResults(token, movieRows.values.toList(), seriesRows.values.toList(), channelRows.values.toList(), "Searching connected providers…")

                val repository = CatalogRepository(db)
                var providerSearchIncomplete = false
                // Use the provider-compatible global VOD search: one request per
                // Stalker source (type=vod, category=0), then classify each returned
                // record into the Movies or Series rail. Follow provider page totals;
                // never issue separate default Movie and Series searches.
                // One letter matches nearly everything: search the provider only from two letters on,
                // and keep short searches to a few pages (a one-letter portal search froze TV boxes).
                val typed = token.replace(" ", "").length
                val remoteAllowed = typed >= 2
                val maxPages = if (typed < 4) 6 else 250
                for (source in configured.filter { it.type == SourceType.STALKER && remoteAllowed }) {
                    currentSearchCoroutineCheck()
                    for (module in withContext(Dispatchers.IO) { repository.stalkerSearchModules(source) }) {
                    var page = 1
                    var previousSignature = ""
                    var consecutiveUnmatchedPages = 0
                    var pageHasMore = true
                    try {
                        while (pageHasMore && page <= maxPages) {
                            currentSearchCoroutineCheck()
                            val response = repository.searchStalkerVodPage(source, token, module, page, "0")
                            if (response.signature.isBlank()) {
                                if (response.hasMore) providerSearchIncomplete = true
                                break
                            }
                            if (response.signature == previousSignature) {
                                if (response.hasMore) providerSearchIncomplete = true
                                break
                            }
                            previousSignature = response.signature
                            response.entries.forEach { item ->
                                val key = "${item.sourceId}:${item.kind}:${item.uid}"
                                when (item.kind) {
                                    Kind.MOVIE -> movieRows.putIfAbsent(key, item)
                                    Kind.SERIES -> seriesRows.putIfAbsent(key, item)
                                    Kind.LIVE -> Unit
                                }
                            }
                            consecutiveUnmatchedPages = if (response.rawCount > 0 && response.entries.isEmpty()) consecutiveUnmatchedPages + 1 else 0
                            if (consecutiveUnmatchedPages >= 2) {
                                providerSearchIncomplete = true
                                break
                            }
                            pageHasMore = response.hasMore
                            page++
                        }
                        if (page > 250 && pageHasMore) providerSearchIncomplete = true
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Keep local and other-source results when one portal search fails.
                        providerSearchIncomplete = true
                    }
                    }
                    renderHomeSearchResults(token, movieRows.values.toList(), seriesRows.values.toList(), channelRows.values.toList(),
                        if (providerSearchIncomplete) "Some sources didn’t answer."
                        else "Searching remaining connected providers…")
                }

                // Xtream search= is an optional provider extension. Query each kind
                // once, but retain indexed results for providers that ignore it.
                withContext(Dispatchers.IO) {
                    for (source in configured) {
                        if (!remoteAllowed) break
                        val apiSource = XtreamM3uApiCapability.providerSource(this@MobileHomeActivity, source) ?: continue
                        currentCoroutineContext().ensureActive()
                        for (kind in listOf(Kind.MOVIE, Kind.SERIES, Kind.LIVE)) {
                            currentCoroutineContext().ensureActive()
                            if (!repository.xtreamNeedsProviderSearch(source, kind)) continue
                            try {
                                val remote = XtreamProvider(apiSource).searchItems(kind, token)
                                if (remote.isNotEmpty()) {
                                    db.putMedia(remote)
                                    when (kind) {
                                        Kind.MOVIE -> remote.forEach { movieRows.putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                                        Kind.SERIES -> remote.forEach { seriesRows.putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                                        Kind.LIVE -> remote.forEach { channelRows.putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                                    }
                                }
                            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                              catch (_: Exception) { /* Provider-side search is optional; indexed results remain visible. */ }
                        }
                    }
                }
                val currentEnabledIds = SourceSelection.enabled(this@MobileHomeActivity, db.sources()).map { it.id }.toSet()
                if (isFinishing || isDestroyed || activeSearch != token || currentEnabledIds != ids.toSet()) return@launch
                // Catalogue search runs off the main thread: typing stays smooth on big portals.
                val indexedChannels = withContext(Dispatchers.IO) {
                    HiddenContentStore.visible(this@MobileHomeActivity,
                        db.mediaFromSources(ids, Kind.LIVE, limit = 500, query = token))
                }
                if (isFinishing || isDestroyed || activeSearch != token) return@launch
                channelRows = LinkedHashMap<String, MediaEntry>().apply {
                    indexedChannels.forEach { put("${it.sourceId}:${it.kind}:${it.uid}", it) }
                    channelRows.values.forEach { putIfAbsent("${it.sourceId}:${it.kind}:${it.uid}", it) }
                }
                renderHomeSearchResults(token, movieRows.values.toList(), seriesRows.values.toList(), channelRows.values.toList(),
                    if (providerSearchIncomplete) "Some sources didn’t answer." else null)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (activeSearch == token) {
                    // Preserve the search EditText and replace only its result section.
                    val resultsStart = resultsStartIndex()
                    while (body.childCount > resultsStart) body.removeViewAt(resultsStart)
                    body.addView(
                        MobileUi.text(
                            this@MobileHomeActivity,
                            "Search could not complete. Try again or refresh the source.",
                            13.5f
                        ).apply { setTextColor(MobileUi.MUTED) }
                    )
                }
            }
        }
    }

    private fun renderHomeSearchResults(
        term: String,
        moviesInput: List<MediaEntry>,
        seriesInput: List<MediaEntry>,
        channelsInput: List<MediaEntry>,
        status: String?
    ) {
        if (activeSearch != term || isFinishing || isDestroyed) return
        lastSearchRender = SearchRender(moviesInput, seriesInput, channelsInput, status)
        // TV: the remote is going through the results. New results are held back (no redraw
        // under the selection, no flicker) until the viewer goes back up to the search box.
        if (TvFocus.isTv(this) && !searchFocused() && resultsHaveFocus()) {
            heldSearchRender = term
            watchForHeldSearchRender()
            return
        }
        heldSearchRender = null
        // Results are redrawn each time more arrive. Keep the reader where they are:
        // without this, removing the old tiles (and the "Show all" button that had
        // focus) sends focus back to the search box and the page jumps to the top,
        // which looks as if the expanded list collapsed.
        val keepScrollY = homeScroll.scrollY
        val typing = searchFocused()
        // Where the remote is in the results (which row, which tile): put it back there after
        // the redraw. Without this the selection fell to the top of Home ("What should I watch?").
        val resultsStart = resultsStartIndex()
        val spot = if (typing) null else focusedResultSpot(resultsStart)
        if (!typing) homeScroll.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // Preserve the search EditText and replace only its result section.
        while (body.childCount > resultsStart) body.removeViewAt(resultsStart)
        homeScroll.post {
            if (!typing) homeScroll.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            if (keepScrollY > 0) homeScroll.scrollTo(0, keepScrollY)
            spot?.let { restoreResultSpot(it, resultsStart) }
        }
        if (smartPendingFor == term && smartResult?.first != term) body.addView(MobileUi.text(this, "✦ Smart search · finding matching titles in your sources…", 12.5f).apply { setTextColor(MobileUi.ACCENT) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 14) })
        smartResult?.takeIf { it.first == term }?.let { (_, label, entries) ->
            val heading = (if (label.startsWith("AI")) label else "Smart results · $label") +
                if (smartPendingFor == term) " · finding more…" else ""
            if (entries.isNotEmpty()) addContentGrid(heading, entries, initialRows = 2, numbers = smartNumbers, key = "smart")
            else body.addView(MobileUi.text(this, if (label.startsWith("AI · ")) label else "${if (label.startsWith("AI")) label else "Smart search · $label"} · none of these are in your sources", 12f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 14) })
        }
        val movies = HiddenContentStore.visible(this, moviesInput).distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" }
        val series = HiddenContentStore.visible(this, seriesInput).filter { it.parentId.isBlank() }
            .distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" }
        val channels = HiddenContentStore.visible(this, channelsInput).distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" }
        // These are horizontally scrollable rails, so show the whole ordinary
        // provider result set (including all 51 Pushpa rows), not an arbitrary 18.
        // One horizontal row each: Movies, Series, Live TV (Left / Right scrolls a row, Down goes to the next).
        if (movies.isNotEmpty()) addContentRail("Movies · ${movies.size}", movies, pageSize = 24)
        if (series.isNotEmpty()) addContentRail("Series · ${series.size}", series, pageSize = 24)
        if (channels.isNotEmpty()) addContentRail("Live TV · ${channels.size}", channels, pageSize = 24)
        val smartShown = smartResult?.let { it.first == term && it.third.isNotEmpty() } == true
        // While smart search is still looking, "No matches" would be premature: it often
        // finds titles a little later (portal look-ups take a while).
        val smartStillLooking = smartPendingFor == term
        if (movies.isEmpty() && series.isEmpty() && channels.isEmpty() && status == null && !smartShown && !smartStillLooking) {
            body.addView(MobileUi.text(this,
                "No matches.", 13.5f)
                .apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 16) })
        }
        if (!status.isNullOrBlank()) {
            body.addView(MobileUi.text(this, status, 12.5f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 12) })
        }
    }

    /** The results row (by its heading, e.g. "Movies") and tile the remote is on. */
    private data class ResultSpot(val row: String, val rowIndex: Int, val item: Int)

    private fun headingOf(v: View): String {
        if (v is android.widget.TextView && v !is android.widget.EditText) return v.text.toString().substringBefore(" · ").trim()
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) { val h = headingOf(v.getChildAt(i)); if (h.isNotEmpty()) return h }
        return ""
    }

    private fun recyclerIn(v: View): androidx.recyclerview.widget.RecyclerView? {
        if (v is androidx.recyclerview.widget.RecyclerView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) recyclerIn(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun focusedResultSpot(resultsStart: Int): ResultSpot? {
        // The selected tile; when the selection is elsewhere (back from a title, a dialog
        // just closed), the last tile selected on Home.
        @Suppress("UNCHECKED_CAST")
        val last = (body.getTag(com.techgorb.iptv.nativeapp.R.id.tv_last_focus) as? java.lang.ref.WeakReference<View>)?.get()
        val focused = currentFocus?.takeIf { f -> generateSequence(f as View?) { it.parent as? View }.any { it === body } }
            ?: last?.takeIf { it.isAttachedToWindow } ?: return null
        var row: View? = focused
        while (row != null && row.parent !== body) row = row.parent as? View
        val index = row?.let { body.indexOfChild(it) } ?: return null
        if (index < resultsStart) return null
        var tile: View? = focused
        while (tile != null && tile.parent !is androidx.recyclerview.widget.RecyclerView && tile !== row) tile = tile.parent as? View
        val pos = (tile?.parent as? androidx.recyclerview.widget.RecyclerView)?.getChildAdapterPosition(tile) ?: -1
        return ResultSpot(headingOf(row), index - resultsStart, pos)
    }

    private fun restoreResultSpot(spot: ResultSpot, resultsStart: Int) {
        // The viewer already moved on (e.g. up to the search box): leave them there.
        if (searchFocused()) return
        val rows = (resultsStart until body.childCount).map { body.getChildAt(it) }
        val row = rows.firstOrNull { spot.row.isNotEmpty() && headingOf(it) == spot.row }
            ?: rows.getOrNull(spot.rowIndex.coerceAtMost(rows.size - 1)) ?: return
        val list = recyclerIn(row)
        val count = list?.adapter?.itemCount ?: 0
        if (list != null && count > 0 && spot.item >= 0) {
            // Already on that tile (the redraw put it back): nothing to do.
            if (currentFocus?.let { f -> generateSequence(f as View?) { it.parent as? View }.any { it === row } } == true) return
            val pos = spot.item.coerceAtMost(count - 1)
            list.scrollToPosition(pos)
            // The tiles appear a moment after the list: wait for the one wanted (never the first instead).
            fun attempt(triesLeft: Int) {
                // The general redraw rule may already have put it there.
                if (currentFocus?.let { f -> generateSequence(f as View?) { it.parent as? View }.any { it === row } } == true) return
                val tile = list.findViewHolderForAdapterPosition(pos)?.itemView
                if (tile != null && tile.isAttachedToWindow) tile.requestFocus()
                else if (triesLeft > 0 && !isFinishing) list.postDelayed({ attempt(triesLeft - 1) }, 32)
            }
            list.postDelayed({ attempt(15) }, 120)
        } else {
            val focusables = row.getFocusables(View.FOCUS_DOWN)
            focusables.firstOrNull()?.requestFocus()
        }
    }

    /** The search whose newer results are waiting (TV, the remote in the results). */
    private var heldSearchRender: String? = null
    private var heldWatch: android.view.ViewTreeObserver.OnGlobalFocusChangeListener? = null

    private fun resultsHaveFocus(): Boolean {
        val start = resultsStartIndex()
        val f = currentFocus ?: return false
        var row: View? = f
        while (row != null && row.parent !== body) row = row.parent as? View
        return row != null && body.indexOfChild(row) >= start
    }

    private fun watchForHeldSearchRender() {
        if (heldWatch != null) return
        val l = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
            if (heldSearchRender == null) return@OnGlobalFocusChangeListener
            if (searchFocused() || !resultsHaveFocus()) {
                val term = heldSearchRender; heldSearchRender = null
                val r = lastSearchRender
                if (term != null && term == activeSearch && r != null)
                    body.post { renderHomeSearchResults(term, r.movies, r.series, r.channels, r.status) }
            }
        }
        heldWatch = l
        body.viewTreeObserver.addOnGlobalFocusChangeListener(l)
    }

    private data class SearchRender(val movies: List<MediaEntry>, val series: List<MediaEntry>, val channels: List<MediaEntry>, val status: String?)
    private var lastSearchRender: SearchRender? = null
    private var smartResult: Triple<String, String, List<MediaEntry>>? = null

    /** Partial smart row while the rest are still being looked up (Main thread). */
    private fun showSmartPartial(token: String, label: String, entries: List<MediaEntry>, numbers: Map<String, Int>) {
        if (isFinishing || isDestroyed || smartPendingFor != token || entries.isEmpty()) return
        if (homeSearch.text.toString().trim() != token) return
        activeSearch = token
        smartNumbers = numbers
        smartResult = Triple(token, label, entries)
        val r = lastSearchRender
        if (r != null) renderHomeSearchResults(token, r.movies, r.series, r.channels, r.status)
        else renderHomeSearchResults(token, emptyList(), emptyList(), emptyList(), "Searching connected providers…")
    }
    @Volatile private var smartNumbers: Map<String, Int> = emptyMap()
    @Volatile private var smartPendingFor: String? = null

    /** Results go below the search box and its recent-searches chips (which must survive). */
    private fun resultsStartIndex(): Int {
        var i = (body.indexOfChild(homeSearch) + 1).coerceAtLeast(0)
        if (i < body.childCount && body.getChildAt(i).tag == "recent_searches_strip") i++
        return i
    }
    /** "What should I watch?" sends its sentence straight to AI search. */
    private var forceAiFor: String? = null

    private suspend fun currentSearchCoroutineCheck() {
        currentCoroutineContext().ensureActive()
    }

    /** One poster card (artwork, favourite heart, title); long-press for actions. */
    private var watchedKeysCache: Set<String> = emptySet()

    private fun posterTile(item: MediaEntry, tileWidth: Int, title: String, number: Int? = null): View {
        val tile = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = MobileUi.card(this@MobileHomeActivity, 13); clipToOutline = true; isClickable = true; isFocusable = true; setOnClickListener { openMedia(item) } }
        tile.setTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key, tileKey(title, item))
        if (spotlightTitle != null) tile.setOnFocusChangeListener { _, has -> if (has) showSpotlight(item) }
        tile.setOnLongClickListener {
            ContentActions.show(this@MobileHomeActivity, item, includeRecentRemoval = title == "Recently played") { renderKeepingSpot() }
            true
        }
        val posterFrame = FrameLayout(this).apply { clipToOutline = true; background = MobileUi.card(this@MobileHomeActivity, 13) }
        val poster = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT); contentDescription = item.name }
        val posterUrl = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: TmdbClient.cachedArtwork(this@MobileHomeActivity, item).takeIf { it.isNotBlank() }
        if (posterUrl != null) poster.load(posterUrl) { crossfade(if (TvFocus.isTvContextPublic(poster.context)) 0 else 150) }
        posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
        // Franchise order ("1", "2", "3"…) and a watched tick.
        if (number != null) posterFrame.addView(TextView(this).apply {
            text = number.toString(); textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { setColor(0xDD0B0D10.toInt()); cornerRadius = MobileUi.dp(this@MobileHomeActivity, 8).toFloat() }
        }, FrameLayout.LayoutParams(MobileUi.dp(this, 28), MobileUi.dp(this, 26), Gravity.TOP or Gravity.START).apply {
            topMargin = MobileUi.dp(this@MobileHomeActivity, 7); marginStart = MobileUi.dp(this@MobileHomeActivity, 7)
        })
        newBadges["${item.sourceId}:${item.uid}"]?.let { badge ->
            posterFrame.addView(TextView(this).apply {
                text = badge; textSize = 10.5f; gravity = Gravity.CENTER; setTextColor(MobileUi.PRIMARY_INK)
                typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 1
                setPadding(MobileUi.dp(this@MobileHomeActivity, 7), 0, MobileUi.dp(this@MobileHomeActivity, 7), 0)
                background = GradientDrawable().apply { setColor(MobileUi.ACCENT); cornerRadius = MobileUi.dp(this@MobileHomeActivity, 8).toFloat() }
            }, FrameLayout.LayoutParams(-2, MobileUi.dp(this, 22), Gravity.TOP or Gravity.START).apply {
                topMargin = MobileUi.dp(this@MobileHomeActivity, 7); marginStart = MobileUi.dp(this@MobileHomeActivity, 7)
            })
        }
        if (item.kind != Kind.LIVE && newBadges["${item.sourceId}:${item.uid}"] == null &&
            "${item.sourceId}:${item.uid}" in watchedKeysCache) posterFrame.addView(TextView(this).apply {
            text = "✓"; textSize = 12f; gravity = Gravity.CENTER; setTextColor(MobileUi.PRIMARY_INK)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MobileUi.ACCENT) }
        }, FrameLayout.LayoutParams(MobileUi.dp(this, 22), MobileUi.dp(this, 22), Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = MobileUi.dp(this@MobileHomeActivity, 7); marginEnd = MobileUi.dp(this@MobileHomeActivity, 7)
        })
        val isFav = isFavourite(item)
        val favorite = TextView(this).apply {
            text = if (isFav) "♥\uFE0E" else "♡"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(if (isFav) MobileUi.ACCENT else Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()); setStroke(MobileUi.dp(this@MobileHomeActivity, 1), 0x88707B85.toInt()) }
            elevation = MobileUi.dp(this@MobileHomeActivity, 5).toFloat()
            contentDescription = if (isFav) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites"
            // TV: the remote selects the poster, not this small button (favourites are in the OK-hold menu).
            isClickable = true; isFocusable = !TvFocus.isTvContextPublic(context)
            setOnLongClickListener {
                ContentActions.show(this@MobileHomeActivity, item) { renderKeepingSpot() }
                true
            }
            setOnClickListener {
                val added = db.toggleFavorite(item)
                favouriteCache.remove("${item.sourceId}:${item.kind.name}")
                text = if (added) "♥\uFE0E" else "♡"
                setTextColor(if (added) MobileUi.ACCENT else Color.WHITE)
                contentDescription = if (added) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites"
                Toast.makeText(this@MobileHomeActivity, if (added) "Added to favourites" else "Removed from favourites", Toast.LENGTH_SHORT).show()
            }
        }
        TvFocus.favouriteBadge(favorite, isFav)
        posterFrame.addView(favorite, FrameLayout.LayoutParams(MobileUi.dp(this, 32), MobileUi.dp(this, 32), Gravity.TOP or Gravity.END).apply {
            topMargin = MobileUi.dp(this@MobileHomeActivity, 7); marginEnd = MobileUi.dp(this@MobileHomeActivity, 7)
        })
        tile.addView(posterFrame, LinearLayout.LayoutParams(tileWidth, (tileWidth * 1.4f).toInt()))
        // "Recommended for you": why, under the title (like "10% watched" in Continue watching).
        val because = if (title.startsWith("Recommended for you")) likeNotes["${item.sourceId}:${item.uid}"] else null
        tile.addView(MobileUi.text(this, item.name, 12.5f, true).apply { setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, if (because != null) 2 else 9)) }, LinearLayout.LayoutParams(tileWidth, -2))
        if (because != null) tile.addView(MobileUi.text(this, "Because you watched $because", 10.5f).apply {
            setTextColor(MobileUi.MUTED); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(MobileUi.dp(this@MobileHomeActivity, 8), 0, MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 9))
        }, LinearLayout.LayoutParams(tileWidth, -2))
        return tile
    }

    /**
     * Search results as a poster grid (like Netflix search) instead of long sideways
     * rows. Shows the first rows; "Show all" expands the rest.
     */
    /** Grids the user expanded with "Show all" in the current search; they stay open while results keep arriving. */
    private val expandedGrids = HashSet<String>()

    private fun addContentGrid(title: String, entries: List<MediaEntry>, initialRows: Int = 3, numbers: Map<String, Int> = emptyMap(), key: String = title) {
        val visibleEntries = HiddenContentStore.visible(this, entries)
        if (visibleEntries.isEmpty()) return
        val available = resources.displayMetrics.widthPixels - body.paddingLeft - body.paddingRight
        val gap = MobileUi.dp(this, 9)
        val columns = (available / MobileUi.dp(this, if (TvFocus.isTvContextPublic(this)) 112 else 118)).coerceIn(3, 9)
        val tileWidth = (available - gap * (columns - 1)) / columns
        body.addView(MobileUi.label(this, title), LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 20) })
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill(count: Int) {
            grid.removeAllViews()
            visibleEntries.take(count).chunked(columns).forEach { chunk ->
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                chunk.forEachIndexed { i, item ->
                    line.addView(posterTile(item, tileWidth, title, numbers["${item.sourceId}:${item.uid}"]), LinearLayout.LayoutParams(tileWidth, -2).apply { if (i > 0) marginStart = gap })
                }
                grid.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap })
            }
        }
        val firstCount = columns * initialRows
        val expanded = key in expandedGrids
        fill(if (expanded) visibleEntries.size else firstCount)
        body.addView(grid, LinearLayout.LayoutParams(-1, -2))
        if (!expanded && visibleEntries.size > firstCount) {
            val more = MobileUi.button(this, "Show all ${visibleEntries.size}") { }
            more.setOnClickListener { expandedGrids += key; fill(visibleEntries.size); more.visibility = View.GONE }
            body.addView(more, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 40)).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 8) })
        }
    }

    private fun addContentRail(title: String, entries: List<MediaEntry>, pageSize: Int = Int.MAX_VALUE) {
        val visibleEntries = HiddenContentStore.visible(this, entries)
        if (visibleEntries.isEmpty()) return
        if (title == "Recently played") {
            val heading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            heading.addView(MobileUi.label(this, title), LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(MobileUi.button(this, "Clear all") { ContentActions.clearRecentHistory(this) { render() } },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = MobileUi.dp(this@MobileHomeActivity, if (TvFocus.isTvContextPublic(this@MobileHomeActivity)) 8 else 0) })
            (railTarget ?: body).addView(heading, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 23) })
        } else {
            (railTarget ?: body).addView(MobileUi.label(this, title), LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 23) })
        }
        // Set below: adds the next page of a long row (search) when the end comes near.
        var nearEnd: () -> Unit = {}
        val rail = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setOnScrollChangeListener { v, scrollX, _, _, _ ->
                homeRailScrollPositions[title] = scrollX
                // Touch scrolling: three posters from the end, add the next page.
                val content = (v as android.widget.HorizontalScrollView).getChildAt(0)
                if (content != null && scrollX + v.width >= content.width - v.width / 2) nearEnd()
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // TV: room round the row for the selected poster's growth and outline.
            if (TvFocus.isTvContextPublic(this@MobileHomeActivity)) MobileUi.dp(this@MobileHomeActivity, 8).let { setPadding(it, it, it, it) }
        }
        val tileWidth = MobileUi.dp(this, if (TvFocus.isTvContextPublic(this)) 112 else 126)
        // Search can match thousands of titles: draw a page at a time, never every poster at once
        // (that froze and crashed TV boxes on a one-letter search). The next page is added as
        // the remote (or a finger) nears the end of what is drawn, so the row just keeps going.
        var shown = 0
        lateinit var addPage: () -> Unit
        addPage = {
            val from = shown
            val next = visibleEntries.subList(shown, minOf(visibleEntries.size, shown + pageSize))
            next.forEachIndexed { i, item ->
                val tile = posterTile(item, tileWidth, title)
                val index = from + i
                val own = tile.onFocusChangeListener
                tile.setOnFocusChangeListener { v, has ->
                    own?.onFocusChange(v, has)
                    // Five posters from the end: add the next page (after this focus change settles).
                    if (has && index >= shown - 5 && shown < visibleEntries.size) v.post { nearEnd() }
                }
                row.addView(tile, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = MobileUi.dp(this@MobileHomeActivity, 9) })
            }
            shown += next.size
        }
        nearEnd = { if (shown < visibleEntries.size) addPage() }
        addPage()
        rail.addView(row)
        (railTarget ?: body).addView(rail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileHomeActivity, 10) })
        rail.post { rail.scrollTo(homeRailScrollPositions[title] ?: 0, 0) }
    }

    /** Poster badges for the "New episodes for you" row ("Season 3 is here", "2 new episodes"). */
    private var newBadges: Map<String, String> = emptyMap()

    /** "Recommended for you": which watched title each poster is like ("like Mirzapur"). */
    private var likeNotes: Map<String, String> = emptyMap()

    private fun renderOfflineContent(data: HomeData) {
        // Offline media is device-owned and remains available even when its original source is disabled.
        // Do not let an unreadable/missing cache make previously saved titles vanish silently.
        val attention = data.offlineAttention
        if (attention > 0) {
            val notice = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = MobileUi.card(this@MobileHomeActivity, 13)
                setPadding(MobileUi.dp(this@MobileHomeActivity, 13), MobileUi.dp(this@MobileHomeActivity, 11),
                    MobileUi.dp(this@MobileHomeActivity, 13), MobileUi.dp(this@MobileHomeActivity, 11))
            }
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            copy.addView(MobileUi.text(this, "Offline downloads need attention", 12.5f, true))
            copy.addView(MobileUi.text(this,
                "$attention saved ${if (attention == 1) "title has" else "titles have"} storage that could not be verified.", 10.5f
            ).apply { setTextColor(MobileUi.MUTED) })
            notice.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            notice.addView(MobileUi.button(this, "View") {
                startActivity(Intent(this, DownloadsActivity::class.java))
            })
            body.addView(notice, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = MobileUi.dp(this@MobileHomeActivity, 14)
            })
        }
        addContentRail("Offline content", data.offline)
    }

    private val cwWidth: Int get() = if (TvFocus.isTvContextPublic(this)) 128 else 136

    private fun renderContinueWatching(resolved: List<Pair<WatchHistory.Entry, MediaEntry>>) {
        if (resolved.isEmpty()) return
        val railTitle = "Continue watching"
        body.addView(MobileUi.label(this, railTitle), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileHomeActivity, 22)
        })
        val rail = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setOnScrollChangeListener { _, scrollX, _, _, _ -> homeRailScrollPositions[railTitle] = scrollX }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            if (TvFocus.isTvContextPublic(this@MobileHomeActivity)) MobileUi.dp(this@MobileHomeActivity, 8).let { setPadding(it, it, it, it) }
        }
        resolved.forEach { (history, item) ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = MobileUi.card(this@MobileHomeActivity, 13)
                clipToOutline = true
                isClickable = true
                isFocusable = true
                setOnClickListener { openMedia(item) }
                setTag(com.techgorb.iptv.nativeapp.R.id.home_tile_key, tileKey("Continue watching", item))
            }
            if (spotlightTitle != null) tile.setOnFocusChangeListener { _, has -> if (has) showSpotlight(item) }
            val posterFrame = android.widget.FrameLayout(this).apply {
                setBackgroundColor(MobileUi.PANEL_ALT)
                contentDescription = "Continue watching ${item.name}"
            }
            val poster = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(MobileUi.PANEL_ALT)
                contentDescription = item.name
            }
            val posterUrl = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileHomeActivity, item).takeIf { it.isNotBlank() }
            if (posterUrl != null) poster.load(posterUrl) { crossfade(if (TvFocus.isTvContextPublic(poster.context)) 0 else 150) }
            posterFrame.addView(poster, android.widget.FrameLayout.LayoutParams(-1, -1))
            val watched = if (history.duration > 0L)
                ((history.position.coerceAtLeast(0L) * 100L) / history.duration).toInt().coerceIn(0, 99) else 0
            val progressTrack = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = watched
                progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xCC222A34.toInt())
            }
            posterFrame.addView(progressTrack, android.widget.FrameLayout.LayoutParams(
                -1, MobileUi.dp(this, 5), Gravity.BOTTOM
            ))
            tile.addView(posterFrame, LinearLayout.LayoutParams(MobileUi.dp(this, cwWidth), MobileUi.dp(this, cwWidth * 188 / 136)))
            tile.addView(MobileUi.text(this, item.name, 12.5f, true).apply {
                setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 8),
                    MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 2))
            }, LinearLayout.LayoutParams(MobileUi.dp(this, cwWidth), -2))
            tile.addView(MobileUi.text(this,
                if (history.duration > 0L) "$watched% watched" else "Resume playback", 10.5f
            ).apply {
                setTextColor(MobileUi.MUTED)
                setPadding(MobileUi.dp(this@MobileHomeActivity, 8), 0,
                    MobileUi.dp(this@MobileHomeActivity, 8), MobileUi.dp(this@MobileHomeActivity, 9))
                maxLines = 1
            }, LinearLayout.LayoutParams(MobileUi.dp(this, cwWidth), -2))
            tile.setOnLongClickListener {
                ContentActions.show(this@MobileHomeActivity, item, includeRecentRemoval = true) { renderKeepingSpot() }
                true
            }
            row.addView(tile, LinearLayout.LayoutParams(-2, -2).apply {
                marginEnd = MobileUi.dp(this@MobileHomeActivity, 9)
            })
        }
        rail.addView(row)
        body.addView(rail, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@MobileHomeActivity, 10)
        })
        rail.post { rail.scrollTo(homeRailScrollPositions[railTitle] ?: 0, 0) }
    }

    private fun openMedia(item: MediaEntry) {
        val savedOffline = runCatching {
            OfflineContentStore.find(this, item.sourceId, item.kind, item.uid) != null
        }.getOrDefault(false)
        if (item.kind == Kind.SERIES && item.parentId.startsWith(OfflineContentStore.offlineSeriesPrefix())) {
            startActivity(Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("categoryId", item.categoryId).putExtra("title", item.name)
                .putExtra("offlineOnly", true).putExtra("offlineGroupKey", item.parentId.removePrefix(OfflineContentStore.offlineSeriesPrefix())))
            return
        }
        when {
            item.kind == Kind.MOVIE -> startActivity(Intent(this, MobileVodDetailsActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("kind", item.kind.name).putExtra("offlineOnly", savedOffline))
            item.kind == Kind.SERIES && item.parentId.isBlank() -> startActivity(Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("categoryId", item.categoryId).putExtra("title", item.name))
            else -> startActivity(Intent(this, MobilePlayerActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("kind", item.kind.name).putExtra("offlineOnly", savedOffline))
        }
    }

    override fun onDestroy() {
        searchHandler.removeCallbacksAndMessages(null)
        searchJob?.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SEARCH = "aurea_open_search"
        /** TV menu's Home: Home opens at its top, not on the row last browsed. */
        const val EXTRA_FROM_MENU = "aurea_home_from_menu"
    }
}
