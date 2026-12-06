package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.EditText
import android.app.Dialog
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.TextView
import coil.load
import coil.imageLoader
import coil.request.ImageRequest
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.R

object TvUi {
    // Minimal Dark palette shared with the phone UI and the HTML reference.
    // Flat surfaces intentionally avoid expensive blur, bitmap and shader layers.
    val background = Color.rgb(11,13,16)
    val panel = Color.rgb(17,21,26)
    val white = Color.rgb(241,242,243)
    val grey = Color.rgb(160,168,176)
    val accent = Color.rgb(131,169,196)
    val railBackground = Color.rgb(11,13,16)
    val focusInk = Color.rgb(241,242,243)
    val border = Color.rgb(40,49,58)
    val panelRaised = Color.rgb(32,40,48)
    val accentSoft = Color.rgb(37,55,71)
    fun dp(ctx: Context, n: Int) = (ctx.resources.displayMetrics.density*n + .5f).toInt()
    fun surface(context: Context, radiusDp: Int = 12, raised: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            setColor(if (raised) panelRaised else panel)
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), border)
        }
    fun column(context: Context): LinearLayout = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(panel) }
    fun row(context: Context): LinearLayout = LinearLayout(context).apply { orientation=LinearLayout.HORIZONTAL }
    fun text(ctx: Context,value:String,size:Float=15f,bold:Boolean=false): TextView = TextView(ctx).apply {
        text=value;setTextColor(white);textSize=size;gravity=Gravity.CENTER_VERTICAL
        maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
        if(bold)setTypeface(null,Typeface.BOLD)
    }
    fun focusableText(ctx: Context,value:String,size:Float=13f):TextView = text(ctx,value,size).apply {
        id=View.generateViewId();isFocusable=true;isFocusableInTouchMode=false
        setPadding(dp(ctx,11),0,dp(ctx,9),0);minHeight=dp(ctx,39)
        setBackgroundResource(R.drawable.tv_focus_list)
        setOnFocusChangeListener { _,focused -> setTextColor(if(focused) focusInk else white) }
    }
    fun paneList(ctx:Context):RecyclerView = RecyclerView(ctx).apply {
        layoutManager=LinearLayoutManager(ctx);itemAnimator=null
        setHasFixedSize(true);setBackgroundColor(Color.TRANSPARENT);overScrollMode=View.OVER_SCROLL_NEVER
        isFocusable=false;descendantFocusability=ViewGroup.FOCUS_AFTER_DESCENDANTS
        setItemViewCacheSize(4);clipToPadding=false
        setPadding(dp(ctx,4),dp(ctx,5),dp(ctx,4),dp(ctx,5))
    }
    fun weight(weight:Float)=LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.MATCH_PARENT,weight)
    fun divider(ctx:Context)=View(ctx).apply {setBackgroundColor(border);layoutParams=LinearLayout.LayoutParams(dp(ctx,1),-1)}
    fun message(activity:Activity,heading:String,body:String) {
        val dialog=Dialog(activity)
        val wrap=column(activity).apply {
            setPadding(dp(activity,22),dp(activity,18),dp(activity,22),dp(activity,18))
            background=surface(activity, 10)
        }
        wrap.addView(text(activity,heading,18f,true),LinearLayout.LayoutParams(-1,dp(activity,45)))
        val description=text(activity,body,13.5f).apply {maxLines=8;setTextColor(grey)}
        wrap.addView(description,LinearLayout.LayoutParams(-1,dp(activity,145)))
        val close=focusableText(activity,"Close",14f).apply {
            gravity=Gravity.CENTER;setOnClickListener {dialog.dismiss()}
        }
        wrap.addView(close,LinearLayout.LayoutParams(-1,dp(activity,43)))
        dialog.setContentView(wrap)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(dp(activity,440),-2)
        }
        close.requestFocus()
    }
    fun textEntry(activity:Activity,heading:String,value:String,hint:String,onSave:(String)->Unit) {
        val dialog=Dialog(activity)
        val wrap=column(activity).apply {
            setPadding(dp(activity,22),dp(activity,18),dp(activity,22),dp(activity,18))
            background=surface(activity, 10)
        }
        wrap.addView(text(activity,heading,18f,true),LinearLayout.LayoutParams(-1,dp(activity,50)))
        val input=EditText(activity).apply {
            setSingleLine(true);setText(value);setSelectAllOnFocus(true)
            this.hint=hint;textSize=15f;setTextColor(white);setHintTextColor(grey)
            setBackgroundResource(R.drawable.tv_focus_field)
            setPadding(dp(activity,12),0,dp(activity,12),0)
        }
        wrap.addView(input,LinearLayout.LayoutParams(-1,dp(activity,48)))
        val row=LinearLayout(activity).apply {
            gravity=Gravity.END;setPadding(0,dp(activity,15),0,0)
        }
        val cancel=focusableText(activity,"Cancel",14f).apply {gravity=Gravity.CENTER;setOnClickListener {dialog.dismiss()}}
        val save=focusableText(activity,"Save",14f).apply {
            gravity=Gravity.CENTER;setOnClickListener {val text=input.text.toString().trim();dialog.dismiss();onSave(text)}
        }
        row.addView(cancel,LinearLayout.LayoutParams(dp(activity,110),dp(activity,43)))
        row.addView(save,LinearLayout.LayoutParams(dp(activity,110),dp(activity,43)))
        wrap.addView(row)
        dialog.setContentView(wrap)
        dialog.show()
        dialog.window?.apply {setBackgroundDrawableResource(android.R.color.transparent);setLayout(dp(activity,530),-2)}
        input.requestFocus()
    }
    /** Calm non-blocking-appearance processing card; no raw category/request IDs. */
    fun progress(activity:Activity,heading:String,message:String):Pair<Dialog,TextView> {
        val dialog=Dialog(activity)
        val wrap=column(activity).apply {
            setPadding(dp(activity,25),dp(activity,21),dp(activity,25),dp(activity,23))
            background=surface(activity, 11)
        }
        wrap.addView(text(activity,heading,18f,true),LinearLayout.LayoutParams(-1,dp(activity,48)))
        val state=text(activity,message,14f).apply {setTextColor(grey);maxLines=3}
        wrap.addView(state,LinearLayout.LayoutParams(-1,dp(activity,68)))
        dialog.setContentView(wrap)
        dialog.setCancelable(false)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes=attributes.apply {dimAmount=0.52f;gravity=Gravity.CENTER}
            setLayout(dp(activity,420),-2)
        }
        return dialog to state
    }
    /** Lightweight TV-native choice panel. Uses standard D-pad focus, not modal system list widgets. */
    fun choices(activity:Activity,heading:String,labels:List<String>,onClose:(()->Unit)?=null,onSelect:(Int)->Unit) {
        val dialog=Dialog(activity)
        val wrap=column(activity).apply {
            setPadding(dp(activity,18),dp(activity,15),dp(activity,18),dp(activity,18))
            background=surface(activity, 11)
        }
        wrap.addView(text(activity,heading,18f,true),LinearLayout.LayoutParams(-1,dp(activity,43)))
        val list=LinearLayout(activity).apply {orientation=LinearLayout.VERTICAL}
        val buttons=ArrayList<TextView>()
        labels.forEachIndexed { index,label ->
            val b=focusableText(activity,label,14.5f).apply {
                setBackgroundResource(R.drawable.tv_focus_list)
                minHeight=dp(activity,45)
                setOnClickListener {dialog.dismiss();onSelect(index)}
            }
            buttons.add(b)
            list.addView(b,LinearLayout.LayoutParams(-1,dp(activity,45)))
        }
        val scroll=ScrollView(activity).apply {
            isFillViewport=false;overScrollMode=View.OVER_SCROLL_NEVER
            addView(list)
        }
        wrap.addView(scroll,LinearLayout.LayoutParams(-1,
            kotlin.math.min(dp(activity,45*labels.size),
                (activity.resources.displayMetrics.heightPixels*0.65f).toInt())))
        dialog.setContentView(wrap)
        dialog.setOnDismissListener {onClose?.invoke()}
        val sheetWidth=kotlin.math.min(dp(activity,370),
            (activity.resources.displayMetrics.widthPixels*0.44f).toInt())
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setLayout(sheetWidth,android.view.WindowManager.LayoutParams.WRAP_CONTENT)
            attributes=attributes.apply {
                width=sheetWidth
                height=android.view.WindowManager.LayoutParams.WRAP_CONTENT
                gravity=Gravity.END or Gravity.CENTER_VERTICAL
                dimAmount=0f
                x=dp(activity,24)
            }
        }
        buttons.firstOrNull()?.requestFocus()
    }
}

/** Native RecyclerView owns focus and scroll. Binding occurs only on mount/data changes. */
class TvListAdapter<T>(
    private val label:(T)->String,
    private val onClick:(T)->Unit,
    private val onLongClick:((T)->Unit)?=null,
    private val artwork:((T)->String)?=null,
    private val onFocusedPosition:((Int,Int)->Unit)?=null,
    private var cardMode:Boolean=false,
    private val compactPlain:Boolean=false,
    private val horizontalCards:Boolean=false,
    private val iconFor:((T)->Int)?=null,
    private val numbered:(()->Boolean)?=null,
    private val posterWidthDp:Int=120,
    /** Fraction watched for progress bars on Home resume cards (0f..1f). */
    private val progressFraction:((T)->Float)?=null,
    /** Episode rows can show a small cached thumbnail without switching to large poster mode. */
    private val rowArtwork:Boolean=false,
    /** Called on focused poster before Android FocusFinder can escape to another pane. */
    private val onHorizontalDpad:((RecyclerView,Int,Int)->Boolean)?=null,
    private val centerFocusedRow:(()->Boolean)?={true},
    /** Small heart action in the top-right of poster art; disabled for plain rows. */
    private val cornerActionIcon:((T)->String)?=null,
    private val cornerActionActive:((T)->Boolean)?=null,
    private val onCornerAction:((T)->Unit)?=null
):RecyclerView.Adapter<TvListAdapter<T>.Holder>() {
    private val items=ArrayList<T>()
    private val seenKeys=HashSet<String>()
    private var keyOf:((T)->String)?=null
    private val warmedArtworks=LinkedHashSet<String>()
    /** Network/image decode stays outside RecyclerView focus/layout. Only a
     * bounded look-ahead is submitted, not the entire 100k title catalogue. */
    fun prefetchArtworkAhead(context:android.content.Context,index:Int,ahead:Int=5) {
        val getArt=artwork ?: return
        val first=(index+1).coerceAtLeast(0)
        val until=(first+ahead.coerceIn(1,7)).coerceAtMost(items.size)
        for(i in first until until) {
            val url=getArt(items[i])
            if(!(url.startsWith("https://") || url.startsWith("http://")))continue
            if(!warmedArtworks.add(url))continue
            if(warmedArtworks.size>64) warmedArtworks.remove(warmedArtworks.first())
            context.imageLoader.enqueue(ImageRequest.Builder(context).data(url)
                .size(TvUi.dp(context,posterWidthDp - PosterSizing.POSTER_INSET_DP),
                    TvUi.dp(context,PosterSizing.artHeightDp(posterWidthDp)))
                .build())
        }
    }
    inner class Holder(val root:LinearLayout,val title:TextView,val icon:ImageView,
        val placeholder:TextView,val progressTrack:FrameLayout?,val progressFill:View?,
        val cornerAction:TextView?):RecyclerView.ViewHolder(root)
    override fun getItemViewType(position:Int)=if(cardMode)1 else 0
    fun setCardMode(enabled:Boolean) {
        if(cardMode==enabled)return
        cardMode=enabled
        notifyDataSetChanged() // Only on switching Live TV <-> VOD; never on scroll.
    }
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder {
        val ctx=parent.context
        val poster=viewType==1
        val root=LinearLayout(ctx).apply {
            id=View.generateViewId()
            orientation=if(poster)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity=if(poster)Gravity.TOP else Gravity.CENTER_VERTICAL
            isFocusable=true;isFocusableInTouchMode=false
            setPadding(TvUi.dp(ctx,if(poster)5 else 8),TvUi.dp(ctx,if(compactPlain)2 else 4),TvUi.dp(ctx,if(poster)5 else 8),TvUi.dp(ctx,if(compactPlain)2 else 4))
            minimumHeight=TvUi.dp(ctx,if(poster)PosterSizing.cardHeightDp(posterWidthDp) else if(rowArtwork)70 else 41)
            setBackgroundResource(when {
                compactPlain -> R.drawable.tv_focus_list
                !poster -> R.drawable.tv_focus_list
                else -> R.drawable.tv_focus
            })
            // Plain rows fill their pane, rather than wrapping the longest label.
            // The prior WRAP_CONTENT width produced staircase-shaped categories
            // and 300px episode buttons inside a full-width episode list.
            if(!poster) layoutParams=RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,TvUi.dp(ctx,if(rowArtwork)74 else if(compactPlain)49 else 49))
            // RecyclerView grid cells may change width as panes open/close;
            // the actual poster view must remain the same fixed geometry.
            if(poster) layoutParams=RecyclerView.LayoutParams(
                TvUi.dp(ctx,posterWidthDp),TvUi.dp(ctx,PosterSizing.cardHeightDp(posterWidthDp)))
        }
        val icon=ImageView(ctx).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            visibility=View.GONE
            isFocusable=false
        }
        val placeholder=TvUi.text(ctx,"",30f,true).apply {
            gravity=Gravity.CENTER
            setTextColor(TvUi.accent)
            isFocusable=false
        }
        val artFrame=FrameLayout(ctx).apply {
            clipToOutline=true // Artwork respects the rounded portrait frame.
            background=GradientDrawable().apply {
                setColor(Color.rgb(23,29,35))
                cornerRadius=TvUi.dp(ctx,7).toFloat()
            }
        }
        artFrame.addView(placeholder,FrameLayout.LayoutParams(-1,-1))
        artFrame.addView(icon,FrameLayout.LayoutParams(-1,-1))
        val cornerAction=if(poster && cornerActionIcon!=null && onCornerAction!=null) TextView(ctx).apply {
            text="♡"; textSize=17f; gravity=Gravity.CENTER
            setTextColor(Color.WHITE)
            background=GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(Color.argb(205,11,13,16)); setStroke(TvUi.dp(ctx,1),Color.argb(135,40,49,58)) }
            elevation=TvUi.dp(ctx,5).toFloat(); isFocusable=true; isClickable=true
        } else null
        cornerAction?.let { badge ->
            artFrame.addView(badge,FrameLayout.LayoutParams(TvUi.dp(ctx,32),TvUi.dp(ctx,32),Gravity.TOP or Gravity.END).apply {
                topMargin=TvUi.dp(ctx,7); marginEnd=TvUi.dp(ctx,7)
            })
        }
        val progressTrack=if(poster && progressFraction!=null)FrameLayout(ctx).apply {
            visibility=View.GONE
            setBackgroundColor(Color.argb(155,11,13,16))
        } else null
        val progressFill=if(progressTrack!=null) View(ctx).apply {
            setBackgroundColor(TvUi.accent)
        } else null
        if(progressTrack!=null && progressFill!=null) {
            progressTrack.addView(progressFill,FrameLayout.LayoutParams(0,TvUi.dp(ctx,4),Gravity.START))
            artFrame.addView(progressTrack,FrameLayout.LayoutParams(-1,TvUi.dp(ctx,4),Gravity.BOTTOM))
        }
        root.addView(artFrame,if(poster)
            LinearLayout.LayoutParams(-1,TvUi.dp(ctx,PosterSizing.artHeightDp(posterWidthDp))) else
            LinearLayout.LayoutParams(TvUi.dp(ctx,if(rowArtwork)94 else 74),TvUi.dp(ctx,if(rowArtwork)57 else 46)))
        artFrame.visibility=if(poster || rowArtwork)View.VISIBLE else View.GONE
        val title=TvUi.text(ctx,"",if(poster)12f else if(compactPlain)13f else 13.5f).apply {
            setPadding(TvUi.dp(ctx,9),TvUi.dp(ctx,if(poster)7 else 0),TvUi.dp(ctx,8),0)
            if(poster || compactPlain) { maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END }
            isFocusable=false
        }
        root.addView(title,if(poster)
            LinearLayout.LayoutParams(-1,TvUi.dp(ctx,PosterSizing.TITLE_AREA_DP)) else
            LinearLayout.LayoutParams(0,if(rowArtwork)TvUi.dp(ctx,68) else if(compactPlain)TvUi.dp(ctx,49) else LinearLayout.LayoutParams.WRAP_CONTENT,1f))
        return Holder(root,title,icon,placeholder,progressTrack,progressFill,cornerAction)
    }
    override fun getItemCount()=items.size
    override fun onBindViewHolder(holder:Holder,position:Int) {
        val item=items[position]
        holder.title.text=if(numbered?.invoke()==true)"${position+1}   ${label(item)}" else label(item)
        holder.cornerAction?.let { badge ->
            fun refreshBadge() {
                val active=cornerActionActive?.invoke(item)==true
                badge.text=cornerActionIcon?.invoke(item).orEmpty().ifBlank { if(active) "♥" else "♡" }
                badge.setTextColor(if(active)TvUi.accent else Color.WHITE)
                badge.contentDescription=if(active)"Remove ${label(item)} from favourites" else "Add ${label(item)} to favourites"
            }
            refreshBadge()
            badge.setOnClickListener {
                onCornerAction?.invoke(item)
                refreshBadge()
            }
            badge.setOnLongClickListener {
                val media = item as? com.techgorb.iptv.nativeapp.data.MediaEntry ?: return@setOnLongClickListener false
                ContentActions.show(badge.context, media) { refreshBadge() }
                true
            }
        }
        val progress=progressFraction?.invoke(item)?.coerceIn(0f,1f)
        holder.progressTrack?.visibility=if(progress!=null && progress>0f)View.VISIBLE else View.GONE
        holder.progressFill?.let {fill ->
            val params=fill.layoutParams as? FrameLayout.LayoutParams
            if(params!=null) {
                params.width=TvUi.dp(holder.root.context,((posterWidthDp-PosterSizing.POSTER_INSET_DP)*(progress ?: 0f)).toInt())
                fill.layoutParams=params
            }
        }
        val symbol=iconFor?.invoke(item) ?: 0
        holder.title.setCompoundDrawablesWithIntrinsicBounds(symbol,0,0,0)
        holder.title.compoundDrawablePadding=if(symbol!=0)TvUi.dp(holder.root.context,10) else 0
        val art=artwork?.invoke(item).orEmpty()
        val validArt=art.startsWith("https://") || art.startsWith("http://")
        holder.placeholder.text=label(item).trim().take(1).uppercase().ifBlank {"•"}
        // Never reveal an empty ImageView while Coil is still downloading art.
        // A real fallback stays legible even when the portal image is missing.
        holder.placeholder.visibility=View.VISIBLE
        holder.icon.visibility=View.INVISIBLE
        holder.icon.tag=if(validArt)art else null
        if(validArt) {
            holder.icon.load(art) {
                crossfade(false)
                size(if(cardMode)posterWidthDp - PosterSizing.POSTER_INSET_DP else 112,
                    if(cardMode)PosterSizing.artHeightDp(posterWidthDp) else 74)
                listener(onSuccess={_,_->
                    if(holder.icon.tag==art) {
                        holder.icon.visibility=View.VISIBLE
                        holder.placeholder.visibility=View.GONE
                    }
                },onError={_,_->
                    if(holder.icon.tag==art) {
                        holder.icon.visibility=View.INVISIBLE
                        holder.placeholder.visibility=View.VISIBLE
                    }
                })
            }
        } else holder.icon.setImageDrawable(null)
        holder.root.setOnFocusChangeListener { _,hasFocus ->
            holder.title.setTextColor(if(hasFocus && (compactPlain || !cardMode)) TvUi.focusInk else TvUi.white)
            if(hasFocus) {
                val current=holder.bindingAdapterPosition
                if(current != RecyclerView.NO_POSITION) {
                    onFocusedPosition?.invoke(current,items.size)
                    if(centerFocusedRow?.invoke()==true && !cardMode) {
                        val list=holder.root.parent as? RecyclerView
                        val lm=list?.layoutManager as? LinearLayoutManager
                        if(list!=null && lm!=null && list.height>0) {
                            // One layout-manager call, no posted scrollBy: the focused row is
                            // pinned to the vertical centre without a frame of lag or stutter.
                            lm.scrollToPositionWithOffset(current,(list.height-holder.root.height.coerceAtLeast(1))/2)
                        }
                    }
                }
            }
        }
        holder.root.setOnKeyListener {view,key,event ->
            if(event.action!=KeyEvent.ACTION_DOWN ||
                (key!=KeyEvent.KEYCODE_DPAD_LEFT && key!=KeyEvent.KEYCODE_DPAD_RIGHT)) false
            else {
                val parent=view.parent as? RecyclerView
                val index=holder.bindingAdapterPosition
                if(parent==null || index==RecyclerView.NO_POSITION)false
                else onHorizontalDpad?.invoke(parent,index,
                    if(key==KeyEvent.KEYCODE_DPAD_LEFT)-1 else 1) ?: false
            }
        }
        holder.root.setOnClickListener {onClick(item)}
        holder.root.setOnLongClickListener {if(onLongClick!=null){onLongClick.invoke(item);true}else false}
    }
    fun submit(values:List<T>) {
        if(items==values)return
        clearPendingFocus() // never deliver an old deferred focus request to replacement rows
        val old=items.toList()
        // Compare only bounded visible lists; 200K paging continues via append/merge.
        val diff=if(old.size<=500 && values.size<=500)DiffUtil.calculateDiff(
            object:DiffUtil.Callback() {
                override fun getOldListSize()=old.size
                override fun getNewListSize()=values.size
                override fun areItemsTheSame(i:Int,j:Int):Boolean {
                    val a=old[i];val b=values[j]
                    return when {
                        a is com.techgorb.iptv.nativeapp.data.MediaEntry && b is com.techgorb.iptv.nativeapp.data.MediaEntry ->
                            a.sourceId==b.sourceId && a.kind==b.kind && a.uid==b.uid
                        a is com.techgorb.iptv.nativeapp.data.Category && b is com.techgorb.iptv.nativeapp.data.Category ->
                            a.id==b.id && a.kind==b.kind && a.sourceId==b.sourceId
                        else -> a==b
                    }
                }
                override fun areContentsTheSame(i:Int,j:Int)=old[i]==values[j]
            },false
        )else null
        items.clear();items.addAll(values)
        seenKeys.clear();keyOf=null
        warmedArtworks.clear()
        if(diff!=null)diff.dispatchUpdatesTo(this) else notifyDataSetChanged()
    }
    /** Replace only the received page's row. Do not rebind/sort the list.
     * No change animation: refreshing a focused placeholder must not flicker.
     */
    fun replaceAt(position:Int,value:T) {
        if(position !in items.indices || items[position]==value)return
        items[position]=value
        notifyItemChanged(position)
    }
    fun append(values:List<T>) {
        if(values.isEmpty())return
        val start=items.size;items.addAll(values)
        keyOf?.let {k->values.forEach {seenKeys.add(k(it))}}
        notifyItemRangeInserted(start,values.size)
    }
    /** Preserve native focus while paging: insert only new catalog identities. */
    /** Update existing labels in place without dropping or resetting TV focus. */
    fun mergeUnique(values:List<T>, key:(T)->String):Int {
        val indices=items.indices.associateBy {key(items[it])}.toMutableMap()
        var added=0
        for(item in values) {
            val k=key(item)
            val index=indices[k]
            if(index == null) {
                val at=items.size
                indices[k]=at
                items.add(item)
                notifyItemInserted(at)
                added++
            } else if(items[index]!=item) {
                items[index]=item
                notifyItemChanged(index)
            }
        }
        return added
    }
    fun appendUnique(values:List<T>, key:(T)->String):Int {
        if(values.isEmpty())return 0
        if(keyOf==null) {
            keyOf=key
            items.forEach {seenKeys.add(key(it))}
        }
        val fresh=values.filter {seenKeys.add(key(it))}
        append(fresh)
        return fresh.size
    }
    fun data():List<T> = items
    fun indexOf(predicate:(T)->Boolean):Int=items.indexOfFirst(predicate)
    private var focusAttachListener:RecyclerView.OnChildAttachStateChangeListener?=null
    private var focusOwner:RecyclerView?=null
    private fun clearPendingFocus() {
        focusAttachListener?.let { listener->focusOwner?.removeOnChildAttachStateChangeListener(listener) }
        focusAttachListener=null
        focusOwner=null
    }
    fun focusFirst(list:RecyclerView)=focusIndex(list,0)
    fun focusIndex(list:RecyclerView,index:Int) {
        clearPendingFocus()
        if(items.isEmpty())return
        val target=index.coerceIn(0,items.lastIndex)
        list.findViewHolderForAdapterPosition(target)?.itemView?.let {if(it.requestFocus())return}
        val listener=object:RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view:View) {
                if(list.getChildAdapterPosition(view)==target) {
                    list.removeOnChildAttachStateChangeListener(this)
                    focusAttachListener=null
                    focusOwner=null
                    view.requestFocus()
                }
            }
            override fun onChildViewDetachedFromWindow(view:View) {}
        }
        focusAttachListener=listener
        focusOwner=list
        list.addOnChildAttachStateChangeListener(listener)
        list.scrollToPosition(target)
        list.post {
            val item=list.findViewHolderForAdapterPosition(target)?.itemView
            if(item!=null && item.requestFocus())clearPendingFocus()
        }
    }
}
