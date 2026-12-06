package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.view.View
import android.widget.LinearLayout
import android.widget.ImageView
import coil.load
import android.view.KeyEvent
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.techgorb.iptv.nativeapp.provider.StalkerProvider

/** Remote-first two-pane Series browser. One season click loads episodes without nested dialogs. */
class SeriesEpisodesActivity : AppCompatActivity() {
    private lateinit var database:TvDatabase
    private lateinit var catalog:CatalogRepository
    private lateinit var seasonsList:RecyclerView
    private lateinit var episodesList:RecyclerView
    private lateinit var headline:TextView
    private lateinit var state:TextView
    private lateinit var seasonsAdapter:TvListAdapter<StalkerSeason>
    private lateinit var episodesAdapter:TvListAdapter<EpisodeRow>
    /** One row per provider slot; pending slots are never playable. */
    private data class EpisodeRow(val item:MediaEntry?,val slot:Int)
    private val displayedRows=ArrayList<EpisodeRow>()
    private val receivedEpisodeIds=HashSet<String>()
    private var announcedTotal=0
    private var announcedPageSize=0
    private var incomingNewestFirst=false
    private var loadingPaged=false
    private var sortTouched=false
    private var loadJob:Job?=null
    private var episodesJob:Job?=null
    private var requestGeneration=0
    private var series:MediaEntry?=null
    private var source:Source?=null
    private var selectedSeason=0
    private var selectedEpisode=0
    private var newestFirst=false
    private var resumeEpisodeUid:String=""
    private var unfinishedIds:Set<String> = emptySet()
    private var availableEpisodes:List<MediaEntry> = emptyList()
    // Revisit a season without another provider round-trip. The active
    // Series screen is short lived; keep this in memory only.
    private val episodeCache=mutableMapOf<String,Pair<Long,List<MediaEntry>>>()
    private lateinit var sortAction:TextView

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        database=TvDatabase(this)
        catalog=CatalogRepository(database)
        val sourceId=intent.getLongExtra("sourceId",-1L)
        source=database.source(sourceId)
        if(source==null) {
            Toast.makeText(this,"Source no longer available",Toast.LENGTH_LONG).show()
            finish(); return
        }
        series=MediaEntry(
            sourceId=sourceId,
            id=intent.getStringExtra("id").orEmpty(),
            kind=Kind.SERIES,
            categoryId=intent.getStringExtra("categoryId").orEmpty(),
            categoryName=intent.getStringExtra("categoryName").orEmpty(),
            name=intent.getStringExtra("name").orEmpty(),
            url=intent.getStringExtra("url").orEmpty(),
            artwork=intent.getStringExtra("artwork").orEmpty(),
            stalkerMeta=intent.getStringExtra("stalkerMeta").orEmpty(),
            uid=intent.getStringExtra("uid") ?: intent.getStringExtra("id").orEmpty()
        )
        if(series?.id.isNullOrBlank()) {finish();return}
        unfinishedIds=WatchHistory.list(this).filter {entry ->
            entry.sourceId==sourceId && entry.kind==Kind.SERIES.name &&
                (entry.parentId==series!!.uid || entry.parentId==series!!.id) &&
                entry.position>=5_000L &&
                (entry.duration<=0L || entry.position<entry.duration*95L/100L)
        }.map {it.id}.toSet()
        resumeEpisodeUid=intent.getStringExtra("resume_episode_uid").orEmpty()
        selectedSeason=savedInstanceState?.getInt("season") ?: 0
        selectedEpisode=savedInstanceState?.getInt("episode") ?: 0
        val screen=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(TvUi.background,android.graphics.Color.rgb(23,29,35),TvUi.background))
            setPadding(TvUi.dp(this@SeriesEpisodesActivity,27),TvUi.dp(this@SeriesEpisodesActivity,18),
                TvUi.dp(this@SeriesEpisodesActivity,27),TvUi.dp(this@SeriesEpisodesActivity,15))
        }
        screen.addView(AureaStyle.kicker(this,"AUREA TV   /   SEASONS & EPISODES"),LinearLayout.LayoutParams(-1,TvUi.dp(this,29)))
        val heading=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        headline=TvUi.text(this,series!!.name,27f,true).apply {maxLines=2}
        heading.addView(headline,LinearLayout.LayoutParams(0,TvUi.dp(this,48),1f))
        sortAction=TvUi.focusableText(this,"Oldest first  ⇅",13f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {
                sortTouched=true
                newestFirst=!newestFirst
                text=if(newestFirst)"Newest first  ⇅" else "Oldest first  ⇅"
                if(loadingPaged && displayedRows.isNotEmpty()) {
                    // Explicit user action is the ONLY time a partially loaded
                    // 1000+ row list may change order. Background paging won't.
                    selectedEpisode=displayedRows.lastIndex-selectedEpisode.coerceIn(0,displayedRows.lastIndex)
                    val reversed=displayedRows.asReversed().mapIndexed {index,row ->row.copy(slot=index)}
                    displayedRows.clear()
                    displayedRows.addAll(reversed)
                    episodesAdapter.submit(displayedRows.toList())
                    episodesAdapter.focusIndex(episodesList,selectedEpisode)
                } else renderEpisodes(focus=true)
            }
        }
        heading.addView(sortAction,LinearLayout.LayoutParams(TvUi.dp(this,150),TvUi.dp(this,40)))
        screen.addView(heading,LinearLayout.LayoutParams(-1,TvUi.dp(this,52)))
        // The title is already in the heading. Use the spare space for a small
        // synopsis/backdrop instead of repeating the series title in each row.
        val info=VodMetadata.parse(series?.stalkerMeta.orEmpty())
        val hero=FrameLayout(this).apply {
            background=AureaStyle.backdrop(this@SeriesEpisodesActivity,true,17)
            clipToOutline=true
        }
        val backdrop=info.backdrop.takeIf {it.startsWith("https://") || it.startsWith("http://")}
            ?:series?.artwork?.takeIf {it.startsWith("https://") || it.startsWith("http://")}
        if(backdrop!=null)hero.addView(ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            alpha=0.24f
            load(backdrop) {size(TvUi.dp(this@SeriesEpisodesActivity,880).coerceAtMost(1920),TvUi.dp(this@SeriesEpisodesActivity,260).coerceAtMost(720));crossfade(false)}
        },FrameLayout.LayoutParams(-1,-1))
        hero.addView(View(this).apply {
            setBackgroundColor(Color.argb(190,17,21,26))
        },FrameLayout.LayoutParams(-1,-1))
        val heroRow=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL
            setPadding(TvUi.dp(this@SeriesEpisodesActivity,20),TvUi.dp(this@SeriesEpisodesActivity,12),
                TvUi.dp(this@SeriesEpisodesActivity,17),TvUi.dp(this@SeriesEpisodesActivity,12))
        }
        val summary=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val bits=listOfNotNull(info.year.takeIf {it.isNotBlank()},
            info.rating.takeIf {it.isNotBlank() && it!="0" && it!="0.0"}?.let {"★ $it"},
            series?.categoryName?.takeIf {it.isNotBlank()})
        summary.addView(AureaStyle.kicker(this,"SEASON GUIDE"),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,29)))
        summary.addView(TvUi.text(this,bits.joinToString("   ·   "),13f).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,27)))
        summary.addView(TvUi.text(this,info.description.ifBlank {
            "Choose a season and start watching."
        },14f).apply {
            maxLines=3;setTextColor(TvUi.white)
        },LinearLayout.LayoutParams(-1,-2))
        heroRow.addView(summary,LinearLayout.LayoutParams(0,-2,1f))
        val poster=series?.artwork.orEmpty()
        if(poster.startsWith("http://") || poster.startsWith("https://")) {
            heroRow.addView(ImageView(this).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                background=AureaStyle.surface(this@SeriesEpisodesActivity,true,12)
                clipToOutline=true
                load(poster) {size(TvUi.dp(this@SeriesEpisodesActivity,180).coerceAtMost(440),TvUi.dp(this@SeriesEpisodesActivity,270).coerceAtMost(660));crossfade(false)}
            },LinearLayout.LayoutParams(TvUi.dp(this,88),TvUi.dp(this,132)).apply {
                leftMargin=TvUi.dp(this@SeriesEpisodesActivity,19)
            })
        }
        hero.addView(heroRow,FrameLayout.LayoutParams(-1,-1))
        screen.addView(hero,LinearLayout.LayoutParams(-1,TvUi.dp(this,158)).apply {
            bottomMargin=TvUi.dp(this@SeriesEpisodesActivity,11)
        })
        state=TvUi.text(this,"Loading episodes…",12f).apply {
            setTextColor(TvUi.grey);maxLines=2
        }
        screen.addView(state,LinearLayout.LayoutParams(-1,TvUi.dp(this,26)))
        val panes=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        seasonsList=TvUi.paneList(this).apply {setHasFixedSize(false)}
        episodesList=TvUi.paneList(this).apply {setHasFixedSize(false);itemAnimator=null}
        seasonsAdapter=TvListAdapter(label={season ->
            val label=SeasonDisplayNames.format(series?.name.orEmpty(),season.title,season.number)
            if(seasonsAdapter.data().indexOf(season)==selectedSeason) "●  $label" else "    $label"
        },onClick={season ->
            val previous=selectedSeason
            selectedSeason=seasonsAdapter.data().indexOf(season).coerceAtLeast(0)
            if(previous!=selectedSeason) {
                seasonsAdapter.notifyItemChanged(previous)
                seasonsAdapter.notifyItemChanged(selectedSeason)
            }
            selectedEpisode=0
            fetchEpisodes(season,false)
        },compactPlain=true)
        episodesAdapter=TvListAdapter(label={row ->
            row.item?.let { episode ->
                val name=EpisodeDisplayNames.format(series?.name.orEmpty(),episode.name,episode.subtitle)
                if(episode.uid in unfinishedIds || episode.id in unfinishedIds)
                    "↻  $name  ·  Continue" else name
            }
                ?: "Loading episode slot ${row.slot + 1}…"
        },onClick={row ->
            row.item?.let(::play) ?: Toast.makeText(this,"Episode details are loading",Toast.LENGTH_SHORT).show()
        },
            artwork={row ->row.item?.artwork.orEmpty()},
            onFocusedPosition={index,_-> selectedEpisode=index },compactPlain=true,rowArtwork=true)
        seasonsList.adapter=seasonsAdapter
        episodesList.adapter=episodesAdapter
        val left=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.backdrop(this@SeriesEpisodesActivity,false,12)
            setPadding(TvUi.dp(this@SeriesEpisodesActivity,7),0,TvUi.dp(this@SeriesEpisodesActivity,7),0)
        }
        left.addView(TvUi.text(this,"SEASONS",13f,true).apply {setTextColor(TvUi.accent)},LinearLayout.LayoutParams(-1,TvUi.dp(this,37)))
        left.addView(seasonsList,LinearLayout.LayoutParams(-1,0,1f))
        val right=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.backdrop(this@SeriesEpisodesActivity,false,12)
            setPadding(TvUi.dp(this@SeriesEpisodesActivity,7),0,TvUi.dp(this@SeriesEpisodesActivity,7),0)
        }
        right.addView(TvUi.text(this,"EPISODES",13f,true).apply {setTextColor(TvUi.accent)},LinearLayout.LayoutParams(-1,TvUi.dp(this,37)))
        right.addView(episodesList,LinearLayout.LayoutParams(-1,0,1f))
        panes.addView(left,LinearLayout.LayoutParams(TvUi.dp(this,252),-1).apply {rightMargin=TvUi.dp(this@SeriesEpisodesActivity,12)})
        panes.addView(View(this).apply {
            setBackgroundColor(Color.argb(55,40,49,58))
        },LinearLayout.LayoutParams(TvUi.dp(this,1),-1))
        panes.addView(right,LinearLayout.LayoutParams(0,-1,1f))
        screen.addView(panes,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(screen)
        series?.let {selected ->
            ParentalControls.requireUnlock(this,selected.sourceId,selected.kind,selected.categoryId) {loadSeasons()}
        }
    }

    private fun loadSeasons() {
        val currentSource=source ?: return
        val currentSeries=series ?: return
        loadJob?.cancel()
        loadJob=lifecycleScope.launch {
            try {
                if(currentSource.type==SourceType.STALKER) {
                    val seasons=catalog.stalkerSeasons(currentSource,currentSeries)
                    if(seasons.isEmpty()) {state.text="No seasons available";return@launch}
                    val orderedSeasons=seasons.sortedWith(compareBy<StalkerSeason> { season ->
                        // Several Stalker portals return a descending array or the same
                        // season.number for every row. Prefer a number from the label/id.
                        SeasonEpisodeOrder.seasonNumber(season.title,season.id,season.number)
                    }.thenBy { it.title.lowercase() })
                    seasonsAdapter.submit(orderedSeasons)
                    val i=selectedSeason.coerceIn(0,orderedSeasons.lastIndex)
                    selectedSeason=i
                    seasonsAdapter.notifyItemChanged(i)
                    fetchEpisodes(orderedSeasons[i],true)
                } else {
                    // Xtream and M3U sources may not expose season metadata separately.
                    seasonsAdapter.submit(listOf(StalkerSeason("all","All episodes",0)))
                    state.text="Loading episodes…"
                    val episodes=catalog.episodes(currentSource,currentSeries)
                    withContext(Dispatchers.IO){database.putMedia(episodes)}
                    availableEpisodes=episodes
                    loadingPaged=false
                    renderEpisodes(false)
                    state.text=if(episodes.isEmpty()) "No episodes returned by this source" else "${episodes.size} episodes"
                    if(episodes.isNotEmpty()) {
                        val matching=episodesAdapter.data().indexOfFirst {it.item?.uid==resumeEpisodeUid || it.item?.id==resumeEpisodeUid}
                        if(resumeEpisodeUid.isNotBlank() && matching>=0) {
                            selectedEpisode=matching;resumeEpisodeUid=""
                        }
                        episodesAdapter.focusIndex(episodesList,selectedEpisode)
                    }
                    else seasonsAdapter.focusFirst(seasonsList)
                }
            } catch(cancel:CancellationException){throw cancel}
            catch(ex:Exception){state.text="Unable to load series details · check source connection"}
        }
    }

    private fun fetchEpisodes(season:StalkerSeason,restore:Boolean) {
        val currentSource=source ?: return
        val currentSeries=series ?: return
        val generation=++requestGeneration
        episodesJob?.cancel()
        val cached=episodeCache[season.id]?.takeIf {System.currentTimeMillis()-it.first<180_000L}?.second
        if(cached!=null) {
            loadingPaged=false
            availableEpisodes=cached
            renderEpisodes(false)
            state.text="${SeasonDisplayNames.format(currentSeries.name,season.title,season.number)}  ·  ${cached.size} episodes"
            val resumeIndex=if(resumeEpisodeUid.isBlank())-1 else
                episodesAdapter.data().indexOfFirst {it.item?.uid==resumeEpisodeUid || it.item?.id==resumeEpisodeUid}
            if(resumeIndex>=0) {selectedEpisode=resumeIndex;resumeEpisodeUid=""}
            if(cached.isNotEmpty())episodesAdapter.focusIndex(episodesList,
                if(resumeIndex>=0)resumeIndex else if(restore)selectedEpisode else 0)
            return
        }
        availableEpisodes=emptyList()
        displayedRows.clear()
        receivedEpisodeIds.clear()
        announcedTotal=0
        announcedPageSize=0
        loadingPaged=true
        episodesAdapter.submit(emptyList())
        state.text="Loading ${SeasonDisplayNames.format(currentSeries.name,season.title,season.number)}…"
        episodesJob=lifecycleScope.launch {
            try {
                var firstVisible=false
                val episodes=catalog.stalkerEpisodePages(currentSource,currentSeries,season) { page ->
                    withContext(Dispatchers.Main) {
                        if(generation!=requestGeneration || isFinishing)return@withContext
                        if(page.entries.isEmpty())return@withContext
                        if(page.pageNumber==1 && displayedRows.isEmpty()) {
                            val total=page.totalItems
                            // Exact-length virtual rows are safe only when the
                            // portal declares a plausible number and a page size.
                            announcedTotal=total.takeIf {it in (page.entries.size+1)..10000} ?: 0
                            announcedPageSize=page.pageSize.takeIf {it>0} ?: page.entries.size
                            incomingNewestFirst=EpisodePagePositions.isDescending(page.entries.map { entry ->
                                SeasonEpisodeOrder.episodeNumber(entry.name,entry.subtitle,entry.stalkerMeta,entry.id)
                            })
                            // The proven pre-native flow displayed newest-first
                            // while older pages loaded. Preserve that UX for
                            // providers whose first page is the newest block.
                            if(announcedTotal>0 && !sortTouched) {
                                newestFirst=incomingNewestFirst
                                sortAction.text=if(newestFirst)"Newest first  ⇅" else "Oldest first  ⇅"
                            }
                            if(announcedTotal>0) {
                                displayedRows.addAll((0 until announcedTotal).map {EpisodeRow(null,it)})
                                episodesAdapter.submit(displayedRows.toList()) // Once per season, not once per page.
                            }
                        }
                        val incoming=if(page.pageNumber==1 && announcedTotal==0 &&
                            page.totalItems>0 && page.totalItems<=page.entries.size) {
                            page.entries.sortedWith(compareBy<MediaEntry> {entry ->
                                SeasonEpisodeOrder.episodeNumber(entry.name,entry.subtitle,entry.stalkerMeta,entry.id)
                            }.thenBy {it.name.lowercase()}).let {if(newestFirst)it.reversed() else it}
                        } else page.entries
                        var firstReady=-1
                        for((offset,entry) in incoming.withIndex()) {
                            if(entry.id in receivedEpisodeIds)continue
                            val slot=if(announcedTotal>0) EpisodePagePositions.index(
                                announcedTotal,page.pageNumber,announcedPageSize,offset,
                                incomingNewestFirst,newestFirst
                            ) else displayedRows.size
                            if(announcedTotal>0 && slot !in 0 until announcedTotal)continue
                            receivedEpisodeIds.add(entry.id)
                            val row=EpisodeRow(entry,slot)
                            if(announcedTotal>0) {
                                displayedRows[slot]=row
                                episodesAdapter.replaceAt(slot,row)
                            } else {
                                displayedRows.add(row)
                                episodesAdapter.append(listOf(row))
                            }
                            if(firstReady<0)firstReady=slot
                        }
                        val loaded=receivedEpisodeIds.size
                        state.text=if(announcedTotal>0)
                            "$loaded of $announcedTotal episodes ready · remaining episodes loading…"
                        else "$loaded episodes ready · more loading…"
                        // Focus only once. Background pages never move or
                        // reset the user's selected row or scroll position.
                        if(!firstVisible && firstReady>=0) {
                            firstVisible=true
                            val target=if(restore && selectedEpisode in displayedRows.indices) selectedEpisode else firstReady
                            episodesAdapter.focusIndex(episodesList,target)
                        }
                        if(resumeEpisodeUid.isNotBlank()) {
                            val matched=displayedRows.indexOfFirst {it.item?.uid==resumeEpisodeUid || it.item?.id==resumeEpisodeUid}
                            if(matched>=0) {
                                selectedEpisode=matched
                                episodesAdapter.focusIndex(episodesList,matched)
                                state.text="Continue selected · press OK to resume"
                                resumeEpisodeUid=""
                            }
                        }
                    }
                }
                if(generation!=requestGeneration || isFinishing)return@launch
                withContext(Dispatchers.IO){database.putMedia(episodes)}
                availableEpisodes=episodes
                if(episodes.isNotEmpty())episodeCache[season.id]=System.currentTimeMillis() to episodes
                loadingPaged=false
                // No submit(), sort, or focusIndex() here: the list must never
                // shuffle when the last network page completes.
                state.text=when {
                    episodes.isEmpty()->"No episodes found"
                    announcedTotal>0 && receivedEpisodeIds.size<announcedTotal ->
                        "${receivedEpisodeIds.size} of $announcedTotal episodes available from provider"
                    else -> "${SeasonDisplayNames.format(currentSeries.name,season.title,season.number)}  ·  ${episodes.size} episodes"
                }
                if(episodes.isEmpty())seasonsAdapter.focusIndex(seasonsList,selectedSeason)
            } catch(cancel:CancellationException){throw cancel}
            catch(ex:Exception){if(generation==requestGeneration) {
                loadingPaged=false
                state.text="Episode loading failed · retry or check the source"
            }}
        }
    }

    /** Only for a complete cached list, a non-Stalker source, or a manual sort.
     * Partial Stalker pages are placed at immutable slots by fetchEpisodes().
     */
    private fun renderEpisodes(focus:Boolean) {
        val previous=episodesAdapter.data().getOrNull(selectedEpisode)?.item?.uid
        val ordered=availableEpisodes.sortedWith(compareBy<MediaEntry> { entry ->
            SeasonEpisodeOrder.episodeNumber(entry.name,entry.subtitle,entry.stalkerMeta,entry.id)
        }.thenBy {it.name.lowercase()}).let { if(newestFirst)it.reversed() else it }
        displayedRows.clear()
        displayedRows.addAll(ordered.mapIndexed { index,entry ->EpisodeRow(entry,index) })
        episodesAdapter.submit(displayedRows.toList())
        if(focus && displayedRows.isNotEmpty()) {
            selectedEpisode=displayedRows.indexOfFirst {it.item?.uid==previous}.takeIf {it>=0} ?: 0
            episodesAdapter.focusIndex(episodesList,selectedEpisode)
        }
    }
    override fun onKeyDown(keyCode:Int,event:KeyEvent?):Boolean {
        if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT && episodesList.hasFocus()) {
            seasonsAdapter.focusIndex(seasonsList,selectedSeason);return true
        }
        if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT && seasonsList.hasFocus()) {
            episodesAdapter.focusIndex(episodesList,selectedEpisode);return true
        }
        if(keyCode==KeyEvent.KEYCODE_BACK && episodesList.hasFocus()) {
            seasonsAdapter.focusIndex(seasonsList,selectedSeason);return true
        }
        return super.onKeyDown(keyCode,event)
    }
    private fun play(item:MediaEntry) {
        val s=source ?: return
        startActivity(Intent(this,PlayerActivity::class.java)
            .putExtra("sourceId",s.id).putExtra("id",item.id).putExtra("uid",item.uid).putExtra("extension",item.extension).putExtra("kind",item.kind.name)
            .putExtra("categoryId",series?.categoryId ?: item.categoryId).putExtra("name",item.name)
            .putExtra("parentId",item.parentId)
            .putExtra("stalkerMeta",item.stalkerMeta))
    }
    override fun onSaveInstanceState(outState:Bundle){
        outState.putInt("season",selectedSeason)
        outState.putInt("episode",selectedEpisode)
        super.onSaveInstanceState(outState)
    }
    override fun onDestroy(){requestGeneration++;episodesJob?.cancel();loadJob?.cancel();super.onDestroy()}
}
