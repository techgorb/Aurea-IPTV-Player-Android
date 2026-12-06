package com.techgorb.iptv.nativeapp.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.view.inputmethod.InputMethodManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ImageView
import android.graphics.drawable.GradientDrawable
import coil.load
import android.widget.ScrollView
import android.widget.HorizontalScrollView
import android.graphics.Color
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.widget.TextView
import android.widget.CheckBox
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@OptIn(UnstableApi::class)
class BrowserActivity : AppCompatActivity() {
    private lateinit var db: TvDatabase
    private lateinit var repository: CatalogRepository
    // Max two concurrent Xtream JSON directory streams. Large providers may
    // return hundreds of thousands of titles per response; do not start one
    // full-array import for every rail on screen.
    private val xtreamSlots=Semaphore(2)
    private val xtreamImports=mutableMapOf<String,Job>()
    private val xtreamFirstBatch=mutableMapOf<String,CompletableDeferred<Unit>>()
    private val xtreamImportFailures=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun startXtreamImport(source:Source,requestedKind:Kind,category:Category?):CompletableDeferred<Unit> {
        val catId=category?.id?.takeUnless {it=="*" || it=="0"}
        val key="${source.id}|${requestedKind.name}|${catId ?: "*"}"
        xtreamFirstBatch[key]?.let { gate ->
            if(xtreamImports[key]?.isActive==true || key in xtreamImportFailures || gate.isCompleted)
                return gate
        }
        val gate=CompletableDeferred<Unit>()
        xtreamFirstBatch[key]=gate
        xtreamImports[key]=lifecycleScope.launch(Dispatchers.IO) {
            try {
                xtreamSlots.withPermit {
                    val progress=db.vodPageProgress(source.id,requestedKind,catId ?: "*")
                    if(progress?.finished!=true) repository.moreXtream(source,requestedKind,catId) { count ->
                        // First 300 rows are enough to populate a TV poster rail.
                        // Subsequent updates are throttled to avoid focus churn.
                        if(!gate.isCompleted)gate.complete(Unit)
                        if(count<=300 || count%3000<300)lifecycleScope.launch(Dispatchers.Main) {
                            onXtreamBatchReady(source,requestedKind,category)
                        }
                    }
                }
            } catch(cancel:CancellationException) {throw cancel}
            catch(_:Exception) {xtreamImportFailures.add(key)}
            finally {
                gate.complete(Unit)
                withContext(Dispatchers.Main) {onXtreamBatchReady(source,requestedKind,category)}
            }
        }
        return gate
    }

    private fun onXtreamBatchReady(source:Source,requestedKind:Kind,category:Category?) {
        if(kind!=requestedKind || source.id !in visibleSourceIds)return
        if(::vodRails.isInitialized && category!=null)vodRails.onExternalRowsAvailable(category)
        val current=currentCategory ?: return
        if(content.adapter===contentAdapter && !favorites && searchQuery==null &&
            current.id==(category?.id ?: "*") && (current.sourceId<0 || current.sourceId==source.id) &&
            !loadingPage && localExhausted) {
            // Continue the local OFFSET cursor from the last visible row.
            // Existing posters and their focus do not move when the import grows.
            localExhausted=false
            loadNextPage()
        }
    }

    private lateinit var rail: RecyclerView
    private lateinit var shell:LinearLayout
    private lateinit var contentPane:FrameLayout
    private lateinit var previewHost:FrameLayout
    private lateinit var previewPlaceholder:TextView
    private lateinit var menuDivider:View
    private lateinit var categoryDivider:View
    private lateinit var guideDivider:View
    private lateinit var navigationAdapter:NavigationRailAdapter
    private lateinit var searchResults:SearchResultsAdapter
    private var expandedMenu=false
    /** Suppress pagination-related focus escapes, but allow an intentional LEFT into the main menu. */
    private var explicitMenuNavigation=false
    private var categoryVisible=true
    private lateinit var previewView:PlayerView
    private var previewPlayer:ExoPlayer?=null
    private var previewJob:Job?=null
    private var previewHoverJob:Job?=null
    private var previewItem:MediaEntry?=null
    private var previewGeneration=0
    private var previewCandidates:List<String> = emptyList()
    private var previewCandidateIndex=0
    private var previewSourceServer=""
    private var previewFrameRendered=false
    private fun tryNextPreviewFormat(player:ExoPlayer):Boolean {
        if(previewCandidateIndex+1>=previewCandidates.size)return false
        previewCandidateIndex++
        previewPlaceholder.visibility=View.VISIBLE
        previewPlaceholder.text="Trying alternate Live TV format…"
        player.setMediaItem(com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.mediaItem(
            player,previewCandidates[previewCandidateIndex],previewSourceServer))
        player.prepare()
        player.playWhenReady=true
        return true
    }
    private var previewResolver:StalkerProvider?=null
    private var previewResolverSourceId:Long=-1L
    private val channelDigits=StringBuilder()
    private val channelTuneHandler=Handler(Looper.getMainLooper())
    private val tuneChannel=Runnable { tuneChannelNumber() }

    private lateinit var categories: RecyclerView
    private lateinit var categoryHint: TextView
    private lateinit var content: RecyclerView
    private lateinit var loadingHint: TextView
    private lateinit var contentHeader: TextView
    private lateinit var detailsLine:TextView
    private lateinit var vodHero:FrameLayout
    private lateinit var vodHeroPoster:ImageView
    private var heroArtworkJob:Job?=null
    private var heroArtworkKey:String=""
    private lateinit var sortButton: TextView
    private lateinit var searchInput: EditText
    private var typingJob:Job?=null
    private lateinit var categoryPane: FrameLayout
    private lateinit var sourceFilterHost:LinearLayout
    private var sourceFilterFocusId:Long?=null
    private lateinit var epgPane: LinearLayout
    private lateinit var epgTitle: TextView
    private lateinit var epgSchedule: LinearLayout
    private lateinit var fullGuideButton:TextView
    private var epgChannel:MediaEntry?=null
    private val railPageTrackers=mutableMapOf<String,VodPageTracker>()
    private lateinit var epgRepository:EpgRepository
    private var epgJob:Job?=null
    private var guideGeneration=0
    private lateinit var categoryAdapter: TvListAdapter<Category>
    private lateinit var contentAdapter: TvListAdapter<MediaEntry>
    private lateinit var vodRails: VodRailsAdapter
    private var vodSort=VodSort.NAME_ASC
    private var activeSource: Source? = null
    @Volatile private var visibleSourceIds:Set<Long> = emptySet()
    private fun browsingSources():List<Source> = SourceSelection.selected(this,db.sources()).also { sources ->
        // Filtering every poster must not query SQLite for the source directory.
        visibleSourceIds=sources.map {it.id}.toSet()
    }
    private fun sourceOf(category:Category?):Source? =
        category?.sourceId?.takeIf{it>0L}?.let(db::source) ?: activeSource
    private fun catIdentity(cat:Category?):String = "${cat?.sourceId ?: -1L}|${cat?.id ?: "*"}"
    private fun allSelectedCategory():Boolean = currentCategory?.id=="*" && currentCategory?.sourceId==-1L
    private fun combinedSources():Boolean = browsingSources().size>1 && allSelectedCategory()
    private fun refreshSourceChecks() {
        if(!::sourceFilterHost.isInitialized)return
        sourceFilterHost.removeAllViews()
        val saved=db.sources()
        val enabled=SourceSelection.enabled(this,saved)
        sourceFilterHost.visibility=if(saved.size>1)View.VISIBLE else View.GONE
        if(saved.size<=1)return
        sourceFilterHost.addView(TvUi.text(this,"VISIBLE SOURCES",10.5f,true).apply {
            setTextColor(TvUi.grey)
            setPadding(TvUi.dp(this@BrowserActivity,10),TvUi.dp(this@BrowserActivity,7),0,0)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,28)))
        enabled.forEach {source ->
            val check=CheckBox(this).apply {
                text=source.name; textSize=12.5f
                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                setTextColor(TvUi.white)
                isChecked=SourceSelection.selectedIds(this@BrowserActivity,saved).contains(source.id)
                isFocusable=true
                contentDescription="Show ${source.name}"
                setOnCheckedChangeListener {_,checked ->
                    sourceFilterFocusId=source.id
                    SourceSelection.toggleSelected(this@BrowserActivity,db.sources(),source.id,checked)
                    activeSource=browsingSources().firstOrNull()
                    railPageTrackers.clear()
                    stopPreview(clear=true)
                    loadCategories()
                }
            }
            sourceFilterHost.addView(check,LinearLayout.LayoutParams(-1,TvUi.dp(this,42)))
            if(sourceFilterFocusId==source.id)check.post {
                if(sourceFilterFocusId==source.id && check.isAttachedToWindow) {
                    check.requestFocus()
                    sourceFilterFocusId=null
                }
            }
        }
        if(enabled.isEmpty())sourceFilterHost.addView(TvUi.text(this,"All sources disabled in Settings",12f))
    }
    private var catalogRevisionSeen:Long=-1L
    private var kind = Kind.LIVE
    private var favorites = false
    private var currentCategory: Category? = null
    private var searchQuery: String? = null
    private var pageOffset = 0
    private var listJob: Job? = null
    private var searchJob: Job? = null
    private var listGeneration = 0
    private var categorySampleJob:Job?=null
    private var categoryGeneration = 0
    private var loadingPage = false
    private var localExhausted = false
    private var remoteEnded = false
    private var sweepDone = false
    private var emptyExpansionBatches=0
    private var expansionPaused=false
    private var pageTracker = VodPageTracker()
    // Two in-flight HTTP page calls, up to four ordered pages prepared ahead.
    // Network and SQLite work run off main; results are committed in page order
    // so a fast response from page N+1 cannot invalidate pagination state.
    private val inFlightVodPages = mutableMapOf<Int,Job>()
    private val readyVodPages = sortedMapOf<Int,CatalogRepository.PagedResult>()
    private var nextVodToRequest = 1
    private var nextVodToDisplay = 1
    private var pageFetchFailed = false
    private var firstRemotePage = true
    private var emptyVodPages = 0
    private var expansionJob: Job? = null
    private var pendingFocusPosition = -1
    private var lastContentFocusIndex=0
    // Preserve the same card when moving VOD → menu → categories → VOD.
    private var lastFocusedVodCard:View?=null
    private var lastFocusedVodCategory:String?=null
    private fun rememberContentFocus() {
        val focused=currentFocus
        if(focused!=null && inside(focused,content)) {
            lastFocusedVodCard=focused
            lastFocusedVodCategory=catIdentity(currentCategory)
        }
    }
    private val vodCategoryRequests = mutableSetOf<String>()
    private var focusContentAfterLoad = false
    private var sectionGuardRuns=0
    /** Opening Live TV / Movies / Series must always end with categories AND titles on screen.
     * If any async race hides the pane, empties the list or drops focus, repair it (bounded). */
    private val sectionGuard=Runnable {
        if(isFinishing || !::categories.isInitialized || searchInput.visibility==View.VISIBLE)return@Runnable
        sectionGuardRuns++
        val menuIntended=explicitMenuNavigation || (expandedMenu && rail.hasFocus())
        val contentIntended=!categoryPreviewActive && content.hasFocus()
        if(menuIntended || contentIntended || browsingSources().isEmpty())return@Runnable
        if(categoryPane.visibility!=View.VISIBLE || !categoryVisible || expandedMenu)
            setNavigationState(menu=false,categoriesOpen=true,force=true)
        if(categoryAdapter.itemCount==0) {
            if(sectionGuardRuns<=2)loadCategories()
            return@Runnable
        }
        if(content.adapter!==vodRails && (content.adapter?.itemCount ?: 0)==0 &&
            !loadingPage && listJob?.isActive!=true && sectionGuardRuns<=2)loadItems()
        if(!categories.hasFocus() && !content.hasFocus() && categoryVisible)
            categoryAdapter.focusIndex(categories,categoryFocusIndex.coerceIn(0,categoryAdapter.itemCount-1))
    }
    private fun armSectionGuard() {
        if(!::categories.isInitialized)return
        sectionGuardRuns=0
        categories.removeCallbacks(sectionGuard)
        longArrayOf(300L,900L,2200L).forEach {categories.postDelayed(sectionGuard,it)}
    }
    private var staleUntilFirstPage=false
    /** Last known category directory per section so re-entry mounts rails/grid instantly. */
    private val categoryCache=object:LinkedHashMap<String,List<Category>>(8,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,List<Category>>?)=size>8
    }
    private val focusWatchdog=Runnable {
        if(isFinishing || !::categories.isInitialized || searchInput.visibility==View.VISIBLE)return@Runnable
        val menuIntended=expandedMenu && rail.hasFocus()
        val somethingFocused=categories.hasFocus() || content.hasFocus() || menuIntended ||
            inside(currentFocus,epgPane) || inside(currentFocus,sortButton) || inside(currentFocus,sourceFilterHost)
        if(somethingFocused)return@Runnable
        // Focus fell into a gap (adapter swap, collapsing rail): recover to the pane the user is in.
        if((content.adapter?.itemCount ?: 0)>0 && !categoryPreviewActive && !categoryVisible)focusVisibleContent()
        else if(categoryAdapter.itemCount>0) {
            setNavigationState(menu=false,categoriesOpen=true)
            categoryAdapter.focusIndex(categories,categoryFocusIndex.coerceIn(0,categoryAdapter.itemCount-1))
        }
    }
    private fun armFocusWatchdog() {
        if(!::categories.isInitialized)return
        categories.removeCallbacks(focusWatchdog)
        categories.postDelayed(focusWatchdog,450L)
        categories.postDelayed(focusWatchdog,1500L)
    }
    private var focusCategoryAfterLoad = false
    private var categoryFocusJob:Job?=null
    private var previewedCategoryKey:String?=null
    // A category preview is data-only. It must never restore the poster cursor
    // or request focus until the user explicitly presses Right/OK.
    private var categoryPreviewActive=false
    private var categoryFocusIndex=0
    private var lastFocusedCategoryIdentity:String?=null
    private var lastFocusedCategoryKind:Kind?=null
    private var lastFocusedCategoryFavorites=false
    private var searchTermActive=""
    private val searchFound=LinkedHashMap<String,MediaEntry>()
    private val searchLocalCursors=mutableMapOf<Pair<Long,Kind>,Long>()
    private val searchLocalDone=mutableSetOf<Pair<Long,Kind>>()
    private data class RemoteSearchCursor(
        val category:String="0",var module:String="vod",var fallbackIndex:Int=0,
        var page:Int=1,var signature:String="",var emptyPages:Int=0,
        var errors:Int=0,var done:Boolean=false
    )
    private val stalkerSearchModuleOrder=listOf("vod","series","movie")
    private val searchRemote=linkedMapOf<String,RemoteSearchCursor>()
    private var searchLoadInProgress=false
    private var searchUncertain=false
    private var searchAutoRounds=0
    private val screenDp by lazy {resources.displayMetrics.widthPixels/resources.displayMetrics.density}
    private val railWidthDp by lazy {if(screenDp<850f)54 else 62}
    private val categoryWidthDp by lazy {if(screenDp<850f)187 else if(screenDp<1050f)220 else 246}
    // The video and guide get the remaining screen, not a fixed 200dp sidebar.
    private val posterCardWidthDp by lazy {PosterSizing.widthForScreen(screenDp,railWidthDp)}
    private val liveListWidthDp by lazy { (screenDp*0.29f).toInt().coerceIn(285,435) }
    // Fixed content canvas: category/menu focus must not repack VOD items into
    // different rows. The portion outside the TV viewport is simply clipped.
    private fun vodCanvasWidthDp():Int =
        (screenDp-railWidthDp-3f).toInt().coerceAtLeast(posterCardWidthDp)
    private fun gridColumns():Int = PosterSizing.columnsForViewport(
        (vodCanvasWidthDp()-18).coerceAtLeast(1),posterCardWidthDp)
    private fun syncFixedPosterGrid() {
        val lm=content.layoutManager as? GridLayoutManager ?: return
        if(content.adapter!==contentAdapter || kind==Kind.LIVE)return
        val columns=gridColumns()
        if(lm.spanCount!=columns)lm.spanCount=columns
    }
    private fun fixVodCanvasWidth() {
        if(!::contentPane.isInitialized || kind==Kind.LIVE || favorites)return
        val params=contentPane.layoutParams as? LinearLayout.LayoutParams ?: return
        val fixedWidth=TvUi.dp(this,vodCanvasWidthDp())
        if(params.width!=fixedWidth || params.weight!=0f) {
            params.width=fixedWidth
            params.weight=0f
            contentPane.layoutParams=params
        }
    }
    private var requestedReturnIndex = -1
    private val categoryPositions=mutableMapOf<String,Int>()
    private fun categoryKey():String="${browseKey()}:${catIdentity(currentCategory)}"
    /** In-memory per-section cursor. Nothing is written to the provider on D-pad movement. */
    private data class BrowsePosition(val categoryId:String, val row:Int)
    private val browsePositions = mutableMapOf<String,BrowsePosition>()
    private fun browseKey():String = "${browsingSources().joinToString(",") {it.id.toString()}}:${if(favorites) "FAVORITES" else kind.name}"
    private fun rememberBrowsingPosition() {
        if(!::content.isInitialized || !::contentAdapter.isInitialized)return
        val focused=currentFocus?.let {content.findContainingViewHolder(it)}
        val pos=focused?.bindingAdapterPosition?.takeIf {it!=RecyclerView.NO_POSITION}
            ?: (content.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()
            ?: 0
        val section=browseKey()
        val saved=BrowsePosition(catIdentity(currentCategory),pos.coerceAtLeast(0))
        browsePositions[section]=saved
        categoryPositions[categoryKey()]=saved.row
        // Keep a tiny, credential-free cursor across Home -> Browser activity
        // recreation. Never serialize the whole list or scroll on each key event.
        getSharedPreferences("tv_browse_cursor",MODE_PRIVATE).edit()
            .putString("category:$section",saved.categoryId)
            .putInt("position:$section",saved.row)
            .apply()
    }
    private val mainMenu = listOf("Home","Live TV","Movies","Series","Favorites","Search","Settings")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = TvDatabase(this)
        repository = CatalogRepository(db)
        epgRepository = EpgRepository(db)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val container = LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            setBackgroundColor(TvUi.background)
        }
        shell=container
        rail = TvUi.paneList(this).apply {
            setPadding(TvUi.dp(this@BrowserActivity,4),TvUi.dp(this@BrowserActivity,24),
                TvUi.dp(this@BrowserActivity,4),TvUi.dp(this@BrowserActivity,12))
        }
        rail.setBackgroundColor(TvUi.railBackground)
        categories = TvUi.paneList(this)
        content = TvUi.paneList(this)
        content.addOnLayoutChangeListener {_,left,_,right,_,oldLeft,_,oldRight,_->
            if(right-left!=oldRight-oldLeft && ::contentAdapter.isInitialized)
                content.post {syncFixedPosterGrid()}
        }
        container.addView(rail, LinearLayout.LayoutParams(TvUi.dp(this,railWidthDp),-1))
        menuDivider=View(this).apply {setBackgroundColor(Color.TRANSPARENT)}
        container.addView(menuDivider)
        categoryPane = FrameLayout(this)
        categories.setBackgroundColor(Color.TRANSPARENT)
        applyCategoryOpacity()
        val categoryStack=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        sourceFilterHost=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(225,17,21,26))
        }
        categoryStack.addView(sourceFilterHost,LinearLayout.LayoutParams(-1,-2))
        val categoryBody=FrameLayout(this)
        categoryBody.addView(categories,FrameLayout.LayoutParams(-1,-1))
        categoryStack.addView(categoryBody,LinearLayout.LayoutParams(-1,0,1f))
        categoryPane.addView(categoryStack,FrameLayout.LayoutParams(-1,-1))
        categoryHint = TvUi.text(this,"No channels loaded.\nOpen Sources to retry the scan.",13f).apply {
            setPadding(TvUi.dp(this@BrowserActivity,15),TvUi.dp(this@BrowserActivity,30),TvUi.dp(this@BrowserActivity,15),0)
            setTextColor(TvUi.grey)
            isFocusable=false
            visibility=View.GONE
        }
        categoryBody.addView(categoryHint, FrameLayout.LayoutParams(-1,-2))
        container.addView(categoryPane, LinearLayout.LayoutParams(TvUi.dp(this,categoryWidthDp),-1))
        categoryDivider=View(this).apply {setBackgroundColor(Color.TRANSPARENT)}
        container.addView(categoryDivider)
        contentPane=FrameLayout(this)
        contentPane.addView(content,FrameLayout.LayoutParams(-1,-1))
        vodHero=FrameLayout(this).apply {
            background=AureaStyle.backdrop(this@BrowserActivity,false,15)
            visibility=View.GONE
            isFocusable=false
        }
        contentPane.addView(vodHero,FrameLayout.LayoutParams(-1,TvUi.dp(this,82),Gravity.TOP).apply {
            leftMargin=TvUi.dp(this@BrowserActivity,8)
            rightMargin=TvUi.dp(this@BrowserActivity,8)
        })
        vodHeroPoster=ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            visibility=View.GONE
            isFocusable=false
            contentDescription="Highlighted title artwork"
        }
        vodHero.addView(vodHeroPoster,FrameLayout.LayoutParams(TvUi.dp(this,48),TvUi.dp(this,68),Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin=TvUi.dp(this@BrowserActivity,13)
        })
        vodHero.addView(TvUi.text(this,"EXPLORE   /   YOUR LIBRARY",10f,true).apply {setTextColor(TvUi.accent)},
            FrameLayout.LayoutParams(-1,TvUi.dp(this,24),Gravity.TOP).apply {
                leftMargin=TvUi.dp(this@BrowserActivity,17)
                topMargin=TvUi.dp(this@BrowserActivity,10)
                rightMargin=TvUi.dp(this@BrowserActivity,85)
            })
        contentHeader=TvUi.text(this,"LIVE TV",13f,true).apply {
            maxLines=2
            setPadding(TvUi.dp(this@BrowserActivity,18),0,TvUi.dp(this@BrowserActivity,119),0)
            isFocusable=false
        }
        content.setPadding(TvUi.dp(this,9),TvUi.dp(this,68),TvUi.dp(this,9),TvUi.dp(this,9))
        contentPane.addView(contentHeader,FrameLayout.LayoutParams(-1,TvUi.dp(this,44),Gravity.TOP))
        detailsLine=TvUi.text(this,"Browse a title",12f).apply {
            setPadding(TvUi.dp(this@BrowserActivity,18),0,TvUi.dp(this@BrowserActivity,18),0)
            setTextColor(TvUi.grey)
            isFocusable=false
        }
        contentPane.addView(detailsLine,FrameLayout.LayoutParams(-1,TvUi.dp(this,26),Gravity.TOP).apply {
            topMargin=TvUi.dp(this@BrowserActivity,42)
        })
        sortButton=TvUi.focusableText(this,"⇅  Sort",13f).apply {
            gravity=Gravity.CENTER
            visibility=View.GONE
            setOnClickListener {showVodSort()}
        }
        contentPane.addView(sortButton,FrameLayout.LayoutParams(TvUi.dp(this,94),TvUi.dp(this,41),Gravity.TOP or Gravity.END).apply {
            topMargin=TvUi.dp(this@BrowserActivity,4)
            rightMargin=TvUi.dp(this@BrowserActivity,101)
        })
        searchInput=EditText(this).apply {
            hint="Search channels, movies, series…"
            setSingleLine(true)
            isFocusable=true
            isFocusableInTouchMode=true
            inputType=android.text.InputType.TYPE_CLASS_TEXT
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            textSize=15f
            setTextColor(TvUi.white)
            setHintTextColor(TvUi.grey)
            setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_field)
            setPadding(TvUi.dp(this@BrowserActivity,14),0,TvUi.dp(this@BrowserActivity,14),0)
            visibility=View.GONE
            addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                    typingJob?.cancel()
                    val term=s?.toString().orEmpty().trim()
                    // Local indexed titles appear on every keystroke. Only
                    // provider requests are debounced within searchAllVod().
                    if(term.length>=2)searchAllVod(term)
                    else {
                        ++listGeneration
                        searchJob?.cancel()
                        searchTermActive=""
                        searchFound.clear()
                        searchLocalCursors.clear()
                        searchLocalDone.clear()
                        searchRemote.clear()
                        searchLoadInProgress=false
                        searchResults.submit(emptyList())
                        loadingHint.visibility=View.GONE
                    }
                }
                override fun afterTextChanged(s:Editable?) {}
            })
        }
        contentPane.addView(searchInput,FrameLayout.LayoutParams(-1,TvUi.dp(this,43),Gravity.TOP))
        loadingHint=TvUi.text(this,"Loading more titles…",14f).apply {
            setPadding(TvUi.dp(this@BrowserActivity,15),TvUi.dp(this@BrowserActivity,7),
                TvUi.dp(this@BrowserActivity,15),TvUi.dp(this@BrowserActivity,7))
            setTextColor(TvUi.white)
            setBackgroundColor(TvUi.panel)
            isFocusable=false
            visibility=View.GONE
        }
        contentPane.addView(loadingHint,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END))
        // Remote key legend: long-press OK and the Menu key were invisible features.
        contentPane.addView(TvUi.text(this,"OK  Open     Hold OK / Red  Favourite     Yellow  Search     Green  Sort",13f).apply {
            setTextColor(TvUi.grey);isFocusable=false
            setPadding(TvUi.dp(this@BrowserActivity,14),0,0,TvUi.dp(this@BrowserActivity,4))
        },FrameLayout.LayoutParams(-2,TvUi.dp(this,26),Gravity.BOTTOM or Gravity.START))
        // An empty pane must never look dead: centre the status message while nothing is listed,
        // keep the small corner toast once rows exist.
        loadingHint.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun afterTextChanged(s:Editable?) {
                val empty=(content.adapter?.itemCount ?: 0)==0
                (loadingHint.layoutParams as FrameLayout.LayoutParams).gravity=
                    if(empty)Gravity.CENTER else (Gravity.BOTTOM or Gravity.END)
                loadingHint.textSize=if(empty)20f else 14f
            }
        })
        container.addView(contentPane,LinearLayout.LayoutParams(TvUi.dp(this,liveListWidthDp),-1))
        epgPane=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@BrowserActivity,20),TvUi.dp(this@BrowserActivity,10),
                TvUi.dp(this@BrowserActivity,20),TvUi.dp(this@BrowserActivity,13))
            background=AureaStyle.backdrop(this@BrowserActivity,false,0)
            isFocusable=false
        }
        epgTitle=TvUi.text(this,"SELECT A CHANNEL",16f,true).apply {
            maxLines=1
            setTextColor(TvUi.white)
        }
        val guideHeader=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        guideHeader.addView(epgTitle,LinearLayout.LayoutParams(0,TvUi.dp(this,42),1f))
        fullGuideButton=TvUi.focusableText(this,"Guide  ›",12f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {openFullGuide()}
        }
        guideHeader.addView(fullGuideButton,LinearLayout.LayoutParams(TvUi.dp(this,106),TvUi.dp(this,37)))
        epgPane.addView(guideHeader,LinearLayout.LayoutParams(-1,TvUi.dp(this,44)))
        previewHost=FrameLayout(this).apply {
            background=AureaStyle.backdrop(this@BrowserActivity,false,18)
            // The preview intentionally uses the same SurfaceView renderer as
            // full-screen playback. Never clip/reparent the decoder surface.
            clipChildren=false
            clipToOutline=false
            isFocusable=false
        }
        previewPlaceholder=TvUi.text(this,"▶  Select a channel to preview",16f).apply {
            gravity=Gravity.CENTER
            maxLines=3
            setTextColor(TvUi.grey)
            isFocusable=false
        }
        previewHost.addView(previewPlaceholder,FrameLayout.LayoutParams(-1,-1))
        previewView=(layoutInflater.inflate(
            com.techgorb.iptv.nativeapp.R.layout.aurea_live_preview_player,previewHost,false) as PlayerView).apply {
            useController=false
            resizeMode=androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            visibility=View.VISIBLE
            setBackgroundColor(Color.BLACK)
            isFocusable=false  // The channel row owns focus; no invisible player focus target.
            contentDescription="Selected channel preview"
            setOnClickListener {previewItem?.let(::play)}
        }
        previewHost.addView(previewView,FrameLayout.LayoutParams(-1,-1))
        // A small non-blocking status STRIP, not a full-frame overlay. The
        // SurfaceView must remain attached and visible while decoding video.
        previewPlaceholder.setBackgroundColor(Color.argb(195,11,13,16))
        previewPlaceholder.setPadding(TvUi.dp(this,12),0,TvUi.dp(this,12),0)
        previewHost.removeView(previewPlaceholder)
        previewHost.addView(previewPlaceholder,FrameLayout.LayoutParams(-1,TvUi.dp(this,48),Gravity.BOTTOM))
        epgPane.addView(previewHost,LinearLayout.LayoutParams(-1,0,1f).apply {
            bottomMargin=TvUi.dp(this@BrowserActivity,13)
        })
        epgPane.addView(TvUi.text(this,"NOW & NEXT    /    GUIDE",12f,true).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,33)))
        epgSchedule=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            isFocusable=false
        }
        epgPane.addView(HorizontalScrollView(this).apply {
            isFocusable=false
            isHorizontalScrollBarEnabled=false
            addView(epgSchedule)
            overScrollMode=View.OVER_SCROLL_NEVER
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,159)))
        epgPane.addView(TvUi.text(this,"OK  Watch    ·    OK again  Full screen    ·    Back  Categories",14f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,33)))
        guideDivider=View(this).apply {setBackgroundColor(Color.TRANSPARENT)}
        container.addView(guideDivider)
        container.addView(epgPane,TvUi.weight(1f))
        epgMessage("Select a channel to see its schedule")
        setContentView(container)
        navigationAdapter=NavigationRailAdapter(mainMenu,selected={when {favorites->"Favorites";kind==Kind.LIVE->"Live TV";kind==Kind.MOVIE->"Movies";else->"Series"}},onOpen=::action)
        rail.adapter=navigationAdapter
        categoryAdapter = TvListAdapter<Category>(label={it.name},onClick={ category -> chooseCategory(category) },
            onLongClick={category ->
                if(category.id!="*" && category.id!="0") {
                    val source=sourceOf(category)
                    if(source!=null && category.sourceId>0L) {
                        if(!ParentalControls.configured(this)) {
                            Toast.makeText(this,"Set a parental PIN in Settings first",Toast.LENGTH_LONG).show()
                        } else {
                            TvUi.choices(this,"Category · ${category.name}",
                                listOf("Hide & lock category", "Cancel")) {selected ->
                                if(selected==0)ParentalControls.askPin(this,"Parental PIN") {
                                    ParentalControls.setLocked(this,source.id,kind,category.id,true)
                                    loadCategories()
                                }
                            }
                        }
                    }
                }
            },onFocusedPosition={index, _ ->
                categoryFocusIndex=index
                categoryAdapter.data().getOrNull(index)?.let {cat ->
                    lastFocusedCategoryIdentity=catIdentity(cat)
                    lastFocusedCategoryKind=kind
                    lastFocusedCategoryFavorites=favorites
                    val section=when(kind) {Kind.LIVE->"Live TV";Kind.MOVIE->"Movies";Kind.SERIES->"Series"}
                    contentHeader.text="$section  ·  ${cat.name}"
                    // Category navigation is browse-first. A short debounce keeps
                    // fast D-pad repeats from starting obsolete provider calls.
                    categoryFocusJob?.cancel()
                    categoryFocusJob=lifecycleScope.launch {
                        delay(130)
                        if(categories.hasFocus() && cat in categoryAdapter.data())previewCategory(cat)
                    }
                }
            },compactPlain=true,centerFocusedRow={true})
        categories.adapter = categoryAdapter
        contentAdapter = TvListAdapter<MediaEntry>(label={item ->
            if(searchInput.visibility==View.VISIBLE) {
                val section=when(item.kind){Kind.LIVE->"CHANNEL";Kind.MOVIE->"MOVIE";Kind.SERIES->"SERIES"}
                "$section  ·  ${item.name}"
            } else item.name
        },onClick={ item -> chooseItem(item) },onLongClick={ item ->
            ContentActions.show(this@BrowserActivity,item) {
                if(favorites) loadCategories() else contentAdapter.notifyDataSetChanged()
            }
        },artwork={it.artwork},numbered={kind==Kind.LIVE && !favorites},
          posterWidthDp=posterCardWidthDp,
          cornerActionIcon={ if(db.favorite(it)) "♥" else "♡" },
          cornerActionActive={ db.favorite(it) },
          onCornerAction={ item ->
              val added=db.toggleFavorite(item)
              Toast.makeText(this,if(added)"Added to favourites" else "Removed from favourites",Toast.LENGTH_SHORT).show()
          },onFocusedPosition={index,total ->
            lastContentFocusIndex=index
            if(kind==Kind.LIVE) contentAdapter.data().getOrNull(index)?.let(::previewEpg)
            else {
                contentAdapter.data().getOrNull(index)?.let(::describeVod)
                if(total>0 && index>=total-VodPrefetchPolicy.LOOK_AHEAD_ITEMS)loadNextPage()
            }
        },centerFocusedRow={kind==Kind.LIVE && !favorites},onHorizontalDpad={_,index,direction ->
            val span=(content.layoutManager as? GridLayoutManager)?.spanCount ?: 1
            val target=index+direction
            if(direction>0 && kind==Kind.LIVE) {
                false // Preserve the existing Live TV preview/guide navigation.
            } else {
                if(direction<0 && index%span==0) {
                    showCategories()
                }
                else if(direction>0 && (index%span==span-1 || target>=contentAdapter.itemCount)) {
                // Do not move focus into another pane at a paging boundary.
                if(target>=contentAdapter.itemCount && !loadingPage && !remoteEnded && canFetchVod())loadNextPage()
                } else if(target in 0 until contentAdapter.itemCount)contentAdapter.focusIndex(content,target)
                true
            }
        })
        content.adapter = contentAdapter
        searchResults=SearchResultsAdapter(onOpen=::chooseItem,onNeedMore=::loadMoreSearch)
        vodRails=VodRailsAdapter(lifecycleScope,
            loadPage={ cat,offset,limit,foreground ->
                val source=sourceOf(cat) ?: return@VodRailsAdapter VodRailsAdapter.RailPage(emptyList(),false)
                val requestedKind=kind
                val fromCache=withContext(Dispatchers.IO) {
                    db.railMedia(source.id,requestedKind,cat.id,limit=limit,offset=offset)
                }
                val priorProgress=withContext(Dispatchers.IO) {
                    db.vodPageProgress(source.id,requestedKind,cat.id)
                }
                if(offset==0 && fromCache.isNotEmpty()) {
                    // First paint must not wait for provider prefetch or pagination.
                    VodRailsAdapter.RailPage(fromCache.filter(::isVisibleMedia),priorProgress?.finished!=true || fromCache.size>=limit)
                } else if(com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.providerSource(this@BrowserActivity,source)!=null && fromCache.size<limit) {
                    val progress=withContext(Dispatchers.IO) { db.vodPageProgress(source.id,requestedKind,cat.id) }
                    if(progress?.finished!=true) {
                        // Do not block this rail until a 200K-item JSON response
                        // finishes; paint the first SQLite batch immediately.
                        val first=startXtreamImport(source,requestedKind,cat)
                        withTimeoutOrNull(2_500L) {first.await()}
                    }
                    val refreshed=withContext(Dispatchers.IO) {
                        db.railMedia(source.id,requestedKind,cat.id,limit=limit,offset=offset)
                    }
                    VodRailsAdapter.RailPage(refreshed.filter(::isVisibleMedia),refreshed.size>=limit)
                } else if(source.type!=SourceType.STALKER || fromCache.size>=limit) {
                    VodRailsAdapter.RailPage(fromCache.filter(::isVisibleMedia),fromCache.size>=limit)
                } else {
                    // First retrieve a small page from the selected category. Mixed
                    // Stalker libraries can return only the opposite media kind on
                    // page 1, so use at most three *bounded* empty-kind probes.
                    val progress=withContext(Dispatchers.IO) {
                        db.vodPageProgress(source.id,requestedKind,cat.id)
                    }
                    // Provider pages that contained the opposite kind are still
                    // meaningful progress. Never rewind them automatically.
                    var page=(progress?.page ?: 0)+1
                    var finished=progress?.finished==true
                    var attempts=0
                    val found=LinkedHashMap<String,MediaEntry>()
                    fromCache.forEach {found[it.uid]=it}
                    var failed=false
                    val maxProbes=if(foreground)VodRailFetchPolicy.MAX_FOREGROUND_EMPTY_KIND_PROBES
                        else VodRailFetchPolicy.MAX_BACKGROUND_EMPTY_KIND_PROBES
                    while(!finished && !failed && attempts<maxProbes) {
                        // Scrolling a focused rail asks for two consecutive provider pages at
                        // once; Stalker pages are independent, so this halves the wait.
                        val width=if(foreground && offset>0 && attempts+1<maxProbes)2 else 1
                        val responses=coroutineScope {
                            (0 until width).map {i ->
                                async {runCatching {repository.moreStalker(source,requestedKind,cat.id,page+i)}}
                            }.awaitAll()
                        }
                        responses.forEach {r -> r.exceptionOrNull()?.let {e -> if(e is CancellationException)throw e}}
                        var consumed=0
                        for(result in responses) {
                            val response=result.getOrNull()
                            if(response==null) {
                                if(consumed==0)failed=true // only the first page failing is a failure
                                break
                            }
                            attempts++;consumed++
                            response.entries.filter {cat.id=="*" || it.categoryId==cat.id || cat.id in it.extraCategoryIds}.forEach {found[it.uid]=it}
                            val trackerKey="${source.id}:${requestedKind.name}:${cat.id}"
                            finished=railPageTrackers.getOrPut(trackerKey){VodPageTracker()}
                                .exhausted(page,response.serverPageSignature,response.hasMore)
                            withContext(Dispatchers.IO) {
                                db.putVodPageProgress(source.id,requestedKind,cat.id,page,finished)
                            }
                            page++
                            if(finished)break
                        }
                        if(failed || finished || found.size>=com.techgorb.iptv.nativeapp.data.VodRailPriorityPolicy.pageTarget(offset,limit) || attempts>=maxProbes)break
                    }
                    // SQLite sorts globally and inserting newly fetched titles can
                    // shift OFFSET boundaries. Include fresh IDs directly in this
                    // response, avoiding a missing first row or duplicate-only page.
                    val refreshed=withContext(Dispatchers.IO) {
                        db.railMedia(source.id,requestedKind,cat.id,limit=limit,offset=offset)
                    }
                    refreshed.forEach {found.putIfAbsent(it.uid,it)}
                    VodRailsAdapter.RailPage(found.values.filter(::isVisibleMedia),
                        (failed || !finished || refreshed.size>=limit),failed)
                }
            },openCategory={chooseCategory(it)},openItem={chooseItem(it)},onHighlight={describeVod(it)},
            onFavorite={item ->
                val added=db.toggleFavorite(item)
                Toast.makeText(this,if(added)"Added to favourites" else "Removed from favourites",Toast.LENGTH_SHORT).show()
            },isFavorite={item -> db.favorite(item)},
            onFavoriteLongPress={item -> ContentActions.show(this@BrowserActivity,item) { contentAdapter.notifyDataSetChanged() }},
            retryCategory={cat ->
                sourceOf(cat)?.let {src ->
                    if(src.type==SourceType.STALKER) {
                        db.resetVodPageProgress(src.id,kind,cat.id)
                        railPageTrackers.remove("${src.id}:${kind.name}:${cat.id}")
                    }
                }
            },onNavigateToMenu={showCategories()})
        // A source or media-kind change must never reuse another library's rails.
        content.addOnScrollListener(object: RecyclerView.OnScrollListener() {
            override fun onScrolled(list:RecyclerView,dx:Int,dy:Int) {
                val lm=list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager ?: return
                if(dy>0 && content.adapter===contentAdapter &&
                    lm.findLastVisibleItemPosition()>=contentAdapter.itemCount-VodPrefetchPolicy.LOOK_AHEAD_ITEMS) loadNextPage()
            }
        })
        // Explicit return destinations; Android handles normal repeated D-pad movement natively.
        categories.setOnKeyListener { _,key,event ->
            if(event.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_DPAD_LEFT) { showMenu();true } else false
        }
        content.setOnKeyListener { _,key,event ->
            if(event.action == KeyEvent.ACTION_DOWN && key == KeyEvent.KEYCODE_BACK) { showCategories();true } else false
        }
        // Resize panes only when the focus *enters another pane*, never per scroll event.
        // The same RecyclerViews and adapters remain mounted across transitions.
        container.viewTreeObserver.addOnGlobalFocusChangeListener {previous,next ->
            // The selected pane is authoritative. Layout, adapter replacement and
            // async category discovery can temporarily shift focus; that must not
            // collapse Categories or re-expand the menu after a section is opened.
            if(categoryPreviewActive && categoryVisible &&
                searchInput.visibility!=View.VISIBLE && inside(next,content)) {
                categories.post {
                    if(categoryPreviewActive && categoryVisible && !isFinishing &&
                        categoryAdapter.itemCount>0)
                        categoryAdapter.focusIndex(categories,categoryFocusIndex)
                }
                return@addOnGlobalFocusChangeListener
            }
            if(!explicitMenuNavigation && !categoryPreviewActive && searchInput.visibility!=View.VISIBLE &&
                inside(previous,content) && (inside(next,rail) || inside(next,categories))) {
                // RecyclerView may detach the focused card at a pagination boundary.
                // That isn't a request to open another pane. Only BACK or explicit
                // navigation from Categories may change focus to a different pane.
                content.post {
                    if(!isFinishing && (content.adapter?.itemCount ?: 0)>0) {
                        if(content.adapter===searchResults) searchResults.restoreFocus(content)
                        else focusVisibleContent()
                    }
                }
                return@addOnGlobalFocusChangeListener
            }
            when {
                inside(next,rail) -> {
                    // Only an intentional menu transition can expand the menu.
                    // The selected menu item may briefly retain focus while its
                    // labels are hidden; this is NOT a new menu request.
                    if(explicitMenuNavigation || expandedMenu) {
                        explicitMenuNavigation=false
                        setNavigationState(menu=true,categoriesOpen=false)
                    }
                }
                inside(next,categories) -> if(searchInput.visibility!=View.VISIBLE &&
                    !expandedMenu) setNavigationState(menu=false,categoriesOpen=true)
                inside(next,content) || inside(next,searchInput) || inside(next,sortButton) ||
                    inside(next,previewView) -> {
                    if(!categoryPreviewActive && !expandedMenu)
                        setNavigationState(menu=false,categoriesOpen=false)
                }
            }
        }
        catalogRevisionSeen=getSharedPreferences("native_tv_sources",MODE_PRIVATE).getLong("catalog_revision",0L)
        activeSource = preferredSource()
        // Apply the requested section before building the catalog. Previously
        // this launched Live TV and immediately canceled it to open Movies,
        // causing wasted SQLite work and transient focus resets.
        val initialSection=intent.getStringExtra("open_section")
        when(initialSection) {
            "Movies" -> kind=Kind.MOVIE
            "Series" -> kind=Kind.SERIES
            "Favorites" -> favorites=true
        }
        focusCategoryAfterLoad=initialSection in listOf("Live TV","Movies","Series","Favorites")
        if(activeSource == null && db.sources().isEmpty()) openSourceEditor()
        else {
            // A saved library with all sources explicitly unchecked is an
            // intentionally empty view, NOT first-run Add Source.
            if(initialSection=="Search") search()
            else {loadCategories();armSectionGuard()}
        }
        // Initial focus belongs in the content/category being opened, not Home.
        rail.post {
            if (searchInput.visibility!=View.VISIBLE &&
                !content.hasFocus() && !categories.hasFocus() && !rail.hasFocus()) {
                if (categoryAdapter.itemCount > 0) categoryAdapter.focusFirst(categories)
            }
        }
    }
    override fun onPause() {
        channelTuneHandler.removeCallbacks(tuneChannel)
        channelDigits.clear()
        rememberBrowsingPosition()
        super.onPause()
        // Do not let warm-up network traffic compete with video playback.
        stopPreview()
        heroArtworkJob?.cancel()
        ++listGeneration
        listJob?.cancel()
        searchJob?.cancel()
        epgJob?.cancel()
        categoryFocusJob?.cancel()
        cancelVodPrefetch()
        // Cancellation must never skip provider pages reserved but not displayed.
        nextVodToRequest=nextVodToDisplay
        loadingPage=false
    }
    override fun onResume() {
        super.onResume()
        if(!::db.isInitialized)return
        if(::categoryPane.isInitialized)applyCategoryOpacity()
        val nowSource=preferredSource()
        val revision=getSharedPreferences("native_tv_sources",MODE_PRIVATE).getLong("catalog_revision",0L)
        val changed=nowSource!=activeSource || revision!=catalogRevisionSeen
        catalogRevisionSeen=revision
        activeSource=nowSource
        if(changed) {categoryCache.clear();stopPreview(clear=true);previewResolver=null;previewResolverSourceId=-1L;railPageTrackers.clear()}
        if(nowSource==null) {
            categoryAdapter.submit(emptyList())
            contentAdapter.submit(emptyList())
            categoryHint.visibility=View.VISIBLE
        } else if(changed) {
            loadCategories()
        } else if(currentCategory?.id==CategoryOrdering.RECENT) {
            loadItems() // History may have changed during playback.
        } else if(::contentAdapter.isInitialized) {
            previewItem?.takeIf {kind==Kind.LIVE && !favorites}?.let(::startPreview)
            // Preserve focus and scroll when returning from PlayerActivity.
            content.post {if(nearCatalogEnd())loadNextPage()}
        }
    }
    private fun inside(view:View?,parent:View):Boolean {
        var node:View?=view
        while(node!=null) {
            if(node===parent)return true
            node=node.parent as? View
        }
        return false
    }
    private fun setNavigationState(menu:Boolean,categoriesOpen:Boolean,force:Boolean=false) {
        if(!force && expandedMenu==menu && categoryVisible==categoriesOpen &&
            (categoryPane.visibility==View.VISIBLE)==categoriesOpen)return
        expandedMenu=menu
        categoryVisible=categoriesOpen
        navigationAdapter.setExpanded(menu)
        navigationAdapter.refreshSelection()
        rail.layoutParams=(rail.layoutParams as LinearLayout.LayoutParams).apply {
            width=TvUi.dp(this@BrowserActivity,if(menu)202 else railWidthDp)
        }
        categoryPane.visibility=if(categoriesOpen)View.VISIBLE else View.GONE
        categoryDivider.visibility=categoryPane.visibility
        menuDivider.visibility=if(menu)View.VISIBLE else View.GONE
        // A stable VOD canvas moves right as Categories opens; never reflow
        // the posters to fit the smaller visible area.
        if(kind!=Kind.LIVE && !favorites)fixVodCanvasWidth()
        if(::contentAdapter.isInitialized && content.adapter===contentAdapter)
            content.post {syncFixedPosterGrid()}
    }
    private fun showCategories() {
        if(::content.isInitialized && content.hasFocus())rememberContentFocus()
        categoryPreviewActive=true
        setNavigationState(menu=false,categoriesOpen=true)
        focusCurrentCategory()
        armFocusWatchdog()
    }
    private fun showMenu() {
        if(::content.isInitialized && content.hasFocus())rememberContentFocus()
        // User pressed LEFT from the first VOD card (or the category pane).
        // This is deliberate navigation, not an offscreen-poster focus escape.
        explicitMenuNavigation=true
        categoryPreviewActive=false
        setNavigationState(menu=true,categoriesOpen=false)
        val selected=when {favorites->"Favorites";kind==Kind.LIVE->"Live TV";kind==Kind.MOVIE->"Movies";else->"Series"}
        navigationAdapter.focusIndex(rail,mainMenu.indexOf(selected).coerceAtLeast(0))
        // Do not clear this flag in a competing post before the nav item's
        // deferred requestFocus has run. Global focus callback clears it.
        rail.postDelayed({if(!rail.hasFocus())explicitMenuNavigation=false},220L)
    }
    private fun focusVisibleContent() {
        // If the initial SQLite/provider batch has not populated the pane yet,
        // keep Categories open and transfer focus when the first row is ready.
        // Collapsing it now leaves an apparently blank screen requiring another
        // Left/Right press to recover.
        if((content.adapter?.itemCount ?: 0)==0) {
            // An explicit Right/OK requests Content even when it has no loaded
            // entries. Keep the category pane visible until an item arrives.
            categoryPreviewActive=false
            focusContentAfterLoad=true
            return
        }
        categoryPreviewActive=false
        setNavigationState(menu=false,categoriesOpen=false)
        val card=lastFocusedVodCard
        if(lastFocusedVodCategory==catIdentity(currentCategory) && card!=null &&
            card.isAttachedToWindow && inside(card,content) && card.isShown && card.requestFocus())return
        val current=(content.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        when(content.adapter) {
            vodRails -> vodRails.focusNearest(content,current)
            searchResults -> searchResults.focusFirst(content)
            else -> contentAdapter.focusIndex(content,lastContentFocusIndex)
        }
    }
    private fun stopPreview(clear:Boolean=false) {
        ++previewGeneration
        previewHoverJob?.cancel()
        previewHoverJob=null
        previewJob?.cancel()
        previewJob=null
        previewView.player=null
        previewPlayer?.release()
        previewPlayer=null
        previewCandidates=emptyList()
        previewCandidateIndex=0
        if(clear) {
            previewItem=null
            // Do not hide the SurfaceView; hiding destroys its decoder output.
            previewPlaceholder.visibility=View.VISIBLE
        }
    }
    private fun startPreview(channel:MediaEntry) {
        if(kind!=Kind.LIVE || favorites ||
            ParentalControls.needsUnlock(this,channel.sourceId,channel.kind,channel.categoryId))return
        val src=db.source(channel.sourceId) ?: return
        // EPG can update many times for the SAME highlighted channel. Reusing
        // the already prepared media avoids restarting the hardware decoder.
        if(previewItem?.sourceId==channel.sourceId && previewItem?.uid==channel.uid &&
            ((previewPlayer?.playbackState ?: Player.STATE_IDLE) in listOf(Player.STATE_READY,Player.STATE_BUFFERING) ||
                previewJob?.isActive==true))return
        previewItem=channel
        previewSourceServer=src.server
        previewFrameRendered=false
        previewCandidates=emptyList()
        previewCandidateIndex=0
        previewJob?.cancel()
        ++previewGeneration
        val generation=previewGeneration
        previewPlaceholder.visibility=View.VISIBLE
        previewPlaceholder.text="Connecting video preview…"
        val preview=previewPlayer ?: com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.create(this,channel.sourceId,allowInsecureHttp=src.allowInsecureHttp).also {created ->
            // The user expects Live TV preview to have audio. Keep the volume
            // local to this preview player; onPause()/stopPreview() releases it.
            created.volume=1f
            previewPlayer=created
            previewView.player=created
            created.addListener(object:Player.Listener {
                override fun onRenderedFirstFrame() {
                    if(previewPlayer===created) {
                        previewFrameRendered=true
                        previewPlaceholder.visibility=View.GONE
                    }
                }
                override fun onVideoSizeChanged(videoSize:androidx.media3.common.VideoSize) {
                    // A nonzero decoded video size confirms a video track
                    // is reaching the renderer, even before the first frame.
                    if(previewPlayer===created && videoSize.width>0 && videoSize.height>0) {
                        android.util.Log.d("AureaLivePreview",
                            "Decoded video ${videoSize.width}x${videoSize.height}")
                    }
                }
                override fun onTracksChanged(tracks:androidx.media3.common.Tracks) {
                    if(previewPlayer!==created)return
                    val hasVideo=tracks.groups.any {group ->
                        group.type==androidx.media3.common.C.TRACK_TYPE_VIDEO && group.isSelected()
                    }
                    val hasAudio=tracks.groups.any {group ->
                        group.type==androidx.media3.common.C.TRACK_TYPE_AUDIO && group.isSelected()
                    }
                    if(hasAudio && !hasVideo) {
                        previewPlaceholder.text="Audio available · no decodable video track"
                        previewPlaceholder.visibility=View.VISIBLE
                    }
                }
                override fun onIsPlayingChanged(isPlaying:Boolean) {
                    // Record only a channel that really started playing, not a hover.
                    if(isPlaying && previewPlayer===created)previewItem?.let {channel ->
                        WatchHistory.save(this@BrowserActivity,WatchHistory.Entry(
                            channel.sourceId,channel.uid,Kind.LIVE.name,channel.name,
                            0L,0L,System.currentTimeMillis(),channel.categoryId),channel.id)
                    }
                }
                override fun onPlayerError(error:PlaybackException) {
                    if(previewPlayer!==created)return
                    if(tryNextPreviewFormat(created))return
                    // Keep the decoder surface mounted for retry and retain
                    // the channel row's position and D-pad focus.
                    previewPlaceholder.visibility=View.VISIBLE
                    previewPlaceholder.text="Preview unavailable (${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_',' ')}) · press OK to retry or watch full screen"
                    android.util.Log.w("AureaLivePreview", "Media3 error ${error.errorCodeName}")
                }
            })
        }
        // Reuse the same decoder while moving between previews. No player starts on hover.
        preview.stop()
        preview.clearMediaItems()
        previewJob=lifecycleScope.launch {
            try {
                val url=withContext(Dispatchers.IO) {
                    if(src.type==SourceType.STALKER) {
                        val resolver=if(previewResolverSourceId==src.id)previewResolver else null
                        val provider=resolver ?: StalkerProvider.shared(src).also {
                            previewResolver=it;previewResolverSourceId=src.id
                        }
                        provider.playUrl(channel)
                    } else com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(this@BrowserActivity,src,channel)
                }
                if(generation!=previewGeneration)return@launch
                if(url.isBlank()) {
                    previewPlaceholder.text="Stream URL unavailable for this channel"
                    previewPlaceholder.visibility=View.VISIBLE
                    return@launch
                }
                val player=previewPlayer ?: return@launch
                previewCandidates=com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy.candidates(
                    com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.effectiveType(this@BrowserActivity,src,channel),channel,url)
                previewCandidateIndex=0
                val item=com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.mediaItem(
                    player,previewCandidates.first(),src.server)
                player.setMediaItem(item);player.prepare();player.playWhenReady=true
                previewHost.postDelayed({
                    if(previewPlayer===player && generation==previewGeneration && !previewFrameRendered) {
                        if(tryNextPreviewFormat(player)) {
                            previewHost.postDelayed({
                                if(previewPlayer===player && generation==previewGeneration &&
                                    !previewFrameRendered) {
                                    previewPlaceholder.visibility=View.VISIBLE
                                    previewPlaceholder.text="No decodable video frame · try another channel"
                                }
                            },10_000L)
                        }
                    }
                },12_000L)
                previewHost.postDelayed({
                    if(previewPlayer===player && generation==previewGeneration &&
                        previewPlaceholder.visibility==View.VISIBLE &&
                        previewPlaceholder.text.toString()=="Connecting video preview…") {
                        previewPlaceholder.text="No video frame yet · check channel format or decoder"
                    }
                },3500L)
            } catch(ex:Exception) {
                if(generation==previewGeneration) {
                    previewPlaceholder.visibility=View.VISIBLE
                    previewPlaceholder.text="Preview unavailable · press OK for full screen"
                }
            }
        }
    }
    private fun preferredSource(): Source? {
        val entries=db.sources()
        val preferred=getSharedPreferences("native_tv_sources",MODE_PRIVATE).getLong("active_source_id",-1L)
        val selected=SourceSelection.selected(this,entries)
        return selected.firstOrNull { it.id==preferred } ?: selected.firstOrNull()
    }
    private fun openSourceEditor() {
        startActivity(Intent(this,SourceActivity::class.java))
    }
    private fun action(entry: String) {
        if(entry in listOf("Live TV","Movies","Series","Favorites")) {
            rememberBrowsingPosition()
            // A previously toggled source checkbox must not suppress the
            // category focus of an unrelated newly opened section.
            sourceFilterFocusId=null
            focusCategoryAfterLoad=true
        }
        when(entry) {
            "Home" -> { rememberBrowsingPosition(); finish() }
            "Live TV" -> openBrowseSection(Kind.LIVE,false)
            "Movies" -> openBrowseSection(Kind.MOVIE,false)
            "Series" -> openBrowseSection(Kind.SERIES,false)
            "Favorites" -> openBrowseSection(kind,true)
            "Settings" -> startActivity(Intent(this,SettingsActivity::class.java))
            "Search" -> search()
        }
    }
    /** Open the selected section with categories and content visible immediately.
     * Never unnecessarily clear the loaded adapter when re-opening the same tab.
     */
    private fun openBrowseSection(target:Kind,showFavorites:Boolean) {
        armSectionGuard()
        if(kind==target && favorites==showFavorites && categoryAdapter.itemCount>0 &&
            searchInput.visibility!=View.VISIBLE) {
            showCategories()
            return
        }
        kind=target
        favorites=showFavorites
        if(target==Kind.LIVE && !showFavorites) {
            // Returning from VOD must not inherit an old Live EPG selection.
            // Otherwise the first newly loaded channel never starts previewing.
            epgChannel=null
            stopPreview(clear=true)
        }
        focusCategoryAfterLoad=true
        loadCategories()
    }
    private fun loadCategories() {
        val selected=browsingSources()
        activeSource=selected.firstOrNull()
        refreshSourceChecks()
        categoryFocusJob?.cancel()
        previewedCategoryKey=null
        categoryPreviewActive=true
        // Entering a section always begins at its category pane. The content
        // remains mounted and loads alongside the category cursor.
        focusCategoryAfterLoad=sourceFilterFocusId==null
        setNavigationState(menu=false,categoriesOpen=true)
        if(::navigationAdapter.isInitialized)navigationAdapter.refreshSelection()
        loadingHint.text="Opening ${if(favorites)"Favorites" else kind.name.lowercase().replaceFirstChar { it.uppercase() }}…"
        loadingHint.visibility=View.VISIBLE
        if(::searchInput.isInitialized) {
            searchInput.visibility=View.GONE
            contentHeader.visibility=View.VISIBLE
            typingJob?.cancel()
        }
        heroArtworkJob?.cancel()
        heroArtworkKey=""
        vodHeroPoster.setImageDrawable(null)
        vodHeroPoster.visibility=View.GONE
        val cinematicVOD=kind!=Kind.LIVE && !favorites
        vodHero.visibility=if(cinematicVOD)View.VISIBLE else View.GONE
        content.setPadding(TvUi.dp(this,9),TvUi.dp(this,if(cinematicVOD)93 else 62),
            TvUi.dp(this,9),TvUi.dp(this,30))
        (contentHeader.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin=TvUi.dp(this@BrowserActivity,if(cinematicVOD)15 else 0)
            height=TvUi.dp(this@BrowserActivity,if(cinematicVOD)39 else 40)
        }.also {contentHeader.layoutParams=it}
        contentHeader.textSize=if(cinematicVOD)19f else 14f
        (detailsLine.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin=TvUi.dp(this@BrowserActivity,if(cinematicVOD)58 else 38)
        }.also {detailsLine.layoutParams=it}
        if(::sortButton.isInitialized)
            sortButton.visibility=if(kind!=Kind.LIVE && !favorites)View.VISIBLE else View.GONE
        val gridMode=kind!=Kind.LIVE && !favorites
        contentAdapter.setCardMode(gridMode)
        contentHeader.text=when {favorites->"MY FAVORITES";kind==Kind.LIVE->"LIVE CHANNELS";kind==Kind.MOVIE->"MOVIES";else->"SERIES"}
        detailsLine.visibility=if(kind==Kind.LIVE && !favorites)View.GONE else View.VISIBLE
        contentHeader.visibility=View.VISIBLE
        detailsLine.text=if(kind==Kind.LIVE)"" else "Browse titles"
        val liveMode=kind==Kind.LIVE && !favorites
        epgPane.visibility=if(liveMode)View.VISIBLE else View.GONE
        guideDivider.visibility=epgPane.visibility
        // The channel list is a deliberately compact column. Video and guide
        // consume every remaining pixel, including when a side pane is open.
        contentPane.layoutParams=(contentPane.layoutParams as LinearLayout.LayoutParams).apply {
            width=if(liveMode)TvUi.dp(this@BrowserActivity,liveListWidthDp)
                else TvUi.dp(this@BrowserActivity,vodCanvasWidthDp())
            weight=0f
        }
        epgPane.layoutParams=(epgPane.layoutParams as LinearLayout.LayoutParams).apply {
            width=0
            weight=if(liveMode)1f else 0f
        }
        if(epgPane.visibility==View.GONE)stopPreview(clear=true)
        else if(kind==Kind.LIVE && epgChannel==null) {
            previewPlaceholder.visibility=View.VISIBLE
            previewPlaceholder.text="Select a channel to preview"
        }
        epgJob?.cancel()
        if(epgPane.visibility==View.VISIBLE)epgMessage("Select a channel to see its schedule")
        if(gridMode && content.layoutManager !is GridLayoutManager)
            content.layoutManager=GridLayoutManager(this,
                gridColumns())
        else if(!gridMode && (content.layoutManager !is LinearLayoutManager ||
            content.layoutManager is GridLayoutManager))
            content.layoutManager=LinearLayoutManager(this)
        val source = activeSource
        val currentKind=kind
        val showingFavorites=favorites
        val generation=++categoryGeneration
        listGeneration++;listJob?.cancel();searchJob?.cancel();cancelVodPrefetch();searchQuery=null
        if(selected.isEmpty()) {
            currentCategory=null
            categoryAdapter.submit(emptyList())
            contentAdapter.submit(emptyList())
            if(::vodRails.isInitialized)vodRails.submit(emptyList())
            content.adapter=contentAdapter
            categoryHint.visibility=View.VISIBLE
            loadingHint.text="No sources selected · choose a source above or enable it in Settings"
            loadingHint.visibility=View.VISIBLE
            return
        }
        // Render the basic categories and start the first content fetch now.
        // Provider category discovery can take seconds and must not leave the
        // right pane blank after the user opens Movies, Series or Live TV.
        val allCategory=Category("*",when {
            favorites->"Favorites";kind==Kind.LIVE->"All channels"
            kind==Kind.MOVIE->"All Movies";else->"All Series"
        },kind)
        val cacheKey=browseKey()
        val cachedDirectory=categoryCache[cacheKey]?.takeIf {list -> list.any {it.id=="*"}}
        val quickCategories=cachedDirectory ?: if(favorites)listOf(allCategory) else listOf(
            Category(CategoryOrdering.RECENT,"Recently Played",kind),allCategory)
        categoryAdapter.submit(quickCategories)
        currentCategory=quickCategories.firstOrNull {it.id=="*"} ?: allCategory
        previewedCategoryKey="${browseKey()}:${catIdentity(allCategory)}"
        requestedReturnIndex=-1
        contentAdapter.submit(emptyList()) // new section: never show another section's rows
        loadItems()
        categoryFocusIndex=quickCategories.indexOfFirst {it.id=="*"}.coerceAtLeast(0)
        armFocusWatchdog()
        if(focusCategoryAfterLoad) {
            focusCategoryAfterLoad=false
            // Request focus only after the initial category rows are attached;
            // the pane is already mounted and visible at this point.
            categories.post {
                if(categoryVisible && categoryPreviewActive && !isFinishing)
                    categoryAdapter.focusIndex(categories,categoryFocusIndex)
            }
        }
        lifecycleScope.launch {
            val cats=withContext(Dispatchers.IO) {
                val all=Category("*",when {
                    showingFavorites->"Favorites"
                    currentKind==Kind.LIVE->"All channels"
                    currentKind==Kind.MOVIE->"All Movies"
                    else->"All Series"
                },currentKind)
                if(selected.isEmpty())emptyList()
                else if(showingFavorites)listOf(all)
                else CategoryOrdering.order(buildList {
                    add(Category(CategoryOrdering.RECENT,"Recently Played",currentKind))
                    add(all)
                    selected.forEach {src ->
                        val declared=when {
                            src.type==SourceType.STALKER && currentKind!=Kind.LIVE ->
                                db.vodCategories(src.id,currentKind).ifEmpty {
                                    runCatching {repository.discoverStalkerCategories(src,currentKind)}.getOrElse {e ->
                                        if(e is kotlinx.coroutines.CancellationException)throw e
                                        emptyList()
                                    }
                                }
                            currentKind==Kind.LIVE ->db.categories(src.id,currentKind)
                            com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.providerSource(this@BrowserActivity,src)!=null ->db.vodCategories(src.id,currentKind).ifEmpty {
                                db.categories(src.id,currentKind)
                            }
                            else ->db.categories(src.id,currentKind)
                        }
                        declared.filter {it.id!="*" && it.id!="0" &&
                            !ParentalControls.locked(this@BrowserActivity,src.id,currentKind,it.id)}
                            .distinctBy{it.id}.forEach {cat ->
                                add(cat.copy(name=if(selected.size>1)"${cat.name}  ·  ${src.name}" else cat.name,
                                    sourceId=src.id))
                            }
                    }
                })
            }
            if(generation!=categoryGeneration || selected.map {it.id}!=browsingSources().map{it.id})return@launch
            // If a user has already moved to another category, don't reset
            // that choice just because the provider completed discovery.
            val categoryBeforeUpdate=currentCategory
            val keepCategoryFocus=categoryVisible && !expandedMenu &&
                (categories.hasFocus() || categoryPreviewActive)
            val wasShowingRails=content.adapter===vodRails
            if(cats.size>2)categoryCache[cacheKey]=cats
            if(cats!=categoryAdapter.data())categoryAdapter.submit(cats)
            categoryHint.visibility=if(categoryAdapter.itemCount==0) View.VISIBLE else View.GONE
            val section=browseKey()
            val cursorPrefs=getSharedPreferences("tv_browse_cursor",MODE_PRIVATE)
            val persistedCategory=cursorPrefs.getString("category:$section",null)
            val persistedRow=cursorPrefs.getInt("position:$section",-1)
            val remembered=browsePositions[section] ?: persistedCategory?.let {
                BrowsePosition(it,persistedRow.coerceAtLeast(0))
            }
            currentCategory=categoryAdapter.data().firstOrNull {catIdentity(it)==catIdentity(categoryBeforeUpdate)}
                ?: categoryAdapter.data().firstOrNull {catIdentity(it)==remembered?.categoryId}
                ?: categoryAdapter.data().firstOrNull {it.id=="*"}
                ?: categoryAdapter.data().firstOrNull()
            // The first category is Recently Played, but initial browsing defaults
            // to All. A fresh installation must not open an empty Recent list.
            // Synchronize the preview key before requesting focus: otherwise
            // the 130 ms focus callback cancels the first real content load.
            previewedCategoryKey="${browseKey()}:${catIdentity(currentCategory)}"
            requestedReturnIndex=categoryPositions[categoryKey()]
                ?: if(catIdentity(currentCategory)==remembered?.categoryId)remembered?.row ?: -1 else -1
            // Do not cancel the first catalogue request when the background
            // category directory arrives. Only reload if our category vanished.
            if(catIdentity(categoryBeforeUpdate)!=catIdentity(currentCategory))loadItems()
            val catIndex=cats.indexOfFirst {catIdentity(it)==catIdentity(currentCategory)}.coerceAtLeast(0)
            categoryFocusIndex=catIndex
            if(focusCategoryAfterLoad) {
                focusCategoryAfterLoad=false
                setNavigationState(menu=false,categoriesOpen=true)
                categoryAdapter.focusIndex(categories,catIndex)
            } else if(keepCategoryFocus && sourceFilterFocusId==null) {
                // The adapter may detach its focused row on a directory update.
                // Restore the category cursor even if hasFocus() was briefly lost.
                categories.post {
                    if(categoryVisible && !expandedMenu && categoryPreviewActive && !isFinishing)
                        categoryAdapter.focusIndex(categories,catIndex)
                }
            }
            // First render starts from lightweight Recent/All categories. When
            // the background directory arrives, 'All' may require category rails
            // rather than the initial direct grid. Mount that layout now so the
            // user never needs an extra Left/Right press to see the content.
            if(!wasShowingRails && sourceShowsRails() && kind!=Kind.LIVE &&
                !favorites && currentCategory?.id=="*" && !content.hasFocus() &&
                searchInput.visibility!=View.VISIBLE) {
                loadItems()
            }
            // VOD genres are discovered after the first catalog page, not while Live TV loads.
        }
    }
    private fun discoverVodCategories(source:Source,currentKind:Kind,generation:Int) {
        if(source.type!=SourceType.STALKER || currentKind==Kind.LIVE || favorites)return
        val key="${source.id}:${source.server}:${source.mac}:$currentKind"
        if(!vodCategoryRequests.add(key))return
        lifecycleScope.launch {
            val discovered=runCatching {repository.discoverStalkerCategories(source,currentKind)}
                .getOrElse {e ->
                    if(e is kotlinx.coroutines.CancellationException)throw e
                    emptyList()
                }
            // Store labels for parsed titles but do not expose unverified
            // categories here. The same raw genres can appear in both modules.
            if(generation==categoryGeneration && activeSource?.id==source.id && kind==currentKind && discovered.isNotEmpty())
                refreshVerifiedCategoryLabels(source,currentKind,generation)
        }
    }
    private fun refreshVerifiedCategoryLabels(source:Source,currentKind:Kind,generation:Int) {
        lifecycleScope.launch {
            val verified=withContext(Dispatchers.IO) {
                val names=db.vodCategories(source.id,currentKind).associate {it.id to it.name}
                db.categories(source.id,currentKind).map {cat ->
                    val corrected=names[cat.id]?.takeIf {it.isNotBlank()} ?: cat.name
                    cat.copy(name=corrected)
                }
            }
            if(generation==categoryGeneration && activeSource?.id==source.id && kind==currentKind && !favorites)
                run {
                    val additions=verified.filter {it.id!="*" && !ParentalControls.locked(this@BrowserActivity,source.id,kind,it.id)}
                        .map {it.copy(sourceId=source.id)}
                    val previous=categoryAdapter.data()
                    val merged=(previous+additions).distinctBy {catIdentity(it)}
                    val ordered=CategoryOrdering.order(merged)
                    if(ordered!=previous) {
                        val focused=categoryAdapter.data().getOrNull(categoryFocusIndex)?.let(::catIdentity)
                        categoryAdapter.submit(ordered)
                        if(categories.hasFocus()) {
                            val target=ordered.indexOfFirst {catIdentity(it)==focused}.coerceAtLeast(0)
                            categoryFocusIndex=target
                            categoryAdapter.focusIndex(categories,target)
                        }
                    }
                }
        }
    }
    private fun chooseCategory(category:Category) {
        val src=sourceOf(category)
        if(src==null && category.id!="*" && category.id!=CategoryOrdering.RECENT)return
        if(src!=null && category.id!="*" && category.id!=CategoryOrdering.RECENT)
            ParentalControls.requireUnlock(this,src.id,kind,category.id) {openCategoryUnlocked(category)}
        else openCategoryUnlocked(category)
    }
    private fun openCategoryUnlocked(category:Category) {
        categoryPreviewActive=false
        categoryFocusJob?.cancel()
        previewedCategoryKey="${browseKey()}:${catIdentity(category)}"
        rememberBrowsingPosition()
        currentCategory=category
        activeSource=if(category.sourceId<0L)browsingSources().firstOrNull() else sourceOf(category)
        if(kind==Kind.LIVE)stopPreview(clear=true)
        requestedReturnIndex=categoryPositions[categoryKey()] ?: -1
        if(kind==Kind.LIVE) {epgJob?.cancel();epgChannel=null;epgMessage("Select a channel to see its schedule")}
        focusContentAfterLoad=true
        loadItems()
    }
    /** Preview a category while its row remains focused. Never prompt for a
     * parental PIN merely because focus traverses a locked category. */
    private fun previewCategory(category:Category) {
        categoryPreviewActive=true
        val source=sourceOf(category)
        val key="${browseKey()}:${catIdentity(category)}"
        if(previewedCategoryKey==key)return
        previewedCategoryKey=key
        if(source!=null && category.id!="*" && category.id!=CategoryOrdering.RECENT && ParentalControls.needsUnlock(this,source.id,kind,category.id)) {
            ++listGeneration;listJob?.cancel();cancelVodPrefetch()
            contentAdapter.submit(emptyList())
            if(content.adapter!==contentAdapter)content.adapter=contentAdapter
            contentHeader.text="${category.name}  ·  Locked"
            detailsLine.text="Press OK on the category to unlock"
            return
        }
        // Do not call rememberBrowsingPosition here: category focus is not a
        // content navigation event and must not overwrite the saved cursor.
        currentCategory=category
        activeSource=if(category.sourceId<0L)browsingSources().firstOrNull() else source
        if(kind==Kind.LIVE) {
            // A category preview must not retain the previous channel's video or EPG.
            stopPreview(clear=true)
            epgChannel=null
            epgJob?.cancel()
            epgMessage("Loading channels…")
        }
        // Restoring an old poster row is an explicit content-navigation action.
        // It must not steal focus when Up/Down merely previews a category.
        requestedReturnIndex=-1
        focusContentAfterLoad=false
        loadItems()
    }
    /** Restore v40's on-demand quick category discovery without delaying setup
     * or launching a full VOD scan. The current row keeps priority: only one
     * background sampler runs, and it reads page one of a few categories at a
     * time. Newly discovered Series categories enter the All rows in place. */
    override fun onStop() {
        categorySampleJob?.cancel()
        super.onStop()
    }

    private fun startCategorySampling() {
        val source=activeSource ?: return
        if(browsingSources().size!=1 || source.type!=SourceType.STALKER || kind==Kind.LIVE || favorites ||
            currentCategory?.id!="*")return
        categorySampleJob?.cancel()
        val currentKind=kind
        val generation=categoryGeneration
        categorySampleJob=lifecycleScope.launch {
            var rounds=0
            while(rounds++<64 && currentCategory?.id=="*" && kind==currentKind &&
                categoryGeneration==generation && activeSource?.id==source.id) {
                val batch=try {repository.sampleStalkerCategoryBatch(source,3)}
                    catch(cancel:CancellationException){throw cancel}
                    catch(_:Exception){break}
                if(batch.sampled>0) {
                    val fresh=withContext(Dispatchers.IO){db.vodCategories(source.id,currentKind)}
                    if(kind!=currentKind || categoryGeneration!=generation ||
                        activeSource?.id!=source.id)return@launch
                    val added=categoryAdapter.mergeUnique(fresh.filter {it.id!="*" && !ParentalControls.locked(this@BrowserActivity,source.id,currentKind,it.id)}.map {it.copy(sourceId=source.id)}){catIdentity(it)}
                    if(added>0 && content.adapter===vodRails && currentCategory?.id=="*")
                        vodRails.submit(categoryAdapter.data().filter {it.id!="*" && it.id!="0"})
                    // When an initially empty All screen discovers its first
                    // real category, show the new rows. Never replace the
                    // RecyclerView if a poster is currently focused.
                    if(added>0 && content.adapter===contentAdapter &&
                        contentAdapter.itemCount==0 && !content.hasFocus()) {
                        loadItems()
                        return@launch
                    }
                    // Otherwise allow the user to keep scrolling the existing
                    // grid; a later visit to All uses the discovered rails.
                }
                if(!batch.hasMore)break
                delay(450L)
            }
        }
    }

    private fun cancelVodPrefetch() {
        inFlightVodPages.values.forEach { it.cancel() }
        inFlightVodPages.clear()
        readyVodPages.clear()
        expansionJob?.cancel()
        expansionJob=null
    }
    private fun loadItems(query:String?=null) {
        categorySampleJob?.cancel()
        listGeneration++
        listJob?.cancel()
        cancelVodPrefetch()
        staleUntilFirstPage=false
        searchQuery=query
        pageOffset=0
        loadingPage=false
        localExhausted=false
        remoteEnded=false
        sweepDone=false
        emptyExpansionBatches=0
        expansionPaused=false
        pageFetchFailed=false
        firstRemotePage=true
        emptyVodPages=0
        pendingFocusPosition=-1
        lastContentFocusIndex=requestedReturnIndex.coerceAtLeast(0)
        pageTracker=VodPageTracker()
        nextVodToRequest=1
        nextVodToDisplay=1
        // All-category shelves are paged in stable provider arrival order.
        // Do not show an A-Z action that cannot sort the unseen remote library.
        // Sorting remains available inside a single opened VOD category.
        if(::sortButton.isInitialized)sortButton.visibility=
            if(kind!=Kind.LIVE && !favorites && currentCategory?.id!="*" &&
                currentCategory?.id!=CategoryOrdering.RECENT && query==null)
                View.VISIBLE else View.GONE
        updateCatalogHeader()
        loadingHint.visibility=View.GONE
        if(currentCategory?.id==CategoryOrdering.RECENT) {
            content.setHasFixedSize(true)
            contentAdapter.setCardMode(kind!=Kind.LIVE && !favorites)
            content.layoutManager=if(kind==Kind.LIVE || favorites)LinearLayoutManager(this)
                else GridLayoutManager(this,gridColumns())
            if(content.adapter!==contentAdapter)content.adapter=contentAdapter
            contentAdapter.submit(emptyList())
            localExhausted=true;remoteEnded=true
            val generation=listGeneration
            lifecycleScope.launch {
                val recent=withContext(Dispatchers.IO) { recentlyPlayedForSection() }
                if(generation!=listGeneration)return@launch
                contentAdapter.submit(recent)
                if(recent.isEmpty()) {
                    loadingHint.text="No recently played ${if(kind==Kind.LIVE)"channels" else "titles"} yet"
                    loadingHint.visibility=View.VISIBLE
                } else if(!categoryPreviewActive && focusContentAfterLoad) {
                    focusContentAfterLoad=false
                    contentAdapter.focusIndex(content,requestedReturnIndex.coerceAtLeast(0))
                }
                if(kind==Kind.LIVE && recent.isNotEmpty())previewEpg(recent.first())
            }
            return
        }
        if(sourceShowsRails()) {
            contentAdapter.submit(emptyList())
            // All displays *only* real category rails, each independently
            // horizontally paginated. When a provider has no category directory,
            // sourceShowsRails() already routes to the normal paged All grid.
            val railCategories=categoryAdapter.data().filter {it.id!="*" && it.id!="0" &&
                it.id!=CategoryOrdering.RECENT && it.id.isNotBlank()}
            // Empty rails shrink to a compact retry row; loaded rails expand
            // to posters. RecyclerView must allow those row heights to change.
            content.setHasFixedSize(false)
            content.layoutManager=LinearLayoutManager(this)
            content.adapter=vodRails
            vodRails.setCatalogScope("${browsingSources().joinToString(",") {it.id.toString()}}:${kind.name}:${vodSort.name}")
            vodRails.submit(railCategories)
            if(!categoryPreviewActive && focusContentAfterLoad) {
                // Right was pressed before the category rails were attached.
                // Honour that pending intent without any extra keypress.
                content.post {
                    if(!isFinishing && !expandedMenu && content.adapter===vodRails &&
                        vodRails.itemCount>0 && focusContentAfterLoad) {
                        focusContentAfterLoad=false
                        focusVisibleContent()
                    }
                }
            }
            if(activeSource?.type==SourceType.STALKER)startCategorySampling()
            if(!categoryPreviewActive && requestedReturnIndex>=0) {
                val wanted=requestedReturnIndex
                content.post { (content.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(wanted,0) }
                requestedReturnIndex=-1
            }
            return
        }
        if(activeSource?.type==SourceType.STALKER && kind!=Kind.LIVE &&
            !favorites && currentCategory?.id=="*" && query==null)startCategorySampling()
        if(content.adapter !== contentAdapter)content.adapter=contentAdapter
        content.setHasFixedSize(true)
        if(kind!=Kind.LIVE && !favorites && content.layoutManager !is GridLayoutManager)
            content.layoutManager=GridLayoutManager(this,gridColumns())
        else if((kind==Kind.LIVE || favorites) && content.layoutManager !is LinearLayoutManager)
            content.layoutManager=LinearLayoutManager(this)
        // Category previews keep the rows already on screen until the first SQLite page
        // arrives (a few ms), then swap them in one step: no blank flash while scrolling categories.
        val keepStale=query==null && contentAdapter.itemCount>0 && !content.hasFocus()
        staleUntilFirstPage=keepStale
        if(!keepStale) {
            contentAdapter.submit(emptyList())
            loadingHint.text="Loading ${if(kind==Kind.LIVE)"channels" else "titles"}…"
            loadingHint.visibility=View.VISIBLE
        }
        val active=activeSource
        if(active!=null && com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.providerSource(this@BrowserActivity,active)!=null && kind!=Kind.LIVE && !favorites && currentCategory?.id=="*" &&
            categoryAdapter.data().none {it.id!="*" && it.id!=CategoryOrdering.RECENT}) {
            startXtreamImport(active,kind,null)
            loadNextPage()
        } else {
            if(active!=null && com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.providerSource(this@BrowserActivity,active)!=null && kind!=Kind.LIVE && !favorites && query==null &&
                currentCategory?.id!="*" && currentCategory?.id!=CategoryOrdering.RECENT) {
                startXtreamImport(active,kind,currentCategory)
            }
            loadNextPage()
        }
    }
    /** Match local history against cached real media records. Do not invent streams.
     * Episodes appear as the parent show in Series, matching main catalogue behavior.
     */
    private fun recentlyPlayedForSection():List<MediaEntry> {
        val selected=browsingSources().map {it.id}.toSet()
        return WatchHistory.list(this).asSequence()
            .filter {it.sourceId in selected && it.kind==kind.name}
            .mapNotNull {entry ->
                val item=db.mediaById(entry.sourceId,kind,entry.id)
                    ?: entry.parentId.takeIf {it.isNotBlank()}?.let {db.mediaById(entry.sourceId,kind,it)}
                    ?: return@mapNotNull null
                val parent=if(kind==Kind.SERIES && item.parentId.isNotBlank())
                    db.mediaById(item.sourceId,kind,item.parentId) else null
                parent ?: item
            }
            .filter(::isVisibleMedia)
            .distinctBy { "${it.sourceId}|${it.kind}|${it.uid}" }
            .take(80).toList()
    }
    private fun sourceShowsRails():Boolean =
        kind!=Kind.LIVE && !favorites && searchQuery==null && currentCategory?.id=="*" &&
            // Some Stalker portals expose an All catalogue but no category
            // directory. Never show an empty rails adapter in that case: use
            // the already-supported direct All-category paged grid instead.
            VodRailFetchPolicy.hasBrowsableCategories(categoryAdapter.data()
                .filter {it.id!=CategoryOrdering.RECENT}.map {it.id})

    private fun describeVod(item:MediaEntry) {
        if(!::contentHeader.isInitialized || kind==Kind.LIVE || searchInput.visibility==View.VISIBLE)return
        contentHeader.text=item.name
        detailsLine.text=item.categoryName.takeIf {it.isNotBlank()} ?: (currentCategory?.name ?: "On demand")
        showHeroArtwork(item)
    }
    /** Debounced thumbnail: only the settled VOD highlight fetches a small cover.
     * The scroll RecyclerView and its selection are never rebuilt for this banner. */
    private fun showHeroArtwork(item:MediaEntry) {
        val key="${item.sourceId}:${item.kind.name}:${item.id}"
        if(heroArtworkKey==key)return
        heroArtworkKey=key
        heroArtworkJob?.cancel()
        vodHeroPoster.visibility=View.GONE
        val url=item.artwork
        if(!url.startsWith("https://") && !url.startsWith("http://"))return
        heroArtworkJob=lifecycleScope.launch {
            delay(170L)
            if(heroArtworkKey!=key || vodHero.visibility!=View.VISIBLE)return@launch
            vodHeroPoster.visibility=View.VISIBLE
            vodHeroPoster.load(url) {size(TvUi.dp(this@BrowserActivity,140),TvUi.dp(this@BrowserActivity,200));crossfade(false)}
        }
    }
    private fun updateCatalogHeader() {
        if(!::contentHeader.isInitialized)return
        val section=when(kind) {Kind.LIVE->"Live TV";Kind.MOVIE->"Movies";Kind.SERIES->"Series"}
        val category=currentCategory?.name ?: "All"
        contentHeader.text=when(currentCategory?.id) {
            "*" -> section
            CategoryOrdering.RECENT -> "$section   ·   Recently Played"
            else -> "$section   ·   $category"
        }
        detailsLine.text=if(kind==Kind.LIVE)"" else "Browse titles"
    }
    private fun retryInterruptedPage() {
        if(!pageFetchFailed)return
        pageFetchFailed=false
        pumpVodPrefetch()
    }
    private fun loadNextPage() {
        val source=activeSource ?: return
        if(sourceShowsRails())return
        if(!localExhausted) {
            if(loadingPage)return
            loadingPage=true
            val generation=listGeneration
            val currentKind=kind
            val cat=currentCategory?.id?.takeIf {!favorites && it!="*"}
            val query=searchQuery
            val currentFavorites=favorites
            listJob=lifecycleScope.launch {
                try {
                    val initial=pageOffset==0
                    val (rows,progress)=withContext(Dispatchers.IO) {
                        val rows=if(combinedSources() || (currentFavorites && browsingSources().size>1))
                            db.mediaFromSources(browsingSources().map{it.id},currentKind,currentFavorites,limit=150,offset=pageOffset,sort=vodSort)
                        else db.media(source.id,currentKind,cat,query,currentFavorites,limit=150,offset=pageOffset,sort=vodSort)
                        val progress=if(initial && source.type==SourceType.STALKER && currentKind!=Kind.LIVE &&
                            !currentFavorites && query==null)
                            db.vodPageProgress(source.id,currentKind,cat ?: "*") else null
                        rows to progress
                    }
                    if(generation!=listGeneration)return@launch
                    if(initial && progress!=null) {
                        nextVodToDisplay=progress.page+1
                        nextVodToRequest=progress.page+1
                        remoteEnded=progress.finished
                    }
                    val visibleRows=rows.filter(::isVisibleMedia)
                    if(initial && staleUntilFirstPage) {
                        staleUntilFirstPage=false
                        contentAdapter.submit(visibleRows)
                        if(content.layoutManager is LinearLayoutManager)content.scrollToPosition(0)
                    } else contentAdapter.appendUnique(visibleRows) {it.uid}
                    if(initial && currentKind==Kind.LIVE && rows.isNotEmpty() &&
                        epgChannel==null && kind==Kind.LIVE) {
                        rows.firstOrNull(::isVisibleMedia)?.let(::previewEpg)
                    }
                    if(initial && rows.isEmpty() && contentAdapter.itemCount==0) {
                        loadingHint.text="No ${if(currentKind==Kind.LIVE)"channels" else "titles"} in this category"
                        loadingHint.visibility=View.VISIBLE
                    } else if(rows.isNotEmpty())loadingHint.visibility=View.GONE
                    if(!categoryPreviewActive && requestedReturnIndex>=0 && contentAdapter.itemCount>requestedReturnIndex) {
                        val restore=requestedReturnIndex
                        requestedReturnIndex=-1
                        contentAdapter.focusIndex(content,restore)
                        focusContentAfterLoad=false
                    } else if(!categoryPreviewActive && focusContentAfterLoad && rows.isNotEmpty() && requestedReturnIndex<0) {
                        focusContentAfterLoad=false
                        contentAdapter.focusFirst(content)
                    }
                    pageOffset+=rows.size
                    if(rows.size<150)localExhausted=true
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {
                    if(generation==listGeneration) {
                        localExhausted=true
                        if(staleUntilFirstPage) {staleUntilFirstPage=false;contentAdapter.submit(emptyList())}
                        if(contentAdapter.itemCount==0)loadingHint.text="Unable to read local titles"
                    }
                } finally {
                    if(generation==listGeneration) {
                        loadingPage=false
                        if(!categoryPreviewActive && requestedReturnIndex>=0 && !localExhausted)
                            content.post {if(generation==listGeneration)loadNextPage()}
                        else if(!categoryPreviewActive && requestedReturnIndex>=0 && localExhausted) {
                            val restore=requestedReturnIndex
                            requestedReturnIndex=-1
                            if(contentAdapter.itemCount>0)contentAdapter.focusIndex(content,restore)
                            pumpVodPrefetch()
                        }
                        else if(localExhausted) pumpVodPrefetch() else if(nearCatalogEnd())
                            content.post {if(generation==listGeneration)loadNextPage()}
                    }
                }
            }
            return
        }
        pumpVodPrefetch()
    }
    private fun canFetchVod():Boolean {
        val source=activeSource ?: return false
        return !combinedSources() && source.type==SourceType.STALKER && kind!=Kind.LIVE && !favorites && searchQuery==null
    }
    private fun nearCatalogEnd():Boolean {
        if(content.adapter !== contentAdapter)return false
        val last=(content.layoutManager as? LinearLayoutManager)?.findLastVisibleItemPosition() ?: -1
        return VodPrefetchPolicy.nearEnd(contentAdapter.itemCount,last)
    }
    private fun updatePrefetchIndicator() {
        val busy=inFlightVodPages.isNotEmpty() || expansionJob?.isActive==true
        loadingHint.text=when {
            pageFetchFailed -> "Load interrupted · press Down to retry"
            expansionPaused -> "More categories available · press Down"
            else -> "Loading more titles…"
        }
        loadingHint.visibility=if((busy && nearCatalogEnd()) || pageFetchFailed || expansionPaused)
            View.VISIBLE else View.GONE
    }
    private fun pumpVodPrefetch() {
        if(!canFetchVod() || !localExhausted)return
        val source=activeSource ?: return
        if(pageFetchFailed) {
            // Provider failure is NOT the end of the catalog; never spin an
            // automatic retry loop during focus/scroll callbacks.
            updatePrefetchIndicator()
            return
        }
        if(remoteEnded) { maybeExpandVodCategories();return }
        if(!nearCatalogEnd()) {updatePrefetchIndicator();return}
        val generation=listGeneration
        val currentKind=kind
        val category=currentCategory?.id?.takeIf {it!="*"} ?: "*"
        // Page 1 determines the working Stalker modules; wait for that reply
        // before dispatching page 2+ to avoid redundant fallback requests.
        val plan=VodPrefetchPolicy.pagesToLaunch(nextVodToDisplay,nextVodToRequest,
            inFlightVodPages.size,nearCatalogEnd(),firstRemotePage)
        for(page in plan) {
            if(remoteEnded)break
            nextVodToRequest=page+1
            inFlightVodPages[page]=lifecycleScope.launch {
                try {
                    val result=try {
                        repository.moreStalker(source,currentKind,category,page)
                    } catch(e:CancellationException) {throw e}
                    catch(first:Exception) {
                        delay(450L) // One bounded retry for intermittent provider failures.
                        repository.moreStalker(source,currentKind,category,page)
                    }
                    if(generation!=listGeneration)return@launch
                    inFlightVodPages.remove(page)
                    readyVodPages[page]=result
                    drainVodPages(source,currentKind,generation)
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {
                    if(generation==listGeneration) {
                        cancelVodPrefetch()
                        nextVodToRequest=nextVodToDisplay // retry the exact failed page
                        pageFetchFailed=true
                        updatePrefetchIndicator()
                    }
                }
            }
        }
        updatePrefetchIndicator()
    }
    private fun drainVodPages(source:Source,currentKind:Kind,generation:Int) {
        while(true) {
            val batch=readyVodPages.remove(nextVodToDisplay) ?: break
            val page=nextVodToDisplay++
            firstRemotePage=false
            val oldSize=contentAdapter.itemCount
            val added=contentAdapter.appendUnique(batch.entries) {it.uid}
            if(added>0)emptyVodPages=0 else emptyVodPages++
            if(!categoryPreviewActive && focusContentAfterLoad && contentAdapter.itemCount>0) {
                focusContentAfterLoad=false
                contentAdapter.focusFirst(content)
            }
            if(pendingFocusPosition>=0 && content.hasFocus() && contentAdapter.itemCount>oldSize) {
                contentAdapter.focusIndex(content,pendingFocusPosition.coerceAtMost(contentAdapter.itemCount-1))
                pendingFocusPosition=-1
            }
            if(page==1)discoverVodCategories(source,currentKind,categoryGeneration)
            if(currentCategory?.id=="*" && added>0 && page%8==1)
                refreshVerifiedCategoryLabels(source,currentKind,categoryGeneration)
            remoteEnded=pageTracker.exhausted(page,batch.serverPageSignature,batch.hasMore)
            val cursorCategory=currentCategory?.id?.takeIf {it!="*"} ?: "*"
            // Persist ordered page progress off main. A reopened category
            // resumes at the next provider page instead of replaying its cache.
            // Some portals serve hundreds of opposite-kind rows; avoid unbounded
            // automatic empty-page probing. The next category or refresh can retry.
            if(emptyVodPages>=8 && contentAdapter.itemCount==0)remoteEnded=true
            val finishedPage=remoteEnded
            lifecycleScope.launch(Dispatchers.IO) {
                db.putVodPageProgress(source.id,currentKind,cursorCategory,page,finishedPage)
            }
            if(remoteEnded) {
                cancelVodPrefetch()
                break
            }
        }
        if(generation==listGeneration) {
            updatePrefetchIndicator()
            if(remoteEnded)maybeExpandVodCategories() else pumpVodPrefetch()
        }
    }
    private fun maybeExpandVodCategories(manual:Boolean=false) {
        val source=activeSource ?: return
        if(manual) {expansionPaused=false;emptyExpansionBatches=0}
        if(expansionPaused || currentCategory?.id!="*" || sweepDone ||
            expansionJob?.isActive==true || !nearCatalogEnd())return
        val currentKind=kind
        val generation=listGeneration
        expansionJob=lifecycleScope.launch {
            try {
                val batch=repository.expandStalkerCategories(source,currentKind,4)
                if(generation!=listGeneration)return@launch
                val added=contentAdapter.appendUnique(batch.entries) {it.uid}
                if(added>0) {
                    emptyExpansionBatches=0
                    refreshVerifiedCategoryLabels(source,currentKind,categoryGeneration)
                } else {
                    // Never crawl an entire provider's catalog in a silent
                    // infinite loop when pages contain only wrong-kind rows.
                    emptyExpansionBatches++
                    if(emptyExpansionBatches>=2 && batch.hasMore)expansionPaused=true
                }
                sweepDone=!batch.hasMore
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {if(generation==listGeneration)sweepDone=true}
            finally {
                if(generation==listGeneration) {
                    expansionJob=null
                    updatePrefetchIndicator()
                    // Unlike unbounded background catalog crawling, only
                    // continue when the user is still near the list boundary.
                    if(!sweepDone && !expansionPaused && nearCatalogEnd()) content.postDelayed({
                        if(generation==listGeneration)maybeExpandVodCategories()
                    },350L)
                }
            }
        }
        updatePrefetchIndicator()
    }
    private fun applyCategoryOpacity() {
        if(!::categoryPane.isInitialized)return
        val opacity=TvPreferences.categoryOpacity(this).coerceIn(25,100)
        // Apply a visible surface-opacity change while keeping text and focus fully opaque.
        // The pane pushes the fixed-size poster canvas; it does not draw over posters.
        // With no artwork behind the pane, blending onto the shell is intentional.
        val alpha=(opacity*255/100).coerceIn(0,255)
        categoryPane.setBackgroundColor(Color.argb(alpha,37,55,71))
    }
    private fun openFullGuide() {
        val selected=epgChannel
        // Always open the selected channel's provider. The active filter can
        // differ from the highlighted channel in a multi-source library.
        val sourceId=selected?.sourceId ?: activeSource?.id ?: return
        val category=currentCategory?.takeIf { it.sourceId==sourceId &&
            it.id!="*" && it.id!=CategoryOrdering.RECENT }?.id
            ?: selected?.categoryId?.takeIf { it.isNotBlank() } ?: "*"
        startActivity(Intent(this,EpgGuideActivity::class.java)
            .putExtra("sourceId",sourceId)
            .putExtra("categoryId",category)
            .putExtra("channelId",selected?.id.orEmpty()))
    }
    private fun epgMessage(message:String) {
        if(!::epgSchedule.isInitialized)return
        epgSchedule.removeAllViews()
        epgSchedule.addView(TvUi.text(this,message,15f).apply {
            maxLines=5;setTextColor(TvUi.grey)
            setPadding(0,TvUi.dp(this@BrowserActivity,14),0,0)
        })
    }
    private fun previewEpg(channel:MediaEntry) {
        if(kind!=Kind.LIVE || !::epgPane.isInitialized || epgPane.visibility!=View.VISIBLE)return
        val source=db.source(channel.sourceId) ?: return
        epgJob?.cancel()
        val generation=++guideGeneration
        epgTitle.text=channel.name
        epgChannel=channel
        epgMessage("Loading programme schedule…")
        // Show a muted preview only when the channel remains highlighted.
        // Fast D-pad movement cancels the debounce before any network/decoder work.
        previewHoverJob?.cancel()
        // A preview that is still resolving its URL for this same channel counts as
        // "showing": repeated focus/EPG callbacks must not cancel and restart it forever.
        val alreadyShowing=previewItem?.sourceId==channel.sourceId &&
            previewItem?.uid==channel.uid && ((previewPlayer?.playbackState ?: Player.STATE_IDLE) in
            listOf(Player.STATE_READY,Player.STATE_BUFFERING) || previewJob?.isActive==true)
        if(!alreadyShowing) {
            previewJob?.cancel()
            ++previewGeneration
            // Let the previous decoded frame remain until the user's new
            // channel selection settles; startPreview performs the switchover.
            previewPlaceholder.visibility=View.VISIBLE
            previewPlaceholder.text="Preparing preview…"
            previewHoverJob=lifecycleScope.launch {
                delay(250L)
                if(generation==guideGeneration && source.id in visibleSourceIds &&
                    kind==Kind.LIVE && !favorites &&
                    epgChannel?.sourceId==channel.sourceId && epgChannel?.uid==channel.uid &&
                    !ParentalControls.needsUnlock(this@BrowserActivity,source.id,Kind.LIVE,channel.categoryId)) {
                    startPreview(channel)
                }
            }
        } else {
            previewPlaceholder.visibility=View.GONE
        }
        // D-pad held scrolling never floods the provider: only the settled
        // channel is queried, and cached results have a ten-minute TTL.
        epgJob=lifecycleScope.launch {
            delay(240L)
            val programmes=try { epgRepository.schedule(source,channel) }
                catch(cancel:kotlinx.coroutines.CancellationException) { throw cancel }
                catch(_:Exception) {
                    if(generation==guideGeneration && kind==Kind.LIVE)epgMessage("Guide unavailable for this channel")
                    return@launch
                }
            if(generation!=guideGeneration || kind!=Kind.LIVE || source.id !in visibleSourceIds ||
                epgChannel?.sourceId!=channel.sourceId || epgChannel?.uid!=channel.uid)return@launch
            showEpg(programmes)
        }
    }
    /** Lightweight single-channel EPG timeline: widths reflect programme duration.
     * Only a bounded set of visible entries is rendered; no continuous animation.
     */
    private fun showEpg(programmes:List<EpgProgram>) {
        if(programmes.isEmpty()) {
            epgMessage("No EPG schedule returned for this channel.")
            return
        }
        epgSchedule.removeAllViews()
        val now=System.currentTimeMillis()
        val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
        programmes.filter {it.endMs>now-300_000L}.sortedBy {it.startMs}.take(16).forEach {programme->
            val current=programme.startMs<=now && programme.endMs>now
            val duration=((programme.endMs-programme.startMs)/60_000L).coerceIn(15L,120L)
            val width=TvUi.dp(this,(duration*3L).toInt().coerceIn(130,310))
            val title=TvUi.text(this,programme.title,14f,current).apply {
                maxLines=3
            }
            val time=TvUi.text(this,"${formatter.format(Date(programme.startMs))} – ${formatter.format(Date(programme.endMs))}",12f).apply {
                setTextColor(TvUi.grey)
            }
            val cell=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                isFocusable=true
                setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus)
                setPadding(TvUi.dp(this@BrowserActivity,10),TvUi.dp(this@BrowserActivity,12),
                    TvUi.dp(this@BrowserActivity,8),TvUi.dp(this@BrowserActivity,10))
                contentDescription="${programme.title}, ${formatter.format(Date(programme.startMs))}"
                addView(time)
                addView(title,LinearLayout.LayoutParams(-1,0,1f))
                if(current)addView(TvUi.text(this@BrowserActivity,"ON NOW",11f,true).apply {
                    setTextColor(Color.rgb(135,189,166))
                })
                setOnClickListener {showProgrammeDetails(programme)}
                setOnKeyListener {_,key,event->
                    if(event.action==KeyEvent.ACTION_DOWN && (key==KeyEvent.KEYCODE_BACK ||
                        (key==KeyEvent.KEYCODE_DPAD_LEFT && epgSchedule.indexOfChild(this)==0))) {
                        contentAdapter.focusIndex(content,lastContentFocusIndex);true
                    } else false
                }
            }
            epgSchedule.addView(cell,LinearLayout.LayoutParams(width,TvUi.dp(this,145)).apply {
                marginEnd=TvUi.dp(this@BrowserActivity,6)
            })
        }
        if(epgSchedule.childCount==0)epgMessage("No upcoming programmes")
    }
    private fun showProgrammeDetails(programme:EpgProgram) {
        val channel=epgChannel ?: return
        val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
        val description=programme.description.ifBlank {"Programme information unavailable"}.take(600)
        AlertDialog.Builder(this).setTitle(programme.title)
            .setMessage("${formatter.format(Date(programme.startMs))} – ${formatter.format(Date(programme.endMs))}\n\n$description")
            .setNegativeButton("Close",null)
            .setPositiveButton("Watch channel") {_,_->chooseItem(channel)}.show()
    }
    private fun chooseItem(item: MediaEntry) {
        ParentalControls.requireUnlock(this,item.sourceId,item.kind,item.categoryId) {chooseUnlockedItem(item)}
    }
    private fun chooseUnlockedItem(item: MediaEntry) {
        if(item.kind==Kind.LIVE) {
            if(previewItem?.sourceId==item.sourceId && previewItem?.uid==item.uid &&
                previewPlayer!=null)play(item)
            else startPreview(item)
            return
        }
        if(item.kind!=Kind.LIVE && item.parentId.isBlank())showDetails(item) else play(item)
    }
    private fun showDetails(item:MediaEntry) {
        startActivity(Intent(this,VodDetailsActivity::class.java)
            .putExtra("sourceId",item.sourceId).putExtra("uid",item.uid)
            .putExtra("id",item.id).putExtra("kind",item.kind.name).putExtra("extension",item.extension)
            .putExtra("name",item.name).putExtra("categoryId",item.categoryId)
            .putExtra("categoryName",item.categoryName).putExtra("artwork",item.artwork)
            .putExtra("stalkerMeta",item.stalkerMeta))
    }
    private fun play(item: MediaEntry) {
        val source = db.source(item.sourceId) ?: return
        val intent = Intent(this,PlayerActivity::class.java)
            .putExtra("sourceId",source.id).putExtra("id",item.id).putExtra("uid",item.uid).putExtra("extension",item.extension).putExtra("kind",item.kind.name)
            .putExtra("categoryId",item.categoryId).putExtra("name",item.name)
            .putExtra("parentId",item.parentId)
            .putExtra("stalkerMeta",item.stalkerMeta)
        startActivity(intent)
    }
    private fun showVodSort() {
        val options=VodSort.values()
        TvUi.choices(this,"Sort titles",options.map {it.label}) {choice ->
            vodSort=options[choice]
            if(sourceShowsRails()) {
                // Reorder only the small visible rail samples, not the full provider catalog.
                vodRails.invalidate()
            } else loadItems()
        }
    }
    private fun search() {
        categoryPreviewActive=false
        setNavigationState(menu=false,categoriesOpen=false)
        typingJob?.cancel()
        searchJob?.cancel()
        listJob?.cancel()
        cancelVodPrefetch()
        ++listGeneration
        contentHeader.visibility=View.GONE
        vodHero.visibility=View.GONE
        heroArtworkJob?.cancel()
        sortButton.visibility=View.GONE
        epgPane.visibility=View.GONE
        guideDivider.visibility=View.GONE
        contentPane.layoutParams=(contentPane.layoutParams as LinearLayout.LayoutParams).apply {width=0;weight=1f}
        epgPane.layoutParams=(epgPane.layoutParams as LinearLayout.LayoutParams).apply {width=0;weight=0f}
        stopPreview()
        searchInput.visibility=View.VISIBLE
        detailsLine.visibility=View.GONE
        searchInput.hint="Search Live TV, movies and series"
        if(content.adapter!==searchResults)content.adapter=searchResults
        if(content.layoutManager !is LinearLayoutManager || content.layoutManager is GridLayoutManager)
            content.layoutManager=LinearLayoutManager(this)
        content.setPadding(TvUi.dp(this,8),TvUi.dp(this,55),TvUi.dp(this,8),TvUi.dp(this,7))
        searchResults.submit(emptyList())
        setNavigationState(menu=false,categoriesOpen=false)
        // Focus only after the search view has been laid out. Opening Search via
        // either Home or the sidebar must immediately display the TV IME.
        searchInput.postDelayed({
            if (!isFinishing && !isDestroyed && searchInput.visibility==View.VISIBLE) {
                searchInput.requestFocus()
                val ime=getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                ime.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }, 180L)
        val query=searchInput.text.toString().trim()
        if(query.length>=2)searchAllVod(query)
    }
    /** Search results are progressive, not capped at four Stalker pages or 90
     * SQLite rows. Results are appended in bounded batches as the user scrolls.
     * The provider may not implement search=; do not crawl an unfiltered 100k
     * catalogue or claim its first 14 items represent the full answer. */
    private fun searchAllVod(raw:String) {
        val term=raw.trim()
        if(term.length<2)return
        val searchSources=browsingSources()
        if(searchSources.isEmpty()) {
            searchResults.submit(emptyList())
            loadingHint.text="No sources selected · enable or check a source to search"
            loadingHint.visibility=View.VISIBLE
            return
        }
        val generation=++listGeneration
        listJob?.cancel();searchJob?.cancel();cancelVodPrefetch()
        searchTermActive=term
        searchFound.clear()
        searchLocalCursors.clear()
        searchLocalDone.clear()
        searchRemote.clear()
        for(src in searchSources.filter {it.type==SourceType.STALKER}) {
            // The provider-compatible route is one global VOD search (type=vod,
            // category=0). Probe alternate module dialects only if the primary
            // route cannot return a usable first page; never fan out six requests
            // for every keystroke.
            searchRemote[src.id.toString()]=RemoteSearchCursor(category="0",module="vod")
        }
        searchLoadInProgress=false
        searchUncertain=false
        searchAutoRounds=0
        if(content.adapter!==searchResults)content.adapter=searchResults
        if(content.layoutManager !is LinearLayoutManager || content.layoutManager is GridLayoutManager)
            content.layoutManager=LinearLayoutManager(this)
        searchResults.submit(emptyList())
        content.setHasFixedSize(true)
        categoryHint.visibility=View.GONE
        loadingHint.text="Searching library…"
        loadingHint.visibility=View.VISIBLE
        searchJob=lifecycleScope.launch {
            try {
                // Indexed prefix matches first: this phase is independent of
                // network speed and doesn't wait for the 350 ms debounce.
                val quick=withContext(Dispatchers.IO) {
                    searchSources.flatMap { src -> Kind.values().flatMap {k ->
                        db.media(src.id,k,search=term,limit=65,prefixOnly=true)
                    } }
                }
                if(generation!=listGeneration || searchTermActive!=term)return@launch
                mergeSearchResults(quick)
                delay(350L)
                if(generation==listGeneration && searchTermActive==term)
                    fetchSearchBatch(term,generation)
            } catch(cancel:CancellationException) {throw cancel}
            catch(_:Exception) {
                if(generation==listGeneration) {
                    loadingHint.text="Search interrupted · scroll down to retry"
                    loadingHint.visibility=View.VISIBLE
                }
            }
        }
    }
    private fun isVisibleMedia(item:MediaEntry):Boolean =
        item.sourceId in visibleSourceIds && ParentalControls.visibleMedia(this,item)

    private fun mergeSearchResults(items:List<MediaEntry>) {
        items.filter(::isVisibleMedia).forEach {searchFound["${it.sourceId}:${it.kind}:${it.uid}"]=it}
        searchResults.submit(searchFound.values.toList())
    }
    private fun searchHasMore():Boolean =
        searchLocalDone.size<browsingSources().size*Kind.values().size || searchRemote.values.any {!it.done}

    /** SQLite is paged for ALL media types, not cut off at the first 90 items.
     * Only one network page per active module is fetched per batch, letting the
     * selected list remain usable while additional results are requested. */
    private suspend fun fetchSearchBatch(term:String,generation:Int) {
        if(searchLoadInProgress || generation!=listGeneration || searchTermActive!=term)return
        searchLoadInProgress=true
        loadingHint.text="Loading more search results…"
        loadingHint.visibility=View.VISIBLE
        try {
            val local=withContext(Dispatchers.IO) {
                val rows=ArrayList<MediaEntry>()
                for(src in browsingSources())for(k in Kind.values()) {
                    val key=src.id to k
                    if(key in searchLocalDone)continue
                    val cursor=searchLocalCursors[key] ?: 0L
                    val page=db.searchMediaAfter(src.id,k,term,cursor,limit=160)
                    rows.addAll(page.entries)
                    searchLocalCursors[key]=page.lastRowId
                    if(page.entries.size<160)searchLocalDone.add(key)
                }
                rows
            }
            if(generation!=listGeneration || searchTermActive!=term)return
            mergeSearchResults(local)
            if(searchRemote.isNotEmpty()) {
                // One provider-native search request per source per round. A
                // provider module fallback happens only when the primary global
                // VOD route returns no usable page or rejects the action.
                for((sourceKey,cursor) in searchRemote) {
                    val sourceId=sourceKey.toLongOrNull() ?: continue
                    val src=browsingSources().firstOrNull {it.id==sourceId} ?: continue
                    if(cursor.done)continue
                    var response:StalkerProvider.SearchPage?=null
                    var lastError:Exception?=null
                    while(cursor.fallbackIndex<stalkerSearchModuleOrder.size && response==null) {
                        cursor.module=stalkerSearchModuleOrder[cursor.fallbackIndex]
                        try {
                            val candidate=repository.searchStalkerVodPage(
                                src,term,cursor.module,cursor.page,cursor.category)
                            if(cursor.page==1 && candidate.entries.isEmpty()) {
                                // Empty primary route: try the alternate module
                                // once, without exposing any provider-search UI.
                                cursor.fallbackIndex++
                                continue
                            }
                            response=candidate
                        } catch(cancel:CancellationException){throw cancel}
                          catch(error:Exception) {
                            lastError=error
                            if(cursor.page==1)cursor.fallbackIndex++ else break
                          }
                    }
                    if(response==null) {
                        if(lastError!=null)searchUncertain=true
                        cursor.done=true
                        continue
                    }
                    cursor.errors=0
                    if(generation!=listGeneration || searchTermActive!=term)return
                    if(response.signature.isNotBlank() && response.signature==cursor.signature) {
                        cursor.done=true
                        continue
                    }
                    cursor.signature=response.signature
                    mergeSearchResults(response.entries)
                    cursor.page++
                    cursor.emptyPages=if(response.entries.isEmpty() && response.rawCount>0) cursor.emptyPages+1 else 0
                    // Never turn an ignored search= parameter into a silent
                    // full-catalogue crawl. Alternate modules are only used for
                    // an unusable first page, while valid routes page exhaustively.
                    if(cursor.emptyPages>=2 && response.hasMore) {
                        searchUncertain=true
                        cursor.done=true
                    } else cursor.done=!response.hasMore
                }
            }
            if(generation!=listGeneration || searchTermActive!=term)return
            loadingHint.text=when {
                searchHasMore() -> "${searchFound.size} found · scroll down for more"
                searchUncertain -> "${searchFound.size} found · provider search may be incomplete"
                searchFound.isEmpty() -> "No matching channels, movies or series"
                else -> "${searchFound.size} results"
            }
            loadingHint.visibility=if(searchHasMore() || searchUncertain || searchFound.isEmpty())View.VISIBLE else View.GONE
        } finally {
            if(generation==listGeneration && searchTermActive==term)searchLoadInProgress=false
        }
        // Short result lists cannot be scrolled yet. Continue a few bounded
        // batches automatically; longer result lists load on D-pad/scroll.
        if(generation==listGeneration && searchTermActive==term && searchHasMore() &&
            searchFound.size<140 && searchAutoRounds++<12) {
            content.post {if(generation==listGeneration)loadMoreSearch()}
        }
    }
    private fun loadMoreSearch() {
        val term=searchTermActive
        if(content.adapter!==searchResults || term.length<2 || searchLoadInProgress || !searchHasMore())return
        if(searchJob?.isActive==true)return
        val generation=listGeneration
        searchJob=lifecycleScope.launch {
            try {fetchSearchBatch(term,generation)}
            catch(cancel:CancellationException) {throw cancel}
            catch(_:Exception) {
                if(generation==listGeneration) {
                    searchUncertain=true
                    loadingHint.text="Search paused · scroll down to retry"
                    loadingHint.visibility=View.VISIBLE
                }
            }
        }
    }
    private fun focusCurrentCategory() {
        // Preserve the last category cursor when visiting the main menu.
        // Never reuse it in a different media kind or an unrelated source list.
        val focusKey=lastFocusedCategoryIdentity?.takeIf {
            lastFocusedCategoryKind==kind && lastFocusedCategoryFavorites==favorites
        }
        val saved=categoryAdapter.data().indexOfFirst {catIdentity(it)==focusKey}
        val selected=categoryAdapter.data().indexOfFirst {catIdentity(it)==catIdentity(currentCategory)}
        categoryFocusIndex=(if(saved>=0)saved else selected).coerceAtLeast(0)
        categoryAdapter.focusIndex(categories,categoryFocusIndex)
    }
    /** Right is the only directional action that moves from categories into
     * content. If the 130 ms hover debounce has not fired yet, ensure the
     * newly focused category is loaded before transferring focus. */
    private fun enterFocusedCategoryContent() {
        categoryFocusJob?.cancel()
        val selected=categoryAdapter.data().getOrNull(categoryFocusIndex)
        if(selected!=null && catIdentity(selected)!=catIdentity(currentCategory)) {
            val source=sourceOf(selected)
            if(source!=null && selected.id!="*" && selected.id!=CategoryOrdering.RECENT && ParentalControls.needsUnlock(this,source.id,kind,selected.id)) {
                chooseCategory(selected)
                return
            }
            previewCategory(selected)
            categoryPreviewActive=false
            focusContentAfterLoad=true
            if(sourceShowsRails())content.post {focusVisibleContent()}
            return
        }
        focusVisibleContent()
    }
    /**
     * Intercept BEFORE RecyclerView can delegate an unresolved DOWN to another pane.
     * When the focused card is on the last row, no next view exists yet; Android's
     * ordinary focus search can otherwise jump to the navigation rail (Home).
     * Keep focus on the current card and request/continue background paging.
     */
    private fun tuneChannelNumber() {
        val number=channelDigits.toString().toIntOrNull()
        channelDigits.clear()
        if(number==null || kind!=Kind.LIVE || favorites)return
        loadingHint.visibility=View.GONE
        lifecycleScope.launch {
            val found=withContext(Dispatchers.IO) {
                val selected=browsingSources()
                val cat=currentCategory
                when {
                    cat?.id==CategoryOrdering.RECENT -> recentlyPlayedForSection().getOrNull(number-1)
                    selected.size>1 && cat?.id=="*" -> db.mediaFromSources(selected.map{it.id},Kind.LIVE,
                        limit=1,offset=(number-1).coerceAtLeast(0)).firstOrNull()
                    else -> (if(cat?.sourceId?.let {it>0L}==true)db.source(cat.sourceId) else activeSource)?.let {src ->
                        db.media(src.id,Kind.LIVE,cat?.id?.takeUnless {it=="*"},
                            limit=1,offset=(number-1).coerceAtLeast(0)).firstOrNull()
                    }
                }
            }
            if(found==null || !isVisibleMedia(found)) {
                Toast.makeText(this@BrowserActivity,"Channel $number unavailable",Toast.LENGTH_SHORT).show()
                return@launch
            }
            val index=contentAdapter.data().indexOfFirst {it.sourceId==found.sourceId && it.uid==found.uid}
            if(index>=0)contentAdapter.focusIndex(content,index)
            previewEpg(found)
            previewHoverJob?.cancel() // Numeric tuning is deliberate: no second delayed restart.
            startPreview(found)
        }
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if(event.action==KeyEvent.ACTION_DOWN && kind==Kind.LIVE && !favorites &&
            searchInput.visibility!=View.VISIBLE && currentFocus !is EditText) {
            val digit=when(event.keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> event.keyCode-KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> event.keyCode-KeyEvent.KEYCODE_NUMPAD_0
                else -> -1
            }
            if(digit>=0) {
                if(channelDigits.length>=5)channelDigits.clear()
                channelDigits.append(digit)
                loadingHint.text="Channel ${channelDigits}"
                loadingHint.visibility=View.VISIBLE
                channelTuneHandler.removeCallbacks(tuneChannel)
                channelTuneHandler.postDelayed(tuneChannel,1000L)
                return true
            }
        }
        // Live TV has a third navigable guide pane. Right from channels opens
        // the selected channel's schedule (or Guide when EPG is unavailable),
        // and Left returns to the same channel rather than jumping to Home.
        if(event.action==KeyEvent.ACTION_DOWN && ::epgPane.isInitialized &&
            kind==Kind.LIVE && !favorites && epgPane.visibility==View.VISIBLE) {
            if(event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT && content.hasFocus()) {
                val scheduleEntry=(0 until epgSchedule.childCount)
                    .asSequence().map {epgSchedule.getChildAt(it)}
                    .firstOrNull {it.isFocusable && it.visibility==View.VISIBLE}
                if(scheduleEntry?.requestFocus()!=true) fullGuideButton.requestFocus()
                return true
            }
            if(event.keyCode==KeyEvent.KEYCODE_DPAD_LEFT &&
                (inside(currentFocus,epgPane) || fullGuideButton.hasFocus())) {
                contentAdapter.focusIndex(content,lastContentFocusIndex)
                return true
            }
        }
        // Take ownership of the two pane transitions before the view hierarchy's
        // default FocusFinder can jump into unrelated panes or the app menu.
        if(event.action==KeyEvent.ACTION_DOWN && event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT &&
            ::rail.isInitialized && rail.hasFocus()) {
            if(::searchInput.isInitialized && searchInput.visibility==View.VISIBLE)
                searchInput.requestFocus()
            else showCategories()
            return true
        }
        if(event.action==KeyEvent.ACTION_DOWN && event.keyCode==KeyEvent.KEYCODE_DPAD_LEFT &&
            ::categories.isInitialized && categories.hasFocus()) {
            showMenu()
            return true
        }
        if(event.action==KeyEvent.ACTION_DOWN && sourceFilterHost.visibility==View.VISIBLE &&
            inside(currentFocus,sourceFilterHost) &&
            (event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode==KeyEvent.KEYCODE_DPAD_UP)) {
            val boxes=(0 until sourceFilterHost.childCount).map { sourceFilterHost.getChildAt(it) }
                .filterIsInstance<CheckBox>()
            val selected=boxes.indexOf(currentFocus)
            if(selected>=0) {
                val destination=selected+if(event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1
                if(destination in boxes.indices)boxes[destination].requestFocus()
                else if(event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN && categoryAdapter.itemCount>0) {
                    categoryFocusIndex=0;categoryAdapter.focusIndex(categories,0)
                }
                return true
            }
        }
        // Vertical category navigation belongs solely to the category pane.
        // RecyclerView's default FocusFinder may otherwise jump to a poster,
        // especially when its adjacent category row isn't attached yet.
        if(event.action==KeyEvent.ACTION_DOWN && ::categories.isInitialized &&
            categories.hasFocus() && ::categoryAdapter.isInitialized &&
            (event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN || event.keyCode==KeyEvent.KEYCODE_DPAD_UP)) {
            // Use the intended category index, not a stale recycled holder:
            // repeated remote-key events can arrive before layout has attached
            // the next category row.
            val index=categoryFocusIndex
            if(event.keyCode==KeyEvent.KEYCODE_DPAD_UP && index==0 && sourceFilterHost.visibility==View.VISIBLE) {
                val check=(sourceFilterHost.childCount-1 downTo 0).asSequence()
                    .map { sourceFilterHost.getChildAt(it) }.firstOrNull { it is CheckBox && it.isFocusable }
                if(check!=null) {check.requestFocus();return true}
            }
            val delta=if(event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1
            val target=(index+delta).coerceIn(0,(categoryAdapter.itemCount-1).coerceAtLeast(0))
            if(categoryAdapter.itemCount>0 && target!=index) {
                categoryFocusIndex=target
                categoryAdapter.focusIndex(categories,target)
            }
            return true
        }
        if(event.action==KeyEvent.ACTION_DOWN && categories.hasFocus() &&
            event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT) {
            enterFocusedCategoryContent()
            return true
        }
        if(event.action==KeyEvent.ACTION_DOWN && ::content.isInitialized &&
            content.adapter===searchResults && content.hasFocus()) {
            // A nested search rail must never delegate fast remote-control
            // repeats to Android FocusFinder: it may otherwise jump to Home.
            when(event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> return searchResults.moveHorizontal(content,currentFocus,-1)
                KeyEvent.KEYCODE_DPAD_RIGHT -> return searchResults.moveHorizontal(content,currentFocus,1)
                KeyEvent.KEYCODE_DPAD_DOWN -> return searchResults.moveVertical(content,currentFocus,1)
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if(!searchResults.moveVertical(content,currentFocus,-1) && searchInput.visibility==View.VISIBLE)
                        searchInput.requestFocus()
                    return true
                }
            }
        }
        // Make the grid itself own each directional step. On Android TV, native
        // FocusFinder can otherwise pick Home when an off-screen poster has not
        // attached yet, particularly after a fast scroll or a page insertion.
        if(event.action==KeyEvent.ACTION_DOWN && ::content.isInitialized &&
            content.hasFocus() && content.adapter===contentAdapter) {
            val position=currentFocus?.let {content.findContainingViewHolder(it)}
                ?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            if(position!=RecyclerView.NO_POSITION) {
                val total=contentAdapter.itemCount
                val columns=(content.layoutManager as? GridLayoutManager)?.spanCount ?: 1
                when(event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val next=position+columns
                        if(next<total) {contentAdapter.focusIndex(content,next);return true}
                        if(kind==Kind.LIVE || favorites) return true
                        if(pageFetchFailed)retryInterruptedPage()
                        else if(!loadingPage && !remoteEnded && canFetchVod()) {
                            pendingFocusPosition=next
                            loadNextPage()
                        } else if(!loadingPage && canFetchVod() && !sweepDone && currentCategory?.id=="*")
                            maybeExpandVodCategories(manual=true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if(position>=columns) {contentAdapter.focusIndex(content,position-columns);return true}
                        if(sortButton.visibility==View.VISIBLE)sortButton.requestFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if(position%columns!=0)contentAdapter.focusIndex(content,position-1)
                        else if(searchInput.visibility!=View.VISIBLE) {
                            showCategories()
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if(position%columns!=columns-1 && position+1<total)
                            contentAdapter.focusIndex(content,position+1)
                        return true
                    }
                }
            }
        }
        if(event.action==KeyEvent.ACTION_DOWN && ::content.isInitialized &&
            content.hasFocus() && content.adapter===vodRails) {
            when(event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {vodRails.focusAdjacentRow(content,currentFocus,1);return true}
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if(!vodRails.focusAdjacentRow(content,currentFocus,-1) && sortButton.visibility==View.VISIBLE)
                        sortButton.requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    return vodRails.moveLeftWithinRail(currentFocus,content)
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    return vodRails.moveRightWithinRail(currentFocus,content)
                }
            }
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN &&
            ::content.isInitialized && ::contentAdapter.isInitialized && content.hasFocus() &&
            kind != Kind.LIVE && !favorites && searchQuery == null && content.adapter === contentAdapter) {
            val focused = currentFocus?.let { content.findContainingViewHolder(it) }
            val position = focused?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            val total = contentAdapter.itemCount
            val span = (content.layoutManager as? GridLayoutManager)?.spanCount ?: 1
            if (position != RecyclerView.NO_POSITION && total > 0 && TvFocusPolicy.lastLoadedRow(position,total,span)) {
                if(pageFetchFailed) {
                    retryInterruptedPage()
                } else if (!loadingPage && !remoteEnded && canFetchVod()) {
                    pendingFocusPosition = (position + span).coerceAtMost(total)
                    loadNextPage()
                } else if (!loadingPage && canFetchVod() && !sweepDone && currentCategory?.id == "*") {
                    maybeExpandVodCategories(manual=true)
                }
                // Never pass an unresolved grid movement to focusSearch(Home).
                return true
            }
        }
        // Do not let Android's default focus search escape a RecyclerView to
        // the Home rail when the requested grid cell/row does not exist.
        if(event.action==KeyEvent.ACTION_DOWN && ::content.isInitialized && content.hasFocus()) {
            if(content.adapter===vodRails && event.keyCode==KeyEvent.KEYCODE_DPAD_LEFT)
                return vodRails.moveLeftWithinRail(currentFocus,content)
            val holder=currentFocus?.let {content.findContainingViewHolder(it)}
            val index=holder?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            if(index!=RecyclerView.NO_POSITION) {
                val grid=content.layoutManager as? GridLayoutManager
                val span=grid?.spanCount ?: 1
                when(event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> if(TvFocusPolicy.firstLoadedRow(index,span)) {
                        if(sortButton.visibility==View.VISIBLE)sortButton.requestFocus()
                        else if(searchInput.visibility==View.VISIBLE)searchInput.requestFocus()
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> if(TvFocusPolicy.firstColumn(index,span)) {
                        if(searchInput.visibility!=View.VISIBLE) {
                            showCategories()
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if(grid!=null && TvFocusPolicy.lastColumn(index,contentAdapter.itemCount,span)) {
                        // No content panel exists beyond the rightmost card.
                        return true
                    }
                }
            }
        }
        if(event.action==KeyEvent.ACTION_DOWN && ::categories.isInitialized && categories.hasFocus()) {
            val holder=currentFocus?.let {categories.findContainingViewHolder(it)}
            val index=holder?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
            if(event.keyCode==KeyEvent.KEYCODE_DPAD_UP && index==0)return true
            if(event.keyCode==KeyEvent.KEYCODE_DPAD_DOWN &&
                index!=RecyclerView.NO_POSITION && index==categoryAdapter.itemCount-1)return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val focus = currentFocus
        if(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && rail.hasFocus()) {
            showCategories();return true
        }
        if(keyCode == KeyEvent.KEYCODE_DPAD_DOWN && sortButton.hasFocus()) {
            focusVisibleContent();return true
        }
        if(keyCode == KeyEvent.KEYCODE_DPAD_DOWN && searchInput.visibility==View.VISIBLE && searchInput.hasFocus()) {
            if(searchResults.itemCount>0)searchResults.focusFirst(content)
            return true
        }
        if(keyCode == KeyEvent.KEYCODE_BACK) {
            if(kind==Kind.LIVE && !favorites && epgPane.visibility==View.VISIBLE &&
                inside(currentFocus,epgPane)) {
                contentAdapter.focusIndex(content,lastContentFocusIndex)
                return true
            }
            if(searchInput.visibility==View.VISIBLE && (searchInput.hasFocus() || content.adapter===searchResults)) {
                searchInput.visibility=View.GONE;loadCategories();return true
            }
            if(content.hasFocus() || sortButton.hasFocus()) { showCategories(); return true }
            if(categories.hasFocus()) { showMenu();return true }
        }
        if(keyCode == KeyEvent.KEYCODE_DPAD_LEFT && categories.hasFocus()) {
            showMenu();return true
        }
        if(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && categories.hasFocus()) {
            enterFocusedCategoryContent();return true
        }
        if(keyCode==KeyEvent.KEYCODE_SEARCH || keyCode==KeyEvent.KEYCODE_PROG_YELLOW) {
            search();return true
        }
        if(keyCode==KeyEvent.KEYCODE_PROG_GREEN && ::sortButton.isInitialized && sortButton.visibility==View.VISIBLE) {
            sortButton.performClick();return true
        }
        if((keyCode == KeyEvent.KEYCODE_MENU || keyCode==KeyEvent.KEYCODE_PROG_RED) && content.hasFocus()) {
            val pos = content.getChildAdapterPosition(focus ?: return super.onKeyDown(keyCode,event))
            val item = contentAdapter.data().getOrNull(pos)
            if(item != null) { val added=db.toggleFavorite(item);Toast.makeText(this,if(added) "Added to favorites" else "Removed from favorites",Toast.LENGTH_SHORT).show() }
            return true
        }
        return super.onKeyDown(keyCode,event)
    }
}
