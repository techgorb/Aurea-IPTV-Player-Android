package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A bounded multi-channel guide. One shared horizontal timeline, eight channel
 * rows per page, and on-demand EPG fetching (never a full guide scan). */
class EpgGuideActivity:AppCompatActivity() {
    private lateinit var database:TvDatabase
    private lateinit var repository:EpgRepository
    private lateinit var host:LinearLayout
    private lateinit var status:TextView
    private var currentSource:Source?=null
    private var categoryId="*"
    private var offset=0
    private var loading:Job?=null
    private val pageSize=8
    private val slotWidth=145
    private val labelWidth=210
    private var generation=0
    private fun d(n:Int)=TvUi.dp(this,n)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        database=TvDatabase(this)
        repository=EpgRepository(database)
        val src=database.source(intent.getLongExtra("sourceId",-1L))
        if(src==null){finish();return}
        currentSource=src
        categoryId=intent.getStringExtra("categoryId")?.takeIf {it.isNotBlank()} ?: "*"
        offset=intent.getIntExtra("channelOffset",0).coerceAtLeast(0)
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(TvUi.background)
            setPadding(d(25),d(16),d(25),d(17))
        }
        root.addView(AureaStyle.kicker(this,"AUREA TV   /   LIVE GUIDE"),
            LinearLayout.LayoutParams(-1,d(28)))
        val heading=TvUi.row(this).apply {gravity=Gravity.CENTER_VERTICAL}
        heading.addView(TvUi.text(this,"Programme guide",26f,true),LinearLayout.LayoutParams(0,d(46),1f))
        fun control(text:String,click:()->Unit):TextView=TvUi.focusableText(this,text,13f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {click()}
        }
        val previous=control("‹  Previous channels") {offset=(offset-pageSize).coerceAtLeast(0);loadPage()}
        heading.addView(previous,LinearLayout.LayoutParams(d(170),d(40)))
        heading.addView(control("Next channels  ›") {offset+=pageSize;loadPage()},
            LinearLayout.LayoutParams(d(170),d(40)).apply {leftMargin=d(8)})
        root.addView(heading,LinearLayout.LayoutParams(-1,d(56)))
        status=TvUi.text(this,"Loading guide…",12f).apply {setTextColor(TvUi.grey)}
        root.addView(status,LinearLayout.LayoutParams(-1,d(32)))
        val scroll=ScrollView(this).apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
        }
        val horizontal=HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
        }
        host=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.backdrop(this@EpgGuideActivity,false,15)
            setPadding(d(7),d(9),d(7),d(8))
        }
        horizontal.addView(host)
        scroll.addView(horizontal)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        loadPage()
    }
    private fun loadPage() {
        val src=currentSource ?:return
        loading?.cancel()
        val token=++generation
        host.removeAllViews()
        status.text="Loading guide…"
        loading=lifecycleScope.launch {
            val requestedOffset=offset
            val requestedCategory=categoryId
            val channels=withContext(Dispatchers.IO) {
                // Paging must occur AFTER parental filtering. Filtering eight
                // raw rows after LIMIT can leak locked titles or leave blank pages.
                val visible=ArrayList<MediaEntry>(pageSize)
                var rawOffset=0
                var passed=0
                while(visible.size<pageSize) {
                    val batch=database.media(src.id,Kind.LIVE,
                        requestedCategory.takeUnless {it=="*"},limit=200,offset=rawOffset)
                    if(batch.isEmpty())break
                    for(channel in batch) {
                        if(!ParentalControls.visibleMedia(this@EpgGuideActivity,channel))continue
                        if(passed++ < requestedOffset)continue
                        visible.add(channel)
                        if(visible.size==pageSize)break
                    }
                    rawOffset+=batch.size
                    if(batch.size<200)break
                }
                visible
            }
            if(token!=generation)return@launch
            if(channels.isEmpty()) {
                if(offset>0){offset=(offset-pageSize).coerceAtLeast(0);loadPage()}
                else status.text="No channels in this category"
                return@launch
            }
            status.text="Channels ${requestedOffset+1}–${requestedOffset+channels.size}  ·  Select a programme for details or playback"
            val now=System.currentTimeMillis()
            val halfHour=30*60*1000L
            val timelineStart=now-now%halfHour
            val timelineEnd=timelineStart+8*halfHour
            val gridHeader=TvUi.row(this@EpgGuideActivity)
            gridHeader.addView(TvUi.text(this@EpgGuideActivity,"CHANNEL",11f,true).apply {
                setPadding(d(12),0,0,0);setTextColor(TvUi.grey)
            },LinearLayout.LayoutParams(d(labelWidth),d(36)))
            val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
            repeat(8) {slot->
                gridHeader.addView(TvUi.text(this@EpgGuideActivity,
                    formatter.format(Date(timelineStart+slot*halfHour)),11f,true).apply {
                    setTextColor(TvUi.grey);setPadding(d(9),0,0,0)
                },LinearLayout.LayoutParams(d(slotWidth),d(36)))
            }
            host.addView(gridHeader)
            val semaphore=Semaphore(3)
            channels.forEach {channel->
                val row=TvUi.row(this@EpgGuideActivity).apply {gravity=Gravity.CENTER_VERTICAL}
                val channelButton=TvUi.focusableText(this@EpgGuideActivity,channel.name,13f).apply {
                    maxLines=2;setOnClickListener {watch(channel)}
                    // A selected channel from the browser/player remains
                    // recognizable when it belongs to this visible guide page.
                    isSelected=channel.id==intent.getStringExtra("channelId")
                }
                row.addView(channelButton,LinearLayout.LayoutParams(d(labelWidth),d(69)))
                val loadingLabel=TvUi.text(this@EpgGuideActivity,"Loading programmes…",12f).apply {
                    setTextColor(TvUi.grey);setPadding(d(16),0,0,0)
                }
                row.addView(loadingLabel,LinearLayout.LayoutParams(d(slotWidth*8),d(65)))
                host.addView(row)
                launch {
                    val programs=semaphore.withPermit {
                        runCatching {repository.schedule(src,channel)}.getOrDefault(emptyList())
                    }
                    if(token!=generation || isFinishing)return@launch
                    row.removeView(loadingLabel)
                    // Build shared half-hour timeline: every channel's first
                    // tile begins at the exact same clock time.
                    var pos=timelineStart
                    while(pos<timelineEnd) {
                        val program=programs.firstOrNull {it.startMs<=pos && it.endMs>pos}
                        val end=if(program!=null) {
                            minOf(program.endMs,timelineEnd).coerceAtLeast(pos+halfHour)
                        } else pos+halfHour
                        val lengthSlots=((end-pos+halfHour-1)/halfHour).toInt().coerceIn(1,8)
                        val cell=TvUi.focusableText(this@EpgGuideActivity,
                            program?.title?.takeIf {it.isNotBlank()} ?: "No programme data",12f).apply {
                            maxLines=2
                            setPadding(d(11),d(3),d(8),d(3))
                            setOnClickListener {if(program==null)watch(channel) else programme(channel,program)}
                        }
                        row.addView(cell,LinearLayout.LayoutParams(d(slotWidth*lengthSlots),d(65)).apply {
                            rightMargin=d(2)
                        })
                        pos+=halfHour*lengthSlots
                    }
                }
            }
        }
    }
    private fun programme(channel:MediaEntry,epg:EpgProgram) {
        val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
        TvUi.choices(this,"${channel.name}  ·  ${epg.title}",listOf(
            "Watch channel", "${formatter.format(Date(epg.startMs))} – ${formatter.format(Date(epg.endMs))}",
            epg.description.take(90).ifBlank {"No description"}
        )) {choice->if(choice==0)watch(channel)}
    }
    private fun watch(channel:MediaEntry) {
        ParentalControls.requireUnlock(this,channel.sourceId,channel.kind,channel.categoryId) {
            // Same full player as everywhere else (gestures, tracks, cast).
            startActivity(Intent(this,MobilePlayerActivity::class.java)
                .putExtra("sourceId",channel.sourceId).putExtra("itemId",channel.uid).putExtra("kind",channel.kind.name))
        }
    }
    override fun onDestroy() {generation++;loading?.cancel();super.onDestroy()}
}
