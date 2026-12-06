package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import coil.load
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.LinearLayoutManager
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lightweight OTT-like hub. Rails read a small SQLite sample; Home never scans the provider. */
class HomeActivity:AppCompatActivity() {
    private var renderedSourceCount=-1
    private var renderedSourceId=-1L
    private var renderedCatalogRevision=-1L
    private var displayedHistoryRevision=-1L
    private var displayedHomeSettingsRevision=-1L
    private var historyHost:LinearLayout?=null
    private val homeRails=ArrayList<RecyclerView>()
    private var homeNavRail:RecyclerView?=null
    private var homeNavAdapter:NavigationRailAdapter?=null
    private val railFocusPosition=mutableMapOf<RecyclerView,Int>()
    // A return from the permanent Home menu must go back to the exact card,
    // not whichever quick action Android FocusFinder happens to choose.
    private var lastHomeContentFocus:View?=null
    private var lastHomeContentRail:RecyclerView?=null
    private var firstHomeAction:View?=null
    private fun isWithin(child:View?,parent:View):Boolean {
        var node=child
        while(node!=null) {
            if(node===parent)return true
            node=node.parent as? View
        }
        return false
    }

    private fun d(value:Int)=TvUi.dp(this,value)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        val sources=try {TvDatabase(this).use {it.sources()}} catch(_:Exception) {
            val recovery=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER
                setPadding(d(40),d(30),d(40),d(30));setBackgroundColor(TvUi.background)
            }
            recovery.addView(TvUi.text(this,"Can't open your library",21f,true))
            recovery.addView(TvUi.text(this,"Try restarting the app. Saved sources have not been deleted.",14f).apply {
                maxLines=3;setTextColor(TvUi.grey)
            },LinearLayout.LayoutParams(-1,d(70)))
            val retry=TvUi.focusableText(this,"Retry",15f).apply {gravity=Gravity.CENTER;setOnClickListener {recreate()}}
            recovery.addView(retry,LinearLayout.LayoutParams(d(160),d(45)))
            setContentView(recovery);retry.requestFocus();return
        }
        renderedSourceCount=sources.size
        val state=getSharedPreferences("native_tv_sources",MODE_PRIVATE)
        renderedSourceId=state.getLong("active_source_id",-1L)
        renderedCatalogRevision=state.getLong("catalog_revision",0L)
        val screen=ScrollView(this).apply {
            setBackgroundColor(TvUi.background)
            isFillViewport=true
            overScrollMode=View.OVER_SCROLL_NEVER
        }
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(d(25),d(12),d(24),d(24))
        }
        screen.addView(body)
        // Home is a real remote-first screen, not a list of tiny text links.
        // All surfaces are native gradient drawables; no extra image downloads.
        val top=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
        }
        top.addView(TvUi.text(this,"AUREA  /  LIBRARY",11.5f,true).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(0,d(40),1f))
        val sourceSummary=TvUi.focusableText(this,
            if(sources.isEmpty())"+ Add Source" else "SOURCES  ·  ${sources.size}",13f).apply {
            gravity=Gravity.CENTER
            setBackgroundResource(R.drawable.tv_home_search)
            setOnClickListener {
                startActivity(Intent(this@HomeActivity,
                    if(sources.isEmpty())SourceActivity::class.java else SettingsActivity::class.java))
            }
        }
        top.addView(sourceSummary,LinearLayout.LayoutParams(d(150),d(42)))
        body.addView(top)
        body.addView(TvUi.text(this,if(sources.isEmpty())"Connect your library" else "Home",25f,true),
            LinearLayout.LayoutParams(-1,d(40)))
        body.addView(TvUi.text(this,if(sources.isEmpty())"Connect a source to start watching." else "Continue watching and explore your collection.",14f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,d(26)))

        // Cinematic home hero: artwork comes only from the already queried local
        // catalogue. A static gradient remains attractive with zero artwork.
        val homeHero=FrameLayout(this).apply {
            background=AureaStyle.backdrop(this@HomeActivity,true,20)
            clipToOutline=true
            isFocusable=false
        }
        val heroArt=ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            alpha=0.30f
            isFocusable=false
            visibility=View.INVISIBLE
        }
        homeHero.addView(heroArt,FrameLayout.LayoutParams(-1,-1))
        homeHero.addView(View(this).apply {
            setBackgroundColor(Color.argb(190,17,21,26))
        },FrameLayout.LayoutParams(-1,-1))
        val heroCopy=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(d(26),d(13),d(25),d(12))
        }
        heroCopy.addView(AureaStyle.kicker(this,"YOUR ENTERTAINMENT, YOUR WAY"),
            LinearLayout.LayoutParams(-1,d(27)))
        heroCopy.addView(TvUi.text(this,"Everything worth watching.",25f,true).apply {
            maxLines=2
        },LinearLayout.LayoutParams(-1,d(41)))
        heroCopy.addView(TvUi.text(this,"Pick up a favourite or explore something new.",13f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,d(25)))
        homeHero.addView(heroCopy,FrameLayout.LayoutParams(-1,-1))
        body.addView(homeHero,LinearLayout.LayoutParams(-1,d(134)).apply {
            topMargin=d(9);bottomMargin=d(14)
        })
        var moviesShortcutArt:ImageView?=null
        var seriesShortcutArt:ImageView?=null
        // A single, large, predictable focus target for each destination.
        fun actionTile(label:String,subtitle:String,icon:Int,backgroundRes:Int,
                       heightDp:Int,onClick:()->Unit):View {
            val card=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER_VERTICAL
                setPadding(d(18),d(11),d(12),d(11))
                setBackgroundResource(backgroundRes)
                isFocusable=true
                isFocusableInTouchMode=false
                id=View.generateViewId()
                contentDescription="$label. $subtitle"
                setOnClickListener {onClick()}
            }
            val header=LinearLayout(this).apply {
                orientation=LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL
            }
            val image=ImageView(this).apply {
                setImageResource(icon)
                imageTintList=ColorStateList.valueOf(TvUi.accent)
                scaleType=ImageView.ScaleType.FIT_CENTER
                isFocusable=false
            }
            header.addView(image,LinearLayout.LayoutParams(d(25),d(25)).apply {marginEnd=d(11)})
            val title=TvUi.text(this,label,17.5f,true).apply {
                maxLines=1
                isFocusable=false
            }
            header.addView(title,LinearLayout.LayoutParams(0,d(33),1f))
            if(label=="Movies" || label=="Series") {
                val shortcutArt=ImageView(this).apply {
                    scaleType=ImageView.ScaleType.CENTER_CROP
                    this.background=AureaStyle.surface(this@HomeActivity,false,7)
                    clipToOutline=true
                    visibility=View.GONE
                    isFocusable=false
                }
                if(label=="Movies")moviesShortcutArt=shortcutArt else seriesShortcutArt=shortcutArt
                header.addView(shortcutArt,LinearLayout.LayoutParams(d(36),d(51)))
            }
            card.addView(header,LinearLayout.LayoutParams(-1,d(51)))
            card.addView(TvUi.text(this,subtitle,12f).apply {
                setTextColor(TvUi.grey);maxLines=2;isFocusable=false
            },LinearLayout.LayoutParams(-1,d(if(heightDp>=100)31 else 24)))
            card.setOnFocusChangeListener { _,focused ->
                title.setTextColor(if(focused)TvUi.focusInk else TvUi.white)
                image.imageTintList=ColorStateList.valueOf(if(focused)TvUi.focusInk else TvUi.accent)
            }
            return card
        }
        val primary=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        val quickButtons=ArrayList<View>()
        val primaryOptions=listOf(
            Triple("Search", "Find movies, series & channels",R.drawable.ic_nav_search),
            Triple("Live TV", "Channels & programme guide",R.drawable.ic_nav_live),
            Triple("Movies", "Explore your library",R.drawable.ic_nav_movies),
            Triple("Series", "Seasons & episodes",R.drawable.ic_nav_series)
        )
        val primaryBackgrounds=listOf(
            R.drawable.tv_home_search,R.drawable.tv_home_live,
            R.drawable.tv_home_movies,R.drawable.tv_home_series)
        val sections=listOf("Search","Live TV","Movies","Series")
        primaryOptions.forEachIndexed {index,option->
            val card=actionTile(option.first,option.second,option.third,
                primaryBackgrounds[index],106) {openSection(sections[index])}
            primary.addView(card,LinearLayout.LayoutParams(0,d(106),
                if(index==0)1.30f else 1f).apply {if(index!=primaryOptions.lastIndex)marginEnd=d(10)})
            quickButtons.add(card)
        }
        body.addView(primary,LinearLayout.LayoutParams(-1,d(106)).apply {
            topMargin=d(9);bottomMargin=d(8)
        })
        val secondary=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        val favorites=actionTile("Favorites","Saved movies and series",
            R.drawable.ic_nav_favorites,R.drawable.tv_home_favorite,65) {openSection("Favorites")}
        val playlists=actionTile("Sources","Manage IPTV connections",
            android.R.drawable.ic_menu_agenda,R.drawable.tv_home_playlists,65) {
            startActivity(Intent(this,if(sources.isEmpty())SourceActivity::class.java else SettingsActivity::class.java))
        }
        secondary.addView(favorites,LinearLayout.LayoutParams(0,d(65),1f).apply {marginEnd=d(10)})
        secondary.addView(playlists,LinearLayout.LayoutParams(0,d(65),1f))
        body.addView(secondary,LinearLayout.LayoutParams(-1,d(65)).apply {bottomMargin=d(8)})
        if(sources.isNotEmpty() && SourceSelection.selected(this,sources).isEmpty())
            body.addView(TvUi.text(this,"No sources selected. Enable sources in Settings or select them in Categories.",14f).apply {
                setTextColor(TvUi.grey)
            },LinearLayout.LayoutParams(-1,d(54)))
        if(sources.isNotEmpty()) {
            displayedHistoryRevision=-1L
            historyHost=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
            body.addView(historyHost)
            refreshHistory()
            val visibleSources=SourceSelection.selected(this,sources)
            val movies=makeRail(body,"Recently added · Movies")
            val shows=makeRail(body,"Recently added · Series")
            lifecycleScope.launch {
                val entries=withContext(Dispatchers.IO) {
                    TvDatabase(this@HomeActivity).use {db ->
                        db.mediaFromSources(visibleSources.map {it.id},Kind.MOVIE,limit=14,sort=VodSort.RECENTLY_LOADED) to
                            db.mediaFromSources(visibleSources.map {it.id},Kind.SERIES,limit=14,sort=VodSort.RECENTLY_LOADED)
                    }
                }
                // Populate the hero with real cached art; no separate network/provider scan.
                (entries.first+entries.second).firstOrNull {entry ->
                    ParentalControls.visibleMedia(this@HomeActivity,entry) &&
                    (entry.artwork.startsWith("https://") || entry.artwork.startsWith("http://"))
                }?.let {entry ->
                    heroArt.visibility=View.VISIBLE
                    heroArt.load(entry.artwork) {size(TvUi.dp(this@HomeActivity,800).coerceAtMost(1920),TvUi.dp(this@HomeActivity,450).coerceAtMost(1080));crossfade(false)}
                }
                val posterMovie=entries.first.firstOrNull {it.artwork.startsWith("http") && ParentalControls.visibleMedia(this@HomeActivity,it)}
                val posterSeries=entries.second.firstOrNull {it.artwork.startsWith("http") && ParentalControls.visibleMedia(this@HomeActivity,it)}
                posterMovie?.let {entry->moviesShortcutArt?.apply {
                    visibility=View.VISIBLE
                    load(entry.artwork) {size(TvUi.dp(this@HomeActivity,120).coerceAtMost(400),TvUi.dp(this@HomeActivity,180).coerceAtMost(600));crossfade(false)}
                }}
                posterSeries?.let {entry->seriesShortcutArt?.apply {
                    visibility=View.VISIBLE
                    load(entry.artwork) {size(TvUi.dp(this@HomeActivity,120).coerceAtMost(400),TvUi.dp(this@HomeActivity,180).coerceAtMost(600));crossfade(false)}
                }}
                movies.first.visibility=if(entries.first.none {ParentalControls.visibleMedia(this@HomeActivity,it)})View.GONE else View.VISIBLE
                shows.first.visibility=if(entries.second.none {ParentalControls.visibleMedia(this@HomeActivity,it)})View.GONE else View.VISIBLE
                movies.second.submit(entries.first.filter {ParentalControls.visibleMedia(this@HomeActivity,it)})
                shows.second.submit(entries.second.filter {ParentalControls.visibleMedia(this@HomeActivity,it)})
            }
        }
        // Fixed-width rail prevents focus expansion from resizing content rows.
        // Its entries are explicitly navigable with the D-pad.
        val shell=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            setBackgroundColor(TvUi.background)
        }
        val sidebar=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(android.graphics.Color.rgb(23,29,35),TvUi.railBackground))
            setPadding(d(7),d(16),d(7),d(9))
        }
        val brand=TvUi.text(this,"AUREA  TV",19f,true).apply {
            gravity=Gravity.CENTER
            setTextColor(TvUi.accent)
            isFocusable=false
        }
        sidebar.addView(brand,LinearLayout.LayoutParams(-1,d(54)))
        val nav=RecyclerView(this).apply {
            layoutManager=LinearLayoutManager(this@HomeActivity)
            itemAnimator=null
            setHasFixedSize(true)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            overScrollMode=View.OVER_SCROLL_NEVER
            isFocusable=false
            descendantFocusability=android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        }
        val navItems=listOf("Home","Live TV","Movies","Series","Search","Favorites","Settings")
        val navAdapter=NavigationRailAdapter(navItems,{"Home"},{selected ->
            when(selected) {
                "Home" -> screen.smoothScrollTo(0,0)
                "Settings" -> startActivity(Intent(this@HomeActivity,SettingsActivity::class.java))
                else -> openSection(selected)
            }
        })
        nav.adapter=navAdapter
        homeNavRail=nav
        homeNavAdapter=navAdapter
        navAdapter.setExpanded(true)
        sidebar.addView(nav,LinearLayout.LayoutParams(-1,0,1f))
        // The redundant ANDROID TV footer was removed to leave more room for menu items.
        shell.addView(sidebar,LinearLayout.LayoutParams(d(162),-1))
        shell.addView(screen,LinearLayout.LayoutParams(0,-1,1f))
        setContentView(shell)
        firstHomeAction=quickButtons.firstOrNull()
        firstHomeAction?.requestFocus()
        // Also record deliberate entry into the nav rail from quick actions.
        // The same restore behavior applies to History and Recent poster rails.
        shell.viewTreeObserver.addOnGlobalFocusChangeListener {old,new ->
            if(isWithin(new,nav) && isWithin(old,screen)) {
                lastHomeContentFocus=old
                lastHomeContentRail=homeRails.firstOrNull {isWithin(old,it)}
            }
        }
        if(sources.isEmpty() && savedInstanceState==null)
            startActivity(Intent(this,SourceActivity::class.java))
    }
    /** Only the Continue Watching section updates on return from playback. */
    private fun refreshHistory() {
        val host=historyHost ?: return
        val rev=WatchHistory.revision(this)
        val homePrefsRev=TvPreferences.homeSettingsRevision(this)
        if(displayedHistoryRevision==rev && displayedHomeSettingsRevision==homePrefsRev)return
        displayedHistoryRevision=rev
        displayedHomeSettingsRevision=homePrefsRev
        // Replacing Continue Watching after a playback session must preserve the
        // previously selected poster and its position. The RecyclerView itself
        // is recreated only when watch history actually changes.
        val oldHistoryRails=homeRails.filter {isWithin(it,host)}
        val focusedHistory=oldHistoryRails.firstOrNull {it.hasFocus()}
        val oldHistoryPosition=focusedHistory?.let {railFocusPosition[it] ?: 0} ?: 0
        val targetSection=oldHistoryRails.indexOf(lastHomeContentRail)
        host.removeAllViews()
        homeRails.removeAll {it in oldHistoryRails || !it.isAttachedToWindow}
        oldHistoryRails.forEach {railFocusPosition.remove(it)}
        if(targetSection>=0) {lastHomeContentFocus=null;lastHomeContentRail=null}
        val visibleSources=TvDatabase(this).use {db ->
            SourceSelection.selected(this,db.sources()).map {it.id}.toSet()
        }
        val entries=WatchHistory.list(this).filter {entry ->
            if(entry.sourceId !in visibleSources)return@filter false
            val type=runCatching {Kind.valueOf(entry.kind)}.getOrNull() ?: return@filter false
            !ParentalControls.locked(this,entry.sourceId,type,entry.categoryId)
        }.take(40)
        if(entries.isEmpty()) {if(focusedHistory!=null)firstHomeAction?.requestFocus();return}
        // Only one local SQLite lookup per unique entry. No remote/network artwork requests.
        val allItems=TvDatabase(this).use {db -> entries.mapNotNull {history ->
            val type=runCatching {Kind.valueOf(history.kind)}.getOrNull() ?: return@mapNotNull null
            val item=db.mediaById(history.sourceId,type,history.id)
                ?: history.parentId.takeIf {it.isNotBlank()}?.let {db.mediaById(history.sourceId,type,it)}
                ?: return@mapNotNull null
            if(!ParentalControls.visibleMedia(this,item))return@mapNotNull null
            val parent=if(item.kind==Kind.SERIES && item.parentId.isNotBlank())
                db.mediaById(item.sourceId,item.kind,item.parentId) else null
            val resolved=parent?.takeIf {ParentalControls.visibleMedia(this,it)} ?: item
            val art=if(resolved.artwork.isBlank() && item.artwork.isNotBlank())item.artwork else resolved.artwork
            resolved.copy(artwork=art)
        }}.distinctBy {"${it.sourceId}|${it.kind.name}|${it.uid}"}
        if(allItems.isEmpty()) {if(focusedHistory!=null)firstHomeAction?.requestFocus();return}
        val continuing=allItems.filter {item -> item.kind!=Kind.LIVE && entries.any {record ->
            record.sourceId==item.sourceId && record.kind==item.kind.name &&
                (record.id==item.uid || record.id==item.id || record.title==item.name ||
                    (record.parentId.isNotBlank() && (record.parentId==item.uid || record.parentId==item.id))) &&
                (record.duration<=0 || record.position<record.duration*95/100)
        }}
        val newHistoryRails=ArrayList<RecyclerView>()
        if(continuing.isNotEmpty() && TvPreferences.homeContinue(this)) {
            val rail=makeRail(host,"Continue Watching",
                progress={item ->
                    val record=entries.firstOrNull { it.sourceId==item.sourceId &&
                        it.kind==item.kind.name && (it.id==item.uid || it.id==item.id ||
                            (it.parentId.isNotBlank() && (it.parentId==item.id || it.parentId==item.uid))) }
                    if(record!=null && record.duration>0) (record.position.toDouble()/record.duration)
                        .toFloat().coerceIn(0f,1f) else 0f
                },
                select={item ->
                    if(item.kind==Kind.SERIES && item.parentId.isBlank())openMedia(item)
                    else openResumeMedia(item)
                })
            rail.first.visibility=View.VISIBLE
            rail.second.submit(continuing)
            homeRails.lastOrNull()?.let(newHistoryRails::add)
        }
        // Live TV as well as VOD belongs in Recently Played, ordered by actual use.
        if(TvPreferences.homeRecent(this)) {
            val recent=makeRail(host,"Recently Played",select={item ->
                if(item.kind==Kind.LIVE || (item.kind==Kind.SERIES && item.parentId.isBlank()))openMedia(item)
                else openResumeMedia(item)
            })
            recent.first.visibility=View.VISIBLE
            recent.second.submit(allItems)
            homeRails.lastOrNull()?.let(newHistoryRails::add)
        }
        val target=if(targetSection>=0 && newHistoryRails.isNotEmpty())
            newHistoryRails.getOrNull(targetSection.coerceAtMost(newHistoryRails.lastIndex)) else null
        if(target!=null)lastHomeContentRail=target
        val toRestore=if(focusedHistory!=null && newHistoryRails.isNotEmpty()) newHistoryRails.getOrNull(
            oldHistoryRails.indexOf(focusedHistory).coerceIn(0,newHistoryRails.lastIndex)) else null
        if(toRestore!=null) {
            val pos=oldHistoryPosition.coerceIn(0,(toRestore.adapter?.itemCount ?: 1)-1)
            railFocusPosition[toRestore]=pos
            toRestore.post {(toRestore.adapter as? TvListAdapter<MediaEntry>)?.focusIndex(toRestore,pos)}
        }
    }

    private fun makeRail(body:LinearLayout,heading:String,
        progress:((MediaEntry)->Float)?=null,
        select:((MediaEntry)->Unit)?=null):Pair<LinearLayout,TvListAdapter<MediaEntry>> {
        val section=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL;visibility=View.GONE}
        section.addView(TvUi.text(this,heading,18f,true).apply {
            setTextColor(TvUi.white);setPadding(0,d(5),0,d(2))
        },LinearLayout.LayoutParams(-1,d(39)))
        // Keep horizontal DPAD movement inside this rail. In standard RecyclerView
        // focus search, an edge press can move into the other Home rail.
        val list=object : RecyclerView(this@HomeActivity) {
            override fun focusSearch(focused:View, direction:Int):View? {
                if(direction==View.FOCUS_LEFT || direction==View.FOCUS_RIGHT) {
                    val holder=findContainingViewHolder(focused)
                    val position=holder?.bindingAdapterPosition ?: NO_POSITION
                    val count=adapter?.itemCount ?: 0
                    if(position!=NO_POSITION && count>0 &&
                        ((direction==View.FOCUS_LEFT && position==0) ||
                         (direction==View.FOCUS_RIGHT && position==count-1))) return focused
                }
                return super.focusSearch(focused,direction)
            }
        }.apply {
            layoutManager=LinearLayoutManager(this@HomeActivity,LinearLayoutManager.HORIZONTAL,false)
            itemAnimator=null
            isFocusable=false
            descendantFocusability=android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            setHasFixedSize(true)
            overScrollMode=View.OVER_SCROLL_NEVER
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            clipToPadding=false
            setPadding(0,0,d(20),0)
            setItemViewCacheSize(3)
        }
        // Use a concrete one-argument callback. The nullable Elvis lambda triggered
        // Kotlin JVM IR's LambdaMetafactory Function0/Function1 mismatch.
        val mediaClickHandler: (MediaEntry) -> Unit = if (select != null) {
            { entry: MediaEntry -> select.invoke(entry) }
        } else {
            { entry: MediaEntry -> openMedia(entry) }
        }
        lateinit var adapter:TvListAdapter<MediaEntry>
        adapter=TvListAdapter(label={item:MediaEntry->item.name},onClick=mediaClickHandler,
            artwork={item:MediaEntry->item.artwork},cardMode=true,horizontalCards=true,
            progressFraction=progress,
            onFocusedPosition={index,_->
                railFocusPosition[list]=index
                lastHomeContentRail=list
            },
            onHorizontalDpad={_,index,direction ->
                val next=RailFocusPolicy.next(index,adapter.itemCount,direction)
                railFocusPosition[list]=next
                if(direction<0 && index==0)focusHomeMenu()
                else if(next!=index)adapter.focusIndex(list,next)
                true // Only LEFT at the first poster opens the main navigation rail.
            })
        list.adapter=adapter
        homeRails.add(list)
        railFocusPosition[list]=0
        section.addView(list,LinearLayout.LayoutParams(-1,d(218)))
        body.addView(section,LinearLayout.LayoutParams(-1,-2))
        return section to adapter
    }
    /** HOME: LEFT from first poster enters the menu, preserving the return target. */
    private fun focusHomeMenu() {
        val nav=homeNavRail ?: return
        val focused=currentFocus
        if(focused!=null) {
            lastHomeContentFocus=focused
            lastHomeContentRail=homeRails.firstOrNull {isWithin(focused,it)}
        }
        homeNavAdapter?.focusIndex(nav,0)
    }
    private fun restoreHomeFocus() {
        val previous=lastHomeContentFocus
        if(previous!=null && previous.isAttachedToWindow && previous.isShown && previous.requestFocus())return
        val rail=lastHomeContentRail
        val count=rail?.adapter?.itemCount ?: 0
        if(rail!=null && rail.isAttachedToWindow && count>0) {
            val index=(railFocusPosition[rail] ?: 0).coerceIn(0,count-1)
            (rail.adapter as? TvListAdapter<MediaEntry>)?.focusIndex(rail,index)
            return
        }
        firstHomeAction?.requestFocus()
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(event.action==KeyEvent.ACTION_DOWN && event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT &&
            homeNavRail?.hasFocus()==true) {
            restoreHomeFocus()
            return true
        }
        if(event.action==KeyEvent.ACTION_DOWN &&
            (event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT || event.keyCode==KeyEvent.KEYCODE_DPAD_LEFT)) {
            val selected=homeRails.firstOrNull { it.hasFocus() }
            if(selected!=null) {
                val adapter=selected.adapter as? TvListAdapter<MediaEntry>
                val total=adapter?.itemCount ?: 0
                if(total>0) {
                    val index=(railFocusPosition[selected] ?: 0).coerceIn(0,total-1)
                    val delta=if(event.keyCode==KeyEvent.KEYCODE_DPAD_RIGHT)1 else -1
                    val next=RailFocusPolicy.next(index,total,delta)
                    railFocusPosition[selected]=next
                    if(delta<0 && index==0)focusHomeMenu()
                    else if(next!=index)adapter?.focusIndex(selected,next)
                    // Do not let default FocusFinder move across rows or shortcuts.
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }
    private fun openSection(section:String) {
        startActivity(Intent(this,BrowserActivity::class.java).putExtra("open_section",section))
    }
    private fun openResumeMedia(item:MediaEntry) {
        // A history card resumes directly, bypassing the details page.
        val intent=Intent(this,PlayerActivity::class.java).apply {
            putExtra("sourceId",item.sourceId);putExtra("id",item.id);putExtra("uid",item.uid);putExtra("extension",item.extension)
            putExtra("kind",item.kind.name);putExtra("categoryId",item.categoryId)
            putExtra("categoryName",item.categoryName);putExtra("name",item.name)
            putExtra("artwork",item.artwork)
            putExtra("parentId",item.parentId);putExtra("stalkerMeta",item.stalkerMeta)
        }
        startActivity(intent)
    }
    private fun openMedia(item:MediaEntry) {
        val activity=if(item.kind!=Kind.LIVE && item.parentId.isBlank())VodDetailsActivity::class.java else PlayerActivity::class.java
        startActivity(Intent(this,activity).apply {
            putExtra("sourceId",item.sourceId);putExtra("id",item.id);putExtra("uid",item.uid);putExtra("extension",item.extension)
            putExtra("kind",item.kind.name);putExtra("categoryId",item.categoryId)
            putExtra("categoryName",item.categoryName);putExtra("name",item.name)
            putExtra("artwork",item.artwork)
            putExtra("parentId",item.parentId);putExtra("stalkerMeta",item.stalkerMeta)
        })
    }
    override fun onResume() {
        super.onResume()
        if(renderedSourceCount>=0) {
            refreshHistory()
            val now=runCatching {TvDatabase(this).use {it.sources().size}}.getOrNull()
            val state=getSharedPreferences("native_tv_sources",MODE_PRIVATE)
            if(now!=null && (now!=renderedSourceCount ||
                state.getLong("active_source_id",-1L)!=renderedSourceId ||
                state.getLong("catalog_revision",0L)!=renderedCatalogRevision))recreate()
        }
    }
}
