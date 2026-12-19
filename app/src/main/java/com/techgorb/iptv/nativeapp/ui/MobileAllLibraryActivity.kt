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
import coil.load
import com.techgorb.iptv.nativeapp.data.*

/** Unified, local-first catalogue across every configured source. Source identity remains attached to each title. */
class MobileAllLibraryActivity : AppCompatActivity() {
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
    private val handler = Handler(Looper.getMainLooper())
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
                reload()
            }
            handler.postDelayed(this, 5_000L)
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
        handler.removeCallbacks(revisionPoll)
        // Reconcile immediately on return from Manage Sources; do not leave a
        // disabled provider visible for another polling interval.
        revisionPoll.run()
    }

    override fun onPause() {
        handler.removeCallbacks(revisionPoll)
        super.onPause()
    }

    private fun buildUi() {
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
                    val lm = recyclerView.layoutManager as GridLayoutManager
                    if (lm.findLastVisibleItemPosition() >= this@MobileAllLibraryActivity.adapter.itemCount - 16) loadMore()
                }
            })
        }
        root.addView(empty, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 76)))
        skeleton = PlaceholderRows.after(empty, true, spanCount())
        list.clipToPadding = false
        list.setPadding(0, 0, 0, MobileUi.dp(this, 62))
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        val shell = android.widget.FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        shell.addView(root, android.widget.FrameLayout.LayoutParams(-1, -1))
        bottomNavigation = MobileNavigation.create(this, if (kind == Kind.MOVIE) "Movies" else "Series")
        shell.addView(bottomNavigation, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        setContentView(shell)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                handler.removeCallbacks(debounce)
                handler.postDelayed(debounce, if (TvFocus.isTv(this@MobileAllLibraryActivity)) 450L else 220L)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderSourceTabs()
        loadCategoriesForSelectedSource()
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
        categoryButton.contentDescription = "Category filter: $label. Tap to change."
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
                        wanted = SmartSearch.titles(this@MobileAllLibraryActivity, plan).map { Triple(kind, it.title, it.year) }
                        label = "✦ " + plan.describe()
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
                if (reset) adapter.replace(page) else adapter.append(page)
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
                    providerCanLoadMore -> "More provider categories are available. Tap here to continue loading."
                    searchTerm.isBlank() -> "No ${kind.name.lowercase()} yet. Refresh the source."
                    stalkerSources.isNotEmpty() -> "No matches. Try a shorter title."
                    else -> "No matches. Try a shorter title."
                }
                empty.setOnClickListener(if (adapter.itemCount == 0 && providerCanLoadMore) View.OnClickListener { loadMore() } else null)
                if (stalkerSources.isNotEmpty() && searchTerm.isBlank()) loadCategoriesForSelectedSource()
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
                    val refreshed = withContext(Dispatchers.IO) {
                        db.mediaFromSources(ids, kind, limit = 80, offset = 0,
                            sort = selectedSort, query = searchTerm, prefixOnly = false, categoryId = selectedCategoryId)
                    }
                    val visible = HiddenContentStore.visible(this@MobileAllLibraryActivity, refreshed)
                    if (token == generation && !isFinishing) {
                        adapter.replace(visible)
                        offset = refreshed.size
                        hasMore = refreshed.size == 80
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
                    empty.text = "Could not load the library. Tap to retry."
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

    override fun onDestroy() { handler.removeCallbacksAndMessages(null); loadJob?.cancel(); super.onDestroy() }

    private inner class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        private val rows = ArrayList<MediaEntry>()
        private val seenIds = mutableSetOf<String>()
        private val favoriteIds = mutableMapOf<Long, MutableSet<String>>()
        private fun favoritesFor(sourceId: Long): MutableSet<String> = favoriteIds.getOrPut(sourceId) { db.favoriteIds(sourceId, kind).toMutableSet() }
        inner class Holder(val card: LinearLayout, val poster: ImageView, val title: TextView, val source: TextView, val favorite: TextView) : RecyclerView.ViewHolder(card)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val card = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.VERTICAL; background = MobileUi.card(this@MobileAllLibraryActivity, 14); clipToOutline = true; isClickable = true; isFocusable = true; layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 4), MobileUi.dp(this@MobileAllLibraryActivity, 8)) } }
            val posterFrame = FrameLayout(this@MobileAllLibraryActivity).apply { clipToOutline = true; background = MobileUi.card(this@MobileAllLibraryActivity, 14) }
            val poster = ImageView(this@MobileAllLibraryActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT); contentDescription = "Title artwork" }
            val favorite = TextView(this@MobileAllLibraryActivity).apply {
                text = "♡"; textSize = 19f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC11151A.toInt()); setStroke(MobileUi.dp(this@MobileAllLibraryActivity, 1), 0x88707B85.toInt()) }
                elevation = MobileUi.dp(this@MobileAllLibraryActivity, 5).toFloat(); isClickable = true; isFocusable = !TvFocus.isTvContextPublic(context)
            }
            posterFrame.addView(poster, FrameLayout.LayoutParams(-1, -1))
            posterFrame.addView(favorite, FrameLayout.LayoutParams(MobileUi.dp(this@MobileAllLibraryActivity, 34), MobileUi.dp(this@MobileAllLibraryActivity, 34), Gravity.TOP or Gravity.END).apply {
                topMargin = MobileUi.dp(this@MobileAllLibraryActivity, 8); marginEnd = MobileUi.dp(this@MobileAllLibraryActivity, 8)
            })
            card.addView(posterFrame, LinearLayout.LayoutParams(-1, MobileUi.dp(this@MobileAllLibraryActivity, ((resources.configuration.screenWidthDp / spanCount() - 12).coerceAtLeast(90) * 1.42f).toInt())))
            val details = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(MobileUi.dp(this@MobileAllLibraryActivity, 8), MobileUi.dp(this@MobileAllLibraryActivity, 6), MobileUi.dp(this@MobileAllLibraryActivity, 6), MobileUi.dp(this@MobileAllLibraryActivity, 6)) }
            val texts = LinearLayout(this@MobileAllLibraryActivity).apply { orientation = LinearLayout.VERTICAL }
            val title = MobileUi.text(this@MobileAllLibraryActivity, "", 13f, true).apply { maxLines = 2 }
            val source = MobileUi.text(this@MobileAllLibraryActivity, "", 10.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 }
            texts.addView(title); texts.addView(source)
            details.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            card.addView(details)
            return Holder(card, poster, title, source, favorite)
        }
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val item = rows[position]
            holder.title.text = item.name
            holder.source.text = db.source(item.sourceId)?.name ?: "Connected source"
            val posterUrl = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@MobileAllLibraryActivity, item).takeIf { it.isNotBlank() }
            if (posterUrl != null) holder.poster.load(posterUrl) { crossfade(true); placeholder(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT)); error(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT)) }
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
            holder.card.setOnLongClickListener {
                ContentActions.show(this@MobileAllLibraryActivity, item, includeRecentRemoval = selectedCategoryId == "__recent__") { reload() }
                true
            }
        }
        override fun getItemCount() = rows.size
        private fun key(item: MediaEntry) = "${item.sourceId}:${item.kind}:${item.uid}"
        fun replace(items: List<MediaEntry>) {
            rows.clear(); seenIds.clear(); favoriteIds.clear()
            smartHits.forEach { if (seenIds.add(key(it))) rows.add(it) }
            items.forEach { if (seenIds.add(key(it))) rows.add(it) }
            notifyDataSetChanged()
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
