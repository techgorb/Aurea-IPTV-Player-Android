package com.techgorb.iptv.nativeapp.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.EditText
import android.widget.Toast
import android.text.InputType
import android.app.AlertDialog
import android.widget.HorizontalScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.TvDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** PIN-protected, full-screen locked category manager. Categories never leak into normal browse. */
class ParentalCategoryManagerActivity:AppCompatActivity() {
    private lateinit var database:TvDatabase
    private lateinit var list:RecyclerView
    private lateinit var adapter:TvListAdapter<Category>
    private lateinit var status:TextView
    private lateinit var showAll:TextView
    private lateinit var sourceActions:LinearLayout
    private lateinit var kindActions:LinearLayout
    private lateinit var navigation:LinearLayout
    private var source:Source?=null
    private var kind=Kind.LIVE
    private var allCategories:List<Category> = emptyList()
    private var showOnlyLocked=true
    private var page=0
    private var focusedIndex=0
    private var generation=0
    private val pageSize=45
    private fun d(n:Int)=TvUi.dp(this,n)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        database=TvDatabase(this)
        if(!ParentalControls.configured(this)) {finish();return}
        val screen=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(TvUi.background)
            setPadding(d(36),d(22),d(36),d(25))
        }
        screen.addView(AureaStyle.kicker(this,"SETTINGS   /   PARENTAL CONTROLS"),LinearLayout.LayoutParams(-1,d(32)))
        screen.addView(TvUi.text(this,"Manage hidden categories",27f,true),LinearLayout.LayoutParams(-1,d(53)))
        screen.addView(TvUi.text(this,"Choose a source and section. Select a locked category to unlock it.",13.5f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,d(35)))
        sourceActions=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        val sourceStrip=HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
            addView(sourceActions)
        }
        screen.addView(sourceStrip,LinearLayout.LayoutParams(-1,d(56)))
        kindActions=LinearLayout(this).apply {gravity=Gravity.CENTER_VERTICAL}
        screen.addView(kindActions,LinearLayout.LayoutParams(-1,d(53)))
        showAll=AureaStyle.action(this,"Show locked only  ✓",13f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {
                showOnlyLocked=!showOnlyLocked;page=0;render()
            }
        }
        screen.addView(showAll,LinearLayout.LayoutParams(d(260),d(46)).apply {topMargin=d(7);bottomMargin=d(9)})
        status=TvUi.text(this,"Loading saved categories…",13f).apply {setTextColor(TvUi.accent)}
        screen.addView(status,LinearLayout.LayoutParams(-1,d(37)))
        list=TvUi.paneList(this).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setItemViewCacheSize(5)
        }
        adapter=TvListAdapter(label={category->
            (if(ParentalControls.locked(this,source?.id ?: -1L,kind,category.id)) "🔒  " else "○  ")+category.name
        },onClick={category->
            val src=source
            if(src!=null) {
                val currentlyLocked=ParentalControls.locked(this,src.id,kind,category.id)
                ParentalControls.setLocked(this,src.id,kind,category.id,!currentlyLocked)
                render(focusedIndex)
            }
        },onFocusedPosition={index,_->focusedIndex=index},compactPlain=true)
        list.adapter=adapter
        screen.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        navigation=LinearLayout(this).apply {gravity=Gravity.END or Gravity.CENTER_VERTICAL}
        screen.addView(navigation,LinearLayout.LayoutParams(-1,d(54)).apply {topMargin=d(7)})
        setContentView(screen)
        val sources=database.sources()
        source=sources.firstOrNull()
        if(source==null) {status.text="No sources saved";return}
        fun sourceButton(src:Source) {
            val button=AureaStyle.action(this,src.name.take(24),13f).apply {
                gravity=Gravity.CENTER
                isSelected=src.id==source?.id
                contentDescription=src.id.toString()
                setOnClickListener {
                    source=src;page=0;buildControls();loadCategories()
                }
            }
            sourceActions.addView(button,LinearLayout.LayoutParams(d(170),d(44)).apply {rightMargin=d(8)})
        }
        sources.forEach(::sourceButton)
        buildControls()
        // Cancellation or Back must leave the manager closed, never expose locks.
        val field=EditText(this).apply {
            hint="Parental PIN"
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            isSingleLine=true
        }
        val pinDialog=AlertDialog.Builder(this).setTitle("Unlock parental category manager")
            .setView(field)
            .setNegativeButton("Cancel") {_,_->finish()}
            .setPositiveButton("Unlock",null).create()
        pinDialog.setOnCancelListener {finish()}
        pinDialog.setOnShowListener {
            pinDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val typed=field.text.toString()
                pinDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
                lifecycleScope.launch {
                    val authorized=withContext(Dispatchers.Default) {
                        ParentalControls.check(applicationContext,typed)
                    }
                    if(!isFinishing && pinDialog.isShowing) {
                        if(authorized) {pinDialog.dismiss();loadCategories()}
                        else {
                            field.text.clear()
                            pinDialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                            Toast.makeText(this@ParentalCategoryManagerActivity,
                                "Incorrect PIN or temporarily locked",Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        pinDialog.show()
    }
    private fun buildControls() {
        kindActions.removeAllViews()
        listOf(Kind.LIVE to "Live TV",Kind.MOVIE to "Movies",Kind.SERIES to "Series").forEach { (option,label)->
            val control=AureaStyle.action(this,label,13.5f).apply {
                gravity=Gravity.CENTER
                isSelected=option==kind
                setOnClickListener {kind=option;page=0;buildControls();loadCategories()}
            }
            kindActions.addView(control,LinearLayout.LayoutParams(d(164),d(43)).apply {rightMargin=d(9)})
        }
        for(i in 0 until sourceActions.childCount) {
            val action=sourceActions.getChildAt(i)
            action.isSelected=action.contentDescription?.toString()==source?.id.toString()
        }
    }
    private fun loadCategories() {
        val src=source ?:return
        val section=kind
        val request=++generation
        status.text="Loading ${section.name.lowercase()} categories…"
        lifecycleScope.launch {
            val categories=withContext(Dispatchers.IO) {
                val saved=if(section==Kind.LIVE)database.categories(src.id,section)
                    else database.vodCategories(src.id,section)+database.categories(src.id,section)
                saved.filter {it.id!="*" && it.id!="0" && it.id.isNotBlank()}
                    .distinctBy {it.id}.sortedBy {it.name.lowercase()}
            }
            if(request!=generation || isFinishing)return@launch
            allCategories=categories
            render()
        }
    }
    private fun render(restore:Int=0) {
        val src=source ?:return
        val visible=if(showOnlyLocked)allCategories.filter {
            ParentalControls.locked(this,src.id,kind,it.id)
        } else allCategories
        val maxPage=((visible.size-1)/pageSize).coerceAtLeast(0)
        page=page.coerceIn(0,maxPage)
        val section=visible.drop(page*pageSize).take(pageSize)
        adapter.submit(section)
        status.text=when {
            visible.isEmpty() && showOnlyLocked->"No locked categories in this section. Choose Show all to lock categories."
            visible.isEmpty()->"No stored categories. Refresh the source first."
            else->"${visible.size} categories · page ${page+1} of ${maxPage+1} · OK toggles lock"
        }
        showAll.text=if(showOnlyLocked)"Show locked only  ✓   /   Show all" else "Show all categories  ✓"
        navigation.removeAllViews()
        if(page>0)navigation.addView(AureaStyle.action(this,"‹ Previous",13.5f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {page--;render()}
        },LinearLayout.LayoutParams(d(150),d(43)))
        if(page<maxPage)navigation.addView(AureaStyle.action(this,"Next ›",13.5f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {page++;render()}
        },LinearLayout.LayoutParams(d(150),d(43)).apply {leftMargin=d(9)})
        if(section.isNotEmpty())adapter.focusIndex(list,restore.coerceIn(0,section.lastIndex))
        else showAll.requestFocus()
    }
}
