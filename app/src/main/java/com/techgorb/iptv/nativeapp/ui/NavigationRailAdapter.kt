package com.techgorb.iptv.nativeapp.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.R

/** Single persistent TV navigation rail: an icon rail until explicitly focused. */
class NavigationRailAdapter(
    private val entries:List<String>,
    private val selected:()->String,
    private val onOpen:(String)->Unit
):RecyclerView.Adapter<NavigationRailAdapter.Holder>() {
    private var expanded=false
    private val mounted=mutableSetOf<Holder>()
    private val icons=mapOf(
        "Home" to R.drawable.ic_nav_home,
        "Live TV" to R.drawable.ic_nav_live,
        "Movies" to R.drawable.ic_nav_movies,
        "Series" to R.drawable.ic_nav_series,
        "Favorites" to R.drawable.ic_nav_favorites,
        "Search" to R.drawable.ic_nav_search,
        "Settings" to R.drawable.ic_nav_settings
    )
    private val highlight=TvUi.accent
    inner class Holder(val row:LinearLayout,val image:ImageView,val label:TextView):RecyclerView.ViewHolder(row)
    private fun style(holder:Holder) {
        val active=entries.getOrNull(holder.bindingAdapterPosition)==selected()
        val focused=holder.row.hasFocus()
        val ctx=holder.row.context
        val fill=if(focused)Color.rgb(37,55,71) else if(active)Color.rgb(23,29,35) else Color.TRANSPARENT
        (holder.row.background as? GradientDrawable)?.apply {
            setColor(fill)
            setStroke(TvUi.dp(ctx,if(focused)2 else 0),if(focused)TvUi.accent else Color.TRANSPARENT)
        }
        val tint=if(focused)TvUi.focusInk else if(active)highlight else TvUi.grey
        holder.image.imageTintList=ColorStateList.valueOf(tint)
        holder.label.setTextColor(if(focused)TvUi.focusInk else if(active)highlight else TvUi.white)
        holder.label.visibility=if(expanded)View.VISIBLE else View.GONE
    }
    fun setExpanded(value:Boolean) {
        if(expanded==value)return
        expanded=value
        mounted.forEach(::style)
    }
    fun refreshSelection() {mounted.forEach(::style)}
    fun focusIndex(list:RecyclerView,index:Int) {
        val target=index.coerceIn(0,entries.lastIndex)
        list.scrollToPosition(target)
        list.post {list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus()}
    }
    override fun getItemCount()=entries.size
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int):Holder {
        val ctx=parent.context
        val row=LinearLayout(ctx).apply {
            gravity=Gravity.CENTER_VERTICAL
            isFocusable=true
            isFocusableInTouchMode=false
            id=View.generateViewId()
            background=GradientDrawable().apply {cornerRadius=TvUi.dp(ctx,12).toFloat();setColor(Color.TRANSPARENT)}
            setPadding(TvUi.dp(ctx,17),0,TvUi.dp(ctx,7),0)
            layoutParams=RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,TvUi.dp(ctx,57)).apply {
                bottomMargin=TvUi.dp(ctx,5)
            }
        }
        val image=ImageView(ctx).apply {scaleType=ImageView.ScaleType.FIT_CENTER;isFocusable=false}
        row.addView(image,LinearLayout.LayoutParams(TvUi.dp(ctx,21),TvUi.dp(ctx,21)))
        val text=TvUi.text(ctx,"",15f).apply {
            setPadding(TvUi.dp(ctx,14),0,0,0)
            isFocusable=false
            setSingleLine(true)
        }
        row.addView(text,LinearLayout.LayoutParams(0,-1,1f))
        val holder=Holder(row,image,text)
        row.setOnFocusChangeListener {_,_->style(holder)}
        return holder
    }
    override fun onBindViewHolder(holder:Holder,position:Int) {
        val name=entries[position]
        holder.label.text=name
        holder.image.setImageResource(icons[name] ?: R.drawable.ic_nav_home)
        holder.row.setOnClickListener {onOpen(name)}
        holder.row.contentDescription=name
        style(holder)
    }
    override fun onViewAttachedToWindow(holder:Holder) {
        super.onViewAttachedToWindow(holder)
        mounted.add(holder)
        style(holder)
    }
    override fun onViewDetachedFromWindow(holder:Holder) {
        mounted.remove(holder)
        super.onViewDetachedFromWindow(holder)
    }
}
