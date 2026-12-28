package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.techgorb.iptv.nativeapp.data.*

/** Unified, local-first catalogue across every configured source. Source identity remains attached to each title. */
class MobileAllLibraryActivity : AppCompatActivity(), TvFocus.ScreenKeysFirst, MobileNavigation.TvMenuLeft {
    override fun menuLeft(): Boolean { if (tvCatPanel == null) return false; focusSelectedCategory(); return true }

    private lateinit var db: CatalogDatabase
    private lateinit var repository: CatalogRepository
    private lateinit var kind: Kind
    private lateinit var sources: List<Source>
    private lateinit var sourceTabs: LinearLayout
    private lateinit var categoryButton: TextView
    private lateinit var bottomNavigation: View
    private var categoryOptions: List<Pair<Source, Category>> = emptyList()
    private var selectedCategoryId: String? = null
    private lateinit var search: android.widget.EditText
    private lateinit var sortButton: TextView
    private var selectedSort: VodSort = VodSort.NAME_ASC
    private lateinit var list: RecyclerView
    private lateinit var empty: TextView
    private lateinit var skeleton: PlaceholderRows
    private lateinit var adapter: Adapter
    private val mainHandler = Handler(Looper.getMainLooper())
    private var query = ""
    private var selectedSourceId: Long? = null
    private var offset = 0
    private var loading = false
    private var hasMore = true
    private var generation = 0
    private var lastCatalogRevision = -1L
    private var loadJob: Job? = null
    private var smartJob: Job? = null
    /** Smart search matches for the current words; always shown first. */
    private var smartHits: List<MediaEntry> = emptyList()
    private val revisionPoll = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val revision = getSharedPreferences("native_tv_sources", MODE_PRIVATE).getLong("catalog_revision", 0L)
            if (lastCatalogRevision >= 0L && revision != lastCatalogRevision) {
                lastCatalogRevision = revision
                val previouslySelected = selectedSourceId
                sources = SourceSelection.enabled(this@MobileAllLibraryActivity, db.sources())
                if (previouslySelected != null && sources.none { it.id == previouslySelected }) {
                    selectedSourceId = null
                    selectedCategoryId = null
                }
                renderSourceTabs()
                loadCategoriesForSelectedSource()
                // TV: new titles from a background refresh wait while the viewer is in the list
                // (reloading it under the remote made the selection jump); they show next time.
                val sourcesSame = previouslySelected == selectedSourceId
                if (!(tv && sourcesSame && list.hasFocus())) reload()
            }
            mainHandler.postDelayed(this, 5_000L)
        }
    }
    private val debounce = Runnable { query = search.text.toString().trim(); reload() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        repository = CatalogRepository(db)
        sources = SourceSelection.enabled(this, db.sources())
        kind = runCatching { Kind.valueOf(intent.getStringExtra("kind") ?: Kind.MOVIE.name) }.getOrDefault(Kind.MOVIE)
        if (intent.getBooleanExtra("openOffline", false)) selectedCategoryId = "__offline__"
        selectedSort = loadSortForScope()
        lastCatalogRevision = getSharedPreferences("native_tv_sources", MODE_PRIVATE).getLong("catalog_revision", 0L)
        buildUi()
        reload()
    }

    override fun onResume() {
        super.onResume()
        mainHandler.removeCallbacks(revisionPoll)
        // Reconcile immediately on return from Manage Sources; do not leave a
        // disabled provider visible for another polling interval.
        revisionPoll.run()
    }

    override fun onPause() {
        mainHandler.removeCallbacks(revisionPoll)
        super.onPause()
    }

    private val tv by lazy { TvFocus.isTv(this) }

    private fun buildUi() {
        if (tv) { buildTvUi(); return }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG); setPadding(MobileUi.dp(this@MobileAllLibraryActivity, 14), MobileUi.dp(this@MobileAllLibraryActivity, 12), MobileUi.dp(this@MobileAllLibraryActivity, 14), 0) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(MobileUi.button(this, "‹  Home") { finish() }, LinearLayout.LayoutParams(-2, MobileUi.dp(this, 48)))
        header.addView(MobileUi.text(this, if (kind == Kind.MOVIE) "Movies" else "Series", 25f, true), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = MobileUi.dp(this@MobileAllLibraryActivity, 12) })
        root.addView(header)
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        search = MobileUi.input(this, "Search all connected libraries…")
        searchRow.addView(search, LinearLayout.LayoutParams(0, MobileUi.dp(this, 48), 1f))
        sortButton = MobileUi.button(this, sortLabel()) { showSortMenu() }
        searchRow.addView(sortButton, LinearLayout.LayoutParams(MobileUi.dp(this, 112), MobileUi.dp(this, 46)).apply {
            leftMargin = MobileUi.dp(this@MobileAllLibraryActivity, 8)
        })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileAllLibraryActivity, 12) })
        RecentSearches.attach(search, "library_${kind.name}")
        sourceTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sourceScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(sourceTabs) }
        root.addView(sourceScroll, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileAllLibraryActivity, 5) })
        categoryButton = MobileUi.button(this, "Category · All  ▾") { showCategoryMenu() }.apply {
            gravity = Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(MobileUi.dp(this@MobileAllLibraryActivity, 14), 0, MobileUi.dp(this@MobileAllLibraryActivity, 14), 0)
            background = MobileUi.card(this@MobileAllLibraryActivity, 12)
            contentDescription = "Choose a category"
            id = View.generateViewId()
        }
        root.addView(categoryButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 44)).apply {
            topMargin = MobileUi.dp(this@MobileAllLibraryActivity, 5)
        })
        empty = MobileUi.text(this, "Loading your library…", 14f).apply { gravity = Gravity.CENTER; setTextColor(MobileUi.MUTED) }
        adapter = Adapter()
        list = RecyclerView(this).apply {
            if (TvFocus.isTv(this@MobileAllLibraryActivity)) TvFocus.holdFocusAtEnds(this, centre = true, above = { categoryButton })
            layoutManager = GridLayoutManager(this@MobileAllLibraryActivity, spanCount())
            adapter = this@MobileAllLibraryActivity.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val lm = recyclerView.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                    if (lm.findLastVisibleItemPosition() >= this@MobileAllLibraryActivity.adapter.itemCount - 16) loadMore()
                }
            })
        }
        // The next rows' posters load while the current ones are on screen (same size as shown).
        ImagePrefetch.attach(list, size = {
            MobileUi.dp(this, if (tv) 118 else 180) to MobileUi.dp(this, if (tv) 168 else 256)
        }) { adapter.artworkAt(it) }
        root.addView(empty, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 76)))
        skeleton = PlaceholderRows.after(empty, true, spanCount())
        list.clipToPadding = false
        list.setPadding(0, 0, 0, MobileUi.dp(this, 62))
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val shell = android.widget.FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        shell.addView(root, android.widget.FrameLayout.LayoutParams(-1, -1))
        bottomNavigation = MobileNavigation.create(this, if (kind == Kind.MOVIE) "Movies" else "Series")
        shell.addView(bottomNavigation, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        MobileNavigation.keepRoomBelow(bottomNavigation, list, 4)
        setContentView(shell)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(debounce)
                mainHandler.postDelayed(debounce, if (TvFocus.isTv(this@MobileAllLibraryActivity)) 450L else 220L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderSourceTabs()
        loadCategoriesForSelectedSource()
    }

    // ---------- TV: laid out like TiviMate ----------
    // Categories down the left; the selected title's details over its backdrop at the top;
    // one row of posters along the bottom with "12 / 80".
    private lateinit var tvCategories: LinearLayout
    private lateinit var tvCategoryScroll: android.widget.ScrollView
    private var tvCatPanel: View? = null
    private lateinit var tvBackdrop: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvMeta: TextView
    private lateinit var tvCast: TextView
    private lateinit var tvPlot: TextView
    private lateinit var tvRowLabel: TextView
    private lateinit var tvCounter: TextView
    private var tvDetailsJob: Job? = null
    private val tvCategoryPick = Runnable { pendingCategory?.let { applyCategory(it) } }
    private var pendingCategory: Triple<Long?, String?, String>? = null

    private fun dp(v: Int) = MobileUi.dp(this, v)

    private fun buildTvUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        // Backdrop of the selected title, top right, fading into the page.
        tvBackdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.55f }
        root.addView(tvBackdrop, FrameLayout.LayoutParams((screenW * 0.62f).toInt(), (screenH * 0.62f).toInt(), Gravity.TOP or Gravity.END))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(MobileUi.BG, 0xCC0A0D12.toInt(), 0x000A0D12))
        }, FrameLayout.LayoutParams((screenW * 0.62f).toInt(), (screenH * 0.62f).toInt(), Gravity.TOP or Gravity.END))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(MobileUi.BG, 0x000A0D12))
        }, FrameLayout.LayoutParams((screenW * 0.62f).toInt(), dp(120), Gravity.TOP or Gravity.END).apply { topMargin = (screenH * 0.62f).toInt() - dp(120) })

        // Categories: full height on the left.
        val catW = 236
        val catPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.PANEL) }
        tvCatPanel = catPanel
        // Top of the category panel: the heading with Sort beside it, then the search box. (They
        // used to sit in the top-right corner, where they covered the title and the clock.)
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(10), dp(8))
        }
        heading.addView(MobileUi.text(this, if (kind == Kind.MOVIE) "Movies" else "Series", 18f, true), LinearLayout.LayoutParams(0, -2, 1f))
        sortButton = MobileUi.button(this, sortLabel()) { showSortMenu() }.apply { textSize = 11.5f; setPadding(dp(12), 0, dp(12), 0); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = dp(130) }
        heading.addView(sortButton, LinearLayout.LayoutParams(-2, dp(34)))
        catPanel.addView(heading)
        search = MobileUi.input(this, "Search").apply { textSize = 13f }
        catPanel.addView(search, LinearLayout.LayoutParams(-1, dp(40)).apply { leftMargin = dp(10); rightMargin = dp(10); bottomMargin = dp(8) })
        RecentSearches.attach(search, "library_${kind.name}")
        tvCategories = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), dp(16)) }
        tvCategoryScroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(tvCategories) }
        // The selected category stays in the middle; the list moves under it.
        TvFocus.centred(tvCategoryScroll)
        catPanel.addView(tvCategoryScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(catPanel, FrameLayout.LayoutParams(dp(catW), -1, Gravity.START))
        // Drawn above the posters row, so a poster scrolled to the left always goes under it.
        catPanel.outlineProvider = null; catPanel.translationZ = dp(2).toFloat()

        val left = dp(catW + 24)

        // Details of the selected title.
        val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tvTitle = MobileUi.text(this, "", 24f, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        tvMeta = MobileUi.text(this, "", 12.5f).apply { setTextColor(0xFFB8C2CC.toInt()); maxLines = 1 }
        tvCast = MobileUi.text(this, "", 12f).apply { setTextColor(MobileUi.MUTED); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        tvPlot = MobileUi.text(this, "", 13f).apply { setTextColor(0xFFD5DDE4.toInt()); maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END }
        details.addView(tvTitle)
        details.addView(tvMeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        details.addView(tvCast, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        details.addView(tvPlot, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        root.addView(details, FrameLayout.LayoutParams(((screenW - left) * 0.58f).toInt(), -2, Gravity.TOP or Gravity.START).apply { leftMargin = left; topMargin = dp(76) })

        // The row of posters along the bottom.
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val labelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        tvRowLabel = MobileUi.text(this, "", 13f, true).apply { maxLines = 1 }
        tvCounter = MobileUi.text(this, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        labelRow.addView(tvRowLabel, LinearLayout.LayoutParams(0, -2, 1f))
        labelRow.addView(tvCounter)
        bottom.addView(labelRow, LinearLayout.LayoutParams(-1, -2).apply { rightMargin = dp(16) })
        empty = MobileUi.text(this, "Loading your library…", 14f).apply { gravity = Gravity.CENTER_VERTICAL; setTextColor(MobileUi.MUTED) }
        bottom.addView(empty, LinearLayout.LayoutParams(-1, dp(40)))
        adapter = Adapter()
        list = RecyclerView(this).apply {
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@MobileAllLibraryActivity, RecyclerView.HORIZONTAL, false)
            adapter = this@MobileAllLibraryActivity.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, 0, dp(60), 0)
            itemAnimator = null
            // A fixed-height row: no re-measuring as posters arrive; keep a few extra cards ready
            // so holding Right never waits for new cards to be built.
            setHasFixedSize(true)
            setItemViewCacheSize(12)
            (layoutManager as androidx.recyclerview.widget.LinearLayoutManager).initialPrefetchItemCount = 6
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val lm = recyclerView.layoutManager as androidx.recyclerview.widget.LinearLayoutManager
                    if (lm.findLastVisibleItemPosition() >= this@MobileAllLibraryActivity.adapter.itemCount - 16) loadMore()
                }
            })
        }
        skeleton = PlaceholderRows.after(empty, true, 7)
        bottom.addView(list, LinearLayout.LayoutParams(-1, dp(212)))
        // Nothing in the row (a search with no results, an empty category): the picture and
        // details of the last title must not stay up as if it were still selected.
        adapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            private fun check() { if (adapter.itemCount == 0) clearTvDetails() }
            override fun onChanged() = check()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) = check()
        })
        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = left; bottomMargin = dp(14) })

        // Hidden on TV (the category list and the menu do their jobs), kept for shared code.
        sourceTabs = LinearLayout(this)
        categoryButton = MobileUi.button(this, "") { }.apply { visibility = View.GONE; id = View.generateViewId() }
        val shell = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        shell.addView(root, FrameLayout.LayoutParams(-1, -1))
        bottomNavigation = MobileNavigation.create(this, if (kind == Kind.MOVIE) "Movies" else "Series")
        shell.addView(bottomNavigation, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(shell)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(debounce); mainHandler.postDelayed(debounce, 450L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        // Back steps out: from the posters to the categories first, then leaves.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val focus = currentFocus
                if (focus != null && isInside(focus, list)) { focusSelectedCategory(); return }
                // Search box: Back goes to the results (the keyboard is already closed).
                if (focus === search && focusPosterRow()) return
                // From the categories: to the menu (on this screen's own tab), then out.
                if (focus != null && isInside(focus, tvCategories)) {
                    val rail = window.decorView.findViewWithTag<ViewGroup>(TvFocus.RAIL_TAG)
                    if (rail != null) {
                        (rail.parent as? View)?.visibility = View.VISIBLE   // the top menu bar
                        val tab = (0 until rail.childCount).map { rail.getChildAt(it) }
                            .firstOrNull { it.contentDescription?.endsWith(", selected") == true } ?: rail.getChildAt(0)
                        rail.post { tab?.requestFocus() }
                        return
                    }
                }
                isEnabled = false; onBackPressedDispatcher.onBackPressed(); isEnabled = true
            }
        })
        // Up / Down from the posters and from Search / Sort: see tvLayoutKey. Closing the
        // keyboard after typing a search goes to the results.
        var keyboardShown = false
        window.decorView.viewTreeObserver.addOnGlobalLayoutListener {
            val shown = androidx.core.view.ViewCompat.getRootWindowInsets(window.decorView)
                ?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) == true
            if (keyboardShown && !shown && search.hasFocus()) search.post { focusPosterRow() }
            keyboardShown = shown
        }
        renderTvCategories()
        loadCategoriesForSelectedSource()
    }

    /** TV: selects the first poster on screen; false when the row is empty. */
    private fun focusPosterRow(): Boolean {
        val lm = list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return false
        if (adapter.itemCount == 0) return false
        val first = lm.findFirstCompletelyVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION }
            ?: lm.findFirstVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: 0
        val view = list.findViewHolderForAdapterPosition(first)?.itemView
        if (view != null) { view.requestFocus(); return true }
        list.scrollToPosition(0)
        list.post { list.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        return true
    }

    private fun isInside(view: View, ancestor: View): Boolean {
        var v: View? = view
        while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
        return false
    }

    private fun tvCategoryEntries(): List<Triple<Long?, String?, String>> {
        val entries = mutableListOf<Triple<Long?, String?, String>>(
            Triple(null, null, "All"), Triple(null, "__recent__", "History"), Triple(null, "__offline__", "Downloaded"))
        val many = sources.size > 1
        categoryOptions.forEach { (src, category) ->
            entries.add(Triple(src.id, category.id, if (many) "${category.name} · ${src.name}" else category.name))
        }
        return entries
    }

    private fun isSelected(e: Triple<Long?, String?, String>) =
        if (e.second == null) selectedCategoryId == null
        else e.second == selectedCategoryId && (e.first == null || selectedSourceId == null || e.first == selectedSourceId)

    private fun renderTvCategories() {
        if (!::tvCategories.isInitialized) return
        val entries = tvCategoryEntries()
        // Same categories as on screen (most refreshes): only mark the chosen one. Rebuilding
        // while the remote is in the list threw the selection to the top of the screen.
        val keys = entries.map { "${it.first}:${it.second}:${it.third}" }
        if (keys == tvCategoryKeys && tvCategories.childCount == entries.size) { restyleTvCategories(); return }
        tvCategoryKeys = keys
        TvFocus.rebuildKeepingPlace(tvCategories, tvCategoryScroll) { buildTvCategoryRows(entries) }
        if (tvCategories.childCount > 0 && !tvCategories.hasFocus() && currentFocus == null) focusSelectedCategory()
    }
    private var tvCategoryKeys: List<String> = emptyList()

    private fun buildTvCategoryRows(entries: List<Triple<Long?, String?, String>>) {
        tvCategories.removeAllViews()
        entries.forEach { e ->
            val selected = isSelected(e)
            val real = e.first != null && e.second != null
            val row = TextView(this).apply {
                text = if (real) CategoryActions.label(this@MobileAllLibraryActivity, e.first!!, kind, e.second!!, e.third) else e.third
                textSize = 13f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(if (selected) MobileUi.ACCENT else 0xFFD5DDE4.toInt())
                setTypeface(typeface, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(10), 0)
                background = if (selected) GradientDrawable().apply { setColor(0x22FFFFFF); cornerRadius = dp(8).toFloat() } else null
                isFocusable = true; isClickable = true
                setOnClickListener { mainHandler.removeCallbacks(tvCategoryPick); if (!isSelected(e)) applyCategory(e); focusPostersWhenLoaded() }
                // Resting on a category opens it (like TiviMate); locked ones wait for OK.
                setOnFocusChangeListener { _, has ->
                    mainHandler.removeCallbacks(tvCategoryPick)
                    if (has && !isSelected(e) && !(real && ParentalControls.needsUnlock(this@MobileAllLibraryActivity, e.first!!, kind, e.second!!))) {
                        pendingCategory = e; mainHandler.postDelayed(tvCategoryPick, 200L)
                    }
                }
                if (real) setOnLongClickListener {
                    CategoryActions.show(this@MobileAllLibraryActivity, e.first!!, kind, e.second!!, e.third) {
                        if (HiddenContentStore.isCategoryHidden(this@MobileAllLibraryActivity, e.first!!, kind, e.second!!) && selectedCategoryId == e.second) selectedCategoryId = null
                        loadCategoriesForSelectedSource(); reload()
                    }
                    true
                }
                setOnKeyListener { _, keyCode, event ->
                    // Right goes to the posters of the category.
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && event.action == android.view.KeyEvent.ACTION_DOWN) {
                        mainHandler.removeCallbacks(tvCategoryPick)
                        if (!isSelected(e)) { applyCategory(e); focusPostersWhenLoaded() }
                        else ((list.layoutManager?.findViewByPosition(lastPosterPosition) ?: list.getChildAt(0))?.requestFocus() ?: focusPostersWhenLoaded())
                        true
                    } else false
                }
            }
            tvCategories.addView(row, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(2) })
        }
        tvRowLabel.text = entries.firstOrNull { isSelected(it) }?.third.orEmpty()
    }

    private var lastPosterPosition = 0
    private var posterFocusTries = 0
    private val posterFocusRetry = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            // Only while the selection is still where it was asked from: once the viewer has
            // moved on (another category, Sort, the menu…), never pull them to the posters.
            if (currentFocus !== posterFocusFrom?.get()) return
            val first = if (loading && adapter.itemCount == 0) null else list.getChildAt(0)
            if (first != null) first.requestFocus() else if (--posterFocusTries > 0) mainHandler.postDelayed(this, 120L)
        }
    }
    private var posterFocusFrom: java.lang.ref.WeakReference<View>? = null
    /** OK or Right on a category: into its titles as soon as they're shown. */
    private fun focusPostersWhenLoaded() {
        posterFocusFrom = java.lang.ref.WeakReference(currentFocus)
        mainHandler.removeCallbacks(posterFocusRetry)
        posterFocusTries = 30
        mainHandler.postDelayed(posterFocusRetry, 60L)
    }

    /** TV: Down from Sort, Search or a recent search goes down the category column (to the
     *  selected category), never across to the posters. */
    override fun screenKeyFirst(event: android.view.KeyEvent): Boolean = tvLayoutKey(event)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        tvLayoutKey(event) || super.dispatchKeyEvent(event)

    private fun tvLayoutKey(event: android.view.KeyEvent): Boolean {
        val panel = tvCatPanel
        // TV: the poster row is the bottom of the screen. Down there stays put (it used to fall
        // into the category list, on whichever category happened to be lowest on screen).
        if (panel != null && event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN &&
            currentFocus?.let { inside(it, list) } == true) return true
        // Up from the posters: nothing above them on that side, so the top menu (not the
        // category list, where it used to land on whichever category was highest on screen).
        if (panel != null && event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP &&
            currentFocus?.let { inside(it, list) } == true) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) MobileNavigation.openTvMenu(this)
            return true
        }
        if (panel != null && event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && event.action == android.view.KeyEvent.ACTION_DOWN) {
            val focus = currentFocus
            if (focus != null && inside(focus, panel) && !inside(focus, tvCategories)) {
                // The next thing below in the panel itself (e.g. the recent searches under the
                // search box); only when there is none, the selected category.
                val here = IntArray(2).also { focus.getLocationOnScreen(it) }
                val below = panel.getFocusables(View.FOCUS_DOWN).filter { v ->
                    v !== focus && v.isShown && !inside(v, tvCategories) &&
                        IntArray(2).also { v.getLocationOnScreen(it) }[1] >= here[1] + focus.height - 2
                }.minByOrNull { v -> val p = IntArray(2).also { v.getLocationOnScreen(it) }; p[1] * 4 + p[0] }
                if (below != null) below.requestFocus() else focusSelectedCategory()
                return true
            }
        }
        // Right from Sort or Search (when its cursor is at the end) goes to the posters.
        if (panel != null && event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && event.action == android.view.KeyEvent.ACTION_DOWN) {
            val focus = currentFocus
            if (focus != null && inside(focus, panel) && !inside(focus, tvCategories)) {
                val atEnd = focus !is android.widget.EditText || focus.selectionEnd >= (focus.text?.length ?: 0)
                val next = focus.focusSearch(View.FOCUS_RIGHT)
                if (atEnd && (next == null || !inside(next, panel)) && focusPosterRow()) return true
            }
        }
        return false
    }

    private fun inside(view: View, ancestor: View): Boolean {
        var v: View? = view
        while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
        return false
    }

    private fun focusSelectedCategory() {
        val entries = tvCategoryEntries()
        val index = entries.indexOfFirst { isSelected(it) }.coerceAtLeast(0)
        tvCategories.getChildAt(index)?.let { row ->
            // Back from the posters: the category returns to the middle, where it was while browsing.
            TvFocus.centreNow(tvCategoryScroll, row)
            row.requestFocus()
        }
    }

    private fun applyCategory(e: Triple<Long?, String?, String>) {
        val (src, cat, _) = e
        if (src != null && cat != null && ParentalControls.needsUnlock(this, src, kind, cat)) {
            ParentalControls.requireUnlock(this, src, kind, cat) {
                selectedCategoryId = cat; selectedSourceId = src
                selectedSort = loadSortForScope(); updateSortButton(); renderTvCategories(); reload()
            }
            return
        }
        selectedCategoryId = cat
        selectedSourceId = if (cat == null || cat.startsWith("__")) null else src
        lastPosterPosition = 0
        selectedSort = loadSortForScope()
        updateSortButton()
        restyleTvCategories()
        reload()
    }

    /** Marks the chosen category without rebuilding the list, so the remote's place stays put. */
    private fun restyleTvCategories() {
        val entries = tvCategoryEntries()
        if (entries.size != tvCategories.childCount) { tvCategoryKeys = emptyList(); renderTvCategories(); return }
        entries.forEachIndexed { i, e ->
            val row = tvCategories.getChildAt(i) as? TextView ?: return@forEachIndexed
            val selected = isSelected(e)
            row.setTextColor(if (selected) MobileUi.ACCENT else 0xFFD5DDE4.toInt())
            row.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            row.background = if (selected) GradientDrawable().apply { setColor(0x22FFFFFF); cornerRadius = dp(8).toFloat() } else null
        }
        tvRowLabel.text = entries.firstOrNull { isSelected(it) }?.third.orEmpty()
    }

    /** Details for the title in focus: from the saved TMDB match, or looked up after a short pause. */
    private fun showTvDetails(item: MediaEntry, position: Int) {
        lastPosterPosition = position.coerceAtLeast(0)
        tvCounter.text = "${position + 1} / ${adapter.itemCount}${if (hasMore) "+" else ""}"
        tvTitle.text = item.name
        tvDetailsJob?.cancel()
        tvDetailsJob = lifecycleScope.launch {
            var meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.cachedMatch(this@MobileAllLibraryActivity, item) }.getOrNull() }
            render(item, meta)
            if (meta == null && TmdbSettings.enabled(this@MobileAllLibraryActivity) && TmdbSettings.apiKey(this@MobileAllLibraryActivity).isNotBlank()) {
                kotlinx.coroutines.delay(700)
                meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.lookup(this@MobileAllLibraryActivity, item) }.getOrNull() }
                if (meta != null) render(item, meta)
            }
        }
    }

    private fun clearTvDetails() {
        if (!::tvTitle.isInitialized) return
        tvDetailsJob?.cancel()
        tvTitle.text = ""; tvMeta.text = ""; tvCast.text = ""; tvPlot.text = ""; tvCounter.text = ""
        tvBackdrop.dispose(); tvBackdrop.setImageDrawable(null)
    }

    private fun render(item: MediaEntry, meta: TmdbClient.Metadata?) {
        tvTitle.text = item.name
        tvMeta.text = listOfNotNull(
            meta?.releaseDate?.take(4)?.takeIf { it.isNotBlank() },
            meta?.runtime?.takeIf { it.isNotBlank() },
            meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
            meta?.genres?.takeIf { it.isNotBlank() }
        ).joinToString("  ·  ")
        tvCast.text = listOfNotNull(meta?.cast?.takeIf { it.isNotBlank() }?.let { "Cast: $it" },
            meta?.director?.takeIf { it.isNotBlank() }?.let { "Director: $it" }).joinToString("\n")
        tvPlot.text = meta?.overview.orEmpty()
        val art = meta?.backdropUrl?.takeIf { it.isNotBlank() }
            ?: item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (art != null) tvBackdrop.load(art) { crossfade(200) } else tvBackdrop.setImageDrawable(null)
    }


    private fun sortLabel(): String = when (selectedSort) {
        VodSort.NAME_ASC -> "Sort · A–Z"
        VodSort.NAME_DESC -> "Sort · Z–A"
        VodSort.RECENTLY_LOADED -> "Sort · Newest"
        VodSort.EARLIER_LOADED -> "Sort · Oldest"
        VodSort.RATING -> "Sort · Rating"
        VodSort.RELEASE_YEAR -> "Sort · Year"
    }

    private fun sortPreferenceKey(): String {
        val category = selectedCategoryId ?: "all"
        val categoryHash = Integer.toHexString(category.hashCode())
        return "catalogue_sort_all_${kind.name}_${selectedSourceId ?: 0L}_$categoryHash"
    }

    private fun loadSortForScope(): VodSort {
        val prefs = getSharedPreferences("native_tv_sources", MODE_PRIVATE)
        val legacy = "catalogue_sort_all_${kind.name}"
        return runCatching {
            VodSort.valueOf(prefs.getString(sortPreferenceKey(),
                prefs.getString(legacy, VodSort.NAME_ASC.name)) ?: VodSort.NAME_ASC.name)
        }.getOrDefault(VodSort.NAME_ASC)
    }

    private fun updateSortButton() { if (::sortButton.isInitialized) sortButton.text = sortLabel() }

    private fun showSortMenu() {
        val choices = listOf(
            VodSort.NAME_ASC to "Name · A to Z",
            VodSort.NAME_DESC to "Name · Z to A",
            VodSort.RECENTLY_LOADED to "Newly added",
            VodSort.EARLIER_LOADED to "Oldest added",
            VodSort.RATING to "Top rated (where provider gives ratings)",
            VodSort.RELEASE_YEAR to "Release year · newest first"
        )
        MobileDropdown.show(this, sortButton, "Sort library", choices.map { (sort, label) ->
            MobileDropdown.Option(label, selected = sort == selectedSort)
        }) { selectedIndex ->
            selectedSort = choices.getOrNull(selectedIndex)?.first ?: selectedSort
            getSharedPreferences("native_tv_sources", MODE_PRIVATE).edit()
                .putString(sortPreferenceKey(), selectedSort.name).apply()
            updateSortButton()
            reload()
        }
    }

    private fun renderSourceTabs() {
        sourceTabs.removeAllViews()
        val entries = listOf(null to "All sources") + sources.map { it.id to it.name }
        entries.forEach { (id, label) ->
            val selected = selectedSourceId == id
            val chip = MobileUi.button(this, label) {
                selectedSourceId = id
                selectedCategoryId = null
                selectedSort = loadSortForScope()
                updateSortButton()
                loadCategoriesForSelectedSource()
                renderSourceTabs()
                reload()
            }
            chip.setTextColor(if (selected) MobileUi.ACCENT else MobileUi.TEXT)
            chip.isSelected = selected
            chip.contentDescription = "$label${if (selected) ", selected source filter" else " source filter"}"
            // Down from a source chip always goes to the category button just below it.
            if (::categoryButton.isInitialized) chip.nextFocusDownId = categoryButton.id
            sourceTabs.addView(chip, LinearLayout.LayoutParams(-2, MobileUi.dp(this, 46)).apply {
                marginEnd = MobileUi.dp(this@MobileAllLibraryActivity, 6)
            })
        }
    }

    private fun loadCategoriesForSelectedSource() {
        val sourceId = selectedSourceId
        categoryButton.text = "Category · Loading…  ▾"
        lifecycleScope.launch {
            val options = withContext(Dispatchers.IO) {
                sources.filter { sourceId == null || it.id == sourceId }.flatMap { src ->
                    db.categories(src.id, kind).filterNot { HiddenContentStore.isCategoryHidden(this@MobileAllLibraryActivity, src.id, kind, it.id, it.name) }.map { src to it }
                }
            }
            if (selectedSourceId != sourceId || isFinishing) return@launch
            categoryOptions = options
            renderCategoryTabs()
        }
    }

    private fun renderCategoryTabs() {
        val selected = categoryOptions.firstOrNull { it.second.id == selectedCategoryId && (selectedSourceId == null || it.first.id == selectedSourceId) }
        val label = when (selectedCategoryId) {
            "__recent__" -> "Recently played"
            "__offline__" -> "Offline content"
            else -> selected?.let { if (selectedSourceId == null) "${it.first.name} · ${it.second.name}" else it.second.name } ?: "All"
        }
        categoryButton.text = "Category · $label  ▾"
        categoryButton.contentDescription = "Category filter: $label. Select to change."
        if (tv) renderTvCategories()
    }

    private fun showCategoryMenu() {
        val entries = mutableListOf<Triple<Long?, String?, String>>()
        entries.add(Triple(null, null, "All"))
        entries.add(Triple(null, "__recent__", "Recently played"))
        entries.add(Triple(null, "__offline__", "Offline content"))
        categoryOptions.filter { selectedSourceId == null || it.first.id == selectedSourceId }
            .forEach { (src, category) -> entries.add(Triple(src.id, category.id, category.name)) }
        entries.add(Triple(null, "__clear_history__", "Clear all Recently Played"))
        val options = entries.mapIndexed { index, entry ->
            val special = entry.second == "__recent__" || entry.second == "__offline__"
            val real = entry.first != null && entry.second != null && !entry.second!!.startsWith("__")
            MobileDropdown.Option(
                title = if (real) CategoryActions.label(this, entry.first!!, kind, entry.second!!, entry.third) else entry.third,
                detail = when (entry.second) {
                    "__recent__" -> "Titles played recently"
                    "__offline__" -> "Downloaded on this device"
                    "__clear_history__" -> "Remove playback history and resume positions"
                    null -> "All enabled sources"
                    else -> categoryOptions.firstOrNull { it.first.id == entry.first && it.second.id == entry.second }?.first?.name.orEmpty()
                },
                selected = if (special) selectedCategoryId == entry.second else if (entry.second == null) selectedCategoryId == null else entry.second == selectedCategoryId && (selectedSourceId == null || entry.first == selectedSourceId),
                // Touch and hold: hide the category or lock it with the parental PIN.
                onLongPress = if (!real) null else ({
                    CategoryActions.show(this, entry.first!!, kind, entry.second!!, entry.third) {
                        if (HiddenContentStore.isCategoryHidden(this, entry.first!!, kind, entry.second!!) && selectedCategoryId == entry.second) selectedCategoryId = null
                        loadCategoriesForSelectedSource(); renderCategoryTabs(); reload()
                    }
                })
            )
        }
        MobileDropdown.show(this, categoryButton, "Choose category", options, maxWidthDp = 420) { index ->
            val selected = entries.getOrNull(index)
            if (selected == null) return@show
            if (selected.second == "__clear_history__") {
                ContentActions.clearRecentHistory(this) { reload() }
                return@show
            }
            val lockedSource = selected.first
            val lockedCategory = selected.second
            if (lockedSource != null && lockedCategory != null && !lockedCategory.startsWith("__") &&
                ParentalControls.needsUnlock(this, lockedSource, kind, lockedCategory)) {
                // Locked: ask for the PIN, then open it as if just chosen.
                ParentalControls.requireUnlock(this, lockedSource, kind, lockedCategory) {
                    selectedCategoryId = lockedCategory; selectedSourceId = lockedSource
                    renderSourceTabs(); selectedSort = loadSortForScope(); updateSortButton(); renderCategoryTabs(); reload()
                }
                return@show
            }
            selectedCategoryId = selected.second
            if (selected.second == "__offline__" || selected.second == "__recent__") {
                // These views are cross-source: offline media is device-owned,
                // while recent history spans every currently enabled source.
                selectedSourceId = null
                renderSourceTabs()
                loadCategoriesForSelectedSource()
            } else if (selected.second != null) {
                selectedSourceId = selected.first
                renderSourceTabs()
            }
            selectedSort = loadSortForScope()
            updateSortButton()
            renderCategoryTabs()
            reload()
        }
    }

    private fun spanCount(): Int = when {
        // TV: smaller posters, about seven across (viewed from the sofa, not held in the hand).
        TvFocus.isTvContextPublic(this) -> 7
        resources.configuration.screenWidthDp >= 1000 -> 6
        resources.configuration.screenWidthDp >= 760 -> 5
        resources.configuration.screenWidthDp >= 560 -> 4
        resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE -> 4
        resources.configuration.screenWidthDp >= 360 -> 3
        else -> 2
    }

    private fun sourceIds(): List<Long> = selectedSourceId?.takeIf { id -> sources.any { it.id == id } }?.let(::listOf) ?: sources.map { it.id }

    private fun reload() {
        generation++
        loadJob?.cancel()
        loading = false
        offset = 0
        hasMore = true
        smartJob?.cancel(); smartHits = emptyList()
        // TV: the list is about to empty; the remote goes to the chosen category, not to the top.
        if (tv && list.hasFocus()) focusSelectedCategory()
        adapter.replace(emptyList())
        startSmartSearch(generation, query.trim())
        list.visibility = View.GONE
        empty.visibility = View.VISIBLE
        empty.visibility = View.GONE
        skeleton.show()
        loadPage(generation, true)
    }

    /**
     * Smart search, as on Home, for this screen's type only: "best 90s comedies",
     * "movies like Inception", "Tom Hanks films"… (TMDB, or AI when it's set up and
     * TMDB can't read the words). Matches found in your sources go to the top.
     */
    private fun startSmartSearch(token: Int, term: String) {
        if (term.isBlank() || !TmdbSettings.enabled(this)) return
        if (selectedCategoryId == "__recent__" || selectedCategoryId == "__offline__") return
        val words = term.split(Regex("\\s+")).count { it.isNotBlank() }
        val aiPossible = GeminiAi.available(this) && words >= 3
        if (!SmartSearch.looksSmart(term) && !aiPossible) return
        val ids = sourceIds()
        val visibleSources = sources.filter { it.id in ids }
        val type = if (kind == Kind.SERIES) "tv" else "movie"
        smartJob = lifecycleScope.launch {
            val label = withContext(Dispatchers.IO) {
                runCatching {
                    val plan = if (SmartSearch.looksSmart(term)) SmartSearch.plan(this@MobileAllLibraryActivity, term)?.copy(kind = kind) else null
                    val wanted: List<Triple<Kind, String, String>>
                    val label: String
                    if (plan != null) {
                        val (planLabel, planTitles) = SmartSearch.resolve(this@MobileAllLibraryActivity, plan)
                        wanted = planTitles.map { Triple(kind, it.title, it.year) }
                        label = "✦ $planLabel"
                    } else {
                        if (!aiPossible) return@runCatching null
                        val answer = GeminiAi.search(this@MobileAllLibraryActivity, term) ?: return@runCatching null
                        val picks = answer.picks.filter { it.mediaType == type }.ifEmpty { answer.picks }
                        wanted = picks.map { Triple(kind, it.title, it.year) }
                        label = "✦ AI picks" + if (answer.label.isNotBlank()) " · ${answer.label}" else ""
                    }
                    val budget = ProviderTitleLookup.Budget(45, interactive = true, label = "smart_search_library")
                    val byIndex = java.util.TreeMap<Int, MediaEntry>()
                    var lastShown = 0L
                    ProviderTitleLookup.findEach(this@MobileAllLibraryActivity, db, visibleSources, wanted, budget, 40, plan?.personName.orEmpty()) { index, hit ->
                        byIndex[index] = hit
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastShown > 400L) {
                            lastShown = now
                            val snapshot = HiddenContentStore.visible(this@MobileAllLibraryActivity, byIndex.values.toList())
                            withContext(Dispatchers.Main) { showSmartHits(token, snapshot, label) }
                        }
                    }
                    budget.report(this@MobileAllLibraryActivity)
                    smartHitsPending = HiddenContentStore.visible(this@MobileAllLibraryActivity, byIndex.values.toList())
                    label
                }.getOrNull()
            }
            if (label != null) showSmartHits(token, smartHitsPending, label)
        }
    }
    @Volatile private var smartHitsPending: List<MediaEntry> = emptyList()

    /** New rows without losing the place: same scroll, same poster selected. */
    private fun replaceKeepingPlace(rows: List<MediaEntry>) {
        val focusedPos = list.focusedChild?.let { list.getChildAdapterPosition(it) } ?: -1
        val lm = list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val first = lm?.findFirstVisibleItemPosition() ?: -1
        val edge = lm?.findViewByPosition(first)?.let { if (lm.orientation == androidx.recyclerview.widget.RecyclerView.HORIZONTAL) it.left else it.top } ?: 0
        adapter.replace(rows)
        if (first >= 0 && first < adapter.itemCount) lm?.scrollToPositionWithOffset(first, edge)
        if (focusedPos >= 0) list.post {
            val pos = focusedPos.coerceAtMost(adapter.itemCount - 1)
            list.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
        }
    }

    private fun showSmartHits(token: Int, hits: List<MediaEntry>, label: String) {
        if (token != generation || isFinishing || hits.isEmpty()) return
        smartHits = hits
        adapter.replace(adapter.currentRows())
        list.visibility = View.VISIBLE
        skeleton.hide()
        empty.visibility = View.VISIBLE
        empty.text = "$label · ${hits.size} found in your sources (shown first)"
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        loadPage(generation, false)
    }

    private fun loadPage(token: Int, reset: Boolean) {
        if (loading || token != generation) return
        loading = true
        val ids = sourceIds()
        val searchTerm = query.trim()
        loadJob = lifecycleScope.launch {
            try {
                // Stalker portals often expose only a small preview on first contact.
                // Expand the catalogue in bounded chunks from the unified phone view,
                // not only from the legacy per-source browser. The repository keeps
                // durable category/page cursors and serializes overlapping requests.
                val visibleSources = sources.filter { it.id in ids }
                val stalkerSources = visibleSources.filter { it.type == SourceType.STALKER }
                val specialCategory = selectedCategoryId in setOf("__recent__", "__offline__")
                // Titles already saved show at once; the provider is asked for more afterwards.
                var early: List<MediaEntry> = emptyList()
                if (reset && !specialCategory && stalkerSources.isNotEmpty()) {
                    val local = withContext(Dispatchers.IO) {
                        runCatching { db.mediaFromSources(ids, kind, limit = 80, offset = 0, sort = selectedSort, query = searchTerm, prefixOnly = false, categoryId = selectedCategoryId) }.getOrDefault(emptyList())
                    }
                    early = HiddenContentStore.visible(this@MobileAllLibraryActivity, local)
                    if (token != generation || isFinishing) return@launch
                    if (early.isNotEmpty()) {
                        adapter.replace(early)
                        list.visibility = View.VISIBLE; skeleton.hide(); empty.visibility = View.GONE
                        if (tv) TvFocus.focusFirstItemOnce(list)
                    }
                }
                val providerCanLoadMore = withContext(Dispatchers.IO) {
                    var canContinue = false
                    if (specialCategory) {
                        false
                    } else if (reset && searchTerm.isNotBlank()) {
                        // Do not hold back the local result page while remote providers
                        // are queried. Provider searches run after this page is displayed.
                        false
                    } else {
                        for (src in stalkerSources) {
                            currentCoroutineContext().ensureActive()
                            val selectedForSource = selectedCategoryId?.takeIf { src.id == selectedSourceId }
                            try {
                                val result = if (selectedForSource != null) {
                                    repository.loadMoreStalkerCategory(
                                        src, kind, selectedForSource,
                                        targetCount = (if (reset) 0 else offset) + 80,
                                        maxPages = if (reset) 2 else 4
                                    )
                                } else {
                                    // Two categories per scroll request keeps progress moving
                                    // without launching an unbounded all-portal crawl.
                                    repository.expandStalkerCategories(src, kind, count = 2)
                                }
                                canContinue = canContinue || result.hasMore
                            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                              catch (_: Exception) {
                                  // Retain a retry path after temporary provider failures.
                                  canContinue = true
                              }
                        }
                    }
                    canContinue
                }
                // Xtream: fetch just the opened category if it has no titles yet.
                val xtreamCategory = selectedCategoryId?.takeIf { reset && !specialCategory && searchTerm.isBlank() }
                if (xtreamCategory != null) withContext(Dispatchers.IO) {
                    val owners = visibleSources.filter { selectedSourceId == null || it.id == selectedSourceId }
                        .filter { XtreamM3uApiCapability.providerSource(this@MobileAllLibraryActivity, it) != null }
                    if (owners.isNotEmpty() && db.mediaFromSources(owners.map { it.id }, kind, limit = 1, categoryId = xtreamCategory).isEmpty()) {
                        owners.forEach { src -> runCatching { repository.moreXtream(src, kind, xtreamCategory) } }
                    }
                }
                val rawPage = withContext(Dispatchers.IO) {
                    when (selectedCategoryId) {
                        "__recent__" -> {
                            WatchHistory.list(this@MobileAllLibraryActivity)
                                .filter { it.sourceId in ids && it.kind == kind.name }
                                .let { WatchHistory.latestPerTitle(it) }
                                .mapNotNull { WatchHistory.resolveTitle(db, it) }
                                .distinctBy { "${it.sourceId}:${it.kind}:${it.uid}" }
                                .filter { searchTerm.isBlank() || searchTerm.split(Regex("\\s+")).all { term -> it.name.contains(term, true) } }
                                .drop(if (reset) 0 else offset).take(80)
                        }
                        "__offline__" -> OfflineContentStore.libraryEntries(
                            this@MobileAllLibraryActivity, kind
                        ).filter { searchTerm.isBlank() || searchTerm.split(Regex("\\s+")).all { term -> it.name.contains(term, true) } }
                            .drop(if (reset) 0 else offset).take(80)
                        else -> db.mediaFromSources(ids, kind, limit = 80, offset = if (reset) 0 else offset,
                            sort = selectedSort, query = searchTerm, prefixOnly = false, categoryId = selectedCategoryId)
                    }
                }
                val page = HiddenContentStore.visible(this@MobileAllLibraryActivity, rawPage)
                if (isFinishing || token != generation) return@launch
                val sameStart = early.isNotEmpty() && page.size >= early.size &&
                    page.take(early.size).map { "${it.sourceId}:${it.uid}" } == early.map { "${it.sourceId}:${it.uid}" }
                if (reset && sameStart) adapter.append(page.drop(early.size))   // keeps the remote's place
                else if (reset) adapter.replace(page) else adapter.append(page)
                // TV: the screen opens on its first title, not on the search box.
                if (adapter.itemCount > 0) TvFocus.focusFirstItemOnce(list)
                offset = if (reset) rawPage.size else offset + rawPage.size
                hasMore = rawPage.size == 80 || providerCanLoadMore
                if (page.isEmpty() && rawPage.size == 80) list.post { loadMore() }
                list.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
                skeleton.hide()
                empty.visibility = if (adapter.itemCount > 0) View.GONE else View.VISIBLE
                empty.text = when {
                    adapter.itemCount > 0 -> "${adapter.itemCount} matching titles"
                    providerCanLoadMore -> "More provider categories are available. Select here to continue loading."
                    searchTerm.isBlank() -> "No ${kind.name.lowercase()} yet. Refresh the source."
                    stalkerSources.isNotEmpty() -> "No matches. Try a shorter title."
                    else -> "No matches. Try a shorter title."
                }
                empty.setOnClickListener(if (adapter.itemCount == 0 && providerCanLoadMore) View.OnClickListener { loadMore() } else null)
                if (reset && stalkerSources.isNotEmpty() && searchTerm.isBlank()) loadCategoriesForSelectedSource()
                // Provider search from two letters (one letter matches nearly everything and
                // pulled hundreds of portal pages); a short search reads only a few pages.
                if (reset && searchTerm.replace(" ", "").length >= 2 && !specialCategory) {
                    if (adapter.itemCount == 0) {
                        empty.text = "Searching supported providers while checking the indexed catalogue…"
                        empty.visibility = View.VISIBLE
                    }
                    withContext(Dispatchers.IO) {
                        for (src in stalkerSources) {
                            currentCoroutineContext().ensureActive()
                            try { repository.searchStalkerVod(src, kind, searchTerm, maxPages = if (searchTerm.length < 4) 6 else 250) }
                            catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                            catch (_: Exception) { /* Keep the indexed result set. */ }
                        }
                        for (src in visibleSources) {
                            val apiSource = XtreamM3uApiCapability.providerSource(this@MobileAllLibraryActivity, src) ?: continue
                            currentCoroutineContext().ensureActive()
                            if (!repository.xtreamNeedsProviderSearch(src, kind)) continue
                            try {
                                val found = XtreamProvider(apiSource).searchItems(kind, searchTerm)
                                if (found.isNotEmpty()) db.putMedia(found)
                            } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                              catch (_: Exception) { /* Xtream provider search is optional. */ }
                        }
                    }
                    if (isFinishing || token != generation) return@launch
                    // As many as are shown already (more if the viewer scrolled further): the
                    // provider's slower answer must not take the list back to the first 80.
                    val wanted = maxOf(80, adapter.itemCount)
                    val refreshed = withContext(Dispatchers.IO) {
                        db.mediaFromSources(ids, kind, limit = wanted, offset = 0,
                            sort = selectedSort, query = searchTerm, prefixOnly = false, categoryId = selectedCategoryId)
                    }
                    val visible = HiddenContentStore.visible(this@MobileAllLibraryActivity, refreshed)
                    if (token == generation && !isFinishing) {
                        replaceKeepingPlace(visible)
                        offset = refreshed.size
                        hasMore = refreshed.size == wanted
                        list.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
                        skeleton.hide()
                        empty.visibility = if (adapter.itemCount > 0) View.GONE else View.VISIBLE
                        empty.text = if (adapter.itemCount > 0) "${adapter.itemCount} matching titles" else "No matches in indexed or supported provider search results."
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (token == generation) {
                    empty.visibility = View.VISIBLE
                    skeleton.hide()
                    empty.text = "Could not load the library. Select to retry."
                    empty.setOnClickListener { reload() }
                }
            } finally {
                if (token == generation) loading = false
            }
        }
    }

    private fun open(item: MediaEntry) {
        if (item.kind == Kind.SERIES && item.parentId.startsWith(OfflineContentStore.offlineSeriesPrefix())) {
            startActivity(Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("categoryId", item.categoryId).putExtra("title", item.name)
                .putExtra("offlineOnly", true).putExtra("offlineGroupKey", item.parentId.removePrefix(OfflineContentStore.offlineSeriesPrefix())))
            return
        }
        val intent = when {
            item.kind == Kind.MOVIE -> Intent(this, MobileVodDetailsActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("kind", item.kind.name)
            item.kind == Kind.SERIES && item.parentId.isBlank() -> Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("categoryId", item.categoryId).putExtra("title", item.name)
            else -> Intent(this, MobilePlayerActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("kind", item.kind.name)
        }
        startActivity(intent)
    }

    override fun onDestroy() { mainHandler.removeCallbacksAndMessages(null); loadJob?.cancel(); super.onDestroy() }

    private val sourceNames = HashMap<Long, String>()

    private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        private val rows = ArrayList<MediaEntry>()
        private val seenIds = mutableSetOf<String>()
        private val favoriteIds = mutableMapOf<Long, MutableSet<String>>()
        private fun favoritesFor(sourceId: Long): MutableSet<String> = favoriteIds.getOrPut(sourceId) { db.favoriteIds(sourceId, kind).toMutableSet() }
        inner class Holder(val card: LinearLayout, val poster: ImageView, val title: TextView, val source: TextView, val favorite: TextView) : RecyclerView.ViewHolder(card)
        fun artworkAt(position: Int): String? = rows.getOrNull(position)?.let { item ->
            item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileAllLibraryActivity, item).takeIf { it.isNotBlank() }
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.VERTICAL; background = MobileUi.card(this@MobileAllLibraryActivity, 14); clipToOutline = true; isClickable = true; isFocusable = true; layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 8)) } }
            val posterFrame = FrameLayout(this@MobileAllLibraryActivity).apply { clipToOutline = true; background = MobileUi.card(this@MobileAllLibraryActivity, 14) }
            val poster = ImageView(this@MobileAllLibraryActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT); contentDescription = "Title artwork" }
            val favorite = TextView(this@MobileAllLibraryActivity).apply {
                text = "♡"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()); setStroke(MobileUi.dp(this@MobileAllLibraryActivity, 1), 0x88707B85.toInt()) }
                elevation = MobileUi.dp(this@MobileAllLibraryActivity, 5).toFloat(); isClickable = true; isFocusable = !TvFocus.isTvContextPublic(context)
            }
            posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
            posterFrame.addView(favorite, FrameLayout.LayoutParams(MobileUi.dp(this@MobileAllLibraryActivity, 34), MobileUi.dp(this@MobileAllLibraryActivity, 34), Gravity.TOP or Gravity.END).apply {
                topMargin = MobileUi.dp(this@MobileAllLibraryActivity, 8); marginEnd = MobileUi.dp(this@MobileAllLibraryActivity, 8)
            })
            if (tv) card.layoutParams = RecyclerView.LayoutParams(MobileUi.dp(this@MobileAllLibraryActivity, 118), -2).apply {
                setMargins(MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 6), MobileUi.dp(this@MobileAllLibraryActivity, 4))
            }
            val posterHeight = if (tv) 168 else ((resources.configuration.screenWidthDp / spanCount() - 12).coerceAtLeast(90) * 1.42f).toInt()
            card.addView(posterFrame, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileAllLibraryActivity, posterHeight)))
            val details = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(MobileUi.dp(this@MobileAllLibraryActivity, 8), MobileUi.dp(this@MobileAllLibraryActivity, 6), MobileUi.dp(this@MobileAllLibraryActivity, 6), MobileUi.dp(this@MobileAllLibraryActivity, 6)) }
            val texts = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.VERTICAL }
            val title = MobileUi.text(this@MobileAllLibraryActivity, "", if (tv) 11.5f else 13f, true).apply { if (tv) maxLines = 1 else setLines(2); ellipsize = android.text.TextUtils.TruncateAt.END }
            val source = MobileUi.text(this@MobileAllLibraryActivity, "", 10.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 }
            texts.addView(title); if (!tv) texts.addView(source)
            details.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(details)
            return Holder(card, poster, title, source, favorite)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
            holder.title.text = item.name
            holder.source.text = sourceNames.getOrPut(item.sourceId) { db.source(item.sourceId)?.name ?: "Connected source" }
            val posterUrl = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileAllLibraryActivity, item).takeIf { it.isNotBlank() }
            // A recycled card must never show the previous title's poster (or have a late
            // request for it land here), so cancel and blank it before loading the new one.
            holder.poster.dispose()
            holder.poster.setImageDrawable(null)
            if (posterUrl != null) holder.poster.load(posterUrl) {
                crossfade(if (tv) 0 else 150)   // crossfades stretch the outgoing bitmap and cost GPU on TVs
                size(MobileUi.dp(this@MobileAllLibraryActivity, if (tv) 118 else 180), MobileUi.dp(this@MobileAllLibraryActivity, if (tv) 168 else 256))
                scale(coil.size.Scale.FILL)
                error(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
            }
            else holder.poster.setImageDrawable(android.graphics.drawable.GradientDrawable().apply { colors = intArrayOf(MobileUi.PANEL_ALT, MobileUi.PANEL); orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR })
            val isFavorite = item.uid in favoritesFor(item.sourceId)
            holder.favorite.text = if (isFavorite) "♥\uFE0E" else "♡"
            TvFocus.favouriteBadge(holder.favorite, isFavorite)
            holder.favorite.setTextColor(if (isFavorite) MobileUi.ACCENT else Color.WHITE)
            holder.favorite.contentDescription = if (isFavorite) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites"
            holder.favorite.setOnLongClickListener {
                ContentActions.show(this@MobileAllLibraryActivity, item) { reload() }
                true
            }
            holder.favorite.setOnClickListener { val added = db.toggleFavorite(item); if (added) favoritesFor(item.sourceId).add(item.uid) else favoritesFor(item.sourceId).remove(item.uid); holder.favorite.text = if (added) "♥\uFE0E" else "♡"; holder.favorite.setTextColor(if (added) MobileUi.ACCENT else Color.WHITE) }
            holder.card.contentDescription = item.name
            holder.card.setOnClickListener { open(item) }
            if (tv) {
                holder.card.setOnFocusChangeListener { _, has -> if (has) showTvDetails(item, holder.bindingAdapterPosition) }
                holder.card.setOnKeyListener { _, keyCode, event ->
                    // Left on the first title goes back to the categories.
                    if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT && event.action == android.view.KeyEvent.ACTION_DOWN && holder.bindingAdapterPosition == 0) {
                        focusSelectedCategory(); true
                    } else false
                }
            }
            holder.card.setOnLongClickListener {
                ContentActions.show(this@MobileAllLibraryActivity, item, includeRecentRemoval = selectedCategoryId == "__recent__") { reload() }
                true
            }
        }
        override fun onViewRecycled(holder: Holder) { holder.poster.dispose(); holder.poster.setImageDrawable(null) }
        override fun getItemCount() = rows.size
        private fun key(item: MediaEntry) = "${item.sourceId}:${item.kind}:${item.uid}"
        fun replace(items: List<MediaEntry>) {
            rows.clear(); seenIds.clear(); favoriteIds.clear()
            smartHits.forEach { if (seenIds.add(key(it))) rows.add(it) }
            items.forEach { if (seenIds.add(key(it))) rows.add(it) }
            notifyDataSetChanged()
            // TV: a new category shows its first title's details and backdrop straight away,
            // while the remote is still in the category list.
            if (tv) rows.firstOrNull()?.let { first ->
                val focus = currentFocus
                if (focus == null || !isInside(focus, list)) showTvDetails(first, 0)
            }
        }
        fun currentRows(): List<MediaEntry> = ArrayList(rows)
        fun append(items: List<MediaEntry>) {
            val additions = items.filter { seenIds.add(key(it)) }
            val start = rows.size
            rows.addAll(additions)
            if (additions.isNotEmpty()) notifyItemRangeInserted(start, additions.size)
        }
    }
}
