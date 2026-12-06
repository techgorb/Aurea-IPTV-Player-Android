package com.techgorb.iptv.nativeapp.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.VodRailFetchPolicy
import com.techgorb.iptv.nativeapp.data.VodRailPriorityPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** "All" is a virtual category index, not an unbounded combined provider feed.
 * Only on-screen rails query their first few cached items. Horizontal scrolling
 * never silently scans hundreds of remote category pages.
 */
class VodRailsAdapter(
    private val scope:CoroutineScope,
    private val loadPage:suspend (Category,Int,Int,Boolean)->RailPage,
    private val openCategory:(Category)->Unit,
    private val openItem:(MediaEntry)->Unit,
    private val onHighlight:(MediaEntry)->Unit = {},
    private val onFavorite:(MediaEntry)->Unit = {},
    private val isFavorite:(MediaEntry)->Boolean = { false },
    private val onFavoriteLongPress:(MediaEntry)->Unit = {},
    private val retryCategory:(Category)->Unit = {},
    private val onNavigateToMenu:()->Unit = {}
):RecyclerView.Adapter<VodRailsAdapter.RailHolder>() {
    data class RailPage(val entries:List<MediaEntry>,val hasMore:Boolean,val failed:Boolean=false)
    private val categories=ArrayList<Category>()
    private val mountedRows=java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<RailHolder,Boolean>())
    /** Called only on the UI thread when a large provider import has committed
     * another durable batch. Only mounted rows near their loaded boundary ask
     * SQLite for another small page; never rebuild all carousel adapters. */
    fun onExternalRowsAvailable(category:Category) {
        val key=categoryKey(category)
        complete.remove(key)
        mountedRows.toList().filter {it.categoryId==key && it.section.isAttachedToWindow}
            .forEach {holder ->
                if(holder.adapter.itemCount==0 ||
                    (holder.horizontal.layoutManager as? LinearLayoutManager)
                        ?.findLastVisibleItemPosition()?.let {it>=holder.adapter.itemCount-6}==true) {
                    holder.status.postDelayed({
                        if(holder.categoryId==key && holder.section.isAttachedToWindow)
                            loadMore(holder,holder.adapter.itemCount==0)
                    },120L)
                }
            }
    }
    /** Provider genre IDs are NOT unique between different playlists. */
    private fun categoryKey(cat:Category):String=SourceMembership.categoryKey(cat)
    // Keep only a small window of category snapshots on low-memory TV boxes.
    // An evicted category MUST become eligible for loading again. Otherwise a
    // finished entry can remain in `complete` and render an empty rail forever.
    private val itemsCache=object:LinkedHashMap<String,List<MediaEntry>>(VodRailFetchPolicy.MAX_CACHED_CATEGORIES,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,List<MediaEntry>>?):Boolean {
            val evict=size>VodRailFetchPolicy.MAX_CACHED_CATEGORIES
            if(evict && eldest!=null)complete.remove(eldest.key)
            return evict
        }
    }
    private val horizontalPositions=mutableMapOf<String,Int>()
    private val complete=mutableSetOf<String>()
    private val loading=mutableSetOf<String>()
    private val activeJobs=mutableSetOf<Job>()
    // A provider failure must wait for an explicit OK retry, not poll every
    // time the row is rebound or focus approaches its right-hand edge.
    private val failedCategories=mutableSetOf<String>()
    private val failureCount=mutableMapOf<String,Int>()
    private val failedAtMs=mutableMapOf<String,Long>()
    private fun markFailed(key:String) {
        failedCategories.add(key)
        failureCount[key]=(failureCount[key] ?: 0)+1
        failedAtMs[key]=android.os.SystemClock.uptimeMillis()
    }
    private fun clearFailure(key:String) {
        failedCategories.remove(key);failureCount.remove(key);failedAtMs.remove(key)
    }
    /** True when the failure is still cooling down (or exhausted its automatic retries). */
    private fun failureBlocks(key:String):Boolean {
        if(key !in failedCategories)return false
        val since=android.os.SystemClock.uptimeMillis()-(failedAtMs[key] ?: 0L)
        if(VodRailPriorityPolicy.mayAutoRetry(failureCount[key] ?: 0,since)) {
            failedCategories.remove(key) // keep the count so back-off keeps growing
            return false
        }
        return true
    }
    private val pageSize=VodRailFetchPolicy.PAGE_SIZE
    // Do not hit one Stalker server with a burst of category requests.
    // One background slot may fetch nearby rows, while one slot stays available
    // for the actively focused row. Unlike a single FIFO semaphore, background
    // rows cannot monopolize both connections while the user is browsing.
    private val foregroundSlot=Semaphore(VodRailPriorityPolicy.FOREGROUND_SLOTS)
    private val backgroundSlot=Semaphore(VodRailPriorityPolicy.BACKGROUND_SLOTS)
    private var catalogScopeKey:String=""
    private val sharedPool=RecyclerView.RecycledViewPool()
    private var rowFocusGeneration=0
    private var pendingRowIndex=-1
    private var foregroundOwner:RailHolder?=null
    inner class RailHolder(
        val section:LinearLayout,
        val name:TextView,
        val horizontal:RecyclerView,
        val adapter:TvListAdapter<MediaEntry>,
        val status:TextView
    ):RecyclerView.ViewHolder(section) {
        var job:Job?=null
        var categoryId:String=""
        var lastError=false
        var backgroundRequest=false
        var promoteWhenCancelled=false
        var advanceFromIndex=-1
        var emptyContinuationBursts=0
        var warmPrefetchScheduled=false
    }
    override fun getItemCount()=categories.size
    fun setCatalogScope(key:String) {
        if(catalogScopeKey==key)return
        catalogScopeKey=key
        activeJobs.toList().forEach {it.cancel()}
        activeJobs.clear()
        foregroundOwner=null
        itemsCache.clear()
        horizontalPositions.clear()
        complete.clear();loading.clear();failedCategories.clear();failureCount.clear();failedAtMs.clear()
        if(categories.isNotEmpty())notifyItemRangeChanged(0,categories.size)
    }
    fun invalidate() {
        activeJobs.toList().forEach {it.cancel()}
        activeJobs.clear()
        foregroundOwner=null
        itemsCache.clear()
        complete.clear();loading.clear();failedCategories.clear();failureCount.clear();failedAtMs.clear()
        if(categories.isNotEmpty())notifyItemRangeChanged(0,categories.size)
    }
    fun submit(value:List<Category>) {
        // All is the virtual index of the real provider's categories, not a
        // duplicate carousel repeated above them.
        val incoming=value.filter {it.id!="*" && it.id!="0" && it.id.isNotBlank()}.distinctBy {categoryKey(it)}
        if(categories==incoming)return // reopening All keeps existing focused carousels mounted
        // New verified categories normally append to the existing All rows.
        // Keep mounted RecyclerViews and their poster focus rather than
        // invalidating every row when a background category probe completes.
        val oldSize=categories.size
        if(oldSize<=incoming.size && incoming.take(oldSize)==categories.toList()) {
            categories.addAll(incoming.drop(oldSize))
            if(incoming.size>oldSize)notifyItemRangeInserted(oldSize,incoming.size-oldSize)
        } else {
            categories.clear()
            categories.addAll(incoming)
            notifyDataSetChanged()
        }
    }
    /** Consume LEFT on the real nested poster RecyclerView, including pending pages.
     * Only a confirmed first poster may enter the main menu. */
    fun moveLeftWithinRail(focused:View?,outer:RecyclerView):Boolean {
        val section=focused?.let {outer.findContainingViewHolder(it)} as? RailHolder ?: return true
        val index=section.horizontal.findContainingViewHolder(focused)?.bindingAdapterPosition
            ?: RecyclerView.NO_POSITION
        if(index==RecyclerView.NO_POSITION)return true
        if(index==0)onNavigateToMenu()
        else section.adapter.focusIndex(section.horizontal,index-1)
        return true
    }
    fun focusFirst(list:RecyclerView) = focusNearest(list,0)
    fun focusNearest(list:RecyclerView,index:Int) {
        if(categories.isEmpty())return
        val row=index.coerceIn(0,categories.lastIndex)
        // Keep both axes when focus temporarily moves outside the virtualized row.
        val remembered=horizontalPositions[categoryKey(categories[row])] ?: 0
        focusRow(list,row,remembered)
    }
    /** Navigate vertically within nested poster rails without allowing the TV's
     * default FocusFinder to jump to Home on a recycled/off-screen row.
     * RecyclerViews are not replaced; only the target row scrolls into view.
     */
    fun focusAdjacentRow(outer:RecyclerView,focused:View?,direction:Int):Boolean {
        if(categories.isEmpty())return false
        val existing=focused?.let {outer.findContainingViewHolder(it)} as? RailHolder
        val index=existing?.bindingAdapterPosition ?: RecyclerView.NO_POSITION
        if(index==RecyclerView.NO_POSITION)return false
        val base=if(pendingRowIndex>=0)pendingRowIndex else index
        val target=base+direction
        if(target !in categories.indices)return false
        val horizontalIndex=(existing?.horizontal?.layoutManager as? LinearLayoutManager)
            ?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        focusRow(outer,target,horizontalIndex)
        return true
    }
    /** Consume every RIGHT step inside a VOD rail. During pagination or row
     * recycling, never let Android FocusFinder escape into another pane. */
    fun moveRightWithinRail(focused:View?,outer:RecyclerView):Boolean {
        val section=focused?.let {outer.findContainingViewHolder(it)} as? RailHolder
            ?: return true
        val index=section.horizontal.findContainingViewHolder(focused)?.bindingAdapterPosition
            ?: RecyclerView.NO_POSITION
        if(index==RecyclerView.NO_POSITION)return true
        val next=index+1
        if(next>=section.adapter.itemCount) {
            section.advanceFromIndex=index
            requestForeground(section)
            loadMore(section,false)
            return true
        }
        section.adapter.focusIndex(section.horizontal,next)
        return true
    }
    private fun focusRow(outer:RecyclerView,index:Int,horizontalIndex:Int) {
        if(index !in categories.indices)return
        pendingRowIndex=index
        val generation=++rowFocusGeneration
        val lm=outer.layoutManager as? LinearLayoutManager ?: return
        lm.scrollToPositionWithOffset(index,0)
        val activate={holder:RailHolder ->
            if(generation!=rowFocusGeneration)false else {
                val available=holder.adapter.itemCount
                val desired=horizontalIndex.coerceAtMost((available-1).coerceAtLeast(0))
                val target=holder.horizontal.findViewHolderForAdapterPosition(desired)?.itemView
                if(target==null && available>0)holder.horizontal.scrollToPosition(desired)
                val success=(target?.requestFocus()==true) ||
                    (available==0 && holder.status.requestFocus())
                if(success)pendingRowIndex=-1
                success
            }
        }
        outer.post {
            if(generation!=rowFocusGeneration)return@post
            val holder=outer.findViewHolderForAdapterPosition(index) as? RailHolder
            if(holder!=null && activate(holder))return@post
            // The outer or inner row can require a second layout pass.
            outer.post {
                if(generation!=rowFocusGeneration)return@post
                (outer.findViewHolderForAdapterPosition(index) as? RailHolder)?.let {h->
                    if(!activate(h) && h.adapter.itemCount>0)h.horizontal.post {
                        if(generation==rowFocusGeneration)activate(h)
                    }
                }
            }
        }
    }
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):RailHolder {
        val ctx=parent.context
        val cardWidth=PosterSizing.widthForScreen(
            ctx.resources.displayMetrics.widthPixels / ctx.resources.displayMetrics.density,
            if(ctx.resources.displayMetrics.widthPixels / ctx.resources.displayMetrics.density < 850f)54 else 62)
        val section=LinearLayout(ctx).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(ctx,5),TvUi.dp(ctx,8),0,TvUi.dp(ctx,6))
            isFocusable=false
            descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val name=TvUi.focusableText(ctx,"",14f).apply {
            gravity=Gravity.CENTER_VERTICAL
            setPadding(TvUi.dp(ctx,8),0,TvUi.dp(ctx,8),0)
            maxLines=1
        }
        section.addView(name,LinearLayout.LayoutParams(-1,TvUi.dp(ctx,32)))
        val horizontal=TvUi.paneList(ctx).apply {
            layoutManager=LinearLayoutManager(ctx,RecyclerView.HORIZONTAL,false).apply {
                initialPrefetchItemCount=5 // Warm nearby holders, not entire shelves.
            }
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setPadding(0,0,0,0)
            setHasFixedSize(true)
            setRecycledViewPool(sharedPool)
            setItemViewCacheSize(5)
        }
        lateinit var railAdapter:TvListAdapter<MediaEntry>
        railAdapter=TvListAdapter(
            label={it.name},onClick=openItem,artwork={it.artwork},
            onLongClick=onFavoriteLongPress,
            cornerActionIcon={ if(isFavorite(it)) "♥" else "♡" },
            cornerActionActive=isFavorite,
            onCornerAction=onFavorite,
            onFocusedPosition={index,total->
                (section.tag as? RailHolder)?.categoryId?.takeIf {it.isNotBlank()}?.let {key ->
                    horizontalPositions[key]=index
                }
                railAdapter.data().getOrNull(index)?.let(onHighlight)
                railAdapter.prefetchArtworkAhead(horizontal.context,index,6)
                ((horizontal.parent as? LinearLayout)?.tag as? RailHolder)?.let {holder ->
                    requestForeground(holder)
                    if(VodRailPriorityPolicy.needsNextPage(index,total))loadMore(holder,false)
                }
            },
            cardMode=true,horizontalCards=true,posterWidthDp=cardWidth,
            onHorizontalDpad={_,index,direction ->
                if(direction<0) {
                    if(index==0)onNavigateToMenu()
                    else railAdapter.focusIndex(horizontal,index-1)
                } else {
                    val owner=section.tag as? RailHolder
                    if(index+1<railAdapter.itemCount)railAdapter.focusIndex(horizontal,index+1)
                    else if(owner!=null) {
                        owner.advanceFromIndex=index
                        requestForeground(owner)
                        loadMore(owner,false)
                    }
                }
                true // A missing/recycled neighbour never delegates focus to Home.
            })
        val adapter=railAdapter
        horizontal.adapter=adapter
        section.addView(horizontal,LinearLayout.LayoutParams(-1,
            TvUi.dp(ctx,PosterSizing.cardHeightDp(cardWidth)+4)))
        val status=TvUi.focusableText(ctx,"Loading titles…",13f).apply {
            setPadding(TvUi.dp(ctx,12),0,TvUi.dp(ctx,12),0)
            gravity=Gravity.CENTER_VERTICAL
        }
        section.addView(status,LinearLayout.LayoutParams(-1,TvUi.dp(ctx,30)))
        return RailHolder(section,name,horizontal,adapter,status).also { holder ->
            mountedRows.add(holder)
            status.setOnFocusChangeListener { _,focused ->
                if(focused)requestForeground(holder)
            }
            name.setOnFocusChangeListener { _,focused ->
                if(focused)requestForeground(holder)
            }
            status.setOnClickListener {
                categories.firstOrNull {categoryKey(it)==holder.categoryId}?.let(retryCategory)
                holder.emptyContinuationBursts=0
                // A manual retry is possible even for a category whose old
                // persisted page cursor incorrectly claimed completion.
                complete.remove(holder.categoryId)
                clearFailure(holder.categoryId)
                holder.lastError=false
                showRailState(holder)
                loadMore(holder,true)
            }
            section.tag=holder
            horizontal.addOnScrollListener(object:RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recycler:RecyclerView,newState:Int) {
                    if(newState==RecyclerView.SCROLL_STATE_IDLE && holder.categoryId.isNotBlank()) {
                        val layout=recycler.layoutManager as LinearLayoutManager
                        horizontalPositions[holder.categoryId]=layout.findFirstVisibleItemPosition().coerceAtLeast(0)
                        if(layout.findLastVisibleItemPosition()>=holder.adapter.itemCount-5)loadMore(holder,false)
                    }
                }
            })
        }
    }
    private fun showRailState(holder:RailHolder) {
        val empty=holder.adapter.itemCount==0
        val placeholderFocused=!empty && holder.status.hasFocus()
        // Transfer keyboard focus BEFORE hiding the loading placeholder. If it
        // disappears while focused, Android can select the distant Home icon.
        // INVISIBLE (not GONE): every rail keeps its height, so rows never slide while data arrives.
        holder.horizontal.visibility=if(empty)View.INVISIBLE else View.VISIBLE
        holder.status.visibility=if(empty || placeholderFocused || holder.lastError)View.VISIBLE else View.INVISIBLE
        holder.status.text=when {
            holder.categoryId in loading -> "Loading titles…"
            holder.lastError -> "Could not load more titles  ·  OK to retry"
            holder.categoryId in complete -> "No titles in this category  ·  OK to retry"
            else -> "No titles yet  ·  OK to retry"
        }
        if(placeholderFocused) {
            val key=holder.categoryId
            holder.horizontal.post {
                if(holder.categoryId!=key || holder.adapter.itemCount==0)return@post
                val first=holder.horizontal.findViewHolderForAdapterPosition(0)?.itemView
                if(first?.requestFocus()!=true)holder.name.requestFocus()
                holder.status.visibility=View.INVISIBLE
            }
        }
    }
    private fun loadMore(holder:RailHolder,first:Boolean) {
        val key=holder.categoryId
        val category=categories.firstOrNull {categoryKey(it)==key} ?: return
        if(key in complete || failureBlocks(key) || key in loading || holder.job?.isActive==true)return
        loading.add(key)
        holder.lastError=false
        showRailState(holder)
        val scopeAtLaunch=catalogScopeKey
        // A recycled cache snapshot must never rewind a still-mounted rail.
        val offset=VodRailPriorityPolicy.nextOffset(itemsCache[key]?.size ?: 0,holder.adapter.itemCount)
        // Focused rows can use their reserved connection even while one
        // adjacent row is prefetching in the background.
        val foreground=holder.horizontal.hasFocus() || holder.status.hasFocus() || holder.name.hasFocus()
        holder.backgroundRequest=!foreground
        holder.promoteWhenCancelled=false
        holder.job=scope.launch {
            var interrupted=false
            try {
                val page=if(foreground)foregroundSlot.withPermit {loadPage(category,offset,pageSize,foreground)}
                    else backgroundSlot.withPermit {loadPage(category,offset,pageSize,foreground)}
                if(scopeAtLaunch!=catalogScopeKey || holder.categoryId!=key)return@launch
                val unique=(if(holder.adapter.itemCount>itemsCache[key].orEmpty().size)
                    holder.adapter.data() else itemsCache[key].orEmpty())
                    .plus(page.entries).distinctBy {it.uid}
                if(unique.isNotEmpty())itemsCache[key]=unique
                holder.lastError=page.failed
                if(page.failed)markFailed(key) else clearFailure(key)
                if(first) {
                    holder.adapter.submit(unique)
                    holder.horizontal.scrollToPosition(horizontalPositions[key] ?: 0)
                } else holder.adapter.appendUnique(unique){it.uid}
                if(holder.section.hasFocus())
                    holder.adapter.prefetchArtworkAhead(holder.horizontal.context,
                        (holder.horizontal.layoutManager as LinearLayoutManager)
                            .findLastVisibleItemPosition().coerceAtLeast(0),5)
                // Right at the final loaded poster should advance once the next
                // provider page arrives, but only if focus stayed on that poster.
                val anchor=holder.advanceFromIndex
                holder.advanceFromIndex=-1
                if(anchor>=0 && holder.adapter.itemCount>anchor+1) {
                    holder.horizontal.post {
                        if(holder.categoryId!=key || !holder.section.isAttachedToWindow)return@post
                        val focused=holder.horizontal.findFocus()
                        val position=focused?.let {holder.horizontal.findContainingViewHolder(it)?.bindingAdapterPosition}
                        if(position==anchor)holder.adapter.focusIndex(holder.horizontal,anchor+1)
                    }
                }
                // Once a category is genuinely exhausted, don't fetch it again
                // automatically on every ViewHolder rebind. Manual OK can retry.
                if(!page.hasMore)complete.add(key)
            } catch(cancel:CancellationException){interrupted=true;throw cancel}
              catch(_:Exception){
                  if(scopeAtLaunch==catalogScopeKey && holder.categoryId==key) {
                      holder.lastError=true
                      markFailed(key)
                  }
              } finally {
                if(scopeAtLaunch==catalogScopeKey)loading.remove(key)
                val ownJob=kotlin.coroutines.coroutineContext[Job]
                ownJob?.let {activeJobs.remove(it)}
                // A recycled holder can be rebound while an old request is
                // being cancelled. Only the currently-owned job may restyle it.
                if(scopeAtLaunch==catalogScopeKey && holder.categoryId==key &&
                    holder.job === kotlin.coroutines.coroutineContext[Job]) {
                    holder.job=null
                    holder.backgroundRequest=false
                    val wasPromoting=holder.promoteWhenCancelled
                    holder.promoteWhenCancelled=false
                    showRailState(holder)
                    if(holder.lastError && (failureCount[key] ?: 0)<=VodRailPriorityPolicy.MAX_AUTO_RETRIES) {
                        val wait=VodRailPriorityPolicy.retryDelayMs(failureCount[key] ?: 1)+150L
                        holder.status.postDelayed({
                            if(holder.categoryId==key && holder.section.isAttachedToWindow &&
                                holder.bindingAdapterPosition!=RecyclerView.NO_POSITION && holder.job==null)
                                loadMore(holder,holder.adapter.itemCount==0)
                        },wait)
                    }
                    // The first cached fourteen posters should paint instantly.
                    // Then warm one bounded batch while that row remains in focus;
                    // don't wait for nine more D-pad presses to begin fetching.
                    // Only one automatic warm-up per binding prevents a loop on
                    // mixed-category pages containing no more requested titles.
                    if(!interrupted && !holder.lastError && key !in complete &&
                        holder.adapter.itemCount in 1..30 && !holder.warmPrefetchScheduled) {
                        holder.horizontal.post {
                            if(holder.categoryId==key && holder.section.isAttachedToWindow &&
                                holder.section.hasFocus() && !holder.warmPrefetchScheduled) {
                                holder.warmPrefetchScheduled=true
                                loadMore(holder,false)
                            }
                        }
                    }
                    if(!interrupted && !holder.lastError && holder.adapter.itemCount==0 &&
                        key !in complete && holder.section.hasFocus() && holder.emptyContinuationBursts<3) {
                        holder.emptyContinuationBursts++
                        holder.status.post {
                            if(holder.categoryId==key && holder.section.hasFocus())loadMore(holder,false)
                        }
                    }
                    // Cancelled queued background requests MUST restart on the
                    // foreground slot; otherwise the selected rail stays empty.
                    // Also retry one recycled visible empty row after its lock
                    // is released (without touching a detached holder).
                    if(interrupted && key !in complete) {
                        holder.status.post {
                            if(holder.categoryId!=key || !holder.section.isAttachedToWindow ||
                                holder.bindingAdapterPosition==RecyclerView.NO_POSITION)return@post
                            val focused=holder.section.hasFocus()
                            if(VodRailPriorityPolicy.shouldResumeAfterPromotion(
                                    interrupted,wasPromoting,true,true,focused) ||
                                (focused && holder.adapter.itemCount==0))
                                loadMore(holder,holder.adapter.itemCount==0)
                        }
                    }
                }
            }
        }
        holder.job?.let {activeJobs.add(it)}
    }
    /** A focus change preempts queued/background category work without waiting
     * behind other rows. It never cancels a foreground fetch mid-page.
     */
    private fun requestForeground(holder:RailHolder) {
        if(!holder.section.hasFocus())return
        if(foregroundOwner !== holder) {
            // A previously focused category must not block the newly selected
            // row on the reserved foreground connection. Its fetched pages stay
            // in SQLite, so cancelling its current page cannot lose the catalog.
            foregroundOwner?.let { previous ->
                if(previous.job?.isActive==true && !previous.backgroundRequest)
                    previous.job?.cancel()
            }
            foregroundOwner=holder
        }
        if(VodRailPriorityPolicy.shouldPromote(
                holder.backgroundRequest,holder.job?.isActive==true,holder.section.hasFocus())) {
            holder.promoteWhenCancelled=true
            holder.job?.cancel()
        } else if(holder.job?.isActive!=true) {
            loadMore(holder,holder.adapter.itemCount==0)
        }
    }
    override fun onBindViewHolder(holder:RailHolder,position:Int) {
        val category=categories[position]
        val key=categoryKey(category)
        val changed=holder.categoryId!=key
        if(changed) {
            holder.promoteWhenCancelled=false
            holder.advanceFromIndex=-1
            holder.warmPrefetchScheduled=false
            holder.emptyContinuationBursts=0
            // Detach old ownership immediately. The old request's finally
            // block must not block the recycled holder from loading its new
            // category (nor overwrite the new holder's state).
            val oldJob=holder.job
            holder.job=null
            oldJob?.cancel()
        }
        holder.categoryId=key
        holder.name.text=category.name
        holder.name.setOnClickListener {openCategory(category)}
        // Rebinding the SAME category must not reconstruct its adapter or
        // jump its horizontal focus back to the beginning.
        if(changed) {
            holder.adapter.submit(itemsCache[key].orEmpty())
            holder.horizontal.scrollToPosition(horizontalPositions[key] ?: 0)
        }
        holder.lastError=key in failedCategories
        showRailState(holder)
        if(itemsCache[key].isNullOrEmpty() && key !in complete) {
            loadMore(holder,true)
            // A recycled holder's previous cancellation may release its category
            // lock just after this bind. Retry once on the next UI-loop turn.
            holder.status.post {
                if(holder.categoryId==key && holder.adapter.itemCount==0)loadMore(holder,true)
            }
        }
    }
    override fun onViewRecycled(holder:RailHolder) {
        if(foregroundOwner === holder)foregroundOwner=null
        if(holder.categoryId.isNotBlank())horizontalPositions[holder.categoryId]=
            (holder.horizontal.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition().coerceAtLeast(0)
        holder.promoteWhenCancelled=false
        holder.advanceFromIndex=-1
        holder.job?.cancel()
        holder.job=null
        super.onViewRecycled(holder)
    }
}
