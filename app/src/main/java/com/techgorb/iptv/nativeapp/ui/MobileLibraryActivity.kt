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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.graphics.drawable.GradientDrawable
import android.graphics.Color
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.GridLayoutManager
import android.widget.ImageView
import coil.dispose
import coil.load
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Bounded local catalogue browser for a single IPTV source. */
class MobileLibraryActivity : AppCompatActivity() {
    private lateinit var db: CatalogDatabase
    private lateinit var source: Source
    private lateinit var kind: Kind
    private lateinit var list: RecyclerView
    private lateinit var adapter: EntryAdapter
    private lateinit var repository: CatalogRepository
    private lateinit var categoryButton: TextView
    private var categoryRows: List<Category> = emptyList()
    private lateinit var search: android.widget.EditText
    private lateinit var sortButton: TextView
    private var selectedSort: VodSort = VodSort.NAME_ASC
    private lateinit var empty: TextView
    private lateinit var skeleton: PlaceholderRows
    private lateinit var more: TextView
    private lateinit var bottomNavigation: View
    // Smaller phone pages keep binds and SQLite work bounded; sort order is stable
    // within a catalogue revision while automatic indexing publishes new batches.
    private val pageSize = 60
    private var offset = 0
    private var loading = false
    private var hasMore = true
    private var selectedCategory: String? = null
    private var query = ""
    private var revision = 0
    private var loadJob: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val searchTask = Runnable { query = search.text.toString().trim().takeIf { it.isNotBlank() }.orEmpty(); reload() }

    private var lastCatalogRevision = -1L
    private val revisionPoll = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            if (::source.isInitialized && !SourceSelection.isEnabled(this@MobileLibraryActivity, source.id)) {
                mainHandler.removeCallbacks(this)
                Toast.makeText(this@MobileLibraryActivity, "This source was disabled. Its online catalogue is hidden; offline downloads remain available.", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            val revision = getSharedPreferences("native_tv_sources", MODE_PRIVATE).getLong("catalog_revision", 0L)
            if (lastCatalogRevision >= 0L && revision != lastCatalogRevision) {
                lastCatalogRevision = revision
                // A refresh finished while browsing: update the titles where they are, the
                // list doesn't empty and start again from the top.
                if (adapter.itemCount > 0 && selectedCategory != "__recent__" && !loading) refreshInPlace() else reload()
            }
            mainHandler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = CatalogDatabase(this)
        repository = CatalogRepository(db)
        val sourceId = intent.getLongExtra("sourceId", -1L)
        source = db.source(sourceId) ?: run { finish(); return }
        if (!SourceSelection.isEnabled(this, source.id)) {
            Toast.makeText(this, "This source is disabled. Enable it in Manage Sources to browse it.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        kind = runCatching { Kind.valueOf(intent.getStringExtra("kind") ?: Kind.LIVE.name) }.getOrDefault(Kind.LIVE)
        selectedSort = loadSortForScope()
        buildScreen()
        loadCategories()
        lastCatalogRevision = getSharedPreferences("native_tv_sources", MODE_PRIVATE).getLong("catalog_revision", 0L)
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (::source.isInitialized && !SourceSelection.isEnabled(this, source.id)) {
            Toast.makeText(this, "This source is disabled. Enable it in Manage Sources to browse it.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        mainHandler.removeCallbacks(revisionPoll)
        mainHandler.postDelayed(revisionPoll, 2_000L)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(revisionPoll)
        super.onPause()
    }

    private fun buildScreen() {
        val root = MobileUi.vertical(this, 16)
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(MobileUi.cardIconButton(this, com.techgorb.iptv.nativeapp.R.drawable.ic_ui_back, "Back", paddingDp = 11) { finish() }, LinearLayout.LayoutParams(MobileUi.dp(this, 48), MobileUi.dp(this, 44)))
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(MobileUi.dp(this@MobileLibraryActivity, 12), 0, 0, 0) }
        heading.addView(MobileUi.label(this, source.name))
        heading.addView(MobileUi.text(this, when (kind) { Kind.LIVE -> "Live TV"; Kind.MOVIE -> "Movies"; Kind.SERIES -> "Series" }, 24f, true))
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(MobileUi.button(this, "Home") { finish() })
        root.addView(top)
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        search = MobileUi.input(this, "Search ${kind.name.lowercase()}…")
        searchRow.addView(search, LinearLayout.LayoutParams(0, MobileUi.dp(this, 48), 1f))
        sortButton = MobileUi.button(this, sortLabel()) { showSortMenu() }
        searchRow.addView(sortButton, LinearLayout.LayoutParams(MobileUi.dp(this, 112), MobileUi.dp(this, 46)).apply {
            leftMargin = MobileUi.dp(this@MobileLibraryActivity, 8)
        })
        root.addView(searchRow, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 50)).apply { topMargin = MobileUi.dp(this@MobileLibraryActivity, 16) })
        RecentSearches.attach(search, "library_${kind.name}")
        categoryButton = MobileUi.button(this, "Category · All categories  ▾") { showCategoryMenu() }.apply {
            gravity = Gravity.CENTER_VERTICAL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            setPadding(MobileUi.dp(this@MobileLibraryActivity, 14), 0, MobileUi.dp(this@MobileLibraryActivity, 14), 0)
            background = MobileUi.card(this@MobileLibraryActivity, 12)
            contentDescription = "Choose a category"
        }
        root.addView(categoryButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 44)).apply {
            topMargin = MobileUi.dp(this@MobileLibraryActivity, 4)
        })
        empty = MobileUi.text(this, "Loading your library…", 14f).apply {
            gravity = Gravity.CENTER
            setTextColor(MobileUi.MUTED)
            isClickable = true
            isFocusable = true
            setOnClickListener { if (query.isNotBlank() && hasMore) loadMore() }
        }
        adapter = EntryAdapter({ item -> open(item) })
        list = RecyclerView(this).apply {
            if (TvFocus.isTv(this@MobileLibraryActivity)) TvFocus.holdFocusAtEnds(this, centre = true)
            layoutManager = GridLayoutManager(this@MobileLibraryActivity, when { TvFocus.isTvContextPublic(this@MobileLibraryActivity) -> 7; resources.configuration.screenWidthDp >= 900 -> 5; resources.configuration.screenWidthDp >= 700 -> 4; resources.configuration.screenWidthDp >= 520 -> 3; resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE -> 3; else -> 2 })
            adapter = this@MobileLibraryActivity.adapter
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, MobileUi.dp(this@MobileLibraryActivity, 8), 0, MobileUi.dp(this@MobileLibraryActivity, 20))
            clipToPadding = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val manager = recyclerView.layoutManager as LinearLayoutManager
                    if (manager.findLastVisibleItemPosition() >= this@MobileLibraryActivity.adapter.itemCount - 18) loadMore()
                }
            })
        }
        // The next rows' posters load while the current ones are on screen.
        ImagePrefetch.attach(list, size = {
            val w = list.width / ((list.layoutManager as? GridLayoutManager)?.spanCount ?: 1)
            list.findViewHolderForLayoutPosition((list.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition())
                ?.let { (it as? EntryAdapter.Holder)?.poster }?.let { it.width to it.height }?.takeIf { it.first > 0 } ?: (w to w * 3 / 2)
        }) { adapter.artworkAt(it) }
        root.addView(empty, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 90)))
        skeleton = PlaceholderRows.after(empty, true, (list.layoutManager as GridLayoutManager).spanCount)
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        more = MobileUi.text(this, "Load more", 13f, true).apply {
            gravity = Gravity.CENTER
            setTextColor(MobileUi.ACCENT)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { loadMore() }
        }
        root.addView(more, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 44)))
        bottomNavigation = MobileNavigation.create(this, if (kind == Kind.MOVIE) "Movies" else "Series")
        root.addView(bottomNavigation, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        MobileIme.pinBottomNavigation(this, root, bottomNavigation)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                mainHandler.removeCallbacks(searchTask); mainHandler.postDelayed(searchTask, if (TvFocus.isTv(this@MobileLibraryActivity)) 450L else 350L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

    }


    private fun sortLabel(): String = when (selectedSort) {
        VodSort.NAME_ASC -> "Sort · A–Z"
        VodSort.NAME_DESC -> "Sort · Z–A"
        VodSort.RECENTLY_LOADED -> "Sort · Newest"
        VodSort.EARLIER_LOADED -> "Sort · Oldest"
        VodSort.RATING -> "Sort · Rating"
        VodSort.RELEASE_YEAR -> "Sort · Year"
    }

    private fun sortPreferenceKey(): String = "catalogue_sort_source_${source.id}_${kind.name}_${Integer.toHexString((selectedCategory ?: "all").hashCode())}"

    private fun loadSortForScope(): VodSort {
        val prefs = getSharedPreferences("native_tv_sources", MODE_PRIVATE)
        val legacy = "catalogue_sort_source_${source.id}_${kind.name}"
        return runCatching { VodSort.valueOf(prefs.getString(sortPreferenceKey(), prefs.getString(legacy, VodSort.NAME_ASC.name)) ?: VodSort.NAME_ASC.name) }
            .getOrDefault(VodSort.NAME_ASC)
    }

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
            sortButton.text = when (selectedSort) {
                VodSort.NAME_ASC -> "Sort · A–Z"
                VodSort.NAME_DESC -> "Sort · Z–A"
                VodSort.RECENTLY_LOADED -> "Sort · Newest"
                VodSort.EARLIER_LOADED -> "Sort · Oldest"
        VodSort.RATING -> "Sort · Rating"
        VodSort.RELEASE_YEAR -> "Sort · Year"
            }
            reload()
        }
    }

    private fun loadCategories() {
        lifecycleScope.launch {
            categoryRows = withContext(Dispatchers.IO) { db.categories(source.id, kind).filterNot { HiddenContentStore.isCategoryHidden(this@MobileLibraryActivity, source.id, kind, it.id, it.name) } }
            renderCategoryTabs()
        }
    }

    private fun renderCategoryTabs() {
        if (!::categoryButton.isInitialized) return
        val selected = categoryRows.firstOrNull { it.id == selectedCategory }
        val label = when (selectedCategory) {
            "__recent__" -> "Recently played"
            else -> selected?.name ?: "All"
        }
        categoryButton.text = "Category · $label  ▾"
        categoryButton.contentDescription = "Category filter: $label. Select to change."
    }

    private fun showCategoryMenu() {
        val options = mutableListOf("" to "All", "__recent__" to "Recently played")
        categoryRows.forEach { options += it.id to it.name }
        options += "__clear_history__" to "Clear all Recently Played"
        var popupWindow: PopupWindow? = null
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(MobileUi.dp(this@MobileLibraryActivity, 8), MobileUi.dp(this@MobileLibraryActivity, 8),
                MobileUi.dp(this@MobileLibraryActivity, 8), MobileUi.dp(this@MobileLibraryActivity, 8))
            background = GradientDrawable().apply {
                setColor(0xF5141920.toInt())
                cornerRadius = MobileUi.dp(this@MobileLibraryActivity, 16).toFloat()
                setStroke(MobileUi.dp(this@MobileLibraryActivity, 1), 0x5526303B)
            }
        }
        val scroll = ScrollView(this).apply { isFillViewport = false; overScrollMode = View.OVER_SCROLL_NEVER }
        val items = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { index, option ->
            val selected = option.first != "__clear_history__" &&
                (if (option.first.isBlank()) selectedCategory == null else selectedCategory == option.first)
            val realCategory = option.first.isNotBlank() && !option.first.startsWith("__")
            val row = TextView(this).apply {
                text = (if (selected) "✓   " else "     ") +
                    (if (realCategory) CategoryActions.label(this@MobileLibraryActivity, source.id, kind, option.first, option.second) else option.second)
                textSize = 14f
                setTextColor(if (selected) MobileUi.ACCENT else MobileUi.TEXT)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(this@MobileLibraryActivity, 12), 0, MobileUi.dp(this@MobileLibraryActivity, 12), 0)
                minHeight = MobileUi.dp(this@MobileLibraryActivity, 46)
                isClickable = true; isFocusable = true
                background = GradientDrawable().apply {
                    setColor(if (selected) 0x33F2B640 else Color.TRANSPARENT)
                    cornerRadius = MobileUi.dp(this@MobileLibraryActivity, 10).toFloat()
                }
                setOnClickListener {
                    popupWindow?.dismiss()
                    when (option.first) {
                        "__clear_history__" -> ContentActions.clearRecentHistory(this@MobileLibraryActivity) { reload() }
                        else -> {
                            val select = {
                                selectedCategory = option.first.takeIf { it.isNotBlank() }
                                selectedSort = loadSortForScope()
                                sortButton.text = sortLabel()
                                renderCategoryTabs()
                                reload()
                            }
                            if (realCategory) CategoryActions.open(this@MobileLibraryActivity, source.id, kind, option.first, select) else select()
                        }
                    }
                }
                // Touch and hold: hide the category or lock it with the parental PIN.
                if (realCategory) setOnLongClickListener {
                    popupWindow?.dismiss()
                    CategoryActions.show(this@MobileLibraryActivity, source.id, kind, option.first, option.second) {
                        if (HiddenContentStore.isCategoryHidden(this@MobileLibraryActivity, source.id, kind, option.first) && selectedCategory == option.first) selectedCategory = null
                        loadCategories(); reload()
                    }
                    true
                }
            }
            items.addView(row, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)))
            if (index != options.lastIndex) items.addView(View(this).apply { setBackgroundColor(0x2226303B) }, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 1)))
        }
        scroll.addView(items)
        content.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        val width = minOf(MobileUi.dp(this, 360), resources.displayMetrics.widthPixels - MobileUi.dp(this, 36))
        val height = minOf(MobileUi.dp(this, 420), options.size * MobileUi.dp(this, 47) + MobileUi.dp(this, 16))
        popupWindow = PopupWindow(content, width, height, true).apply {
            setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT) })
            elevation = MobileUi.dp(this@MobileLibraryActivity, 18).toFloat()
            isOutsideTouchable = true
            showAsDropDown(categoryButton, 0, MobileUi.dp(this@MobileLibraryActivity, 5))
        }
        TvFocus.attachWindow(content)
    }

    private fun reload() {
        revision++
        loadJob?.cancel()
        offset = 0; hasMore = true; loading = false
        adapter.replace(emptyList())
        list.visibility = View.GONE
        empty.visibility = View.VISIBLE
        empty.visibility = View.GONE
        skeleton.show()
        loadJob = lifecycleScope.launch { loadPage(reset = true, myRevision = revision) }
    }

    /** Reads the titles already shown again (the same number), keeping the scroll and the selection. */
    private fun refreshInPlace() {
        val myRevision = revision
        val count = maxOf(pageSize, adapter.itemCount)
        lifecycleScope.launch {
            val rows = runCatching { withContext(Dispatchers.IO) {
                if (query.isNotBlank()) db.mediaFromSources(listOf(source.id), kind, limit = count, offset = 0,
                    sort = selectedSort, query = query, categoryId = selectedCategory)
                else db.media(source.id, kind, selectedCategory, null, limit = count, offset = 0, sort = selectedSort)
            } }.getOrNull() ?: return@launch
            if (myRevision != revision || isFinishing || loading) return@launch
            val visible = HiddenContentStore.visible(this@MobileLibraryActivity, rows)
            if (visible.isEmpty()) { reload(); return@launch }
            replaceKeepingPlace(visible)
            offset = rows.size
            hasMore = rows.size == count
            more.visibility = if (adapter.itemCount > 0 && hasMore) View.VISIBLE else View.GONE
        }
    }

    /** New rows for the list without losing the place: same scroll, same tile selected. */
    private fun replaceKeepingPlace(rows: List<MediaEntry>) {
        val focusedPos = list.focusedChild?.let { list.getChildAdapterPosition(it) } ?: -1
        val lm = list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
        val first = lm?.findFirstVisibleItemPosition() ?: -1
        val top = lm?.findViewByPosition(first)?.top ?: 0
        adapter.replace(rows)
        if (first >= 0 && first < rows.size) lm?.scrollToPositionWithOffset(first, top)
        if (focusedPos >= 0) list.post {
            val pos = focusedPos.coerceAtMost(adapter.itemCount - 1)
            list.findViewHolderForAdapterPosition(pos)?.itemView?.requestFocus()
        }
    }

    private fun loadMore() {
        if (loading || !hasMore || !::source.isInitialized) return
        lifecycleScope.launch { loadPage(reset = false, myRevision = revision) }
    }

    private suspend fun loadPage(reset: Boolean, myRevision: Int) {
        if (loading || (!reset && !hasMore)) return
        loading = true
        try {
            var rows = withContext(Dispatchers.IO) {
                if (selectedCategory == "__recent__") {
                    WatchHistory.list(this@MobileLibraryActivity)
                        .filter { it.sourceId == source.id && it.kind == kind.name }
                        .let { WatchHistory.latestPerTitle(it) }
                        .mapNotNull { WatchHistory.resolveTitle(db, it) }
                        .distinctBy { it.uid }
                        .filter { query.isBlank() || query.split(Regex("\\s+")).all { term -> it.name.contains(term, true) } }
                        .drop(offset).take(pageSize)
                } else if (query.isNotBlank()) db.mediaFromSources(
                    listOf(source.id), kind, limit = pageSize, offset = offset,
                    sort = selectedSort, query = query, categoryId = selectedCategory
                ) else db.media(source.id, kind, selectedCategory, null,
                    limit = pageSize, offset = offset, sort = selectedSort)
            }
            var remoteHasMore = false
            // Xtream: a category opened before the full catalogue finished (or that
            // was never indexed) is fetched on its own, like TiviMate, then shown.
            if (reset && rows.isEmpty() && query.isBlank() && kind != Kind.LIVE &&
                selectedCategory != null && selectedCategory != "__recent__" &&
                XtreamM3uApiCapability.providerSource(this@MobileLibraryActivity, source) != null) {
                val fetched = withContext(Dispatchers.IO) {
                    runCatching { repository.moreXtream(source, kind, selectedCategory) }.getOrDefault(0)
                }
                if (fetched > 0) rows = withContext(Dispatchers.IO) {
                    db.media(source.id, kind, selectedCategory, null, limit = pageSize, offset = offset, sort = selectedSort)
                }
            }
            // The Home screen also opens this per-source browser. Search must not
            // depend on a previous background catalogue scan: ask Stalker for a
            // bounded set of matching provider pages, persist those matches, then
            // let the same local query/sort pipeline render them. Xtream and M3U
            // have no standard full-catalogue search endpoint and remain local-index based.
            val hasVerifiedXtreamApi = XtreamM3uApiCapability.providerSource(this@MobileLibraryActivity, source) != null
            val runProviderSearch = selectedCategory != "__recent__" && reset && query.replace(" ", "").length >= 2 &&
                (source.type == SourceType.STALKER || hasVerifiedXtreamApi) && kind != Kind.LIVE
            if (selectedCategory != "__recent__" && kind != Kind.LIVE && source.type == SourceType.STALKER && query.isBlank() && rows.size < pageSize) {
                // Stalker catalogue browsing remains progressive and category-scoped.
                val category = selectedCategory   // read once: the selection can change while this loads
                val result = withContext(Dispatchers.IO) {
                    if (category != null) {
                        repository.loadMoreStalkerCategory(source, kind, category,
                            targetCount = offset + pageSize, maxPages = if (reset) 2 else 4)
                    } else {
                        repository.expandStalkerCategories(source, kind, 4)
                    }
                }
                remoteHasMore = result.hasMore
                rows = withContext(Dispatchers.IO) {
                    db.media(source.id, kind, selectedCategory, null,
                        limit = pageSize, offset = offset, sort = selectedSort)
                }
                // Mixed categories can have pages containing only the other
                // media type. Retry a second bounded batch so a blank first page
                // does not strand a user at an empty list.
                if (rows.isEmpty() && remoteHasMore) {
                    val retry = withContext(Dispatchers.IO) {
                        if (category != null) repository.loadMoreStalkerCategory(source, kind,
                            category, targetCount = offset + 1, maxPages = 4)
                        else repository.expandStalkerCategories(source, kind, 4)
                    }
                    remoteHasMore = retry.hasMore
                    rows = withContext(Dispatchers.IO) {
                        db.media(source.id, kind, selectedCategory, null,
                            limit = pageSize, offset = offset, sort = selectedSort)
                    }
                }
            }
            if (myRevision != revision || isFinishing) return
            val rawPageSize = rows.size
            rows = HiddenContentStore.visible(this@MobileLibraryActivity, rows)
            if (reset) adapter.replace(rows) else adapter.append(rows)
            // TV: the screen opens on its first title, not on the search box.
            if (adapter.itemCount > 0) TvFocus.focusFirstItemOnce(list)
            offset += rawPageSize
            hasMore = rawPageSize == pageSize || remoteHasMore
            if (rows.isEmpty() && rawPageSize == pageSize) list.post { loadMore() }
            list.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
            skeleton.hide()
            empty.visibility = if (adapter.itemCount > 0) View.GONE else View.VISIBLE
            empty.text = when {
                query.isNotBlank() && adapter.itemCount > 0 -> "${adapter.itemCount} matching titles"
                query.isNotBlank() -> "No matching titles in this source's indexed catalogue."
                else -> "Nothing here yet."
            }
            empty.isClickable = query.isNotBlank() && hasMore
            empty.setOnClickListener { if (query.isNotBlank() && hasMore) loadMore() }
            more.visibility = if (adapter.itemCount > 0 && hasMore) View.VISIBLE else View.GONE
            more.text = if (query.isNotBlank()) "Load more results" else "Load more titles"
            if (runProviderSearch) {
                if (adapter.itemCount == 0) {
                    empty.text = "Searching this provider while checking the indexed catalogue…"
                    empty.visibility = View.VISIBLE
                }
                withContext(Dispatchers.IO) {
                    try {
                        if (source.type == SourceType.STALKER) repository.searchStalkerVod(source, kind, query, maxPages = if (query.length < 4) 6 else 250)
                        else {
                            val apiSource = XtreamM3uApiCapability.providerSource(this@MobileLibraryActivity, source)
                            if (apiSource != null && repository.xtreamNeedsProviderSearch(source, kind)) {
                                val found = XtreamProvider(apiSource).searchItems(kind, query)
                                if (found.isNotEmpty()) db.putMedia(found)
                            }
                        }
                    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                      catch (_: Exception) { /* The local indexed results remain visible. */ }
                }
                if (myRevision != revision || isFinishing) return
                // As many as are already shown (more if the viewer scrolled further), and in
                // place: the provider's answer must not throw the list back to the top.
                val wanted = maxOf(pageSize, adapter.itemCount)
                val refreshed = withContext(Dispatchers.IO) {
                    db.mediaFromSources(listOf(source.id), kind, limit = wanted, offset = 0,
                        sort = selectedSort, query = query, categoryId = selectedCategory)
                }
                val visible = HiddenContentStore.visible(this@MobileLibraryActivity, refreshed)
                replaceKeepingPlace(visible)
                offset = refreshed.size
                hasMore = refreshed.size == wanted
                list.visibility = if (adapter.itemCount > 0) View.VISIBLE else View.GONE
                skeleton.hide()
                empty.visibility = if (adapter.itemCount > 0) View.GONE else View.VISIBLE
                empty.text = if (adapter.itemCount > 0) "${adapter.itemCount} matching titles" else "No matches in indexed or supported provider search results."
                more.visibility = if (adapter.itemCount > 0 && hasMore) View.VISIBLE else View.GONE
            }
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            empty.visibility = View.VISIBLE
            skeleton.hide()
            empty.text = "Could not load this section. Select to retry."
            empty.isClickable = true
            empty.setOnClickListener { reload() }
            more.visibility = View.GONE
        } finally { loading = false }
    }

    private fun open(item: MediaEntry) {
        when {
            item.kind == Kind.MOVIE -> startActivity(Intent(this, MobileVodDetailsActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("kind", item.kind.name))
            item.kind == Kind.SERIES && item.parentId.isBlank() -> startActivity(Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("categoryId", item.categoryId).putExtra("title", item.name))
            else -> startActivity(Intent(this, MobilePlayerActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("kind", item.kind.name))
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        loadJob?.cancel()
        super.onDestroy()
    }

    private inner class EntryAdapter(private val click: (MediaEntry) -> Unit) : RecyclerView.Adapter<EntryAdapter.Holder>() {
        private val rows = ArrayList<MediaEntry>()
        private val favoriteIds = db.favoriteIds(source.id, kind).toMutableSet()
        inner class Holder(val root: LinearLayout, val poster: ImageView, val title: TextView, val sub: TextView, val favorite: TextView) : RecyclerView.ViewHolder(root)
        fun artworkAt(position: Int): String? = rows.getOrNull(position)?.let { item ->
            item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileLibraryActivity, item).takeIf { it.isNotBlank() }
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = LinearLayout(this@MobileLibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                background = MobileUi.card(this@MobileLibraryActivity, 16)
                clipToOutline = true
                isClickable = true; isFocusable = true
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(MobileUi.dp(this@MobileLibraryActivity, 4), MobileUi.dp(this@MobileLibraryActivity, 4), MobileUi.dp(this@MobileLibraryActivity, 4), MobileUi.dp(this@MobileLibraryActivity, 10))
                }
            }
            val posterFrame = FrameLayout(this@MobileLibraryActivity).apply {
                clipToOutline = true
                background = MobileUi.card(this@MobileLibraryActivity, 14)
            }
            val poster = ImageView(this@MobileLibraryActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(MobileUi.PANEL_ALT)
                contentDescription = "Title artwork"
            }
            val posterHeight = MobileUi.dp(this@MobileLibraryActivity, ((resources.configuration.screenWidthDp / (when { TvFocus.isTvContextPublic(this@MobileLibraryActivity) -> 7; resources.configuration.screenWidthDp >= 900 -> 5; resources.configuration.screenWidthDp >= 700 -> 4; resources.configuration.screenWidthDp >= 520 || resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE -> 3; else -> 2 }) - 12).coerceAtLeast(90) * 1.42f).toInt())
            posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
            val favorite = TextView(this@MobileLibraryActivity).apply {
                text = "♡"
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()); setStroke(MobileUi.dp(this@MobileLibraryActivity, 1), 0x88707B85.toInt()) }
                elevation = MobileUi.dp(this@MobileLibraryActivity, 5).toFloat()
                isClickable = true; isFocusable = !TvFocus.isTvContextPublic(context)
            }
            posterFrame.addView(favorite, FrameLayout.LayoutParams(MobileUi.dp(this@MobileLibraryActivity, 34), MobileUi.dp(this@MobileLibraryActivity, 34), Gravity.TOP or Gravity.END).apply {
                topMargin = MobileUi.dp(this@MobileLibraryActivity, 8); marginEnd = MobileUi.dp(this@MobileLibraryActivity, 8)
            })
            card.addView(posterFrame, LinearLayout.LayoutParams(-1, posterHeight))
            val info = LinearLayout(this@MobileLibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(MobileUi.dp(this@MobileLibraryActivity, 10), MobileUi.dp(this@MobileLibraryActivity, 9), MobileUi.dp(this@MobileLibraryActivity, 9), MobileUi.dp(this@MobileLibraryActivity, 10))
            }
            val titleRow = LinearLayout(this@MobileLibraryActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val title = MobileUi.text(this@MobileLibraryActivity, "", 14.5f, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
            titleRow.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            val sub = MobileUi.text(this@MobileLibraryActivity, "", 10.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            info.addView(titleRow)
            info.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileLibraryActivity, 3) })
            card.addView(info)
            return Holder(card, poster, title, sub, favorite)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
            holder.title.text = item.name
            holder.sub.text = item.categoryName + if (item.subtitle.isNotBlank()) " · ${item.subtitle}" else ""
            val posterUrl = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileLibraryActivity, item).takeIf { it.isNotBlank() }
            holder.poster.dispose()   // never keep a recycled card's old poster
            holder.poster.setImageDrawable(null)
            if (posterUrl != null) holder.poster.load(posterUrl) {
                crossfade(if (TvFocus.isTvContextPublic(this@MobileLibraryActivity)) 0 else 150)
                placeholder(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
                error(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
            } else {
                holder.poster.setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                    colors = intArrayOf(MobileUi.PANEL_ALT, MobileUi.PANEL)
                    orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
                })
            }
            val isFavorite = item.uid in favoriteIds
            holder.favorite.text = if (isFavorite) "♥\uFE0E" else "♡"
            TvFocus.favouriteBadge(holder.favorite, isFavorite)
            holder.favorite.setTextColor(if (isFavorite) MobileUi.ACCENT else Color.WHITE)
            holder.favorite.contentDescription = if (isFavorite) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites"
            holder.favorite.setOnLongClickListener {
                ContentActions.show(this@MobileLibraryActivity, item) { reload() }
                true
            }
            holder.favorite.setOnClickListener {
                val added = db.toggleFavorite(item)
                if (added) favoriteIds.add(item.uid) else favoriteIds.remove(item.uid)
                holder.favorite.text = if (added) "♥\uFE0E" else "♡"
                holder.favorite.setTextColor(if (added) MobileUi.ACCENT else Color.WHITE)
                Toast.makeText(this@MobileLibraryActivity, if (added) "Added to favourites" else "Removed from favourites", Toast.LENGTH_SHORT).show()
            }
            holder.root.contentDescription = item.name
            holder.root.setOnClickListener { click(item) }
            holder.root.setOnLongClickListener {
                ContentActions.show(this@MobileLibraryActivity, item, includeRecentRemoval = selectedCategory == "__recent__") { reload() }
                true
            }
        }
        override fun getItemCount(): Int = rows.size
        fun replace(items: List<MediaEntry>) { rows.clear(); rows.addAll(items); notifyDataSetChanged() }
        fun append(items: List<MediaEntry>) { if (items.isEmpty()) return; val start = rows.size; rows.addAll(items); notifyItemRangeInserted(start, items.size) }
    }

}
