package com.techgorb.iptv.nativeapp.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.os.Bundle
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Handler
import android.os.Looper
import android.widget.SeekBar
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.content.res.ColorStateList
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.ui.AspectRatioFrameLayout
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale

@OptIn(UnstableApi::class)
class PlayerActivity: AppCompatActivity() {
    private lateinit var db: TvDatabase
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private var externalSubtitleOverlay: DownloadedSubtitleOverlay? = null
    private var externalSubtitleFile: java.io.File? = null
    private var externalSubtitleGeneration = 0
    private var playerActivityResumed = false
    private lateinit var title: TextView
    private lateinit var playerLabel:TextView
    private lateinit var metadataRow:LinearLayout
    private lateinit var hudContainer: LinearLayout
    private lateinit var picker: RecyclerView
    private lateinit var channelBrowser: LinearLayout
    private lateinit var guideItems: LinearLayout
    private lateinit var guideHeading: TextView
    private lateinit var guideSummary: LinearLayout
    private lateinit var guideSummaryClock: TextView
    private lateinit var guideSummaryChannel: TextView
    private lateinit var guideSummaryNow: TextView
    private lateinit var guideSummaryTime: TextView
    private lateinit var programLabel: TextView
    private lateinit var channelListButton: TextView
    private lateinit var epgRepository: EpgRepository
    private var playingProgramme=""
    private var playingProgrammeKey=""
    private var programmeRevision=0
    private var programmeJob:Job?=null
    private var guideJob:Job?=null
    private var resolveJob:Job?=null
    private var guideRevision=0
    private var guideFocusedChannel:MediaEntry?=null
    private lateinit var controls: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var timeText: TextView
    private lateinit var toggleButton: TextView
    private lateinit var previousButton: TextView
    private lateinit var nextButton: TextView
    private lateinit var moreButton: TextView
    private lateinit var favoriteButton: TextView
    private var favoriteIdentity=""
    private var favoriteSelected=false
    private var settingsDrawer:LinearLayout?=null
    private val handler=Handler(Looper.getMainLooper())
    private val progressUpdater=object:Runnable {
        override fun run() {
            if(!::controls.isInitialized || controls.visibility!=View.VISIBLE)return
            refreshPlaybackControls()
            handler.postDelayed(this,1000L)
        }
    }
    // Auto-hide even when a remote-control button retains focus; otherwise
    // the overlay could remain on screen permanently while watching.
    private var selectionDialogCount=0
    private val hideControls=Runnable {
        if(::controls.isInitialized && settingsDrawer==null && selectionDialogCount==0 && !seekBar.isPressed)hideControlBar()
    }
    private val hideHud=Runnable {
        if(::hudContainer.isInitialized && controls.visibility!=View.VISIBLE)hudContainer.visibility=View.GONE
    }
    private lateinit var pickerAdapter: TvListAdapter<MediaEntry>
    private var source: Source?=null
    private var channels: List<MediaEntry> = emptyList()
    private var playingIndex = -1
    private var pendingResumeMs=0L
    private var previousLive:MediaEntry?=null
    private var resumePromptResolved=false
    private var autoNextJob: Job? = null
    private var sleepTimerEndsAt=0L
    private val sleepTimerExpired=Runnable {
        if(::player.isInitialized) {
            persistWatchProgress()
            player.playWhenReady=false
            player.stop()
            showHud("Sleep timer finished · playback stopped",true)
            if(::controls.isInitialized)showControlBar()
        }
        sleepTimerEndsAt=0L
    }
    private val numericBuffer=StringBuilder()
    private val tuneDigits=Runnable { applyChannelNumber() }
    private val updateLiveProgramme=object:Runnable {
        override fun run() {
            val live=channels.getOrNull(playingIndex)?.takeIf {it.kind==Kind.LIVE}
            if(live!=null && !isFinishing) {
                refreshCurrentProgramme(live)
                handler.postDelayed(this,60_000L)
            }
        }
    }
    private var requestGeneration = 0
    private var recoveryAttempts = 0
    private var liveCandidates:List<String> = emptyList()
    private var liveCandidateIndex=0
    private var videoFrameRendered=false
    private var frameCheckGeneration=0
    private fun tryNextLiveFormat():Boolean {
        if(channels.getOrNull(playingIndex)?.kind!=Kind.LIVE ||
            liveCandidateIndex+1>=liveCandidates.size)return false
        liveCandidateIndex++
        showHud("Trying alternate Live TV format…",true)
        player.setMediaItem(com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.mediaItem(
            player,liveCandidates[liveCandidateIndex],source?.server.orEmpty()))
        player.prepare()
        player.playWhenReady=true
        scheduleVideoFrameCheck()
        return true
    }
    private fun scheduleVideoFrameCheck() {
        val check=++frameCheckGeneration
        val revision=requestGeneration
        handler.postDelayed({
            if(check!=frameCheckGeneration || revision!=requestGeneration ||
                videoFrameRendered || isFinishing || !::player.isInitialized)return@postDelayed
            if(!tryNextLiveFormat())showHud("No video frame received · try another channel or stream format",true)
        },12_000L)
    }
    private val recoveryTasks=mutableListOf<Runnable>()
    private var resumeAfterStop=false
    private val watchCheckpoint=object:Runnable {
        override fun run() {
            if(::player.isInitialized && player.isPlaying)persistWatchProgress()
            handler.postDelayed(this,30_000L)
        }
    }
    private var stalker: StalkerProvider?=null
    private val subtitlePicker=registerForActivityResult(ActivityResultContracts.OpenDocument()) {uri:Uri? ->
        if(uri!=null) {
            runCatching {contentResolver.takePersistableUriPermission(uri,IntentFlags.READ)}
            attachSubtitle(uri)
        }
    }
    private object IntentFlags { const val READ=android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION }

    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        db=TvDatabase(this)
        epgRepository=EpgRepository(db)
        source=db.source(intent.getLongExtra("sourceId",-1))
        val parent=FrameLayout(this).apply {setBackgroundColor(TvUi.background)}
        // Media3 handles decoding and buffering; our small native overlay owns TV controls.
        view=PlayerView(this).apply {
            useController=false
            resizeMode=when(TvPreferences.pictureMode(this@PlayerActivity)) {
                1->AspectRatioFrameLayout.RESIZE_MODE_FILL
                2->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else->AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            keepScreenOn=false // enabled only while video actually plays
            isFocusable=true
            isFocusableInTouchMode=true
            contentDescription="Video. Press OK to open player controls."
            SubtitleAppearanceSettings.applyTo(subtitleView, SubtitleAppearanceSettings.load(this@PlayerActivity))
        }
        parent.addView(view,FrameLayout.LayoutParams(-1,-1))
        hudContainer=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@PlayerActivity,25),TvUi.dp(this@PlayerActivity,11),TvUi.dp(this@PlayerActivity,20),0)
            setBackgroundColor(android.graphics.Color.argb(210,17,21,26))
        }
        title=TvUi.text(this,"Starting playback…",16f,true)
        hudContainer.addView(title)
        parent.addView(hudContainer,FrameLayout.LayoutParams(-1,TvUi.dp(this,46),Gravity.TOP))
        // Native dual-pane guide: keep the video running on the right.
        // Never mount a second ExoPlayer just to show channel information.
        channelBrowser=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            visibility=View.GONE
            isFocusable=false
            // Lightweight translucency: video continues behind and beside the guide.
            background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.argb(233,11,13,16),Color.argb(192,17,21,26)))
        }
        picker=TvUi.paneList(this).apply {
            isFocusable=true
            isFocusableInTouchMode=false
        }
        pickerAdapter=TvListAdapter<MediaEntry>(
            label={it.name},
            onClick={item ->
                load(item)
                // Keep the channel browser visible for quick switching.
                showScheduleFor(item)
            },
            artwork={it.artwork},
            numbered={true},
            compactPlain=true,
            onFocusedPosition={index,_-> channels.getOrNull(index)?.let(::showScheduleFor)},
            onHorizontalDpad={_,_,direction ->
                if(direction>0) {
                    focusGuide();true
                } else false
            }
        )
        picker.adapter=pickerAdapter
        val channelColumn=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@PlayerActivity,11),TvUi.dp(this@PlayerActivity,18),
                TvUi.dp(this@PlayerActivity,7),TvUi.dp(this@PlayerActivity,12))
        }
        channelColumn.addView(TvUi.text(this,"LIVE CHANNELS",14f,true).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,38)))
        channelColumn.addView(picker,LinearLayout.LayoutParams(-1,0,1f))
        channelBrowser.addView(channelColumn,LinearLayout.LayoutParams(0,-1,0.48f))
        val scheduleColumn=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@PlayerActivity,10),TvUi.dp(this@PlayerActivity,18),
                TvUi.dp(this@PlayerActivity,12),TvUi.dp(this@PlayerActivity,12))
        }
        guideHeading=TvUi.text(this,"PROGRAMME GUIDE",15f,true).apply {
            maxLines=2
            ellipsize=android.text.TextUtils.TruncateAt.END
            setTextColor(TvUi.accent)
        }
        scheduleColumn.addView(guideHeading,LinearLayout.LayoutParams(-1,TvUi.dp(this,46)))
        guideItems=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val guideScroll=android.widget.ScrollView(this).apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=false
            overScrollMode=View.OVER_SCROLL_NEVER
            addView(guideItems)
        }
        scheduleColumn.addView(guideScroll,LinearLayout.LayoutParams(-1,0,1f))
        val fullGuide=TvUi.focusableText(this,"Full programme guide  ›",12f).apply {
            tag="fullGuide"
            setOnClickListener {openFullGuide()}
        }
        scheduleColumn.addView(fullGuide,LinearLayout.LayoutParams(-1,TvUi.dp(this,43)))
        channelBrowser.addView(scheduleColumn,LinearLayout.LayoutParams(0,-1,0.52f))
        val screenWidthDp=(resources.displayMetrics.widthPixels/resources.displayMetrics.density).toInt()
        val drawerWidth=TvUi.dp(this,minOf(735,(screenWidthDp*0.63f).toInt()))
        parent.addView(channelBrowser,FrameLayout.LayoutParams(drawerWidth,-1,Gravity.START))
        // Familiar IPTV information hierarchy with an original AUREA treatment:
        // channel + now-playing details sit on the uncovered video area.
        guideSummary=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            visibility=View.GONE
            setPadding(TvUi.dp(this@PlayerActivity,14),TvUi.dp(this@PlayerActivity,15),
                TvUi.dp(this@PlayerActivity,13),TvUi.dp(this@PlayerActivity,15))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(190,11,13,16),Color.argb(0,11,13,16)))
            isFocusable=false
        }
        guideSummaryClock=TvUi.text(this,"",12f).apply {
            setTextColor(TvUi.grey)
            gravity=Gravity.END or Gravity.CENTER_VERTICAL
        }
        guideSummaryChannel=TvUi.text(this,"",16f,true).apply {maxLines=2}
        guideSummaryNow=TvUi.text(this,"No information",15f,true).apply {
            maxLines=2;setTextColor(TvUi.white)
        }
        guideSummaryTime=TvUi.text(this,"",12f).apply {setTextColor(TvUi.grey)}
        guideSummary.addView(guideSummaryClock,LinearLayout.LayoutParams(-1,TvUi.dp(this,22)))
        guideSummary.addView(guideSummaryChannel,LinearLayout.LayoutParams(-1,TvUi.dp(this,32)))
        guideSummary.addView(guideSummaryNow,LinearLayout.LayoutParams(-1,TvUi.dp(this,46)))
        guideSummary.addView(guideSummaryTime,LinearLayout.LayoutParams(-1,TvUi.dp(this,28)))
        val infoWidth=TvUi.dp(this,minOf(420,(screenWidthDp*0.36f).toInt()))
        parent.addView(guideSummary,FrameLayout.LayoutParams(infoWidth,-2,Gravity.TOP or Gravity.END))
        installPlayerControls(parent)
        setContentView(parent)
        player=com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.create(this,source?.id ?: -1L,allowInsecureHttp=source?.allowInsecureHttp==true)
        val audio=TvPreferences.audioLanguage(this).ifBlank {null}
        val captions=TvPreferences.subtitleLanguage(this).ifBlank {null}
        player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(audio).setPreferredTextLanguage(captions).build()
        setSleepTimer(TvPreferences.sleepMinutes(this),notify=false)
        handler.postDelayed(watchCheckpoint,30_000L)
        view.player=player
        player.addListener(object: Player.Listener {
            override fun onPlayerError(error:PlaybackException) {
                PlaybackDiagnostics.record(this@PlayerActivity, "TV_PLAYER_ERROR",
                    source?.type?.name.orEmpty(), "LIVE", runCatching { player.currentPosition.coerceAtLeast(0L) }.getOrDefault(0L),
                    runCatching { player.bufferedPosition.coerceAtLeast(0L) }.getOrDefault(0L),
                    error = error, note = PlaybackDiagnostics.codecDetails(error))
                // Xtream often serves Live as TS on one endpoint and HLS on
                // another. Switch exactly once before retrying the same URL.
                if(tryNextLiveFormat())return
                val revision=requestGeneration
                val active=channels.getOrNull(playingIndex)?.uid
                if(recoveryAttempts<2 && !isFinishing) {
                    val attempt=++recoveryAttempts
                    showHud("Reconnecting · attempt $attempt/2",true)
                    val task=Runnable {
                        if(!isFinishing && revision==requestGeneration &&
                            channels.getOrNull(playingIndex)?.uid==active && ::player.isInitialized) {
                            val selected=channels.getOrNull(playingIndex) ?: return@Runnable
                            lifecycleScope.launch {
                                try {
                                    val src=withContext(Dispatchers.IO){db.source(selected.sourceId)} ?: return@launch
                                    val resolvedEntry = withContext(Dispatchers.IO) {
                                        db.mediaById(src.id, selected.kind, selected.uid) ?: selected
                                    }
                                    val url=withContext(Dispatchers.IO) {
                                        com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(
                                            this@PlayerActivity, src, resolvedEntry, forceProviderRefresh = true
                                        )
                                    }
                                    if(revision!=requestGeneration || url.isBlank())return@launch
                                    val effective=if(selected.kind==Kind.LIVE && liveCandidates.isNotEmpty())
                                        liveCandidates[liveCandidateIndex] else url
                                    val refreshed=com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.mediaItem(
                                        player,effective,src.server)
                                    if(selected.kind!=Kind.LIVE && player.currentPosition>5_000L)
                                        pendingResumeMs=player.currentPosition
                                    player.setMediaItem(refreshed)
                                    player.prepare()
                                    player.playWhenReady=true
                                } catch(cancel:kotlinx.coroutines.CancellationException) {throw cancel}
                                catch(_:Exception) {showHud("Reconnection unavailable",true)}
                            }
                        }
                    }
                    recoveryTasks.add(task)
                    handler.postDelayed(task,attempt*1500L)
                } else showHud("Playback unavailable · try another stream",true)
                refreshPlaybackControls()
            }
            override fun onRenderedFirstFrame() {
                recoveryAttempts=0
                videoFrameRendered=true
                ++frameCheckGeneration
                // Never interrupt the actual picture with a fresh control overlay.
                refreshPlaybackControls()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                updateScreenOnForPlayback()
            }
            override fun onPlaybackStateChanged(state:Int) {
                updateScreenOnForPlayback()
                when(state) {
                    Player.STATE_BUFFERING -> showHud("Buffering · ${channels.getOrNull(playingIndex)?.name.orEmpty()}",true)
                    Player.STATE_ENDED -> maybeAutoPlayNextEpisode()
                    Player.STATE_IDLE -> Unit
                    Player.STATE_READY -> {
                        if(pendingResumeMs>0L && player.isCurrentMediaItemSeekable) {
                            val duration=player.duration
                            // HLS/VOD manifests may not report a duration immediately.
                            // Use a saved offset when seekable and avoid seeking past end.
                            val resumeTo=if(duration>0L && duration!=C.TIME_UNSET)
                                pendingResumeMs.coerceAtMost((duration-10_000L).coerceAtLeast(0L))
                            else pendingResumeMs
                            if(resumeTo>0L)player.seekTo(resumeTo)
                            pendingResumeMs=0L
                        }
                        if(channels.getOrNull(playingIndex)?.kind!=Kind.LIVE || videoFrameRendered)
                            showHud(channels.getOrNull(playingIndex)?.name ?: "Playing")
                    }
                }
                refreshPlaybackControls()
            }
            override fun onIsPlayingChanged(isPlaying:Boolean) {
                updateScreenOnForPlayback()
                refreshPlaybackControls()
            }
        })
        val kind=runCatching{Kind.valueOf(intent.getStringExtra("kind")?:"LIVE")}.getOrDefault(Kind.LIVE)
        val cat=intent.getStringExtra("categoryId")
        val sourceId=intent.getLongExtra("sourceId",-1)
        // Always start the selected stream immediately. Populate the entire
        // LIVE category off the UI thread afterwards; loading just the first
        // 500 channels previously broke Up/Down and the picker on big playlists.
        val selected=MediaEntry(sourceId,intent.getStringExtra("id")?:"",kind,cat?:"","",
            intent.getStringExtra("name")?:"",intent.getStringExtra("url")?:"",
            extension=intent.getStringExtra("extension").orEmpty(),
            parentId=intent.getStringExtra("parentId")?:"",
            stalkerMeta=intent.getStringExtra("stalkerMeta")?:"",
            uid=intent.getStringExtra("uid") ?: intent.getStringExtra("id").orEmpty())
        channels=listOf(selected)
        playingIndex=0
        pickerAdapter.submit(channels)
        load(selected)
        if(kind==Kind.LIVE) {
            lifecycleScope.launch {
                val fetched=withContext(Dispatchers.IO) {
                    val rows=ArrayList<MediaEntry>()
                    var offset=0
                    // 25,000 is a hard memory guard, not a provider total.
                    while(offset<25_000) {
                        val batch=db.media(sourceId,Kind.LIVE,cat?.takeUnless {it=="*"},
                            limit=500,offset=offset)
                        if(batch.isEmpty())break
                        rows.addAll(batch)
                        offset+=batch.size
                        if(batch.size<500)break
                    }
                    rows
                }
                val selectedId=channels.getOrNull(playingIndex)?.id ?: selected.id
                if(fetched.isNotEmpty()) {
                    val browserOpen=channelBrowser.visibility==View.VISIBLE
                    val selectedSourceId=channels.getOrNull(playingIndex)?.sourceId ?: selected.sourceId
                    channels=fetched
                    playingIndex=fetched.indexOfFirst {
                        it.id==selectedId && it.sourceId==selectedSourceId
                    }.coerceAtLeast(0)
                    pickerAdapter.submit(channels)
                    if(browserOpen) {
                        guideFocusedChannel=null
                        channels.getOrNull(playingIndex)?.let(::showScheduleFor)
                        pickerAdapter.focusIndex(picker,playingIndex)
                    }
                }
            }
        }
        // Controls must be discoverable even before a stream starts buffering.
        showControlBar()
    }
    /** Compact, Compact TV player controls: one thin timeline and a
     * single transparent icon row, not card-style buttons. All actions remain
     * reachable by a D-pad, with a small focus pill shown only while focused.
     */
    private fun installPlayerControls(parent:FrameLayout) {
        val ctx=this
        fun dp(value:Int)=TvUi.dp(ctx,value)
        controls=LinearLayout(ctx).apply {
            orientation=LinearLayout.VERTICAL
            // Only the bottom edge darkens. Do not dim the whole player.
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT,Color.argb(125,11,13,16),Color.argb(202,11,13,16)))
            setPadding(dp(28),dp(2),dp(28),dp(5))
            visibility=View.GONE
            isFocusable=false
        }
        // Compact metadata row; never draw separate boxes around labels.
        metadataRow=LinearLayout(ctx).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        playerLabel=TvUi.text(ctx,"Now playing",13.5f,true).apply {
            setTextColor(Color.WHITE)
            maxLines=1
            ellipsize=android.text.TextUtils.TruncateAt.END
        }
        val metaLabels=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL}
        metaLabels.addView(playerLabel,LinearLayout.LayoutParams(-1,dp(19)))
        programLabel=TvUi.text(ctx,"",11.5f).apply {
            setTextColor(Color.argb(221,241,242,243))
            maxLines=1
            ellipsize=android.text.TextUtils.TruncateAt.END
            visibility=View.GONE
        }
        metaLabels.addView(programLabel,LinearLayout.LayoutParams(-1,dp(15)))
        metadataRow.addView(metaLabels,LinearLayout.LayoutParams(0,-1,1f))
        timeText=TvUi.text(ctx,"",12f).apply {
            gravity=Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(Color.argb(230,241,242,243))
        }
        metadataRow.addView(timeText,LinearLayout.LayoutParams(dp(174),dp(20)))
        controls.addView(metadataRow,LinearLayout.LayoutParams(-1,dp(20)))

        seekBar=SeekBar(ctx).apply {
            max=1000
            isFocusable=true
            contentDescription="Playback timeline; left and right skip ten seconds"
            progressTintList=ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList=ColorStateList.valueOf(Color.argb(130,160,168,176))
            thumbTintList=ColorStateList.valueOf(Color.WHITE)
            setPadding(0,0,0,0)
            setOnKeyListener { _,code,event ->
                if(event.action==KeyEvent.ACTION_DOWN &&
                    (code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    seekRamp(if(code==KeyEvent.KEYCODE_DPAD_RIGHT)1 else -1)
                    scheduleHideControls();true
                } else false
            }
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar?,value:Int,fromUser:Boolean) {
                    if(fromUser && ::player.isInitialized && player.duration>0L && player.duration!=C.TIME_UNSET)
                        timeText.text="${formatMs(player.duration*value/1000L)} / ${formatMs(player.duration)}"
                }
                override fun onStartTrackingTouch(bar:SeekBar?) {handler.removeCallbacks(hideControls)}
                override fun onStopTrackingTouch(bar:SeekBar?) {
                    if(::player.isInitialized && player.isCurrentMediaItemSeekable) {
                        val duration=player.duration
                        if(duration>0 && duration!=C.TIME_UNSET)
                            player.seekTo(duration*(bar?.progress ?: 0)/1000L)
                    }
                    scheduleHideControls()
                }
            })
        }
        // SeekBar has 16 dp of vertical touch space, while its tinted track is thin.
        controls.addView(seekBar,LinearLayout.LayoutParams(-1,dp(17)))

        val actions=LinearLayout(ctx).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        fun focusedPill():StateListDrawable {
            val normal=GradientDrawable().apply {setColor(Color.TRANSPARENT);cornerRadius=dp(22).toFloat()}
            val selected=GradientDrawable().apply {
                setColor(MobileUi.ACCENT);cornerRadius=dp(22).toFloat()
            }
            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused),selected)
                addState(intArrayOf(),normal)
            }
        }
        fun add(glyph:String,description:String,action:()->Unit,width:Int=43):TextView {
            val btn=TextView(ctx).apply {
                text=glyph
                textSize=if(glyph=="CC" || glyph=="1×")14f else 19f
                setTextColor(Color.WHITE)
                gravity=Gravity.CENTER
                background=focusedPill()
                isFocusable=true
                isFocusableInTouchMode=false
                contentDescription=description
                setOnFocusChangeListener { view,hasFocus ->
                    (view as TextView).setTextColor(if(hasFocus)Color.rgb(16,22,27) else Color.WHITE)
                }
                setOnClickListener {action();scheduleHideControls()}
            }
            actions.addView(btn,LinearLayout.LayoutParams(dp(width),dp(39)).apply {
                marginEnd=dp(4)
            })
            return btn
        }
        previousButton=add("↶10","Back ten seconds or previous live channel",{jumpBy(-1)})
        toggleButton=add("▶","Play or pause",{togglePlayback()},49)
        nextButton=add("10↷","Forward ten seconds or next live channel",{jumpBy(1)})
        channelListButton=add("☷","Channels and programme schedule",{openChannelBrowser()},46)
        actions.addView(View(ctx),LinearLayout.LayoutParams(0,dp(1),1f))
        add("♫","Audio track",{showTracks(C.TRACK_TYPE_AUDIO)})
        add("CC","Subtitles",{showSubtitleMenu()})
        add("⛶","Picture size",{showAspectOptions()})
        add("1×","Playback speed",{showPlaybackSpeed()})
        favoriteButton=add("♡","Add or remove favorite",{
            channels.getOrNull(playingIndex)?.let {item ->
                val added=db.toggleFavorite(item)
                favoriteSelected=added
                favoriteButton.text=if(added)"♥" else "♡"
                favoriteButton.contentDescription=if(added)"Remove favorite" else "Add favorite"
                Toast.makeText(this,if(added)"Added to favorites" else "Removed from favorites",Toast.LENGTH_SHORT).show()
            }
        })
        moreButton=add("⋯","More player options",{showPlayerSettings()})
        controls.addView(actions,LinearLayout.LayoutParams(-1,dp(42)))
        // Normal player controls stay exactly 87dp; Live adds one 15dp metadata line.
        parent.addView(controls,FrameLayout.LayoutParams(-1,dp(87),Gravity.BOTTOM))
    }
    /** Only the current programme name is shown beneath the live channel name.
     *  Read from the same EPG repository used by the full guide, off the UI thread.
     */
    private fun refreshCurrentProgramme(channel:MediaEntry) {
        val revision=++programmeRevision
        val key="${channel.sourceId}:${channel.uid}"
        if(playingProgrammeKey!=key) {
            playingProgrammeKey=key
            playingProgramme=""
        }
        programmeJob?.cancel()
        programmeJob=lifecycleScope.launch {
            val src=db.source(channel.sourceId) ?: return@launch
            val schedule=runCatching {epgRepository.schedule(src,channel)}.getOrDefault(emptyList())
            if(revision!=programmeRevision || isFinishing)return@launch
            val now=System.currentTimeMillis()
            playingProgramme=schedule.firstOrNull {it.startMs<=now && it.endMs>now}
                ?.title.orEmpty()
            if(::programLabel.isInitialized)refreshPlaybackControls()
        }
    }
    private fun openChannelBrowser() {
        if(channels.getOrNull(playingIndex)?.kind!=Kind.LIVE)return
        if(settingsDrawer!=null)closeSettingsDrawer()
        controls.visibility=View.GONE
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControls)
        handler.removeCallbacks(hideHud)
        hudContainer.visibility=View.GONE
        channelBrowser.visibility=View.VISIBLE
        guideSummary.visibility=View.VISIBLE
        guideSummaryClock.text=SimpleDateFormat("h:mm a",Locale.getDefault()).format(Date())
        val current=channels.getOrNull(playingIndex)
        current?.let(::showScheduleFor)
        pickerAdapter.focusIndex(picker,playingIndex.coerceAtLeast(0))
    }
    private fun closeChannelBrowser(restoreFocus:Boolean=true) {
        if(!::channelBrowser.isInitialized || channelBrowser.visibility!=View.VISIBLE)return
        channelBrowser.visibility=View.GONE
        guideSummary.visibility=View.GONE
        guideJob?.cancel()
        guideRevision++
        guideFocusedChannel=null  // Refresh the correct channel the next time the overlay opens.
        if(restoreFocus)view.requestFocus()
    }
    private fun focusGuide() {
        val first=guideItems.getChildAt(0)
        if(first==null || !first.requestFocus()) {
            // A full guide is always available even when this channel has no EPG.
            channelBrowser.findViewWithTag<View>("fullGuide")?.requestFocus()
        }
    }
    private fun openFullGuide() {
        val item=guideFocusedChannel ?: channels.getOrNull(playingIndex) ?:return
        startActivity(android.content.Intent(this,EpgGuideActivity::class.java)
            .putExtra("sourceId",item.sourceId)
            .putExtra("categoryId",item.categoryId.ifBlank {"*"})
            .putExtra("channelId",item.id)
            .putExtra("channelOffset",(channels.indexOfFirst {
                it.sourceId==item.sourceId && it.uid==item.uid
            }.coerceAtLeast(0)/8)*8))
    }
    private fun showScheduleFor(channel:MediaEntry) {
        if(channel.kind!=Kind.LIVE || channelBrowser.visibility!=View.VISIBLE)return
        val previous=guideFocusedChannel
        if(previous?.sourceId==channel.sourceId && previous.uid==channel.uid && guideItems.childCount>0)return
        guideFocusedChannel=channel
        guideHeading.text=channel.name
        guideSummaryChannel.text=channel.name
        guideSummaryNow.text="Loading programme information…"
        guideSummaryTime.text=""
        guideJob?.cancel()
        val revision=++guideRevision
        // Reuse the simple placeholder grid when flipping quickly between channels.
        // Avoid inflating fourteen new views on every D-pad focus change.
        if(guideItems.childCount!=14 || guideItems.getChildAt(0)?.tag!="emptyGuide") {
            guideItems.removeAllViews()
            renderMissingGuideHours()
        }
        guideJob=lifecycleScope.launch {
            val src=db.source(channel.sourceId) ?: run {
                if(revision==guideRevision) {
                    guideSummaryNow.text="No information"
                    guideSummaryTime.text="No programme guide from this source"
                }
                return@launch
            }
            val programmes=runCatching {epgRepository.schedule(src,channel)}.getOrDefault(emptyList())
            if(revision!=guideRevision || channelBrowser.visibility!=View.VISIBLE || isFinishing)return@launch
            val current=System.currentTimeMillis()
            val upcoming=programmes.filter {it.endMs>current}.sortedBy {it.startMs}.take(16)
            val now=upcoming.firstOrNull {it.startMs<=current && it.endMs>current}
            guideSummaryNow.text=now?.title?.ifBlank {"No information"} ?: "No information"
            guideSummaryTime.text=now?.let {
                val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
                "${formatter.format(Date(it.startMs))} – ${formatter.format(Date(it.endMs))}"
            } ?: "Programme information unavailable"
            // Do not replace the placeholder list with a blank pane when the EPG is absent.
            if(upcoming.isEmpty())return@launch
            val restoreGuideFocus=guideItems.hasFocus()
            guideItems.removeAllViews()
            val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
            upcoming.forEach {programme ->
                val isNow=programme.startMs<=current && programme.endMs>current
                val clock=formatter.format(Date(programme.startMs))
                addGuideTimeRow(clock,programme.title.ifBlank {"No information"},isNow) {
                    android.app.AlertDialog.Builder(this@PlayerActivity)
                        .setTitle(programme.title.ifBlank {"No information"})
                        .setMessage(programme.description.ifBlank {"No description available"})
                        .setPositiveButton("Close",null).show()
                }
            }
            if(restoreGuideFocus)guideItems.post {focusGuide()}
        }
    }

    /** Time grid when a provider does not supply EPG. Never invent show titles. */
    private fun renderMissingGuideHours() {
        val calendar=Calendar.getInstance().apply {
            set(Calendar.MINUTE,0)
            set(Calendar.SECOND,0)
            set(Calendar.MILLISECOND,0)
            add(Calendar.HOUR_OF_DAY,-4)
        }
        val formatter=SimpleDateFormat("h:mm a",Locale.getDefault())
        repeat(14) {
            addGuideTimeRow(formatter.format(calendar.time),"No information",false,null)
            calendar.add(Calendar.HOUR_OF_DAY,1)
        }
    }

    /** One restrained row, not a border around every programme. */
    private fun addGuideTimeRow(time:String,programme:String,isNow:Boolean,onClick:(()->Unit)?) {
        val line=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(TvUi.dp(this@PlayerActivity,4),0,TvUi.dp(this@PlayerActivity,5),0)
            if(onClick==null)tag="emptyGuide"
            if(onClick!=null) {
                isFocusable=true
                isFocusableInTouchMode=false
                setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_list)
                setOnClickListener {onClick?.invoke()}
            }
        }
        line.addView(View(this).apply {
            setBackgroundColor(if(isNow)TvUi.accent else Color.TRANSPARENT)
        },LinearLayout.LayoutParams(TvUi.dp(this,2),-1))
        line.addView(TvUi.text(this,time,11.5f).apply {
            setTextColor(if(isNow)TvUi.accent else TvUi.grey)
        },LinearLayout.LayoutParams(TvUi.dp(this,79),-1))
        line.addView(TvUi.text(this,programme,12.5f,isNow).apply {
            maxLines=2
            setTextColor(if(isNow)TvUi.white else TvUi.grey)
        },LinearLayout.LayoutParams(0,-1,1f))
        guideItems.addView(line,LinearLayout.LayoutParams(-1,TvUi.dp(this,49)))
    }

    private fun showSubtitleMenu() {
        val choice=arrayOf("Stream subtitles", "Load subtitle file…", "Turn subtitles off")
        showChoice("Subtitles",choice) {selected ->
            when(selected) {
                0->showTracks(C.TRACK_TYPE_TEXT)
                1->subtitlePicker.launch(arrayOf("*/*"))
                else->{
                    externalSubtitleGeneration++
                    externalSubtitleOverlay?.hide()
                    view.subtitleView?.visibility = View.VISIBLE
                    player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
                }
            }
        }
    }
    private fun attachSubtitle(uri:Uri) {
        if(!::player.isInitialized || !::view.isInitialized)return
        val generation = ++externalSubtitleGeneration
        lifecycleScope.launch {
            var copiedFile: java.io.File? = null
            try {
                val cues = withContext(Dispatchers.IO) {
                    val directory = java.io.File(cacheDir, "external-subtitles")
                    if (!directory.exists() && !directory.mkdirs()) error("Could not create a temporary subtitle folder.")
                    val file = java.io.File(directory, "subtitle_${System.currentTimeMillis()}_${generation}.txt")
                    copiedFile = file
                    val input = contentResolver.openInputStream(uri) ?: error("The selected subtitle file could not be opened.")
                    input.use { source ->
                        java.io.BufferedOutputStream(java.io.FileOutputStream(file)).use { target ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (true) {
                                val read = source.read(buffer)
                                if (read < 0) break
                                total += read
                                require(total <= 6L * 1024L * 1024L) { "Subtitle files must be 6 MB or smaller." }
                                target.write(buffer, 0, read)
                            }
                            target.flush()
                        }
                    }
                    val parsed = DownloadedSubtitleParser.parse(file, 0L)
                    require(parsed.isNotEmpty()) { "The subtitle file contains no readable captions. Supported: SRT, VTT, ASS/SSA, TTML/DFXP, SAMI, SubViewer, SBV, MicroDVD, MPL2 and LRC." }
                    file to parsed
                }
                if (generation != externalSubtitleGeneration || isFinishing || isDestroyed) {
                    cues.first.delete()
                    return@launch
                }
                // External captions stay outside Media3's subtitle renderer. In particular,
                // do not add a SubtitleConfiguration, replace the MediaItem or call prepare().
                // Do not mutate Media3 text-track selection when attaching an external
                // caption. The separate overlay must not trigger renderer/codec rebuilds.
                view.subtitleView?.visibility = View.GONE
                val root = view.parent as? FrameLayout ?: error("The video surface is unavailable.")
                val overlay = externalSubtitleOverlay ?: DownloadedSubtitleOverlay(this@PlayerActivity, root) {
                    if (::player.isInitialized) player else null
                }.also { externalSubtitleOverlay = it }
                require(overlay.show(cues.second)) { "The subtitle file contains no readable captions." }
                externalSubtitleFile?.delete()
                externalSubtitleFile = cues.first
                showHud("External subtitle loaded",false)
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                copiedFile?.delete()
                if (generation == externalSubtitleGeneration) {
                    Toast.makeText(this@PlayerActivity, error.message ?: "Could not load this subtitle file.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    private fun updateScreenOnForPlayback() {
        if (!::view.isInitialized || !::player.isInitialized) return
        val state = player.playbackState
        view.keepScreenOn = playerActivityResumed && !isFinishing && !isDestroyed &&
            player.playWhenReady && (state == Player.STATE_BUFFERING || state == Player.STATE_READY)
    }

    private fun showHud(message:String, persistent:Boolean=false) {
        title.text=message
        hudContainer.visibility=View.VISIBLE
        handler.removeCallbacks(hideHud)
        if(!persistent)handler.postDelayed(hideHud,3500L)
    }
    /** No modal window or dimming layer: all player selections use the same
     * narrow right-edge panel so video remains visible while navigating.
     */
    private fun showSidePanel(heading:String,options:List<Pair<String,()->Unit>>) {
        val root=view.parent as? FrameLayout ?: return
        handler.removeCallbacks(hideControls)
        settingsDrawer?.let {(it.parent as? FrameLayout)?.removeView(it)}
        val drawer=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@PlayerActivity,12),TvUi.dp(this@PlayerActivity,23),
                TvUi.dp(this@PlayerActivity,12),TvUi.dp(this@PlayerActivity,16))
            background=AureaStyle.surface(this@PlayerActivity,true,14)
        }
        settingsDrawer=drawer
        drawer.addView(AureaStyle.kicker(this,"PLAYBACK   /   OPTIONS"),LinearLayout.LayoutParams(-1,TvUi.dp(this,29)))
        drawer.addView(TvUi.text(this,heading,19f,true).apply {
            maxLines=2;setPadding(TvUi.dp(this@PlayerActivity,12),0,0,0)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,54)))
        val scroll=android.widget.ScrollView(this).apply {
            overScrollMode=View.OVER_SCROLL_NEVER
            isFillViewport=false
        }
        val entries=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        val first=ArrayList<TextView>()
        options.forEach { (name,callback) ->
            val button=AureaStyle.listAction(this,name,14f).apply {
                maxLines=2
                gravity=Gravity.CENTER_VERTICAL
                setPadding(TvUi.dp(this@PlayerActivity,11),0,TvUi.dp(this@PlayerActivity,9),0)
                setOnClickListener {callback()}
            }
            entries.addView(button,LinearLayout.LayoutParams(-1,TvUi.dp(this,49)).apply {
                bottomMargin=TvUi.dp(this@PlayerActivity,5)
            })
            first.add(button)
        }
        scroll.addView(entries)
        drawer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val close=AureaStyle.listAction(this,"‹  Back to video",13f).apply {
            gravity=Gravity.CENTER_VERTICAL
            setOnClickListener {closeSettingsDrawer()}
        }
        drawer.addView(close,LinearLayout.LayoutParams(-1,TvUi.dp(this,44)))
        root.addView(drawer,FrameLayout.LayoutParams(TvUi.dp(this,358),-1,Gravity.END))
        drawer.post { (first.firstOrNull() ?: close).requestFocus() }
    }
    private fun showChoice(title:String,labels:Array<String>,choice:(Int)->Unit) {
        showSidePanel(title,labels.mapIndexed {index,label ->
            label to { closeSettingsDrawer();choice(index) }
        })
    }
    private fun showTracks(type:Int) {
        if(!::player.isInitialized)return
        val groups=player.currentTracks.groups.filter {it.type==type}
        val selectable=groups.flatMap { group ->
            (0 until group.length).filter {group.isTrackSupported(it)}.map {group to it}
        }
        if(selectable.isEmpty()) {
            val notice=when(type) {
                C.TRACK_TYPE_TEXT -> "No subtitles provided by this stream"
                C.TRACK_TYPE_VIDEO -> "No alternative video qualities available"
                else -> "No alternative audio tracks"
            }
            Toast.makeText(this,notice,Toast.LENGTH_SHORT).show()
            return
        }
        val choices=ArrayList<String>()
        choices.add(when(type) {
            C.TRACK_TYPE_TEXT -> "Subtitles off"
            C.TRACK_TYPE_VIDEO -> "Quality automatic"
            else -> "Audio automatic"
        })
        selectable.forEachIndexed {index,(group,track) ->
            val format=group.getTrackFormat(track)
            val language=format.language?.takeUnless {it=="und"} ?: "Unknown"
            val label=format.label?.takeIf {it.isNotBlank()} ?: language
            val suffix=if(group.isTrackSelected(track))"  ✓" else ""
            choices.add("${index+1}. $label$suffix")
        }
        showChoice(if(type==C.TRACK_TYPE_TEXT)"Subtitles" else "Audio track",choices.toTypedArray()) {selected->
            if (type == C.TRACK_TYPE_TEXT) {
                externalSubtitleGeneration++
                externalSubtitleOverlay?.hide()
                view.subtitleView?.visibility = View.VISIBLE
            }
            val builder=player.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(type)
            if(selected==0) {
                builder.setTrackTypeDisabled(type,type==C.TRACK_TYPE_TEXT)
            } else {
                val (group,track)=selectable[selected-1]
                builder.setTrackTypeDisabled(type,false)
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,listOf(track)))
            }
            player.trackSelectionParameters=builder.build()
        }
    }
    private fun showPlaybackSpeed() {
        if(channels.getOrNull(playingIndex)?.kind==Kind.LIVE) {
            Toast.makeText(this,"Speed selection is for on-demand playback",Toast.LENGTH_SHORT).show()
            return
        }
        val speeds=floatArrayOf(0.75f,1.0f,1.25f,1.5f,2.0f)
        showChoice("Playback speed",arrayOf("0.75×","Normal · 1×","1.25×","1.5×","2×")) {which->
            player.setPlaybackSpeed(speeds[which])
        }
    }
    private fun showAspectOptions() {
        showChoice("Picture size",arrayOf("Fit (original aspect)","Fill screen","Zoom (crop edges)")) {which->
            view.resizeMode=when(which) {
                1->AspectRatioFrameLayout.RESIZE_MODE_FILL
                2->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                else->AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            TvPreferences.setPictureMode(this,which)
        }
    }
    private fun formatMs(value:Long):String {
        if(value<0 || value==C.TIME_UNSET)return "--:--"
        val seconds=value/1000L
        val hours=seconds/3600L
        return if(hours>0) "%d:%02d:%02d".format(hours,(seconds/60L)%60L,seconds%60L)
            else "%02d:%02d".format(seconds/60L,seconds%60L)
    }
    private fun refreshPlaybackControls() {
        if(!::player.isInitialized || !::controls.isInitialized)return
        toggleButton.text=if(player.isPlaying) "Ⅱ" else "▶"
        toggleButton.contentDescription=if(player.isPlaying) "Pause" else "Play"
        val isLive=channels.getOrNull(playingIndex)?.kind==Kind.LIVE
        channelListButton.visibility=if(isLive)View.VISIBLE else View.GONE
        val metadataHeight=TvUi.dp(this,if(isLive)35 else 20)
        if(metadataRow.layoutParams.height!=metadataHeight) {
            metadataRow.layoutParams=metadataRow.layoutParams.apply {height=metadataHeight}
        }
        val barHeight=TvUi.dp(this,if(isLive)102 else 87)
        if(controls.layoutParams.height!=barHeight) {
            controls.layoutParams=controls.layoutParams.apply {height=barHeight}
        }
        programLabel.visibility=if(isLive)View.VISIBLE else View.GONE
        programLabel.text=if(isLive)playingProgramme else ""
        previousButton.text=if(isLive)"‹CH" else "↶10"
        nextButton.text=if(isLive)"CH›" else "10↷"
        moreButton.text="⋯"
        channels.getOrNull(playingIndex)?.let {item ->
            val identity="${item.sourceId}:${item.kind}:${item.uid}"
            if(identity!=favoriteIdentity) {
                favoriteIdentity=identity
                favoriteSelected=db.favorite(item)
            }
            favoriteButton.text=if(favoriteSelected)"♥" else "♡"
            favoriteButton.contentDescription=if(favoriteSelected)"Remove favorite" else "Add favorite"
        }
        val duration=player.duration
        val position=player.currentPosition.coerceAtLeast(0)
        val canSeek=player.isCurrentMediaItemSeekable && duration>0 && duration!=C.TIME_UNSET
        seekBar.isEnabled=canSeek
        seekBar.alpha=if(canSeek)1f else 0.45f
        if(canSeek && !seekBar.isPressed)seekBar.progress=(position*1000L/duration).toInt().coerceIn(0,1000)
        timeText.text=if(canSeek) "${formatMs(position)} / ${formatMs(duration)}" else "LIVE"
        playerLabel.text=channels.getOrNull(playingIndex)?.name ?: "Now playing"
    }
    private fun showControlBar() {
        closeChannelBrowser(restoreFocus=false)
        controls.visibility=View.VISIBLE
        hudContainer.visibility=View.GONE
        playerLabel.text=channels.getOrNull(playingIndex)?.name ?: "Playing"
        handler.removeCallbacks(hideHud)
        refreshPlaybackControls()
        handler.removeCallbacks(progressUpdater)
        handler.post(progressUpdater)
        toggleButton.requestFocus()
        scheduleHideControls()
    }
    private fun scheduleHideControls() {
        handler.removeCallbacks(hideControls)
        if(selectionDialogCount==0 && settingsDrawer==null)handler.postDelayed(hideControls,3800L)
    }
    private fun hideControlBar() {
        if(settingsDrawer!=null || channelBrowser.visibility==View.VISIBLE)return
        controls.visibility=View.GONE
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControls)
        handler.removeCallbacks(hideHud)
        handler.postDelayed(hideHud,1200L)
        view.requestFocus()
    }
    private fun applyChannelNumber() {
        val requested=numericBuffer.toString().toIntOrNull()
        numericBuffer.clear()
        if(requested!=null && requested in 1..channels.size)load(channels[requested-1])
        else if(requested!=null)showHud("Channel $requested unavailable · 1–${channels.size}")
    }
    private fun jumpBy(direction:Int) {
        val live=channels.getOrNull(playingIndex)?.kind==Kind.LIVE
        if(live) {
            val next=playingIndex+direction
            if(next in channels.indices)load(channels[next])
        } else seekBy(direction*10_000L)
    }
    private fun seekBy(delta:Long) {
        if(!player.isCurrentMediaItemSeekable) {
            showHud("Seeking is unavailable for this stream")
            return
        }
        val maxDuration=player.duration.takeIf {it>0 && it!=C.TIME_UNSET}
        val target=(player.currentPosition+delta).coerceAtLeast(0)
        player.seekTo(if(maxDuration!=null)target.coerceAtMost(maxDuration) else target)
        refreshPlaybackControls()
    }
    private fun togglePlayback() {
        if(player.isPlaying)player.pause() else player.play()
        refreshPlaybackControls()
    }
    private fun persistWatchProgress() {
        if(!::player.isInitialized)return
        val item=channels.getOrNull(playingIndex) ?: return
        if(item.kind==Kind.LIVE)return
        WatchHistory.save(this,WatchHistory.Entry(item.sourceId,item.uid,item.kind.name,item.name,
            player.currentPosition.coerceAtLeast(0L),player.duration.coerceAtLeast(0L),System.currentTimeMillis(),item.categoryId,item.parentId),item.id)
    }
    private fun load(item:MediaEntry) {
        ParentalControls.requireUnlock(this,item.sourceId,item.kind,item.categoryId) {loadUnlocked(item)}
    }
    private fun loadUnlocked(item:MediaEntry) {
        AutoNextEpisodeGuard.activate(item.sourceId, item.uid)
        val explicitStart=intent.getBooleanExtra("startFromBeginning",false)
        if(requestGeneration==0 && !resumePromptResolved && !explicitStart &&
            !intent.getBooleanExtra("forceResume",false) && item.kind!=Kind.LIVE &&
            TvPreferences.resumeMode(this)==1 &&
            WatchHistory.resume(this,item.sourceId,item.uid,item.kind.name,item.id)>=5_000L) {
            resumePromptResolved=true
            TvUi.choices(this,"Resume ${item.name}?",listOf("Continue watching", "Start from beginning")) {index ->
                if(index==1)intent.putExtra("startFromBeginning",true)
                loadUnlocked(item)
            }
            return
        }
        resolveJob?.cancel()
        persistWatchProgress()
        val previous=channels.getOrNull(playingIndex)
        if(item.kind==Kind.LIVE && previous!=null && previous.kind==Kind.LIVE &&
            (previous.uid!=item.uid || previous.sourceId!=item.sourceId))previousLive=previous
        pendingResumeMs=if(requestGeneration==0 && explicitStart ||
            (requestGeneration==0 && !intent.getBooleanExtra("forceResume",false) &&
                TvPreferences.resumeMode(this)==2 && !resumePromptResolved)) 0L
            else WatchHistory.resume(this,item.sourceId,item.uid,item.kind.name,item.id)
        if(item.kind==Kind.LIVE)WatchHistory.save(this,WatchHistory.Entry(
            item.sourceId,item.uid,item.kind.name,item.name,0L,0L,
            System.currentTimeMillis(),item.categoryId,item.parentId),item.id)
        handler.removeCallbacks(updateLiveProgramme)
        if(item.kind==Kind.LIVE) {
            refreshCurrentProgramme(item)
            handler.postDelayed(updateLiveProgramme,60_000L)
        } else {playingProgramme="";playingProgrammeKey="";programmeJob?.cancel()}
        playingIndex=channels.indexOfFirst {it.id==item.id && it.sourceId==item.sourceId}.coerceAtLeast(0)
        showHud(if(item.kind==Kind.LIVE)"${playingIndex+1}  ·  ${item.name}  ·  connecting…" else "Connecting · ${item.name}",true)
        if(::controls.isInitialized && controls.visibility==View.VISIBLE)refreshPlaybackControls()
        recoveryAttempts=0
        liveCandidates=emptyList()
        liveCandidateIndex=0
        videoFrameRendered=false
        ++frameCheckGeneration
        recoveryTasks.forEach(handler::removeCallbacks)
        recoveryTasks.clear()
        val revision=++requestGeneration
        resolveJob?.cancel()
        resolveJob=lifecycleScope.launch {
            try {
                val src=source ?: error("Missing source")
                val resolvedEntry=withContext(Dispatchers.IO) { db.mediaById(src.id,item.kind,item.uid) ?: item }
                val url=withContext(Dispatchers.IO) {
                    com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(this@PlayerActivity,src,resolvedEntry)
                }
                if(revision!=requestGeneration) return@launch
                if(url.isBlank()) error("No playable URL")
                liveCandidates=com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy.candidates(
                    com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability.effectiveType(this@PlayerActivity,src,item),item,url)
                liveCandidateIndex=0
                // Keep one ExoPlayer and one PlayerView for the entire activity.
                player.setMediaItem(com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.mediaItem(
                    player,liveCandidates.first(),src.server))
                player.prepare();player.playWhenReady=true
                if(item.kind==Kind.LIVE)scheduleVideoFrameCheck()
            } catch(e:Exception) {
                // Provider exceptions can contain credentials or stream URLs.
                // Never render exception text on the TV screen.
                if(e is kotlinx.coroutines.CancellationException)throw e
                if(revision==requestGeneration)showHud("Playback unavailable · check source or stream",true)
            }
        }
    }
    /** Secondary controls only. The everyday controls are already on the bottom bar. */
    private fun showPlayerSettings() {
        if(settingsDrawer!=null) {closeSettingsDrawer();return}
        showSidePanel("MORE OPTIONS",listOf(
            "Previous live channel" to {switchToPreviousLiveChannel()},
            "Sleep timer" to {showSleepTimerChoices()},
            "Video quality" to {showTracks(C.TRACK_TYPE_VIDEO)},
            "Playback information" to {showPlaybackInfo()},
            "Select audio" to {showTracks(C.TRACK_TYPE_AUDIO)},
            "Choose subtitles / file" to {showSubtitleMenu()},
            "Picture size" to {showAspectOptions()},
            "Playback speed" to {showPlaybackSpeed()}
        ))
    }
    /** Sleep is session-local; the preference is only the default for a new session. */
    private fun setSleepTimer(minutes:Int,notify:Boolean=true) {
        handler.removeCallbacks(sleepTimerExpired)
        sleepTimerEndsAt=0L
        if(minutes>0) {
            sleepTimerEndsAt=android.os.SystemClock.elapsedRealtime()+minutes*60_000L
            handler.postDelayed(sleepTimerExpired,minutes*60_000L)
        }
        if(notify)showHud(if(minutes==0)"Sleep timer off" else "Stop playback in $minutes minutes")
    }
    private fun showSleepTimerChoices() {
        val remaining=if(sleepTimerEndsAt>0L)
            ((sleepTimerEndsAt-android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)+59_999L)/60_000L
            else 0L
        val minutes=listOf(0,15,30,60,90,120)
        showChoice("Sleep timer · ${if(remaining>0)"$remaining min left" else "Off"}",
            arrayOf("Off","15 minutes","30 minutes","60 minutes","90 minutes","120 minutes")) {index->
            setSleepTimer(minutes[index])
        }
    }
    private fun switchToPreviousLiveChannel() {
        val old=previousLive ?: run {showHud("No previous channel yet");return}
        if(channels.getOrNull(playingIndex)?.kind!=Kind.LIVE)return
        // This is the last channel watched, not the previous item in the guide.
        load(old)
    }
    private fun maybeAutoPlayNextEpisode() {
        if (!TvPreferences.autoNextEpisode(this)) return
        val current = channels.getOrNull(playingIndex) ?: return
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) return
        if (!AutoNextEpisodeGuard.claim(current.sourceId, current.uid)) return
        val revision = requestGeneration
        autoNextJob?.cancel()
        autoNextJob = lifecycleScope.launch {
            try {
                val activeSource = source?.takeIf { it.id == current.sourceId }
                    ?: withContext(Dispatchers.IO) { db.source(current.sourceId) }
                    ?: return@launch
                val next = AutoNextEpisodeResolver.findNext(db, activeSource, current)
                if (next != null && requestGeneration == revision &&
                    channels.getOrNull(playingIndex)?.uid == current.uid && !isFinishing && !isDestroyed) {
                    persistWatchProgress()
                    channels = listOf(next)
                    playingIndex = 0
                    pickerAdapter.submit(channels)
                    showHud("Up next · ${next.name}")
                    load(next)
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                showHud("Couldn't load the next episode", true)
            }
        }
    }
    private fun closeSettingsDrawer() {
        settingsDrawer?.let { (it.parent as? FrameLayout)?.removeView(it) }
        settingsDrawer=null
        showControlBar()
    }
    private fun showPlaybackInfo() {
        if(!::player.isInitialized)return
        val size=player.videoSize
        val quality=if(size.width>0 && size.height>0)"${size.width} × ${size.height}" else "Not reported"
        val tracks=player.currentTracks.groups
        val audio=tracks.count {it.type==C.TRACK_TYPE_AUDIO}
        val captions=tracks.count {it.type==C.TRACK_TYPE_TEXT}
        val status=when(player.playbackState) {
            Player.STATE_BUFFERING->"Buffering";Player.STATE_READY->"Ready"
            Player.STATE_ENDED->"Ended";else->"Connecting"
        }
        val pictureCodec=player.videoFormat?.sampleMimeType ?: "Not detected"
        val audioCodec=player.audioFormat?.sampleMimeType ?: "Not detected"
        val pictureStatus=if(size.width>0)"Video detected" else if(audioCodec!="Not detected")
            "Audio active · picture not detected" else "Waiting for tracks"
        showSidePanel("PLAYBACK INFO",listOf(
            "Picture  ·  $quality" to {},
            "Video codec  ·  $pictureCodec" to {},
            "Audio codec  ·  $audioCodec" to {},
            "Video state  ·  $pictureStatus" to {},
            "Audio tracks  ·  $audio" to {},
            "Subtitle tracks  ·  $captions" to {},
            "Status  ·  $status" to {}
        ))
    }
    private var lastSeekAtMs=0L
    private var seekStreak=0
    private fun isLivePlaying()=channels.getOrNull(playingIndex)?.kind==Kind.LIVE
    /** Channel +/- with wrap-around, used by CH+/CH-, page keys and next/previous keys. */
    private fun zapLive(direction:Int) {
        if(channels.isEmpty())return
        val size=channels.size
        val next=((playingIndex+direction)%size+size)%size
        if(next==playingIndex && size==1)return
        load(channels[next])
    }
    /** Media/remote keys that must work whichever view currently holds focus. */
    private fun handleRemoteKey(event:KeyEvent):Boolean {
        val live=isLivePlaying()
        when(event.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_PAGE_UP -> {
                if(!live)return false
                if(channelBrowser.visibility==View.VISIBLE)return false
                zapLive(-1);return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN,KeyEvent.KEYCODE_PAGE_DOWN -> {
                if(!live)return false
                if(channelBrowser.visibility==View.VISIBLE)return false
                zapLive(1);return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT,KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD,KeyEvent.KEYCODE_MEDIA_STEP_FORWARD -> {
                if(live)zapLive(1) else seekRamp(1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD -> {
                if(live)switchToPreviousLiveChannel() else seekRamp(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {seekRamp(1);return true}
            KeyEvent.KEYCODE_MEDIA_REWIND -> {seekRamp(-1);return true}
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,KeyEvent.KEYCODE_HEADSETHOOK -> {
                if(event.repeatCount>0)return true
                togglePlayback();showHud(if(player.playWhenReady)"Playing" else "Paused");return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {player.play();showHud("Playing");refreshPlaybackControls();return true}
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {player.pause();showHud("Paused");refreshPlaybackControls();return true}
            KeyEvent.KEYCODE_MEDIA_STOP -> {finish();return true}
            KeyEvent.KEYCODE_LAST_CHANNEL -> {if(live)switchToPreviousLiveChannel();return live}
        }
        return false
    }
    /** Repeated FF/REW presses accelerate 10s -> 30s -> 60s -> 120s so long films are practical. */
    private fun seekRamp(direction:Int) {
        if(isLivePlaying() || !player.isCurrentMediaItemSeekable) {
            showHud("Live TV can't be skipped");return
        }
        val now=android.os.SystemClock.uptimeMillis()
        seekStreak=if(now-lastSeekAtMs<900L)seekStreak+1 else 0
        lastSeekAtMs=now
        val step=when {seekStreak>=9->120_000L;seekStreak>=5->60_000L;seekStreak>=2->30_000L;else->10_000L}
        seekBy(direction*step)
        val total=player.duration.takeIf {it>0 && it!=C.TIME_UNSET}
        val pos=player.currentPosition
        fun fmt(ms:Long):String {val sec=ms/1000;return if(sec>=3600)"%d:%02d:%02d".format(sec/3600,sec/60%60,sec%60) else "%d:%02d".format(sec/60,sec%60)}
        showHud((if(direction>0)"⏩ +" else "⏪ −")+"${step/1000}s  ·  ${fmt(pos)}"+(if(total!=null)" / ${fmt(total)}" else ""))
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if(event.action==KeyEvent.ACTION_DOWN && ::controls.isInitialized &&
            channels.firstOrNull()?.kind==Kind.LIVE && channelBrowser.visibility==View.GONE &&
            settingsDrawer==null && selectionDialogCount==0) {
            val digit=when(event.keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9->event.keyCode-KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9->event.keyCode-KeyEvent.KEYCODE_NUMPAD_0
                else->-1
            }
            if(digit>=0) {
                if(numericBuffer.length<5)numericBuffer.append(digit)
                showHud("Channel ${numericBuffer}"+(numericBuffer.toString().toIntOrNull()?.let {channels.getOrNull(it-1)?.name}?.let {"  ·  $it"} ?: ""),true)
                handler.removeCallbacks(tuneDigits)
                handler.postDelayed(tuneDigits,1100L)
                return true
            }
        }
        if(event.action==KeyEvent.ACTION_DOWN && ::controls.isInitialized && ::player.isInitialized &&
            settingsDrawer==null && selectionDialogCount==0 && handleRemoteKey(event))return true
        if(event.action==KeyEvent.ACTION_DOWN && ::controls.isInitialized) {
            val hidden=controls.visibility!=View.VISIBLE && channelBrowser.visibility!=View.VISIBLE
            if(hidden && event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER,KeyEvent.KEYCODE_INFO)) {
                showControlBar()
                return true
            }
            if(controls.visibility==View.VISIBLE)scheduleHideControls()
        }
        return super.dispatchKeyEvent(event)
    }
    override fun onKeyDown(code:Int,event:KeyEvent?):Boolean {
        when(code) {
            KeyEvent.KEYCODE_BACK -> {
                if(settingsDrawer!=null) {closeSettingsDrawer();return true}
                if(channelBrowser.visibility==View.VISIBLE) {closeChannelBrowser();return true}
                if(controls.visibility==View.VISIBLE) {hideControlBar();return true}
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if(controls.visibility==View.GONE && channelBrowser.visibility==View.GONE &&
                    channels.firstOrNull()?.kind==Kind.LIVE && (event?.repeatCount ?: 0)==0) {
                    zapLive(-1);return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if(controls.visibility==View.GONE && channelBrowser.visibility==View.GONE &&
                    channels.firstOrNull()?.kind==Kind.LIVE && (event?.repeatCount ?: 0)==0) {
                    zapLive(1);return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if(channelBrowser.visibility==View.VISIBLE && !picker.hasFocus()) {
                    val highlighted=guideFocusedChannel
                    val index=channels.indexOfFirst {
                        it.sourceId==highlighted?.sourceId && it.uid==highlighted?.uid
                    }
                    pickerAdapter.focusIndex(picker,if(index>=0)index else playingIndex.coerceAtLeast(0))
                    return true
                }
                if(channelBrowser.visibility==View.GONE && controls.visibility==View.GONE) {
                    if(channels.getOrNull(playingIndex)?.kind==Kind.LIVE)openChannelBrowser()
                    else showControlBar()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if(controls.visibility==View.GONE && channelBrowser.visibility==View.GONE) {showControlBar();return true}
                if(channelBrowser.visibility==View.VISIBLE && picker.hasFocus()) {focusGuide();return true}
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if(channels.getOrNull(playingIndex)?.kind==Kind.LIVE) {switchToPreviousLiveChannel();return true}
            }
            KeyEvent.KEYCODE_MENU -> {showPlayerSettings();return true}
            KeyEvent.KEYCODE_CAPTIONS -> {showSubtitleMenu();return true}
            KeyEvent.KEYCODE_GUIDE -> {
                if(channels.getOrNull(playingIndex)?.kind==Kind.LIVE) {
                    openChannelBrowser();return true
                }
            }
            KeyEvent.KEYCODE_INFO -> {showControlBar();return true}
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if(controls.visibility==View.GONE && channelBrowser.visibility==View.GONE) {showControlBar();return true}
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {togglePlayback();return true}
            KeyEvent.KEYCODE_MEDIA_PLAY -> {player.play();return true}
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {player.pause();return true}
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {seekBy(10_000L);return true}
            KeyEvent.KEYCODE_MEDIA_REWIND -> {seekBy(-10_000L);return true}
        }
        return super.onKeyDown(code,event)
    }
    override fun onStart() {
        super.onStart()
        playerActivityResumed = true
        externalSubtitleOverlay?.resume()
        updateScreenOnForPlayback()
        handler.removeCallbacks(watchCheckpoint)
        handler.postDelayed(watchCheckpoint,30_000L)
        if(resumeAfterStop && ::player.isInitialized) {
            resumeAfterStop=false
            player.play()
        }
        channels.getOrNull(playingIndex)?.takeIf {it.kind==Kind.LIVE}?.let {
            handler.removeCallbacks(updateLiveProgramme)
            refreshCurrentProgramme(it)
            handler.postDelayed(updateLiveProgramme,60_000L)
        }
        if(::channelBrowser.isInitialized && channelBrowser.visibility==View.VISIBLE) {
            val highlighted=guideFocusedChannel ?: channels.getOrNull(playingIndex)
            guideFocusedChannel=null
            highlighted?.let(::showScheduleFor)
        }
    }
    override fun onStop() {
        ++frameCheckGeneration
        persistWatchProgress()
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControls)
        handler.removeCallbacks(hideHud)
        handler.removeCallbacks(tuneDigits)
        handler.removeCallbacks(watchCheckpoint)
        handler.removeCallbacks(updateLiveProgramme)
        programmeJob?.cancel()
        guideJob?.cancel()
        recoveryTasks.forEach(handler::removeCallbacks)
        recoveryTasks.clear()
        playerActivityResumed = false
        externalSubtitleOverlay?.pause()
        updateScreenOnForPlayback()
        resumeAfterStop=::player.isInitialized && player.playWhenReady
        if(::player.isInitialized)player.pause()
        super.onStop()
    }
    override fun onDestroy() {
        requestGeneration++
        handler.removeCallbacks(progressUpdater)
        handler.removeCallbacks(hideControls)
        handler.removeCallbacks(hideHud)
        handler.removeCallbacks(watchCheckpoint)
        recoveryTasks.forEach(handler::removeCallbacks)
        recoveryTasks.clear()
        handler.removeCallbacks(sleepTimerExpired)
        programmeJob?.cancel()
        guideJob?.cancel()
        externalSubtitleGeneration++
        externalSubtitleOverlay?.release()
        externalSubtitleOverlay = null
        externalSubtitleFile?.delete()
        externalSubtitleFile = null
        view.player=null;player.release();super.onDestroy()
    }
}
