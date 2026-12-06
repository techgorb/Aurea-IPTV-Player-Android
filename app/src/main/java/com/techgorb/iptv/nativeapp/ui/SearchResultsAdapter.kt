package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry

/** Three STABLE rows (Movies, Series, Channels), each a horizontal shelf.
 * Provider page arrivals change items in shelves, never the row indices. All
 * D-pad directions are driven by BrowserActivity rather than FocusFinder,
 * preventing fast Right repeat from escaping into the side navigation.
 */
class SearchResultsAdapter(
    private val onOpen:(MediaEntry)->Unit,
    private val onNeedMore:()->Unit= {}
):RecyclerView.Adapter<SearchResultsAdapter.SectionHolder>() {
    private val kinds=listOf(Kind.MOVIE,Kind.SERIES,Kind.LIVE)
    private val names=mapOf(Kind.MOVIE to "MOVIES",Kind.SERIES to "SERIES",Kind.LIVE to "CHANNELS")
    private val grouped=mutableMapOf<Kind,List<MediaEntry>>()
    private val activeHolders=mutableMapOf<Kind,SectionHolder>()
    private val positionByKind=mutableMapOf<Kind,Int>()
    private val generations=mutableMapOf<Kind,Int>()
    private var shown=emptyList<MediaEntry>()
    override fun getItemCount():Int=3
    override fun getItemId(position:Int):Long=position.toLong()
    init {setHasStableIds(true)}

    inner class SectionHolder(
        val column:LinearLayout,
        val heading:TextView,
        val horizontal:RecyclerView,
        val shelf:PosterAdapter,
        val kind:Kind
    ):RecyclerView.ViewHolder(column)

    inner class PosterAdapter(val kind:Kind):RecyclerView.Adapter<PosterAdapter.PosterHolder>() {
        private var entries=emptyList<MediaEntry>()
        inner class PosterHolder(val box:LinearLayout,val image:ImageView,val label:TextView):RecyclerView.ViewHolder(box)
        override fun getItemCount():Int=entries.size
        fun update(newEntries:List<MediaEntry>) {
            if(newEntries==entries)return
            val old=entries
            entries=newEntries
            // Most search pages append results. Never invalidate focused
            // holders for simple append operations.
            if(old.size<=newEntries.size && old.indices.all {i -> identity(old[i])==identity(newEntries[i])}) {
                if(newEntries.size>old.size)notifyItemRangeInserted(old.size,newEntries.size-old.size)
            } else {
                val changes=DiffUtil.calculateDiff(object:DiffUtil.Callback() {
                    override fun getOldListSize()=old.size
                    override fun getNewListSize()=newEntries.size
                    override fun areItemsTheSame(o:Int,n:Int)=identity(old[o])==identity(newEntries[n])
                    override fun areContentsTheSame(o:Int,n:Int)=old[o]==newEntries[n]
                },false)
                changes.dispatchUpdatesTo(this)
            }
        }
        override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):PosterHolder {
            val ctx=parent.context
            val live=kind==Kind.LIVE
            val box=LinearLayout(ctx).apply {
                orientation=LinearLayout.VERTICAL
                setPadding(TvUi.dp(ctx,3),TvUi.dp(ctx,3),TvUi.dp(ctx,3),TvUi.dp(ctx,4))
                isFocusable=true
                isFocusableInTouchMode=false
                setBackgroundResource(R.drawable.tv_focus)
                layoutParams=RecyclerView.LayoutParams(TvUi.dp(ctx,121),TvUi.dp(ctx,if(live)139 else 221)).apply {
                    marginEnd=TvUi.dp(ctx,10)
                }
            }
            val art=ImageView(ctx).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.rgb(23,29,35))
                isFocusable=false
            }
            box.addView(art,LinearLayout.LayoutParams(-1,TvUi.dp(ctx,if(live)79 else 167)))
            val name=TvUi.text(ctx,"",12.5f).apply {
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
                setPadding(TvUi.dp(ctx,3),TvUi.dp(ctx,5),TvUi.dp(ctx,2),0)
            }
            box.addView(name,LinearLayout.LayoutParams(-1,0,1f))
            box.setOnFocusChangeListener {view,focused->
                name.setTextColor(if(focused)TvUi.focusInk else TvUi.white)
                if(focused) {
                    val at=(view.parent as? RecyclerView)?.getChildAdapterPosition(view) ?: -1
                    if(at>=0) {
                        positionByKind[kind]=at
                        lastActiveKind=kind
                        if(at>=entries.size-9)onNeedMore()
                    }
                }
            }
            return PosterHolder(box,art,name)
        }
        override fun onBindViewHolder(holder:PosterHolder,position:Int) {
            val item=entries[position]
            holder.label.text=item.name
            holder.box.contentDescription="${names[kind]}: ${item.name}"
            holder.box.setOnClickListener {onOpen(item)}
            holder.image.load(null)
            if(item.artwork.startsWith("https://") || item.artwork.startsWith("http://")) {
                holder.image.load(item.artwork) {
                    size(TvUi.dp(holder.itemView.context,180).coerceAtMost(450),
                        TvUi.dp(holder.itemView.context,270).coerceAtMost(675))
                    crossfade(false)
                    placeholder(ColorDrawable(Color.rgb(23,29,35)))
                    error(ColorDrawable(Color.rgb(23,29,35)))
                }
            }
        }
        override fun onViewRecycled(holder:PosterHolder) {
            holder.image.load(null)
            super.onViewRecycled(holder)
        }
    }

    private fun identity(item:MediaEntry):String="${item.sourceId}|${item.kind.name}|${item.uid}"

    fun data():List<MediaEntry> = shown
    fun submit(results:List<MediaEntry>) {
        val dedup=LinkedHashMap<String,MediaEntry>()
        // Search shows series titles, never individual episodes.
        results.asSequence().filter {it.parentId.isBlank()}.forEach {dedup[identity(it)]=it}
        if(dedup.isEmpty() && shown.isNotEmpty()) {
            positionByKind.clear()
            generations.clear()
        }
        shown=dedup.values.toList()
        kinds.forEach {kind ->
            val next=shown.filter {it.kind==kind}
            grouped[kind]=next
            activeHolders[kind]?.let {holder ->
                holder.heading.text="${names[kind]}  ·  ${next.size}"
                holder.shelf.update(next)
            }
        }
    }
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):SectionHolder {
        val ctx=parent.context
        val kind=kinds[viewType]
        val column=LinearLayout(ctx).apply {
            orientation=LinearLayout.VERTICAL
            isFocusable=false
            descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
            setPadding(TvUi.dp(ctx,9),TvUi.dp(ctx,5),0,TvUi.dp(ctx,7))
        }
        val heading=TvUi.text(ctx,names[kind].orEmpty(),14.5f,true).apply {
            setTextColor(TvUi.white)
            setPadding(TvUi.dp(ctx,10),0,0,0)
            isFocusable=false
        }
        column.addView(heading,LinearLayout.LayoutParams(-1,TvUi.dp(ctx,36)))
        val child=RecyclerView(ctx).apply {
            layoutManager=LinearLayoutManager(ctx,RecyclerView.HORIZONTAL,false)
            isHorizontalScrollBarEnabled=false
            isVerticalScrollBarEnabled=false
            isNestedScrollingEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
            clipToPadding=false
            descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
            isFocusable=false
            setItemViewCacheSize(4)
        }
        val shelf=PosterAdapter(kind)
        child.adapter=shelf
        column.addView(child,LinearLayout.LayoutParams(-1,TvUi.dp(ctx,if(kind==Kind.LIVE)143 else 225)))
        return SectionHolder(column,heading,child,shelf,kind)
    }
    override fun getItemViewType(position:Int):Int=position
    override fun onBindViewHolder(holder:SectionHolder,position:Int) {
        val kind=kinds[position]
        activeHolders[kind]=holder
        val entries=grouped[kind].orEmpty()
        holder.heading.text="${names[kind]}  ·  ${entries.size}"
        holder.shelf.update(entries)
    }
    override fun onViewRecycled(holder:SectionHolder) {
        if(activeHolders[holder.kind]===holder)activeHolders.remove(holder.kind)
        super.onViewRecycled(holder)
    }

    fun focusFirst(outer:RecyclerView) {
        val row=kinds.indexOfFirst {grouped[it].orEmpty().isNotEmpty()}
        if(row>=0)focusAt(outer,kinds[row],positionByKind[kinds[row]] ?: 0)
    }
    private var lastActiveKind=Kind.MOVIE
    fun restoreFocus(outer:RecyclerView) {
        val target=if(!grouped[lastActiveKind].isNullOrEmpty())lastActiveKind
            else kinds.firstOrNull {!grouped[it].isNullOrEmpty()} ?: return
        focusAt(outer,target,positionByKind[target] ?: 0)
    }
    private fun section(outer:RecyclerView,focused:View?):SectionHolder? =
        focused?.let {outer.findContainingViewHolder(it)} as? SectionHolder

    /** Return true for every Right/Left from search; no default FocusFinder. */
    fun moveHorizontal(outer:RecyclerView,focused:View?,step:Int):Boolean {
        val holder=section(outer,focused) ?: return true
        val kind=holder.kind
        val size=grouped[kind].orEmpty().size
        if(size==0)return true
        val attached=focused?.let { holder.horizontal.findContainingViewHolder(it)?.bindingAdapterPosition }
        val current=positionByKind[kind] ?: attached?.takeIf{it>=0} ?: 0
        val target=(current+step).coerceIn(0,size-1)
        if(target>=size-9)onNeedMore()
        if(target!=current)focusAt(outer,kind,target)
        return true
    }
    /** Returns false only on UP above Movies, to allow focus on search field. */
    fun moveVertical(outer:RecyclerView,focused:View?,step:Int):Boolean {
        val current=section(outer,focused)?.kind ?: return true
        val from=kinds.indexOf(current)
        var target=from+step
        while(target in kinds.indices && grouped[kinds[target]].isNullOrEmpty())target+=step
        if(target !in kinds.indices)return step>0 // Up from Movies goes to search input.
        focusAt(outer,kinds[target],positionByKind[kinds[target]] ?: 0)
        return true
    }
    private fun focusAt(outer:RecyclerView,kind:Kind,index:Int) {
        val size=grouped[kind].orEmpty().size
        if(size==0)return
        val target=index.coerceIn(0,size-1)
        positionByKind[kind]=target
        lastActiveKind=kind
        val token=(generations[kind] ?: 0)+1
        generations[kind]=token
        val row=kinds.indexOf(kind)
        (outer.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(row,0)
        fun move(holder:SectionHolder,remaining:Int) {
            if(generations[kind]!=token)return
            val horizontal=holder.horizontal
            val child=horizontal.findViewHolderForAdapterPosition(target)?.itemView
            if(child?.requestFocus()==true)return
            (horizontal.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(target,TvUi.dp(horizontal.context,9))
            if(remaining>0)horizontal.post {move(holder,remaining-1)}
        }
        outer.post {
            val holder=outer.findViewHolderForAdapterPosition(row) as? SectionHolder
            if(holder!=null)move(holder,3)
            else outer.post {
                (outer.findViewHolderForAdapterPosition(row) as? SectionHolder)?.let {move(it,3)}
            }
        }
    }
}
