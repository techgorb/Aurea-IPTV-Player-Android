package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.os.Bundle
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import org.json.JSONObject
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone-first series browser with an immediately navigable virtual catalogue.
 * Stalker page 1 supplies the provider total and first real episodes immediately.
 * Every logical row is displayed at once while the remaining provider pages are
 * warmed concurrently in the background. Reserved request lanes and priority
 * promotion keep a held scroll or direct selection responsive during warm-up.
 */
/** TV: height of the sideways episode row (picture, title and one line). */
private const val EPISODE_ROW_DP = 236

/** Season ids made here from the episodes' own season numbers (Xtream / M3U). */
private const val LOCAL_SEASON = "__xs_"

class MobileSeriesActivity : AppCompatActivity() {
    private lateinit var db:CatalogDatabase
    private lateinit var repository:CatalogRepository
    private lateinit var source:Source
    private lateinit var series:MediaEntry
    private lateinit var seasonButton:TextView
    private lateinit var seriesBackdrop: android.widget.ImageView
    private var tmdbCompact = true
    private var episodeListFrame: FrameLayout? = null
    private var tmdbBelow: LinearLayout? = null
    private var seasonPopup:PopupWindow?=null
    private lateinit var list:RecyclerView
    private lateinit var adapter:EpisodeAdapter
    private lateinit var status:TextView
    private lateinit var retryButton:TextView
    private lateinit var sortButton:TextView
    private var jumpTopButton:TextView? = null
    private var jumpBottomButton:TextView? = null
    private lateinit var tmdbSection:LinearLayout

    private var newestFirst=false
    private var providerNewestFirst=true
    private var virtualStalkerList=false
    private var providerTotal=0
    private var providerPageSize=0
    private var providerModule=""
    private var seasons:List<StalkerSeason> = emptyList()
    private var selectedSeason:StalkerSeason? = null
    private var episodeJob:Job? = null
    private val pageJobs=mutableMapOf<Int,Job>()
    private val pendingPages=mutableListOf<Int>()
    private val pendingPageSet=mutableSetOf<Int>()
    private val priorityPages=mutableSetOf<Int>()
    private val loadedPages=mutableMapOf<Int,StalkerProvider.EpisodePageBatch>()
    private val pageSignatures=mutableMapOf<Int,String>()
    private val pageRetryCounts=mutableMapOf<Int,Int>()
    private val providerEntries=mutableMapOf<Int,MediaEntry>() // keyed by provider's absolute row index
    private var episodePageStopAt=Int.MAX_VALUE
    private var episodeTailReached=false
    // Keep episode metadata filling quickly while leaving a reserved lane for
    // the page the user is currently scrolling to or selecting.
    private val maxConcurrentEpisodePages=8
    private val maxBackgroundEpisodePages=6
    private var pendingPlayPosition:Int?=null
    private var generation=0

    // TMDB episode names / summaries / stills for providers that only send "Episode 1".
    // Never holds up the list: fetched in the background, shown when (and if) it arrives.
    // uid → (TMDB name to show, summary to show); prepared in the background, read while scrolling.
    private val episodeText=HashMap<String,Pair<String,String>>()
    private val episodeStill=HashMap<String,String>()
    private var episodeInfoJob:Job?=null
    private val tmdbEpisodesOn by lazy { TmdbEpisodes.available(this) }
    private var episodeSummary:TextView?=null
    private var summaryUid:String?=null
    private val episodeInfoRequest=Runnable { loadEpisodeInfo() }

    /** TV: jumps the episode row to [position] and selects that card once it is drawn. */
    private fun focusEpisodeAt(position: Int) {
        val lm = list.layoutManager as? LinearLayoutManager ?: return
        lm.scrollToPositionWithOffset(position, 0)
        fun select(tries: Int) {
            val view = list.findViewHolderForAdapterPosition(position)?.itemView
            if (view != null && view.isAttachedToWindow) view.requestFocus()
            else if (tries > 0) list.postOnAnimation { select(tries - 1) }
        }
        list.postOnAnimation { select(8) }
    }

    private fun requestEpisodeInfo() {
        if (!tmdbEpisodesOn || offlineOnly || !::list.isInitialized) return
        list.removeCallbacks(episodeInfoRequest)
        // Waits for the episode pages to settle, so it doesn't compete with them.
        list.postDelayed(episodeInfoRequest, 1500)
    }

    private fun loadEpisodeInfo() {
        val entries=if(virtualStalkerList)providerEntries.values.toList() else fullEpisodes
        if (entries.isEmpty()) return
        val requestGeneration=generation
        val count=if(virtualStalkerList)providerTotal else fullEpisodes.size
        val hint=selectedSeason?.number?.takeIf { it in 1..999 } ?: if (seasons.size <= 1) 1 else null
        val show=series
        episodeInfoJob?.cancel()
        episodeInfoJob=lifecycleScope.launch {
            val prepared=withContext(Dispatchers.IO) {
                val found=runCatching { TmdbEpisodes.match(this@MobileSeriesActivity, show, hint, count, entries) }.getOrDefault(emptyMap())
                entries.mapNotNull { e ->
                    val info=found[e.uid] ?: return@mapNotNull null
                    val name=info.name.takeIf { it.isNotBlank() && TmdbEpisodes.isGenericName(e.name, show.name) }.orEmpty()
                    val own=ownDescription.getOrPut(e.uid) { runCatching { VodMetadata.parse(e.stalkerMeta).description.trim() }.getOrDefault("") }
                    Triple(e.uid, name to own.ifBlank { info.overview }, info.still)
                }
            }
            if (requestGeneration!=generation || isFinishing || isDestroyed) return@launch
            val added=prepared.filter { (uid,text,_) -> episodeText[uid]!=text }
            if (added.isEmpty()) return@launch
            added.forEach { (uid,text,still) -> episodeText[uid]=text; if (still.isNotBlank()) episodeStill[uid]=still }
            // Same items, new text: rows keep their size and place (room was kept for these lines).
            runCatching {
                if (list.isComputingLayout) list.post { adapter.notifyItemRangeChanged(0, adapter.itemCount) }
                else adapter.notifyItemRangeChanged(0, adapter.itemCount)
                summaryUid?.let { uid -> entries.firstOrNull { it.uid==uid }?.let { showEpisodeSummary(it) } }
            }
        }
    }

    private val ownDescription=java.util.concurrent.ConcurrentHashMap<String,String>()
    private fun episodeNameFor(item:MediaEntry):String = episodeText[item.uid]?.first.orEmpty()
    private fun episodeOverviewFor(item:MediaEntry):String = episodeText[item.uid]?.second.orEmpty()

    /** TV: the selected card's summary, under the row (blank when there's none). */
    private var episodeArea: LinearLayout? = null
    private fun showEpisodeSummary(item:MediaEntry?) {
        val view=episodeSummary ?: return
        summaryUid=item?.uid
        if (item == null) { view.text = ""; return }
        // Name (TMDB's where the provider only numbers it) in bold, then the summary: TMDB's,
        // else the provider's own.
        val name = episodeNameFor(item).ifBlank { item.name }
        val about = episodeOverviewFor(item).ifBlank {
            ownDescription.getOrPut(item.uid) { runCatching { VodMetadata.parse(item.stalkerMeta).description.trim() }.getOrDefault("") }
        }
        view.text = android.text.SpannableStringBuilder().apply {
            append(name, android.text.style.StyleSpan(android.graphics.Typeface.BOLD), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (about.isNotBlank()) append("\n").append(about)
        }
        // The name, summary and row stay on screen together.
        episodeArea?.let { a -> a.post { a.requestRectangleOnScreen(android.graphics.Rect(0, 0, a.width, a.height), false) } }
    }
    private var fullEpisodes:List<MediaEntry> = emptyList()
    /** Xtream / M3U: the whole episode list, split into seasons here (the provider sends it in one go). */
    private var localAllEpisodes:List<MediaEntry> = emptyList()
    private var localSeasonsChosen=false
    private val offlineOnly by lazy { intent.getBooleanExtra("offlineOnly", false) }
    private val offlineGroupKey by lazy { intent.getStringExtra("offlineGroupKey").orEmpty() }

    private fun sortPreferenceKey()="${source.id}_${series.uid}"

    // ✓ watched marks and resume progress for episode rows (refreshed when returning from the player).
    private var watchedKeys: Set<String> = emptySet()
    private var resumeByUid: Map<String, WatchHistory.Entry> = emptyMap()
    private fun refreshWatchState() {
        if (!::source.isInitialized) return
        watchedKeys = WatchedMarks.all(this)
        resumeByUid = WatchHistory.list(this).filter { it.sourceId == source.id && it.kind == Kind.SERIES.name }.associateBy { it.id }
        if (::adapter.isInitialized) adapter.refreshAll()
        updatePlayButton()
    }

    // ---- Play / Resume, like a streaming app: the one button that does what you most likely want ----
    private var playButton: TextView? = null
    private var playTarget: MediaEntry? = null
    private var playJob: kotlinx.coroutines.Job? = null

    /** "Resume S2 · Ep 5" while an episode is part-watched, "Play next episode" after it finished, else "Play". */
    private fun updatePlayButton() {
        val button = playButton ?: return
        if (!::source.isInitialized || !::series.isInitialized) return
        playJob?.cancel()
        val src = source
        val show = series
        val firstLoaded = fullEpisodes.firstOrNull()
        playJob = lifecycleScope.launch {
            val (target, label) = withContext(Dispatchers.IO) {
                runCatching {
                    val last = resumeByUid.values.filter { it.parentId.isNotBlank() && (it.parentId == show.id || it.parentId == show.uid) }
                        .maxByOrNull { it.watchedAt }
                    val episode = last?.let { db.mediaById(src.id, Kind.SERIES, it.id) }
                    when {
                        last != null && episode != null && (last.duration <= 0L || last.position < last.duration * 92 / 100) ->
                            episode to "▶  Resume" + code(episode)
                        last != null && episode != null ->
                            (AutoNextEpisodeResolver.findNext(db, src, episode)?.let { it to "▶  Next episode" + code(it) }
                                ?: (episode to "▶  Watch again" + code(episode)))
                        firstLoaded != null -> firstLoaded to "▶  Play" + code(firstLoaded)
                        else -> null to "▶  Play"
                    }
                }.getOrDefault(firstLoaded to "▶  Play")
            }
            if (isFinishing || isDestroyed) return@launch
            playTarget = target
            button.text = label
        }
    }

    /** "  ·  S02 E01" for the button: the episode's number only (its provider name repeats
     *  the series title, e.g. "S02 E01 | TVF Pitchers Episode 01"). Empty when unknown. */
    private fun code(e: MediaEntry): String {
        val season = SeasonEpisodeOrder.episodeSeasonNumber(e.name, e.subtitle, e.stalkerMeta, e.categoryId).takeIf { it in 1..999 }
        val episode = SeasonEpisodeOrder.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).takeIf { it in 1..9999 }
        return when {
            episode == null -> ""
            season == null -> "  ·  E%02d".format(episode)
            else -> "  ·  S%02d E%02d".format(season, episode)
        }
    }

    private fun playFromButton() {
        val target = playTarget ?: fullEpisodes.firstOrNull()
        if (target == null) { Toast.makeText(this, "Episodes are still loading…", Toast.LENGTH_SHORT).show(); return }
        play(target)
    }

    override fun onResume() {
        super.onResume()
        refreshWatchState()
        if (!offlineOnly && ::source.isInitialized && !SourceSelection.isEnabled(this, source.id)) {
            Toast.makeText(this, "This source was disabled. Online episodes are hidden; use Offline Content for downloaded episodes.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        db=CatalogDatabase(this)
        repository=CatalogRepository(db)
        val requestedSourceId = intent.getLongExtra("sourceId",-1L)
        val requestedItemId = intent.getStringExtra("itemId").orEmpty()
        val offlineFallback = if (intent.getBooleanExtra("offlineOnly", false)) {
            OfflineContentStore.records(this).firstOrNull { record ->
                record.kind == Kind.SERIES && OfflineContentStore.seriesGroupKey(
                    record.sourceId, record.parentSeriesKey, record.parentSeriesTitle
                ) == intent.getStringExtra("offlineGroupKey").orEmpty()
            }
        } else null
        source=db.source(requestedSourceId) ?: offlineFallback?.let {
            Source(id = it.sourceId, name = it.sourceName.ifBlank { "Offline library" }, type = SourceType.M3U, server = "")
        } ?: run {finish();return}
        val itemId=requestedItemId
        series=db.mediaById(source.id,Kind.SERIES,itemId) ?: MediaEntry(source.id,itemId,Kind.SERIES,
            intent.getStringExtra("categoryId").orEmpty(),"Series",intent.getStringExtra("title").orEmpty())
        // Opened: anything listed as new on Home has now been seen.
        com.techgorb.iptv.nativeapp.data.FollowedSeries.acknowledge(this, source.id, series.uid)
        val prefs=getSharedPreferences("episode_sort",MODE_PRIVATE)
        newestFirst=prefs.getBoolean(sortPreferenceKey(),source.type==SourceType.STALKER)
        buildScreen()
        loadTmdbMetadata()
        loadSeasons()
    }

    private fun buildScreen() {
        val tv = TvFocus.isTv(this)
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // TV: one column like the movie page (title and buttons, then the episodes as a row of
        // pictures, then cast and "More like this"). Phones in landscape keep two columns.
        val sideBySide = landscape && !tv
        val root=MobileUi.vertical(this,16).apply {
            setPadding(paddingLeft,paddingTop,paddingRight,0)
            if (sideBySide) orientation = LinearLayout.HORIZONTAL
        }
        // Header (title, backdrop, TMDB) and the episode area. In landscape they sit side
        // by side; in portrait the header stays compact so the episode list keeps its space.
        val headerBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val episodeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tmdbCompact = !sideBySide
        val top=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        top.addView(MobileUi.button(this,"‹  Back"){finish()},LinearLayout.LayoutParams(-2,MobileUi.dp(this,44)))
        top.addView(MobileUi.text(this,"Series",20f,true),LinearLayout.LayoutParams(0,-2,1f).apply {
            leftMargin=MobileUi.dp(this@MobileSeriesActivity,12)
        })
        // TV: Back is on the remote; the page starts with the title over the backdrop.
        if (!tv) headerBox.addView(top)
        seriesBackdrop = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            background = MobileUi.card(this@MobileSeriesActivity, 14); clipToOutline = true
            visibility = View.GONE
        }
        if (!tv) headerBox.addView(seriesBackdrop, LinearLayout.LayoutParams(-1, MobileUi.dp(this, if (landscape) 150 else 130)).apply {
            topMargin = MobileUi.dp(this@MobileSeriesActivity, 10)
        })
        series.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { art ->
            seriesBackdrop.visibility = View.VISIBLE; seriesBackdrop.load(art) { crossfade(true) }
        }
        headerBox.addView(MobileUi.label(this,source.name),LinearLayout.LayoutParams(-1,-2).apply {
            topMargin=MobileUi.dp(this@MobileSeriesActivity,14)
        })
        headerBox.addView(MobileUi.text(this,series.name,if (tv) TvType.TITLE else if (landscape) 20f else 22f,true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
        tmdbSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tmdbSection.addView(MobileUi.text(this, "TMDB DETAILS", 10f, true).apply { setTextColor(MobileUi.ACCENT) })
        tmdbSection.addView(MobileUi.text(this, if (TmdbSettings.enabled(this) && TmdbSettings.apiKey(this).isNotBlank()) "Loading series information…" else "Enable TMDB and add an API key in Settings for optional metadata.", 11.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 5) })
        headerBox.addView(tmdbSection, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 8) })
        seasonButton=MobileUi.button(this,"Season · Loading…  ▾") { showSeasonMenu() }.apply {
            gravity=Gravity.CENTER_VERTICAL
            textAlignment=View.TEXT_ALIGNMENT_VIEW_START
            setPadding(MobileUi.dp(this@MobileSeriesActivity,14),0,MobileUi.dp(this@MobileSeriesActivity,14),0)
            background=MobileUi.card(this@MobileSeriesActivity,12)
        }
        episodeBox.addView(seasonButton,LinearLayout.LayoutParams(if (tv) -2 else -1,MobileUi.dp(this,46)).apply {
            topMargin=MobileUi.dp(this@MobileSeriesActivity,10)
        })
        if (!offlineOnly && tv) {
            // TV: one row of pill buttons instead of a 2 × 2 grid.
            val pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            fun pill(label: String, onClick: () -> Unit) = MobileUi.button(this, label) { onClick() }.apply {
                textSize = 12.5f
                setPadding(MobileUi.dp(this@MobileSeriesActivity, 14), 0, MobileUi.dp(this@MobileSeriesActivity, 14), 0)
                background = GradientDrawable().apply { setColor(0x2EFFFFFF); cornerRadius = MobileUi.dp(this@MobileSeriesActivity, 20).toFloat() }
            }
            val pillLp = { LinearLayout.LayoutParams(-2, MobileUi.dp(this, 40)).apply { marginEnd = MobileUi.dp(this@MobileSeriesActivity, 8) } }
            lateinit var laterPill: TextView
            laterPill = pill(if (WatchLater.contains(this, series)) "✓  Watch later" else "+  Watch later") {
                laterPill.text = if (WatchLater.toggle(this, series)) "✓  Watch later" else "+  Watch later"
            }
            watchedButton = pill(watchedLabel()) { toggleSeriesWatched() }
            followButton = pill(followLabel()) { toggleFollow() }
            playButton = pill("▶  Play") { playFromButton() }.apply {
                setTextColor(Color.BLACK); setTypeface(typeface, android.graphics.Typeface.BOLD)
                background = GradientDrawable().apply { setColor(0xFFF4F0DF.toInt()); cornerRadius = MobileUi.dp(this@MobileSeriesActivity, 20).toFloat() }
                setTag(com.techgorb.iptv.nativeapp.R.id.tv_initial_focus, true)   // the remote starts here
            }
            pills.addView(playButton, pillLp())
            pills.addView(laterPill, pillLp())
            pills.addView(watchedButton, pillLp())
            pills.addView(followButton, pillLp())
            pills.addView(pill("↓  Download season…") { chooseSeasonDownload() }, pillLp())
            // Same as the movie page: one large Play, small round icons named under the row.
            val caption = TvDetailsLayout.caption(this)
            for (i in 0 until pills.childCount) {
                val v = pills.getChildAt(i) as? TextView ?: continue
                if (v === playButton) TvDetailsLayout.play(v) else TvDetailsLayout.icon(v, caption)
            }
            val at = headerBox.indexOfChild(tmdbSection).takeIf { it >= 0 } ?: headerBox.childCount
            headerBox.addView(pills, at, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 18) })
            headerBox.addView(caption, at + 1)
            // The title block sits low on the first screen, over the backdrop.
            headerBox.setPadding(MobileUi.dp(this, 32), (resources.displayMetrics.heightPixels * 0.1f).toInt(), 0, 0)
            episodeBox.setPadding(MobileUi.dp(this, 32), MobileUi.dp(this, 8), 0, 0)
        }
        if (!offlineOnly && !tv) {
            playButton = MobileUi.primaryButton(this, "▶  Play") { playFromButton() }
            episodeBox.addView(playButton, LinearLayout.LayoutParams(-1, MobileUi.dp(this, 46)).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 8) })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(MobileUi.button(this, "Download season…") { chooseSeasonDownload() },
                LinearLayout.LayoutParams(0, MobileUi.dp(this, 42), 1f))
            val laterButton = MobileUi.button(this, if (WatchLater.contains(this, series)) "✓  Watch later" else "+  Watch later") { }
            laterButton.setOnClickListener {
                val added = WatchLater.toggle(this, series)
                laterButton.text = if (added) "✓  Watch later" else "+  Watch later"
            }
            actions.addView(laterButton, LinearLayout.LayoutParams(0, MobileUi.dp(this, 42), 1f).apply {
                leftMargin = MobileUi.dp(this@MobileSeriesActivity, 8)
            })
            episodeBox.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 8) })
            // ✓ Watched (teaches recommendations; new seasons then show on Home) · Follow.
            val actions2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            watchedButton = MobileUi.button(this, watchedLabel()) { toggleSeriesWatched() }
            actions2.addView(watchedButton, LinearLayout.LayoutParams(0, MobileUi.dp(this, 42), 1f))
            followButton = MobileUi.button(this, followLabel()) { toggleFollow() }
            actions2.addView(followButton, LinearLayout.LayoutParams(0, MobileUi.dp(this, 42), 1f).apply {
                leftMargin = MobileUi.dp(this@MobileSeriesActivity, 8)
            })
            episodeBox.addView(actions2, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 8) })
        }
        val sortRow=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        status=MobileUi.text(this,"Loading seasons…",13f).apply {setTextColor(MobileUi.MUTED)}
        sortRow.addView(status,LinearLayout.LayoutParams(0,-2,1f))
        sortButton=MobileUi.button(this,sortLabel()) {
            newestFirst=!newestFirst
            getSharedPreferences("episode_sort",MODE_PRIVATE).edit()
                .putBoolean(sortPreferenceKey(),newestFirst).apply()
            sortButton.text=sortLabel()
            if(virtualStalkerList) {
                // Sorting changes the meaning of every displayed position. Preserve
                // the user's orientation by returning to the first item, not by
                // mirroring the old index to the opposite end of a 1,000+ list.
                adapter.refreshAll()
                list.stopScroll()
                list.scrollToPosition(0)
                list.post { prefetchVisiblePages(); updateJumpButtonVisibility() }
            } else {
                adapter.setFull(fullEpisodes,newestFirst)
                list.stopScroll()
                list.scrollToPosition(0)
                list.post { updateJumpButtonVisibility() }
            }
        }
        sortRow.addView(sortButton)
        episodeBox.addView(sortRow,LinearLayout.LayoutParams(-1,-2).apply {
            topMargin=MobileUi.dp(this@MobileSeriesActivity,8)
        })
        retryButton=MobileUi.button(this,"Retry episode loading") {
            val selected=selectedSeason
            if(selected==null)loadSeasons() else loadEpisodes(selected)
        }.apply {visibility=View.GONE}
        episodeBox.addView(retryButton,LinearLayout.LayoutParams(-1,MobileUi.dp(this,42)).apply {
            topMargin=MobileUi.dp(this@MobileSeriesActivity,6)
        })
        adapter=EpisodeAdapter()
        list=RecyclerView(this).apply {
            // TV: a sideways row of episode pictures (Left / Right moves along it, Up goes to the
            // season and buttons, Down to cast and "More like this").
            layoutManager=LinearLayoutManager(this@MobileSeriesActivity, if (tv) RecyclerView.HORIZONTAL else RecyclerView.VERTICAL, false)
            adapter=this@MobileSeriesActivity.adapter
            overScrollMode=View.OVER_SCROLL_NEVER
            setHasFixedSize(true)
            itemAnimator=null
            clipToPadding=false
            // Landscape: leave room for the bottom tab bar. Portrait: the list is a box inside the page.
            if (tv) setPadding(MobileUi.dp(this@MobileSeriesActivity,8),MobileUi.dp(this@MobileSeriesActivity,10),MobileUi.dp(this@MobileSeriesActivity,48),MobileUi.dp(this@MobileSeriesActivity,10))
            else setPadding(0,MobileUi.dp(this@MobileSeriesActivity,8),0,MobileUi.dp(this@MobileSeriesActivity,if (landscape) 76 else 8))
            isNestedScrollingEnabled = true
            addOnScrollListener(object:RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView:RecyclerView,dx:Int,dy:Int) {
                    super.onScrolled(recyclerView,dx,dy)
                    if(virtualStalkerList) prefetchVisiblePages()
                    updateJumpButtonVisibility()
                }
            })
        }
        // Portrait: the episode list is its own scrolling box (about 60 % of the screen).
        // Swiping inside it moves through episodes; swiping outside it (or past its end)
        // scrolls the page down to cast, trailer and "More like this".
        val listFrame = FrameLayout(this).apply { background = MobileUi.card(this@MobileSeriesActivity, 14); clipToOutline = true }
        listFrame.addView(list, FrameLayout.LayoutParams(-1, -1))
        if (tv) {
            // The selected episode's name and summary sit ABOVE the row (as on streaming apps),
            // so they are on screen with it; their three lines are kept so nothing moves.
            val area = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            episodeSummary = MobileUi.text(this, "", TvType.BODY - 1f).apply {
                setTextColor(0xFFD5DDE4.toInt()); setLines(3); ellipsize = android.text.TextUtils.TruncateAt.END
                maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
            }
            area.addView(episodeSummary, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = MobileUi.dp(this@MobileSeriesActivity, 8); marginStart = MobileUi.dp(this@MobileSeriesActivity, 8)
            })
            area.addView(listFrame, LinearLayout.LayoutParams(-1, MobileUi.dp(this, EPISODE_ROW_DP + if (tmdbEpisodesOn) 22 else 0)).apply {
                topMargin = MobileUi.dp(this@MobileSeriesActivity, 4)
            })
            episodeArea = area
            episodeBox.addView(area, LinearLayout.LayoutParams(-1, -2))
        } else if (sideBySide) episodeBox.addView(listFrame,LinearLayout.LayoutParams(-1,0,1f).apply {
            topMargin=MobileUi.dp(this@MobileSeriesActivity,8)
        }) else {
            val boxHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt().coerceAtLeast(MobileUi.dp(this, 320))
            episodeBox.addView(listFrame, LinearLayout.LayoutParams(-1, boxHeight).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 8) })
        }
        episodeListFrame = listFrame
        if (sideBySide) {
            val headerScroll = android.widget.ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                setPadding(0, 0, 0, MobileUi.dp(this@MobileSeriesActivity, 76))
                clipToPadding = false
                addView(headerBox)
            }
            root.addView(headerScroll, LinearLayout.LayoutParams(0, -1, 0.44f))
            root.addView(episodeBox, LinearLayout.LayoutParams(0, -1, 0.56f).apply { leftMargin = MobileUi.dp(this@MobileSeriesActivity, 14) })
        } else {
            root.addView(headerBox, LinearLayout.LayoutParams(-1, -2))
            root.addView(episodeBox, LinearLayout.LayoutParams(-1, -2))
            tmdbBelow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            root.addView(tmdbBelow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 6) })
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, MobileUi.dp(this, 96))
            root.clipChildren = false
        }
        val shell = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        if (tv) {
            // TV: the backdrop fills the screen behind the page (same as the movie page).
            val h = resources.displayMetrics.heightPixels
            seriesBackdrop.background = null; seriesBackdrop.clipToOutline = false; seriesBackdrop.alpha = 0.6f
            shell.addView(seriesBackdrop, FrameLayout.LayoutParams(-1, h, Gravity.TOP))
            shell.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(MobileUi.BG, 0xD90B0D10.toInt(), 0x400B0D10, 0x000B0D10)) }, FrameLayout.LayoutParams(-1, h, Gravity.TOP))
            shell.addView(View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(MobileUi.BG, 0x000B0D10)) },
                FrameLayout.LayoutParams(-1, (h * 0.45f).toInt(), Gravity.BOTTOM))
            root.setBackgroundColor(Color.TRANSPARENT)
            episodeListFrame?.background = null; episodeListFrame?.clipToOutline = false
        }
        if (sideBySide) shell.addView(root, FrameLayout.LayoutParams(-1, -1))
        else shell.addView(androidx.core.widget.NestedScrollView(this).apply {
            setFillViewport(true); isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER
            addView(root, FrameLayout.LayoutParams(-1, -2))
        }, FrameLayout.LayoutParams(-1, -1))
        val bottomNavigation = MobileNavigation.create(this, "Series")
        shell.addView(bottomNavigation, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        // The menu floats over the page and grows when the "Now playing" bar shows.
        if (!tv) MobileNavigation.keepRoomBelow(bottomNavigation, root, if (sideBySide) 0 else 16)
        fun jumpControl(glyph: String, description: String, action: () -> Unit): TextView =
            TextView(this).apply {
                text = glyph
                textSize = 21f
                gravity = Gravity.CENTER
                setTextColor(MobileUi.TEXT)
                contentDescription = description
                isClickable = true
                isFocusable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xE6141920.toInt())
                    setStroke(MobileUi.dp(this@MobileSeriesActivity, 1), 0x6626303B)
                }
                elevation = MobileUi.dp(this@MobileSeriesActivity, 6).toFloat()
                setOnClickListener { action() }
            }
        jumpTopButton = jumpControl("↑", "Jump to first episode") {
            list.stopScroll()
            list.scrollToPosition(0)
            list.post { prefetchVisiblePages(); updateJumpButtonVisibility() }
        }
        jumpBottomButton = jumpControl("↓", "Jump to last episode") {
            list.stopScroll()
            val last = (adapter.itemCount - 1).coerceAtLeast(0)
            list.scrollToPosition(last)
            list.post { prefetchVisiblePages(); updateJumpButtonVisibility() }
        }
        // ↑/↓ sit inside the episode box so they move with it.
        val jumpHost: FrameLayout = episodeListFrame ?: shell
        jumpHost.addView(jumpTopButton, FrameLayout.LayoutParams(MobileUi.dp(this, 40), MobileUi.dp(this, 40), Gravity.END or Gravity.TOP).apply {
            marginEnd = MobileUi.dp(this@MobileSeriesActivity, 8)
            topMargin = MobileUi.dp(this@MobileSeriesActivity, 8)
        })
        jumpHost.addView(jumpBottomButton, FrameLayout.LayoutParams(MobileUi.dp(this, 40), MobileUi.dp(this, 40), Gravity.END or Gravity.BOTTOM).apply {
            marginEnd = MobileUi.dp(this@MobileSeriesActivity, 8)
            bottomMargin = MobileUi.dp(this@MobileSeriesActivity, if (sideBySide) 76 else 8)
        })
        setContentView(shell)
        MobileIme.pinBottomNavigation(this, shell, bottomNavigation)
        list.post { updateJumpButtonVisibility() }
    }

    private fun updateJumpButtonVisibility() {
        if (!::list.isInitialized || !::adapter.isInitialized) return
        val count = adapter.itemCount
        if (count <= 1 || TvFocus.isTv(this)) {   // TV: the row is moved along with the remote
            jumpTopButton?.visibility = View.GONE
            jumpBottomButton?.visibility = View.GONE
            return
        }
        val lm = list.layoutManager as? LinearLayoutManager ?: return
        val first = lm.findFirstVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: 0
        val last = lm.findLastVisibleItemPosition().takeIf { it != RecyclerView.NO_POSITION } ?: 0
        jumpTopButton?.visibility = if (first > 0) View.VISIBLE else View.GONE
        jumpBottomButton?.visibility = if (last < count - 1) View.VISIBLE else View.GONE
    }

    private var followButton: android.widget.TextView? = null
    private var watchedButton: TextView? = null

    private fun watchedLabel(): String =
        if (WatchedTitles.isWatched(this, series)) "✓  Watched" else "○  Mark as watched"

    private fun toggleSeriesWatched() {
        val watched = !WatchedTitles.isWatched(this, series)
        // Playlists/Xtream load every episode at once; portals load one season at a time.
        val everyEpisode = localAllEpisodes.ifEmpty { fullEpisodes }
        val complete = everyEpisode.isNotEmpty() && !virtualStalkerList && source.type != SourceType.STALKER
        val episodes = (everyEpisode + providerEntries.values).map { it.uid }.distinct()
        WatchedTitles.set(this, series, watched, episodes, episodeListComplete = complete)
        watchedButton?.text = watchedLabel()
        followButton?.text = followLabel()
        refreshWatchState()
        Toast.makeText(this, if (watched) "Marked as watched · a new season or episode will show on Home"
            else "Marked as not watched", Toast.LENGTH_SHORT).show()
    }

    private fun followLabel(): String =
        if (FollowedSeries.isFollowed(this, series.sourceId, series.uid)) "★  Following" else "☆  Follow series"

    private fun seasonNumberOf(e: MediaEntry): Int {
        Regex("(?i)season\\s*(\\d{1,3})").find(e.subtitle)?.let { return it.groupValues[1].toInt() }
        Regex("(?i)\\bS(\\d{1,3})\\s*E\\d{1,4}").find(e.name)?.let { return it.groupValues[1].toInt() }
        return 0
    }

    /** Download a whole season (or every season) in one tap; already-saved episodes are skipped. */
    private fun chooseSeasonDownload() {
        status.text = "Collecting episodes…"
        lifecycleScope.launch {
            val all = try {
                withContext(Dispatchers.IO) {
                    if (source.type == SourceType.STALKER) {
                        val season = selectedSeason
                        if (season != null) repository.seriesEpisodePages(source, series, season) { } else emptyList()
                    } else if (localAllEpisodes.isNotEmpty() && !virtualStalkerList) localAllEpisodes
                    else if (fullEpisodes.isNotEmpty() && !virtualStalkerList) fullEpisodes
                    else FollowedSeries.allEpisodes(db, source, series)
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status.text = "Could not load episodes for download"
                return@launch
            }
            status.text = episodeProgressText()
            if (all.isEmpty()) { Toast.makeText(this@MobileSeriesActivity, "No episodes to download", Toast.LENGTH_SHORT).show(); return@launch }
            val groups = all.groupBy { seasonNumberOf(it) }.toSortedMap()
            val labels = ArrayList<String>(); val choices = ArrayList<List<MediaEntry>>()
            if (source.type == SourceType.STALKER) {
                labels += "${selectedSeason?.title ?: "This season"} (${all.size} episodes)"; choices += all
            } else {
                groups.forEach { (n, eps) -> labels += (if (n > 0) "Season $n" else "Episodes") + " (${eps.size})"; choices += eps }
                if (groups.size > 1) { labels += "All seasons (${all.size} episodes)"; choices += all }
            }
            TvAlertBuilder(this@MobileSeriesActivity)
                .setTitle("Download for offline viewing")
                .setItems(labels.toTypedArray()) { _, which -> queueEpisodes(choices[which]) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun queueEpisodes(episodes: List<MediaEntry>) {
        lifecycleScope.launch {
            val queued = withContext(Dispatchers.IO) {
                var count = 0
                episodes.forEach { ep ->
                    if (OfflineContentStore.find(this@MobileSeriesActivity, ep.sourceId, ep.kind, ep.uid) == null) {
                        runCatching { OfflineDownloadManager.enqueue(this@MobileSeriesActivity, ep, series.uid, series.name, series.artwork); count++ }
                    }
                }
                count
            }
            Toast.makeText(this@MobileSeriesActivity,
                if (queued == 0) "All these episodes are already saved or queued" else "$queued episodes added to Downloads (one at a time)",
                Toast.LENGTH_LONG).show()
            adapter.refreshAll()
        }
    }

    private fun toggleFollow() {
        if (FollowedSeries.isFollowed(this, series.sourceId, series.uid)) {
            FollowedSeries.unfollow(this, series.sourceId, series.uid)
            followButton?.text = followLabel()
            Toast.makeText(this, "Stopped following ${series.name}", Toast.LENGTH_SHORT).show()
            return
        }
        followButton?.text = "Following…"
        lifecycleScope.launch {
            val known = runCatching {
                withContext(Dispatchers.IO) {
                    if (fullEpisodes.isNotEmpty() && !virtualStalkerList && source.type != SourceType.STALKER) localAllEpisodes.ifEmpty { fullEpisodes }
                    else FollowedSeries.allEpisodes(db, source, series)
                }
            }.getOrDefault(emptyList())
            FollowedSeries.follow(this@MobileSeriesActivity, series, known.map { it.uid })
            followButton?.text = followLabel()
            val auto = FeaturePreferences.followedAutoDownload(this@MobileSeriesActivity)
            Toast.makeText(this@MobileSeriesActivity,
                if (auto) "Following. New episodes will be downloaded automatically." else "Following. You'll be notified about new episodes.",
                Toast.LENGTH_LONG).show()
        }
    }

    private fun loadTmdbMetadata() {
        if (!TmdbSettings.enabled(this) || TmdbSettings.apiKey(this).isBlank()) {
            if (::tmdbSection.isInitialized) {
                tmdbSection.removeAllViews()
                tmdbSection.addView(TmdbFixMatch.offHint(this))
            }
            return
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { TmdbClient.lookup(this@MobileSeriesActivity, series) }
            }
            if (isFinishing || isDestroyed) return@launch
            tmdbSection.removeAllViews()
            tmdbSection.addView(MobileUi.text(this@MobileSeriesActivity, "SERIES DETAILS · TMDB", 10f, true).apply { setTextColor(MobileUi.ACCENT) })
            val metadata = result.getOrNull()
            if (metadata == null) {
                val message = result.exceptionOrNull()?.message?.takeIf { it.contains("API key", true) }
                    ?: (com.techgorb.iptv.nativeapp.data.TmdbClient.lastError ?: "No TMDB match.")
                tmdbSection.addView(MobileUi.text(this@MobileSeriesActivity, message, 11.5f).apply { setTextColor(MobileUi.MUTED) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@MobileSeriesActivity, 5) })
                tmdbSection.addView(TmdbFixMatch.link(this@MobileSeriesActivity, series) { loadTmdbMetadata() })
                return@launch
            }
            if (metadata.backdropUrl.isNotBlank() && ::seriesBackdrop.isInitialized) {
                seriesBackdrop.visibility = View.VISIBLE
                seriesBackdrop.load(metadata.backdropUrl) { crossfade(true) }
            }
            if (tmdbCompact) {
                // Title + plot above the episodes; cast, trailer and similar titles below them.
                TmdbExtrasView.renderCompact(this@MobileSeriesActivity, tmdbSection, metadata, series, "SERIES DETAILS · TMDB", showMore = tmdbBelow == null) { loadTmdbMetadata() }
                tmdbBelow?.let { below -> TmdbExtrasView.renderBelow(this@MobileSeriesActivity, below, metadata, series, bleedDp = 16) { loadTmdbMetadata() } }
            }
            else TmdbExtrasView.renderFull(this@MobileSeriesActivity, tmdbSection, metadata, series, "SERIES DETAILS · TMDB", bleedDp = 14) { loadTmdbMetadata() }
        }
    }

    private fun showSeasonMenu() {
        if (seasons.isEmpty()) return
        seasonPopup?.dismiss()
        seasonPopup = MobileDropdown.show(
            this,
            seasonButton,
            "Choose season",
            seasons.map { season ->
                MobileDropdown.Option(season.title, selected = season.id == selectedSeason?.id)
            },
            maxWidthDp = 360,
            maxHeightDp = 420
        ) { index ->
            val season = seasons.getOrNull(index) ?: return@show
            if (season.id != selectedSeason?.id) {
                localSeasonsChosen = true
                selectedSeason = season
                seasonButton.text = "Season · ${season.title}  ▾"
                loadEpisodes(season)
            }
        }
    }

    private fun sortLabel()=if(newestFirst)"Newest → Oldest" else "Oldest → Newest"

    private fun loadSeasons() {
        if (offlineOnly) {
            seasons = listOf(StalkerSeason("__offline__", "Offline episodes", 1))
            selectedSeason = seasons.first()
            seasonButton.text = "Offline episodes  ▾"
            loadEpisodes(seasons.first())
            return
        }
        episodeJob?.cancel()
        episodeJob=lifecycleScope.launch {
            status.text="Finding seasons…"
            try {
                val found=withContext(Dispatchers.IO){repository.seriesSeasons(source,series)}
                seasons=found
                if(found.isEmpty()) {
                    status.text="No season or episode information was returned for this series."
                    retryButton.visibility=View.VISIBLE
                    return@launch
                }
                selectedSeason=found.first()
                seasonButton.text="Season · ${found.first().title}  ▾"
                loadEpisodes(found.first())
            } catch(e:CancellationException){throw e}
            catch(e:Exception) {
                com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@MobileSeriesActivity, "series", "seasons not loaded", e)
                status.text="Could not load seasons. Check the source connection and try again."
                retryButton.visibility=View.VISIBLE
            }
        }
    }

    private fun resetEpisodeState() {
        generation++
        episodeJob?.cancel()
        pageJobs.values.forEach {it.cancel()}
        pageJobs.clear();pendingPages.clear();pendingPageSet.clear();priorityPages.clear()
        loadedPages.clear();pageSignatures.clear();pageRetryCounts.clear();providerEntries.clear()
        providerTotal=0;providerPageSize=0;providerModule=""
        episodePageStopAt=Int.MAX_VALUE;episodeTailReached=false
        virtualStalkerList=false;providerNewestFirst=true
        pendingPlayPosition=null;fullEpisodes=emptyList()
        episodeText.clear();episodeStill.clear();ownDescription.clear();episodeInfoJob?.cancel();summaryUid=null;episodeSummary?.text=""
        adapter.clear()
        retryButton.visibility=View.GONE
    }

    private fun loadEpisodes(season:StalkerSeason) {
        resetEpisodeState()
        val requestGeneration=generation
        selectedSeason=season
        status.text="Preparing ${season.title}…"
        episodeJob=lifecycleScope.launch {
            try {
                if (offlineOnly) {
                    val episodes = withContext(Dispatchers.IO) {
                        OfflineContentStore.records(this@MobileSeriesActivity).filter { record ->
                            record.kind == Kind.SERIES && OfflineContentStore.seriesGroupKey(
                                record.sourceId, record.parentSeriesKey, record.parentSeriesTitle
                            ) == offlineGroupKey
                        }.map { it.mediaEntry() }
                    }
                    if (requestGeneration != generation || isFinishing) return@launch
                    fullEpisodes = episodes
                    adapter.setFull(episodes, newestFirst)
                    status.text = if (episodes.isEmpty()) "No offline episodes are available for this series" else "${episodes.size} offline episodes"
                    retryButton.visibility = if (episodes.isEmpty()) View.VISIBLE else View.GONE
                } else if(source.type==SourceType.STALKER) {
                    // Restore any previously fetched episode pages before making
                    // a network request. The complete logical list (for example
                    // 1,391 positions) is therefore immediately scrollable on a
                    // repeat visit, even while the provider is being revalidated.
                    val cached=withContext(Dispatchers.IO) {
                        db.episodesForParent(source.id,series.id,series.categoryId)
                    }
                    val restored=restoreCachedEpisodePages(cached,season)
                    if(restored) {
                        adapter.setVirtualCount(providerTotal)
                        adapter.refreshAll()
                        status.text=episodeCountLabel()
                        // Restore must remain useful even when the provider is
                        // temporarily unavailable. Resume filling all missing
                        // episode pages from the durable virtual total.
                        enqueueKnownEpisodePages()
                        list.post {prefetchVisiblePages(); updateJumpButtonVisibility()}
                    }

                    // One provider page supplies the exact total and page size.
                    // All virtual rows appear immediately; page metadata is then
                    // filled concurrently in the background, not one page per tap.
                    val first=withContext(Dispatchers.IO) {
                        repository.seriesEpisodePage(source,series,season,1)
                    }
                    if(requestGeneration!=generation || isFinishing)return@launch
                    if(first==null || first.entries.isEmpty()) {
                        if(!restored) {
                            status.text="No episode page returned by this provider."
                            retryButton.visibility=View.VISIBLE
                        } else {
                            status.text=episodeCountLabel()
                        }
                        return@launch
                    }

                    val previousTotal=providerTotal
                    providerTotal=maxOf(providerTotal,first.totalItems.takeIf {it>0 && it<=100_000} ?: 0,
                        first.entries.size).coerceIn(1,100_000)
                    providerPageSize=first.pageSize.takeIf {it>0} ?: first.entries.size.coerceAtLeast(1)
                    providerModule=first.module
                    providerNewestFirst=EpisodePagePositions.isDescending(first.entries.map {entry ->
                        SeasonEpisodeOrder.episodeNumber(entry.name,entry.subtitle,entry.stalkerMeta,entry.id)
                    })
                    virtualStalkerList=true
                    loadedPages[1]=first
                    pageSignatures[1]=episodePageFingerprint(first)
                    putProviderPage(first)
                    if(previousTotal!=providerTotal || !restored)adapter.setVirtualCount(providerTotal)
                    adapter.refreshProviderPage(1)
                    status.text=episodeProgressText()

                    // Start the entire declared page range now, not only when the
                    // user reaches a slot. Scroll/tap requests are promoted ahead
                    // of background work, so a rapid hold never waits behind page 2.
                    enqueueKnownEpisodePages()
                    list.post {prefetchVisiblePages(); updateJumpButtonVisibility()}
                } else if(season.id.startsWith(LOCAL_SEASON) && localAllEpisodes.isNotEmpty()) {
                    // One season of a list already loaded: no request.
                    showLocalSeason(season)
                } else {
                    // The episodes saved last time are shown at once; the provider's list follows
                    // and only redraws the row if it's different.
                    val saved=withContext(Dispatchers.IO){ runCatching { db.episodesForSeries(source.id,series.id) }.getOrDefault(emptyList()) }
                    if(requestGeneration!=generation || isFinishing)return@launch
                    if(saved.isNotEmpty()) {
                        fullEpisodes=saved
                        adapter.setFull(saved,newestFirst)
                        updatePlayButton()
                        status.text="${saved.size} episodes · ${season.title} · checking for new ones…"
                        if(splitIntoSeasons(saved)) return@launch
                    }
                    val all=try { withContext(Dispatchers.IO){repository.seriesEpisodePages(source,series,season) { }} }
                        catch(e:CancellationException){throw e}
                        catch(e:Exception){ if(saved.isEmpty()) throw e; status.text="${saved.size} episodes · ${season.title} (saved)"; return@launch }
                    if(requestGeneration!=generation || isFinishing)return@launch
                    if(all.isEmpty() && saved.isNotEmpty()) { status.text="${saved.size} episodes · ${season.title} (saved)"; return@launch }
                    val same=saved.size==all.size && saved.map { it.uid }.toSet()==all.map { it.uid }.toSet()
                    if(splitIntoSeasons(all)) return@launch
                    fullEpisodes=all
                    if(!same) adapter.setFull(all,newestFirst)
                    updatePlayButton()
                    status.text=if(all.isEmpty())"No episodes returned for this series"
                        else "${all.size} episodes · ${season.title}"
                    retryButton.visibility=if(all.isEmpty())View.VISIBLE else View.GONE
                }
            } catch(e:CancellationException){throw e}
            catch(e:Exception) {
                com.techgorb.iptv.nativeapp.data.AppLog.recordError(this@MobileSeriesActivity, "series", "episodes not loaded", e)
                if(requestGeneration==generation && !isFinishing) {
                    status.text="Could not load episodes. Check the source connection and retry."
                    retryButton.visibility=View.VISIBLE
                }
            }
        }
    }

    private fun localSeasonNumber(e:MediaEntry)=
        SeasonEpisodeOrder.episodeSeasonNumber(e.name,e.subtitle,e.stalkerMeta,e.categoryId)

    /**
     * Xtream and M3U send every episode at once, each with its season. With more than one season
     * the season menu lists them (as TiviMate does) and opens on the first one; "All episodes"
     * stays at the end. False when there is a single season: the list is shown as it is.
     */
    private fun splitIntoSeasons(all:List<MediaEntry>):Boolean {
        val numbers=all.map { localSeasonNumber(it) }.distinct().sorted()
        if(numbers.size<2) return false
        localAllEpisodes=all
        val counts=all.groupingBy { localSeasonNumber(it) }.eachCount()
        seasons=numbers.map { n ->
            StalkerSeason(LOCAL_SEASON+n, (if(n==Int.MAX_VALUE) "Other episodes" else "Season $n")+" (${counts[n] ?: 0})", if(n==Int.MAX_VALUE) 0 else n)
        } + StalkerSeason("__all__","All episodes (${all.size})",1)
        val current=selectedSeason
        val pick=when {
            current!=null && current.id.startsWith(LOCAL_SEASON) -> seasons.firstOrNull { it.id==current.id }
            localSeasonsChosen && current?.id=="__all__" -> null
            else -> seasons.first()
        }
        if(pick==null) {
            // The person chose "All episodes": keep showing everything.
            selectedSeason=seasons.last(); seasonButton.text="Season · ${seasons.last().title}  ▾"
            fullEpisodes=all; adapter.setFull(all,newestFirst); updatePlayButton()
            status.text="${all.size} episodes · ${numbers.size} seasons"
            return true
        }
        showLocalSeason(pick)
        return true
    }

    private fun showLocalSeason(season:StalkerSeason) {
        val n=season.id.removePrefix(LOCAL_SEASON).toIntOrNull() ?: return
        selectedSeason=season
        seasonButton.text="Season · ${season.title}  ▾"
        val episodes=localAllEpisodes.filter { localSeasonNumber(it)==n }
        fullEpisodes=episodes
        adapter.setFull(episodes,newestFirst)
        updatePlayButton()
        status.text="${episodes.size} episodes · ${season.title.substringBefore(" (")}"
        retryButton.visibility=View.GONE
    }

    private fun episodeMeta(entry:MediaEntry)=runCatching {JSONObject(entry.stalkerMeta)}.getOrDefault(JSONObject())

    /** Rebuild the virtual page map from durable SQLite episode rows. */
    private fun restoreCachedEpisodePages(cached:List<MediaEntry>,season:StalkerSeason):Boolean {
        if(cached.isEmpty())return false
        val expectedSeason=season.id.takeUnless {it.startsWith("__")}.orEmpty()
        val scoped=cached.filter {entry ->
            val meta=episodeMeta(entry)
            meta.optString("season_id").orEmpty()==expectedSeason &&
                meta.optInt("provider_page",0)>0 && meta.optInt("provider_page_size",0)>0
        }
        if(scoped.isEmpty())return false
        val firstMeta=episodeMeta(scoped.first())
        providerPageSize=firstMeta.optInt("provider_page_size",0)
        providerTotal=scoped.maxOfOrNull {episodeMeta(it).optInt("provider_total",0)} ?: 0
        providerModule=firstMeta.optString("provider_module",firstMeta.optString("module"))
        if(providerPageSize<=0 || providerTotal<=0 || providerTotal>100_000)return false
        val pageOne=scoped.filter {episodeMeta(it).optInt("provider_page",0)==1}
            .sortedBy {episodeMeta(it).optInt("provider_slot",Int.MAX_VALUE)}
        providerNewestFirst=EpisodePagePositions.isDescending(pageOne.map {entry ->
            SeasonEpisodeOrder.episodeNumber(entry.name,entry.subtitle,entry.stalkerMeta,entry.id)
        })
        scoped.groupBy {episodeMeta(it).optInt("provider_page",0)}.forEach {(page,rows) ->
            if(page<=0)return@forEach
            val ordered=rows.sortedBy {episodeMeta(it).optInt("provider_slot",Int.MAX_VALUE)}
            val meta=episodeMeta(ordered.first())
            val batch=StalkerProvider.EpisodePageBatch(ordered,page,
                meta.optInt("provider_total",providerTotal),
                meta.optInt("provider_page_size",providerPageSize),
                meta.optString("provider_module",providerModule))
            loadedPages[page]=batch
            pageSignatures[page]=episodePageFingerprint(batch)
            putProviderPage(batch)
        }
        virtualStalkerList=true
        return providerEntries.isNotEmpty()
    }

    /** Show the complete provider count, never backend paging/indexing details. */
    private fun episodeCountLabel():String =
        java.text.NumberFormat.getIntegerInstance().format(providerTotal.coerceAtLeast(0))+" episodes"

    private fun episodeProgressText():String = if(providerTotal>0)episodeCountLabel() else "Loading episodes…"

    private fun retryDelayFor(page:Int):Long? {
        val attempt=(pageRetryCounts[page] ?: 0)+1
        pageRetryCounts[page]=attempt
        return if(attempt<=2) 350L*attempt else null
    }

    private fun providerIndexForDisplay(displayPosition:Int):Int {
        if(providerTotal<=0)return -1
        val pos=displayPosition.coerceIn(0,providerTotal-1)
        return if(newestFirst==providerNewestFirst)pos else providerTotal-1-pos
    }
    private fun displayPositionForProvider(providerIndex:Int):Int {
        if(providerTotal<=0)return -1
        val index=if(newestFirst==providerNewestFirst)providerIndex else providerTotal-1-providerIndex
        return index.takeIf {it in 0 until providerTotal} ?: -1
    }
    private fun pageForDisplay(displayPosition:Int):Int {
        if(providerPageSize<=0)return -1
        val providerIndex=providerIndexForDisplay(displayPosition)
        return if(providerIndex<0)-1 else providerIndex/providerPageSize+1
    }

    private fun prefetchVisiblePages() {
        if(!virtualStalkerList || isFinishing || providerTotal<=0)return
        val lm=list.layoutManager as? LinearLayoutManager ?: return
        val first=lm.findFirstVisibleItemPosition()
        val last=lm.findLastVisibleItemPosition()
        if(first==RecyclerView.NO_POSITION || last==RecyclerView.NO_POSITION)return
        val candidates=linkedSetOf<Int>()
        val lookAhead=(last+maxOf(8,providerPageSize*2)).coerceAtMost(providerTotal-1)
        val lookBehind=(first-providerPageSize).coerceAtLeast(0)
        listOf(first,first+(last-first)/2,last,lookAhead,lookBehind).forEach {position ->
            val page=pageForDisplay(position)
            if(page>0)candidates.add(page)
        }
        candidates.forEach {requestPage(it)}
    }

    private fun episodePageFingerprint(batch:StalkerProvider.EpisodePageBatch):String =
        batch.entries.joinToString("|") {it.uid.ifBlank {it.id}}

    /** Queue the declared pages plus one tail probe. If a portal under-reports
     * total_items, every additional non-empty page grows the virtual list and
     * queues the next page until an empty/repeated page proves the real end. */
    private fun enqueueKnownEpisodePages() {
        if(providerPageSize<=0 || providerTotal<=0)return
        val declaredPages=((providerTotal+providerPageSize-1)/providerPageSize).coerceAtLeast(1)
        val through=(declaredPages+1).coerceAtMost(500)
        // Short seasons: every page, so the whole list is ready. Long ones (a 1000+ episode
        // daily show): all the slots are already on screen from the known count; only the
        // pages near the start and the end (to confirm the real total) are fetched now, and
        // the rest as you move along the row (pages on screen always go first). Play links
        // are fetched only when an episode is played.
        val pages=if(declaredPages<=8) (2..through).toList()
            else ((2..4) + listOf(declaredPages-1, declaredPages, through)).filter { it in 2..through }.distinct()
        pages.forEach { enqueueEpisodePage(it,priority=false) }
        pumpEpisodePageQueue()
    }

    private fun enqueueEpisodePage(page:Int,priority:Boolean) {
        if(page<=1 || page>episodePageStopAt || pageJobs.containsKey(page) ||
            loadedPages.containsKey(page) || (episodeTailReached && page>episodePageStopAt))return
        if(priority)priorityPages.add(page)
        if(page in pendingPageSet) {
            // Background warm-up queues pages in numeric order. A fast scroll or
            // direct selection must move its target to the front of that queue.
            if(priority) {pendingPages.remove(page);pendingPages.add(0,page)}
            return
        }
        pendingPageSet.add(page)
        if(priority)pendingPages.add(0,page) else pendingPages.add(page)
    }

    private fun pumpEpisodePageQueue() {
        if(!::list.isInitialized || isFinishing)return
        while(pageJobs.size<maxConcurrentEpisodePages && pendingPages.isNotEmpty()) {
            // Keep two network lanes free for pages the user is actually viewing
            // or selecting. The initial background fill can never occupy every
            // connection and make a distant held-scroll target wait behind p=2..9.
            val priorityIndex=pendingPages.indexOfFirst {it in priorityPages}
            val isPriority=priorityIndex>=0
            val backgroundActive=pageJobs.keys.count {it !in priorityPages}
            if(!isPriority && backgroundActive>=maxBackgroundEpisodePages)break
            val page=pendingPages.removeAt(if(isPriority)priorityIndex else 0)
            pendingPageSet.remove(page)
            if(page<=1 || page>episodePageStopAt || loadedPages.containsKey(page) || pageJobs.containsKey(page)) {
                priorityPages.remove(page)
                continue
            }
            launchEpisodePage(page)
        }
    }

    private fun launchEpisodePage(page:Int) {
        val season=selectedSeason ?: return
        val requestGeneration=generation
        pageJobs[page]=lifecycleScope.launch {
            var retryDelayMs:Long?=null
            try {
                val batch=withContext(Dispatchers.IO) {
                    repository.seriesEpisodePage(source,series,season,page,providerModule)
                }
                if(requestGeneration!=generation || isFinishing)return@launch
                val declaredPages=((providerTotal+providerPageSize-1)/providerPageSize).coerceAtLeast(1)
                if(batch==null || batch.entries.isEmpty()) {
                    // An empty page inside a positive declared range can be a
                    // transient/provider pagination failure. Only an empty page
                    // beyond the declared range is a reliable tail probe.
                    if(page>declaredPages) {
                        episodeTailReached=true
                        episodePageStopAt=minOf(episodePageStopAt,page-1)
                        pendingPages.removeAll {it>=page};pendingPageSet.removeAll {it>=page}
                        pageJobs.filterKeys {it>=page}.values.forEach {it.cancel()}
                    } else {
                        status.text=episodeCountLabel()
                        retryDelayMs=retryDelayFor(page)
                    }
                    return@launch
                }
                val fingerprint=episodePageFingerprint(batch)
                val duplicateOf=pageSignatures.entries.firstOrNull {it.value==fingerprint}
                if(duplicateOf!=null) {
                    // Some portals ignore p= and return page 1 repeatedly. Stop
                    // rather than showing duplicate episodes or looping forever.
                    episodeTailReached=true
                    episodePageStopAt=minOf(episodePageStopAt,page-1)
                    pendingPages.clear();pendingPageSet.clear()
                    pageJobs.filterKeys {it>episodePageStopAt}.values.forEach {it.cancel()}
                    // Keep the provider-declared total visible. A repeated page
                    // proves this route has a paging limitation; it does not prove
                    // that the remaining episode numbers do not exist.
                    status.text=episodeCountLabel()
                    return@launch
                }
                pageSignatures[page]=fingerprint
                pageRetryCounts.remove(page)
                if(batch.pageSize>0 && providerPageSize==0)providerPageSize=batch.pageSize
                if(batch.module.isNotBlank())providerModule=batch.module
                val base=(page-1)*(providerPageSize.takeIf {it>0} ?: batch.pageSize.coerceAtLeast(1))
                val actualEnd=base+batch.entries.size
                val reported=batch.totalItems.takeIf {it in 1..100_000} ?: 0
                val expandedTotal=maxOf(providerTotal,reported,actualEnd).coerceAtMost(100_000)
                val totalExpanded=expandedTotal>providerTotal
                if(totalExpanded) {
                    providerTotal=expandedTotal
                    adapter.setVirtualCount(providerTotal)
                }
                loadedPages[page]=batch
                putProviderPage(batch)
                if(!totalExpanded)adapter.refreshProviderPage(page) else adapter.refreshAll()
                status.text=episodeProgressText()
                val pending=pendingPlayPosition
                if(pending!=null && pageForDisplay(pending)==page) {
                    val item=providerEntries[providerIndexForDisplay(pending)]
                    if(item!=null) {pendingPlayPosition=null;play(item)}
                }
                // Keep extending an under-reported series until a true empty or
                // repeated page. For normally reported series, the extra tail probe
                // is already queued after the declared final page.
                val pagesNow=((providerTotal+(providerPageSize-1).coerceAtLeast(0))/providerPageSize.coerceAtLeast(1)).coerceAtLeast(1)
                if(page>=pagesNow && !episodeTailReached && page<500)
                    enqueueEpisodePage(pagesNow+1,priority=false)
            } catch(e:CancellationException){throw e}
            catch(_:Exception) {
                if(requestGeneration==generation && !isFinishing) {
                    status.text=episodeCountLabel()
                    retryDelayMs=retryDelayFor(page)
                }
            } finally {
                // A previous season's cancelled job must never remove the new
                // season's job for the same page number from the shared map.
                if(requestGeneration==generation) {
                    pageJobs.remove(page)
                    priorityPages.remove(page)
                }
                if(requestGeneration==generation && !isFinishing) {
                    val delayMs=retryDelayMs
                    if(delayMs!=null && !loadedPages.containsKey(page)) {
                        lifecycleScope.launch {
                            kotlinx.coroutines.delay(delayMs)
                            if(requestGeneration==generation && !isFinishing && !loadedPages.containsKey(page)) {
                                enqueueEpisodePage(page,priority=false)
                                pumpEpisodePageQueue()
                            }
                        }
                    }
                    pumpEpisodePageQueue()
                }
            }
        }
    }

    /** A user's explicit tap takes priority over the background page warm-up. */
    private fun requestPage(page:Int) {
        if(page<=0 || loadedPages.containsKey(page))return
        // A portal may have ignored paging during background warm-up. A direct
        // user selection is allowed to retry that page through alternate module
        // dialects instead of inheriting a global stop flag.
        if(page>episodePageStopAt || episodeTailReached) {
            episodePageStopAt=Int.MAX_VALUE
            episodeTailReached=false
        }
        if(pageJobs.containsKey(page)) {
            // Promote an already running warm-up page into the reserved user lane.
            priorityPages.add(page)
            return
        }
        enqueueEpisodePage(page,priority=true)
        pumpEpisodePageQueue()
    }

    private fun putProviderPage(batch:StalkerProvider.EpisodePageBatch) {
        val size=providerPageSize.takeIf {it>0} ?: batch.pageSize.takeIf {it>0} ?: batch.entries.size.coerceAtLeast(1)
        val base=(batch.pageNumber-1)*size
        batch.entries.forEachIndexed {offset,entry ->
            val meta=episodeMeta(entry)
            val slot=meta.optInt("provider_slot",offset).takeIf {it>=0} ?: offset
            val providerIndex=base+slot
            if(providerIndex in 0 until providerTotal)providerEntries[providerIndex]=entry
        }
    }

    private fun playPosition(displayPosition:Int) {
        val providerIndex=providerIndexForDisplay(displayPosition)
        val item=providerEntries[providerIndex]
        if(item!=null) {play(item);return}
        pendingPlayPosition=displayPosition
        val page=pageForDisplay(displayPosition)
        if(page>0)requestPage(page)
        Toast.makeText(this,"Loading selected episode…",Toast.LENGTH_SHORT).show()
    }

    private fun play(episode:MediaEntry) {
        startActivity(Intent(this,MobilePlayerActivity::class.java)
            .putExtra("sourceId",episode.sourceId)
            .putExtra("itemId",episode.uid)
            .putExtra("kind",episode.kind.name)
            .putExtra("parentSeriesId",series.uid)
            .putExtra("parentSeriesTitle",series.name)
            .putExtra("parentSeriesArtwork",series.artwork)
            .putExtra("offlineOnly", offlineOnly))
    }

    override fun onDestroy() {
        generation++
        episodeJob?.cancel()
        pageJobs.values.forEach {it.cancel()}
        super.onDestroy()
    }

    private inner class EpisodeAdapter:RecyclerView.Adapter<EpisodeAdapter.Holder>() {
        // TV: bigger stills, readable from the sofa (same 16:9 shape).
        private val cards=TvFocus.isTv(this@MobileSeriesActivity)   // TV: picture cards in a row
        private val thumbWDp=if (cards) 240 else 104
        private val thumbHDp=if (cards) 135 else 62
        // RecyclerView.Adapter is not an Android Context. Keep the Activity receiver
        // explicit so adapter methods cannot accidentally pass `this` to Context APIs.
        private val activityContext:android.content.Context
            get() = this@MobileSeriesActivity
        private var count=0
        private val fullItems=ArrayList<MediaEntry>()
        init {setHasStableIds(true)}

        inner class Holder(
            val root:LinearLayout,
            val row:LinearLayout,
            val artwork:ImageView,
            val number:TextView,
            val title:TextView,
            val subtitle:TextView,
            val play:TextView,
            val external:TextView,
            val download:TextView,
            val progress:View,
            val watched:TextView,
            val tmdbName:TextView,
            val tmdbOverview:TextView
        ):RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder {
            val root=LinearLayout(this@MobileSeriesActivity).apply {
                orientation=LinearLayout.VERTICAL
                setPadding(0,MobileUi.dp(this@MobileSeriesActivity,5),0,MobileUi.dp(this@MobileSeriesActivity,5))
            }
            val row=LinearLayout(this@MobileSeriesActivity).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(this@MobileSeriesActivity,4),MobileUi.dp(this@MobileSeriesActivity,5),
                    MobileUi.dp(this@MobileSeriesActivity,8),MobileUi.dp(this@MobileSeriesActivity,5))
                isClickable=true;isFocusable=true
                background=MobileUi.touchForeground(this@MobileSeriesActivity)
            }
            val thumb=FrameLayout(this@MobileSeriesActivity).apply {
                background=GradientDrawable().apply {setColor(MobileUi.PANEL_ALT);cornerRadius=MobileUi.dp(this@MobileSeriesActivity,10).toFloat()}
                clipToOutline=true
            }
            val artwork=ImageView(this@MobileSeriesActivity).apply {scaleType=ImageView.ScaleType.CENTER_CROP}
            thumb.addView(artwork,FrameLayout.LayoutParams(-1,-1))
            val number=MobileUi.text(this@MobileSeriesActivity,"",11f,true).apply {
                gravity=Gravity.CENTER
                setTextColor(Color.WHITE)
                setBackground(GradientDrawable().apply {
                    setColor(0xCC0B0D10.toInt());cornerRadius=MobileUi.dp(this@MobileSeriesActivity,7).toFloat()
                })
                setPadding(MobileUi.dp(this@MobileSeriesActivity,7),MobileUi.dp(this@MobileSeriesActivity,3),
                    MobileUi.dp(this@MobileSeriesActivity,7),MobileUi.dp(this@MobileSeriesActivity,3))
            }
            thumb.addView(number,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.START).apply {
                leftMargin=MobileUi.dp(this@MobileSeriesActivity,5);bottomMargin=MobileUi.dp(this@MobileSeriesActivity,5)
            })
            val progress=View(this@MobileSeriesActivity).apply {setBackgroundColor(MobileUi.ACCENT);visibility=View.GONE}
            thumb.addView(progress,FrameLayout.LayoutParams(0,MobileUi.dp(this@MobileSeriesActivity,3),Gravity.BOTTOM or Gravity.START))
            val watched=MobileUi.text(this@MobileSeriesActivity,"✓",11f,true).apply {
                gravity=Gravity.CENTER;setTextColor(MobileUi.PRIMARY_INK);visibility=View.GONE
                background=GradientDrawable().apply {setColor(MobileUi.ACCENT);cornerRadius=MobileUi.dp(this@MobileSeriesActivity,9).toFloat()}
                contentDescription="Watched"
            }
            thumb.addView(watched,FrameLayout.LayoutParams(MobileUi.dp(this@MobileSeriesActivity,18),MobileUi.dp(this@MobileSeriesActivity,18),Gravity.TOP or Gravity.END).apply {
                topMargin=MobileUi.dp(this@MobileSeriesActivity,4);rightMargin=MobileUi.dp(this@MobileSeriesActivity,4)
            })
            row.addView(thumb,LinearLayout.LayoutParams(MobileUi.dp(activityContext,thumbWDp),MobileUi.dp(activityContext,thumbHDp)))

            val textColumn=LinearLayout(this@MobileSeriesActivity).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(this@MobileSeriesActivity,12),0,MobileUi.dp(this@MobileSeriesActivity,6),0)
            }
            val title=MobileUi.text(this@MobileSeriesActivity,"",14f,true).apply {
                maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END
            }
            val subtitle=MobileUi.text(this@MobileSeriesActivity,"",11f).apply {
                setTextColor(MobileUi.MUTED);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
            }
            // TMDB lines: kept (blank) from the start so rows don't grow when the text arrives.
            val tmdbName=MobileUi.text(this@MobileSeriesActivity,"",13f,true).apply {
                setTextColor(0xFFDDE5EB.toInt());setLines(1);ellipsize=android.text.TextUtils.TruncateAt.END
                visibility=if(tmdbEpisodesOn)View.VISIBLE else View.GONE
            }
            val tmdbOverview=MobileUi.text(this@MobileSeriesActivity,"",11.5f).apply {
                setTextColor(MobileUi.MUTED);setLines(2);ellipsize=android.text.TextUtils.TruncateAt.END
                // TV cards: the summary of the selected card is shown under the row instead.
                visibility=if(tmdbEpisodesOn && !cards)View.VISIBLE else View.GONE
            }
            textColumn.addView(title)
            textColumn.addView(tmdbName,LinearLayout.LayoutParams(-1,-2).apply {topMargin=MobileUi.dp(this@MobileSeriesActivity,2)})
            textColumn.addView(tmdbOverview,LinearLayout.LayoutParams(-1,-2).apply {topMargin=MobileUi.dp(this@MobileSeriesActivity,2)})
            textColumn.addView(subtitle,LinearLayout.LayoutParams(-1,-2).apply {topMargin=MobileUi.dp(this@MobileSeriesActivity,4)})
            row.addView(textColumn,LinearLayout.LayoutParams(0,-1,1f))
            val play=MobileUi.text(this@MobileSeriesActivity,"▶\uFE0E",15f,true).apply {
                gravity=Gravity.CENTER
                setTextColor(MobileUi.ACCENT)
                // A real button: OK on ▶\uFE0E plays the episode (same as OK on the row).
                isClickable=true;isFocusable=true;contentDescription="Play episode"
                setOnClickListener { row.performClick() }
            }
            row.addView(play,LinearLayout.LayoutParams(MobileUi.dp(activityContext,34),MobileUi.dp(activityContext,44)))
            val external=MobileUi.text(this@MobileSeriesActivity,"↗",15f,true).apply {
                gravity=Gravity.CENTER
                setTextColor(MobileUi.ACCENT)
                contentDescription="Open episode in another app"
                isClickable=true
                isFocusable=true
            }
            row.addView(external,LinearLayout.LayoutParams(MobileUi.dp(activityContext,38),MobileUi.dp(activityContext,44)))
            val download=MobileUi.text(this@MobileSeriesActivity,"↓",15f,true).apply {
                gravity=Gravity.CENTER
                setTextColor(MobileUi.ACCENT)
                contentDescription="Download episode in AUREA"
            }
            row.addView(download,LinearLayout.LayoutParams(MobileUi.dp(activityContext,38),MobileUi.dp(activityContext,44)))
            if (TvFocus.isTv(this@MobileSeriesActivity)) {
                // TV: the row is the one stop (OK plays, hold OK for Download / Open in another app);
                // the download mark stays as a status only.
                play.visibility=View.GONE
                external.visibility=View.GONE
                download.isFocusable=false
            }
            if (cards) {
                // A picture card: the still on top, the title and one line under it. The card
                // itself is the list item, so Left / Right steps card to card.
                download.visibility=View.GONE
                row.orientation=LinearLayout.VERTICAL
                row.gravity=Gravity.START
                row.setPadding(0,0,0,MobileUi.dp(activityContext,4))
                thumb.layoutParams=LinearLayout.LayoutParams(MobileUi.dp(activityContext,thumbWDp),MobileUi.dp(activityContext,thumbHDp))
                textColumn.setPadding(MobileUi.dp(activityContext,2),MobileUi.dp(activityContext,8),MobileUi.dp(activityContext,2),0)
                textColumn.layoutParams=LinearLayout.LayoutParams(-1,-2)
                title.textSize=TvType.LABEL
                number.textSize=12f
                row.layoutParams=RecyclerView.LayoutParams(MobileUi.dp(activityContext,thumbWDp),-2).apply {
                    marginEnd=MobileUi.dp(activityContext,16)
                }
                return Holder(row,row,artwork,number,title,subtitle,play,external,download,progress,watched,tmdbName,tmdbOverview)
            }
            root.addView(row,LinearLayout.LayoutParams(-1,-2))
            root.addView(View(this@MobileSeriesActivity).apply {setBackgroundColor(0x2226303B)},LinearLayout.LayoutParams(-1,MobileUi.dp(activityContext,1)).apply {
                topMargin=MobileUi.dp(this@MobileSeriesActivity,6)
            })
            return Holder(root,row,artwork,number,title,subtitle,play,external,download,progress,watched,tmdbName,tmdbOverview)
        }

        override fun getItemId(position:Int):Long = stableId(if(virtualStalkerList)"slot:$position" else fullItems.getOrNull(position)?.uid ?: "slot:$position")
        override fun getItemCount():Int=if(virtualStalkerList)count else fullItems.size

        override fun onBindViewHolder(holder:Holder,position:Int) {
            val providerIndex=if(virtualStalkerList)providerIndexForDisplay(position) else -1
            val item=if(virtualStalkerList)providerEntries[providerIndex] else fullItems[position]
            val fallbackNumber=if(virtualStalkerList) {
                if(providerNewestFirst)providerTotal-providerIndex else providerIndex+1
            } else position+1
            val episodeNumber=item?.let {SeasonEpisodeOrder.episodeNumber(it.name,it.subtitle,it.stalkerMeta,it.id)}
                ?.takeIf {it!=Int.MAX_VALUE} ?: fallbackNumber
            holder.number.text="E$episodeNumber"
            holder.title.text=item?.name?.takeIf {it.isNotBlank()} ?: "Episode $fallbackNumber"
            holder.subtitle.text=item?.subtitle?.takeIf {it.isNotBlank()}
                ?: if(item==null)"Episode details loading" else "Select to play"
            holder.row.alpha=if(item==null)0.92f else 1f
            val isWatched=item!=null && "${item.sourceId}:${item.uid}" in watchedKeys
            val resume=item?.let {resumeByUid[it.uid]}?.takeIf {!isWatched && it.duration>0L && it.position>0L}
            holder.watched.visibility=if(isWatched)View.VISIBLE else View.GONE
            if(resume!=null) {
                val fraction=(resume.position.toFloat()/resume.duration).coerceIn(0.03f,1f)
                holder.progress.layoutParams=(holder.progress.layoutParams as FrameLayout.LayoutParams).apply {width=(MobileUi.dp(activityContext,thumbWDp)*fraction).toInt()}
                holder.progress.visibility=View.VISIBLE
                val leftMin=((resume.duration-resume.position)/60_000L).coerceAtLeast(1L)
                holder.subtitle.text="$leftMin min left"
            } else holder.progress.visibility=View.GONE
            if(isWatched) holder.subtitle.text="Watched"
            holder.tmdbName.text=item?.let { episodeNameFor(it) }.orEmpty()
            holder.tmdbOverview.text=if(item!=null && holder.tmdbOverview.visibility==View.VISIBLE) episodeOverviewFor(item) else ""
            if(cards) holder.row.setOnFocusChangeListener { _, has -> if(has) showEpisodeSummary(item) }
            // TV row wraps round: Left on the first episode goes to the last, Right on the last to the first.
            if(cards) holder.row.setOnKeyListener { v, code, event ->
                if(event.action!=android.view.KeyEvent.ACTION_DOWN || event.repeatCount>0) return@setOnKeyListener false
                val at=holder.bindingAdapterPosition
                val last=itemCount-1
                val target=when {
                    at==0 && code==android.view.KeyEvent.KEYCODE_DPAD_LEFT && last>0 -> last
                    at==last && code==android.view.KeyEvent.KEYCODE_DPAD_RIGHT && last>0 -> 0
                    else -> return@setOnKeyListener false
                }
                focusEpisodeAt(target)
                true
            }
            holder.row.setOnLongClickListener {
                val episode=item ?: return@setOnLongClickListener false
                val nowWatched="${episode.sourceId}:${episode.uid}" in watchedKeys
                val savedNow = OfflineContentStore.contains(this@MobileSeriesActivity, episode.sourceId, episode.kind, episode.uid)
                // Hold OK / long-press: everything for this episode in one menu (on TV the row is the only stop).
                MobileChoiceDialog.show(this@MobileSeriesActivity, episode.name, "",
                    listOf(if(nowWatched)"Mark as not watched" else "Mark as watched", "Mark all earlier episodes watched",
                        if (savedNow) "Remove download" else "Download", "Open in another app"), -1) { choice ->
                    when(choice) {
                        2 -> { holder.download.performClick(); return@show }
                        3 -> { ExternalMediaHandoff.offer(this@MobileSeriesActivity, db, episode); return@show }
                        0 -> WatchedMarks.set(this@MobileSeriesActivity, episode.sourceId, episode.uid, !nowWatched)
                        1 -> {
                            val list=if(virtualStalkerList)providerEntries.values.toList() else fullItems.toList()
                            val n=SeasonEpisodeOrder.episodeNumber(episode.name,episode.subtitle,episode.stalkerMeta,episode.id)
                            WatchedMarks.setAll(this@MobileSeriesActivity, episode.sourceId,
                                list.filter {SeasonEpisodeOrder.episodeNumber(it.name,it.subtitle,it.stalkerMeta,it.id) <= n}.map { it.uid }, true)
                        }
                    }
                    refreshWatchState()
                }
                true
            }
            val art=item?.artwork.orEmpty()
            if(art.startsWith("http://")||art.startsWith("https://")) {
                holder.artwork.visibility=View.VISIBLE
                holder.artwork.load(art) {
                    crossfade(false)
                    placeholder(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
                    error(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
                }
            } else {
                val still=item?.let { episodeStill[it.uid] }.orEmpty()
                if(still.isNotBlank()) holder.artwork.load(still) { crossfade(false) } else holder.artwork.setImageDrawable(null)
            }
            holder.row.contentDescription=if(item!=null)"Play episode ${item.name}" else "Load episode $fallbackNumber"
            holder.row.setOnClickListener {
                if(virtualStalkerList)playPosition(position) else item?.let {play(it)}
            }
            holder.external.isEnabled = item != null
            holder.external.alpha = if (item == null) 0.3f else 1f
            holder.external.contentDescription = if (item == null) "Episode details loading" else "Open ${item.name} in another app"
            holder.external.setOnClickListener {
                val episode = item ?: return@setOnClickListener
                ExternalMediaHandoff.offer(this@MobileSeriesActivity, db, episode)
            }
            val isSavedOffline = item?.let { OfflineContentStore.contains(this@MobileSeriesActivity, it.sourceId, it.kind, it.uid) } == true
            holder.download.tag = item?.let { "${it.sourceId}:${it.uid}" }
            holder.download.text = if (isSavedOffline) "✓" else "↓"
            holder.download.isEnabled = item != null
            holder.download.alpha = if (item == null) 0.3f else 1f
            holder.download.contentDescription = if (isSavedOffline) "Remove ${item?.name} from offline content" else "Download ${item?.name ?: "episode"} in AUREA"
            holder.download.setOnClickListener {
                val episode = item ?: return@setOnClickListener
                val episodeKey = "${episode.sourceId}:${episode.uid}"
                holder.download.isEnabled = false
                holder.download.text = "…"
                lifecycleScope.launch {
                    try {
                        // Even offline-record lookup/removal can touch storage; never do it in bind/click.
                        val saved = withContext(Dispatchers.IO) {
                            OfflineContentStore.find(this@MobileSeriesActivity, episode.sourceId, episode.kind, episode.uid)
                        }
                        if (saved != null) {
                            withContext(Dispatchers.IO) { OfflineContentStore.remove(this@MobileSeriesActivity, saved) }
                            if (offlineOnly && !virtualStalkerList) {
                                fullEpisodes = fullEpisodes.filterNot { it.sourceId == episode.sourceId && it.uid == episode.uid }
                                setFull(fullEpisodes, newestFirst)
                                if (fullEpisodes.isEmpty()) status.text = "No offline episodes remain for this series"
                            } else if (holder.download.tag == episodeKey) {
                                holder.download.text = "↓"
                                holder.download.contentDescription = "Download ${episode.name} in AUREA"
                            }
                            Toast.makeText(this@MobileSeriesActivity, "Removed ${episode.name} from offline content", Toast.LENGTH_SHORT).show()
                        } else {
                            withContext(Dispatchers.IO) {
                                OfflineDownloadManager.enqueue(this@MobileSeriesActivity, episode, series.uid, series.name, series.artwork)
                            }
                            // Just a short note; progress, pause and cancel are in Downloads.
                            Toast.makeText(this@MobileSeriesActivity, "Downloading… (see Downloads)", Toast.LENGTH_SHORT).show()
                            if (holder.download.tag == episodeKey) {
                                holder.download.text = "◷"
                                holder.download.contentDescription = "Download queued for ${episode.name}"
                            }
                        }
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        Toast.makeText(this@MobileSeriesActivity, "Could not start the download. Check storage and try again.", Toast.LENGTH_LONG).show()
                        if (holder.download.tag == episodeKey) holder.download.text = "↓"
                    } finally {
                        if (holder.download.tag == episodeKey) holder.download.isEnabled = true
                    }
                }
            }
        }

        fun clear() {count=0;fullItems.clear();notifyDataSetChanged()}
        fun setVirtualCount(total:Int) {
            val wasVirtual=virtualStalkerList && fullItems.isEmpty()
            val old=count
            virtualStalkerList=true
            count=total.coerceIn(0,100_000)
            fullItems.clear()
            // A growing total only adds rows: the cards on screen (and the selected one) stay.
            if(wasVirtual && count>=old) { if(old>0)notifyItemRangeChanged(0,old); if(count>old)notifyItemRangeInserted(old,count-old) }
            else notifyDataSetChanged()
        }
        fun refreshAll() { if(itemCount>0) notifyItemRangeChanged(0,itemCount) else notifyDataSetChanged() }
        fun refreshProviderPage(page:Int) {
            requestEpisodeInfo()
            if(providerPageSize<=0)return
            val base=(page-1)*providerPageSize
            val end=(base+providerPageSize).coerceAtMost(providerTotal)
            for(providerIndex in base until end) {
                val display=displayPositionForProvider(providerIndex)
                if(display>=0)notifyItemChanged(display)
            }
        }
        fun setFull(entries:List<MediaEntry>,descending:Boolean) {
            val wasFull=!virtualStalkerList
            val old=fullItems.size
            virtualStalkerList=false
            fullItems.clear()
            fullItems.addAll(MobileEpisodeSortPolicy.sort(entries,descending))
            count=0
            // Same rows updated in place where possible, so the selected card isn't lost.
            val now=fullItems.size
            if(wasFull && old>0 && now>0) {
                notifyItemRangeChanged(0,minOf(old,now))
                if(now>old)notifyItemRangeInserted(old,now-old) else if(old>now)notifyItemRangeRemoved(now,old-now)
            } else notifyDataSetChanged()
            requestEpisodeInfo()
        }
        private fun stableId(value:String):Long {
            var hash=-3750763034362895579L
            value.forEach {ch -> hash=(hash xor ch.code.toLong())*1099511628211L}
            return hash
        }
    }
}
