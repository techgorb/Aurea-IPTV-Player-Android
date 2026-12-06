package com.techgorb.iptv.nativeapp.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Switch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.XmltvImporter
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One home for source management and appearance preferences; no duplicate source dialogs in BrowserActivity. */
class SettingsActivity:AppCompatActivity() {
    private lateinit var db:TvDatabase
    private lateinit var repository:CatalogRepository
    private lateinit var currentSource:TextView
    private lateinit var opacityValue:TextView
    private lateinit var sourceSwitches:LinearLayout
    private val sourcePrefs by lazy {getSharedPreferences("native_tv_sources",MODE_PRIVATE)}
    private val exportPreferences=registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {uri ->
        if(uri!=null)runCatching {
            contentResolver.openOutputStream(uri)?.use {stream->
                stream.write(SettingsBackup.export(this).toByteArray(Charsets.UTF_8))
            } ?: error("Unable to write document")
        }.onSuccess {showMessage("Preferences exported · no provider credentials included")}
            .onFailure {showMessage("Could not export preferences")}
    }
    private val importPreferences=registerForActivityResult(ActivityResultContracts.OpenDocument()) {uri ->
        if(uri!=null) {
            val content=runCatching {contentResolver.openInputStream(uri)?.use {stream ->
                // Only read up to the accepted 32 KiB, even for a maliciously large file.
                val bytes=ByteArray(32_769)
                var size=0
                while(size<bytes.size) {
                    val read=stream.read(bytes,size,bytes.size-size)
                    if(read<0)break
                    if(read==0)break
                    size+=read
                }
                if(size>32_768)null else String(bytes,0,size,Charsets.UTF_8)
            }}.getOrNull()
            if(content!=null && SettingsBackup.import(this,content))
                showMessage("Preferences imported · reopen Settings to see new values")
            else showMessage("Not a valid Aurea preferences file")
        }
    }
    /** Five focused TV pages instead of one long, scroll-position-dependent form. */
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        db=TvDatabase(this);repository=CatalogRepository(db)
        val d={n:Int->TvUi.dp(this,n)}
        val shell=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            setBackgroundColor(TvUi.background)
        }
        val nav=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(d(13),d(24),d(10),d(20))
            background=AureaStyle.surface(this@SettingsActivity, elevated=true, radius=0)
        }
        nav.addView(AureaStyle.kicker(this,"AUREA TV"),LinearLayout.LayoutParams(-1,d(46)))
        nav.addView(TvUi.text(this,"Settings",24f,true),LinearLayout.LayoutParams(-1,d(57)))
        val pages=ArrayList<ScrollView>()
        val buttons=ArrayList<TextView>()
        val workspace=android.widget.FrameLayout(this)
        fun makePage(name:String,description:String):LinearLayout {
            val stack=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                setPadding(d(33),d(24),d(30),d(30))
            }
            stack.addView(AureaStyle.kicker(this,"SETTINGS   /   $name"),LinearLayout.LayoutParams(-1,d(34)))
            stack.addView(TvUi.text(this,name,32f,true),LinearLayout.LayoutParams(-1,d(57)))
            stack.addView(subtitle(description))
            val scroll=ScrollView(this).apply {
                isFillViewport=false
                overScrollMode=View.OVER_SCROLL_NEVER
                addView(stack)
                visibility=View.GONE
            }
            workspace.addView(scroll,android.widget.FrameLayout.LayoutParams(-1,-1))
            pages.add(scroll)
            return stack
        }
        val library=makePage("Library & Sources","Choose which IPTV sources are active, refresh content, or add a playlist.")
        currentSource=TvUi.text(this,"",14f).apply {setTextColor(TvUi.accent);maxLines=2}
        library.addView(AureaStyle.kicker(this,"CONNECTED SOURCES"),LinearLayout.LayoutParams(-1,d(30)))
        library.addView(currentSource,LinearLayout.LayoutParams(-1,d(38)))
        sourceSwitches=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        library.addView(sourceSwitches)
        populateSourceSwitches()
        library.addView(subtitle("Disabled sources remain saved but are excluded from browsing and search."))
        library.addView(AureaStyle.kicker(this,"LIBRARY ACTIONS"),
            LinearLayout.LayoutParams(-1,d(37)).apply {topMargin=d(13)})
        addAction(library,"Manage saved sources   ›") {
            startActivity(Intent(this,SourceManagerActivity::class.java))
        }
        addAction(library,"+  Add new source") {startActivity(Intent(this,SourceActivity::class.java))}
        addAction(library,"↻  Refresh selected source") {
            active()?.let(::refreshSource) ?: showMessage("Choose a source first")
        }
        addAction(library,"Automatic source refresh") {
            val src=active()
            if(src==null)showMessage("Select a source first") else {
                val options=listOf("Off (manual)","Every 6 hours","Every 12 hours","Every 24 hours")
                val hours=intArrayOf(0,6,12,24)
                TvUi.choices(this,"Refresh · ${src.name}",options) {index ->
                    SourceRefreshWorker.schedule(this,src.id,hours[index])
                    showMessage(if(hours[index]==0)"Automatic refresh disabled" else "Scheduled every ${hours[index]} hours")
                }
            }
        }

        val playback=makePage("Playback & Guide","Video, audio, subtitles and television guide preferences.")
        playback.addView(AureaStyle.kicker(this,"PLAYER PREFERENCES"),LinearLayout.LayoutParams(-1,d(32)))
        addAction(playback,"Picture size  ·  ${listOf("Fit", "Fill", "Zoom")[TvPreferences.pictureMode(this)]}") {
            val options=listOf("Fit · original aspect ratio", "Fill screen", "Zoom · crop edges")
            TvUi.choices(this,"Default picture size",options) {choice ->
                TvPreferences.setPictureMode(this,choice)
                showMessage("Picture size saved for the next playback")
            }
        }
        addAction(playback,"Resume behavior  ·  ${listOf("Continue automatically", "Ask every time", "Start over")[TvPreferences.resumeMode(this)]}") {
            TvUi.choices(this,"When reopening unfinished video",listOf("Continue automatically","Ask to resume or start over","Always start at beginning")) {selected ->
                TvPreferences.setResumeMode(this,selected)
                showMessage("Resume preference saved for next playback")
            }
        }
        addAction(playback,"Auto-play next episode across seasons  ·  ${if(TvPreferences.autoNextEpisode(this))"On" else "Off"}") {
            TvUi.choices(this,"Next episode",listOf("Off · return to episodes", "On · continue in season/episode order, including the next season when provider data is available")) {selected ->
                TvPreferences.setAutoNextEpisode(this,selected==1)
                showMessage("Next episode preference saved")
            }
        }
        addAction(playback,"Default sleep timer  ·  ${if(TvPreferences.sleepMinutes(this)==0)"Off" else "${TvPreferences.sleepMinutes(this)} min"}") {
            val options=listOf("Off","15 minutes","30 minutes","60 minutes","90 minutes","120 minutes")
            val minutes=listOf(0,15,30,60,90,120)
            TvUi.choices(this,"Sleep timer for new playback",options) {selected ->
                TvPreferences.setSleepMinutes(this,minutes[selected]);showMessage("Sleep timer default saved")
            }
        }
        val languages=listOf("Automatic" to "", "English" to "en", "Hindi" to "hi", "Spanish" to "es",
            "French" to "fr", "Arabic" to "ar", "Tamil" to "ta", "Gujarati" to "gu", "Punjabi" to "pa")
        addAction(playback,"Preferred audio language  ·  ${languages.firstOrNull {it.second==TvPreferences.audioLanguage(this)}?.first ?: "Automatic"}") {
            TvUi.choices(this,"Preferred audio language",languages.map {it.first}) {selected ->
                TvPreferences.setAudioLanguage(this,languages[selected].second)
                showMessage("Audio language preference saved")
            }
        }
        addAction(playback,"Preferred subtitle language  ·  ${languages.firstOrNull {it.second==TvPreferences.subtitleLanguage(this)}?.first ?: "Automatic"}") {
            TvUi.choices(this,"Preferred subtitle language",languages.map {it.first}) {selected ->
                TvPreferences.setSubtitleLanguage(this,languages[selected].second)
                showMessage("Subtitle language preference saved")
            }
        }
        playback.addView(subtitle("A preference applies only when the selected stream offers that track. The sleep timer can also be changed during playback."))
        playback.addView(AureaStyle.kicker(this,"PROGRAMME GUIDE"),LinearLayout.LayoutParams(-1,d(36)))
        addAction(playback,"Configure XMLTV guide") {configureEpgUrl()}
        addAction(playback,"Update programme guide") {importEpg()}
        addAction(playback,"Clear cached guide") {
            active()?.let {source ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO){db.clearEpg(source.id)}
                    showMessage("Programme guide cache cleared")
                }
            } ?: showMessage("Select a source first")
        }

        val appearance=makePage("Appearance","Adjust visual detail for your TV without slowing down playback.")
        appearance.addView(AureaStyle.kicker(this,"GLASS SURFACES"),LinearLayout.LayoutParams(-1,d(31)))
        val glassStatus=TvUi.text(this,"",14f).apply {setTextColor(TvUi.grey)}
        appearance.addView(glassStatus,LinearLayout.LayoutParams(-1,d(40)))
        val glassButtons=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        val names=listOf("Off","Subtle","Enhanced")
        val glassChoices=ArrayList<TextView>()
        fun refreshGlass() {
            val mode=TvPreferences.glassMode(this)
            glassStatus.text=when(mode) {
                0->"Solid surfaces · lowest GPU overhead"
                1->"Semi-transparent panels · lightweight"
                else->"Enhanced translucent tint · no real-time video blur"
            }
            glassChoices.forEachIndexed {i,b->b.isSelected=i==mode}
        }
        names.forEachIndexed {index,label->
            val button=AureaStyle.action(this,label,14f).apply {
                gravity=Gravity.CENTER
                setOnClickListener {
                    TvPreferences.setGlassMode(this@SettingsActivity,index)
                    refreshGlass()
                    showMessage("Glass style saved. Open another screen to see the effect.")
                }
            }
            glassChoices.add(button)
            glassButtons.addView(button,LinearLayout.LayoutParams(0,d(49),1f).apply {rightMargin=d(9)})
        }
        appearance.addView(glassButtons,LinearLayout.LayoutParams(-1,d(55)))
        appearance.addView(subtitle("Enhanced is a visual tint, not expensive real-time blur. It works on older Android TV devices."))
        appearance.addView(AureaStyle.kicker(this,"HOME CONTENT RAILS"),LinearLayout.LayoutParams(-1,d(38)).apply {topMargin=d(15)})
        addAction(appearance,"Show Continue Watching  ·  ${if(TvPreferences.homeContinue(this))"On" else "Off"}") {
            TvUi.choices(this,"Continue Watching on Home",listOf("Show","Hide")) {choice ->
                TvPreferences.setHomeSection(this,"home_continue",choice==0);showMessage("Home layout updated")
            }
        }
        addAction(appearance,"Show Recently Played  ·  ${if(TvPreferences.homeRecent(this))"On" else "Off"}") {
            TvUi.choices(this,"Recently Played on Home",listOf("Show","Hide")) {choice ->
                TvPreferences.setHomeSection(this,"home_recent",choice==0);showMessage("Home layout updated")
            }
        }
        appearance.addView(AureaStyle.kicker(this,"CATEGORY PANE TINT"),LinearLayout.LayoutParams(-1,d(34)).apply {topMargin=d(14)})
        opacityValue=TvUi.text(this,"",14f).apply {setTextColor(TvUi.grey)}
        appearance.addView(opacityValue,LinearLayout.LayoutParams(-1,d(29)))
        val panelPreview=TextView(this).apply {
            text="CATEGORY PANEL PREVIEW";textSize=13f;setTextColor(TvUi.white)
            gravity=Gravity.CENTER_VERTICAL
            setPadding(d(17),0,0,0)
        }
        appearance.addView(panelPreview,LinearLayout.LayoutParams(-1,d(54)))
        val opacity=SeekBar(this).apply {
            max=75;progress=TvPreferences.categoryOpacity(this@SettingsActivity)-25
            isFocusable=true;contentDescription="Category panel tint"
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar?,value:Int,fromUser:Boolean) {
                    val percent=(value+25).coerceIn(25,100)
                    opacityValue.text = this@SettingsActivity.getString(R.string.settings_opacity_percent, percent)
                    panelPreview.setBackgroundColor(Color.argb(percent*255/100,37,55,71))
                    if(fromUser)TvPreferences.setCategoryOpacity(this@SettingsActivity,percent)
                }
                override fun onStartTrackingTouch(bar:SeekBar?){}
                override fun onStopTrackingTouch(bar:SeekBar?){}
            })
        }
        appearance.addView(opacity,LinearLayout.LayoutParams(-1,d(55)))
        appearance.addView(subtitle("Left / Right changes transparency. It never changes poster size or row position."))
        refreshGlass()
        opacityValue.text = this@SettingsActivity.getString(R.string.settings_opacity_percent, TvPreferences.categoryOpacity(this@SettingsActivity))
        panelPreview.setBackgroundColor(Color.argb(TvPreferences.categoryOpacity(this)*255/100,37,55,71))

        val parental=makePage("Parental Controls","Hide restricted categories from All, Search, Home and normal browsing.")
        addAction(parental,"Set or change parental PIN") {configureParentalPin()}
        addAction(parental,"🔒  Manage locked and hidden categories   ›") {configureLockedCategories()}
        parental.addView(subtitle("Open the manager, enter your PIN, choose a source and content type, then unlock any hidden category. Hidden titles are never included in search."))

        val advanced=makePage("Advanced & Data","Troubleshooting and local data management.")
        advanced.addView(AureaStyle.kicker(this,"MAINTENANCE"),LinearLayout.LayoutParams(-1,d(37)))
        addAction(advanced,"Export playback & appearance preferences") {
            exportPreferences.launch("aurea-preferences.json")
        }
        addAction(advanced,"Import preferences (no source credentials)") {
            importPreferences.launch(arrayOf("application/json","text/plain"))
        }
        advanced.addView(subtitle("Backups include local UI/player choices only; source login details, favorites and library databases are not exported."))
        addAction(advanced,"Clear Continue Watching") {
            TvUi.choices(this,"Clear watch history?",listOf("Keep history","Clear history")) {choice ->
                if(choice==1) {WatchHistory.clear(this);showMessage("Watch history cleared")}
            }
        }
        addAction(advanced,"Back to library") {finish()}
        fun firstFocusable(view:View):View? {
            if(view.visibility!=View.VISIBLE)return null
            if(view is android.view.ViewGroup) {
                for(i in 0 until view.childCount) {
                    val child=firstFocusable(view.getChildAt(i))
                    if(child!=null)return child
                }
            }
            return if(view.isFocusable)view else null
        }
        val tabs=listOf("▤   Library & Sources","▶   Playback & Guide","◈   Appearance",
            "♢   Parental Controls","☷   Advanced & Data")
        var selectedPage=-1
        fun selectPage(index:Int) {
            if(selectedPage==index)return // Do not reset scroll while returning from the content pane.
            selectedPage=index
            pages.forEachIndexed {i,page->page.visibility=if(i==index)View.VISIBLE else View.GONE}
            buttons.forEachIndexed {i,button->button.isSelected=i==index}
            pages[index].scrollTo(0,0)
        }
        tabs.forEachIndexed {index,label->
            val button=AureaStyle.listAction(this,label,14f).apply {
                // Moving Up/Down through Settings previews each page immediately.
                // Right re-enters the already opened page; OK is not required.
                setOnFocusChangeListener {_,focused ->
                    setTextColor(if(focused)TvUi.focusInk else TvUi.white)
                    if(focused)selectPage(index)
                }
                setOnClickListener {selectPage(index)}
                setOnKeyListener { _,key,event->
                    if(event.action==android.view.KeyEvent.ACTION_DOWN && key==android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                        firstFocusable(pages[index])?.requestFocus() ?: buttons[index].requestFocus()
                        true
                    } else false
                }
            }
            buttons.add(button)
            nav.addView(button,LinearLayout.LayoutParams(-1,d(50)).apply {bottomMargin=d(5)})
        }
        shell.addView(nav,LinearLayout.LayoutParams(d(234),-1))
        shell.addView(workspace,LinearLayout.LayoutParams(0,-1,1f))
        setContentView(shell)
        selectPage(0)
        refreshSourceLabel()
        buttons.first().requestFocus()
    }
    override fun onResume() {
        super.onResume()
        if(::currentSource.isInitialized) {
            refreshSourceLabel()
            if(::sourceSwitches.isInitialized)populateSourceSwitches()
        }
    }
    private fun populateSourceSwitches() {
        if(!::sourceSwitches.isInitialized)return
        sourceSwitches.removeAllViews()
        val saved=db.sources()
        saved.forEach {source ->
            val line=Switch(this).apply {
                MobileUi.styleSwitch(this)
                text="${source.name}  ·  ${source.type}"
                textSize=14f
                setTextColor(TvUi.white)
                isFocusable=true
                isChecked=SourceSelection.isEnabled(this@SettingsActivity,source.id)
                setPadding(TvUi.dp(this@SettingsActivity,8),0,TvUi.dp(this@SettingsActivity,12),0)
                setOnCheckedChangeListener {_,value ->
                    SourceSelection.setEnabled(this@SettingsActivity,db.sources(),source.id,value)
                    if(!value)SourceRefreshWorker.remove(this@SettingsActivity,source.id)
                    refreshSourceLabel()
                }
            }
            line.setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_list)
            sourceSwitches.addView(line,LinearLayout.LayoutParams(-1,TvUi.dp(this,51)).apply {
                bottomMargin=TvUi.dp(this@SettingsActivity,6)
            })
        }
    }
    /** A controlled diagnostic, not a background scan. Report only request
     * outcomes and counts, never a portal URL, MAC, token or title data.
     */
    private fun runVodDiagnostics() {
        val source=active() ?: return showMessage("Select a saved source first")
        if(source.type!=SourceType.STALKER) {
            showMessage("This check currently diagnoses Stalker VOD. Other playlist types are imported during source refresh.")
            return
        }
        lateinit var job:kotlinx.coroutines.Job
        val dialog=AlertDialog.Builder(this).setTitle("Checking VOD")
            .setMessage("Checking provider pages. This may take a minute.")
            .setNegativeButton("Cancel") {_,_->job.cancel()}.create()
        dialog.show()
        job=lifecycleScope.launch {
            val report=withContext(Dispatchers.IO) {
                val movieCategory=db.vodCategories(source.id,Kind.MOVIE).firstOrNull {it.id!="*" && it.id!="0"}?.id
                val seriesCategory=db.vodCategories(source.id,Kind.SERIES).firstOrNull {it.id!="*" && it.id!="0"}?.id
                val observed=withTimeoutOrNull(90_000L) {
                    StalkerProvider.shared(source).diagnoseVod(movieCategory,seriesCategory)
                } ?: "Provider check timed out."
                "VOD DIAGNOSTICS\n"+
                    "Indexed movies=${db.count(source.id,Kind.MOVIE)}, indexed series=${db.count(source.id,Kind.SERIES)} (not library totals)\n"+
                    "Browseable movie routes=${db.vodCategories(source.id,Kind.MOVIE).size}, "+
                    "series routes=${db.vodCategories(source.id,Kind.SERIES).size} (not provider category totals)\n"+
                    "Sampled category pages=${db.checkedVodRoutes(source.id).size} (first pages only)\n"+
                    "A mixed VOD total cannot be split accurately without type-specific provider counts or complete classification.\n"+observed
            }
            if(!isFinishing && !isDestroyed) {
                dialog.dismiss()
                AlertDialog.Builder(this@SettingsActivity).setTitle("VOD diagnostic report")
                    .setMessage(report)
                    .setNegativeButton("Close",null)
                    .setPositiveButton("Copy report") {_,_->
                        val clipboard=getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("VOD diagnostics",report))
                        showMessage("Report copied. No provider credentials are included.")
                    }.show()
            }
        }
        dialog.setOnCancelListener {job.cancel()}
    }

    private fun configureParentalPin() {
        val change={
            val field=EditText(this).apply {
                hint="New 4–8 digit PIN"
                inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            val dialog=AlertDialog.Builder(this).setTitle("Parental PIN").setView(field)
                .setNegativeButton("Cancel",null).setPositiveButton("Save",null).create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val pin=field.text.toString()
                    if(pin.length in 4..8 && pin.all(Char::isDigit)) {
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
                        lifecycleScope.launch {
                            val result=withContext(Dispatchers.Default) {
                                runCatching {ParentalControls.setPin(applicationContext,pin)}
                            }
                            if(!isFinishing && dialog.isShowing) {
                                dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                                if(result.isSuccess) {
                                    dialog.dismiss();showMessage("PIN saved. Choose categories to restrict.")
                                } else showMessage("Could not save parental PIN")
                            }
                        }
                    } else showMessage("PIN must contain 4–8 digits")
                }
            }
            dialog.show()
        }
        if(ParentalControls.configured(this))ParentalControls.askPin(this,"Current parental PIN") {
            change()
        } else change()
    }
    private fun configureLockedCategories() {
        if(!ParentalControls.configured(this))return showMessage("Create a parental PIN first")
        if(db.sources().isEmpty())return showMessage("Add a source first")
        startActivity(Intent(this,ParentalCategoryManagerActivity::class.java))
    }
    private fun subtitle(text:String)=TvUi.text(this,text,15f).apply {
        maxLines=4
        setTextColor(TvUi.grey)
        setPadding(0,TvUi.dp(this@SettingsActivity,12),0,TvUi.dp(this@SettingsActivity,16))
    }
    private fun section(text:String)=TvUi.text(this,text,18f,true).apply {
        setTextColor(TvUi.accent)
        setPadding(0,TvUi.dp(this@SettingsActivity,26),0,TvUi.dp(this@SettingsActivity,14))
    }
    private fun addAction(parent:LinearLayout,label:String,action:()->Unit) {
        parent.addView(AureaStyle.listAction(this,label,14.5f).apply {
            setOnClickListener {action()}
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,48)).apply {
            bottomMargin=TvUi.dp(this@SettingsActivity,4)
        })
    }
    private fun active():Source? {
        val list=db.sources()
        val selected=sourcePrefs.getLong("active_source_id",-1L)
        val available=SourceSelection.enabled(this,list)
        return available.firstOrNull{it.id==selected} ?: available.firstOrNull()
    }
    private fun refreshSourceLabel() {
        currentSource.text="Enabled: ${SourceSelection.enabled(this,db.sources()).size} of ${db.sources().size}  ·  Current: ${active()?.name ?: "None"}"
    }
    private fun guidePrefs()=getSharedPreferences("native_tv_epg",MODE_PRIVATE)
    private fun guideUrl(sourceId:Long):String = runCatching {
        CredentialVault.decrypt(guidePrefs().getString("xmltv_$sourceId","").orEmpty())
    }.getOrDefault("")
    private fun configureEpgUrl() {
        val source=active() ?: return showMessage("Select a playlist first")
        TvUi.textEntry(this,"XMLTV guide URL",guideUrl(source.id),"https://provider.example/guide.xml") {value ->
            if(value.isNotEmpty() && !Network.validHttp(value)) {
                showMessage("Use a complete HTTP or HTTPS XMLTV URL")
            } else {
                guidePrefs().edit().putString("xmltv_${source.id}",
                    if(value.isBlank())"" else CredentialVault.encrypt(value)).apply()
                Toast.makeText(this,"Guide URL saved",Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun importEpg() {
        val source=active() ?: return showMessage("Select a source first")
        val url=guideUrl(source.id)
        if(url.isBlank())return showMessage("Configure the XMLTV URL for this source first")
        val (dialog,_) =TvUi.progress(this,"Updating programme guide","Reading programme data…")
        lifecycleScope.launch {
            try {
                val count=XmltvImporter.import(source,db,url)
                dialog.dismiss()
                showMessage("Imported $count upcoming programme entries matched to saved Live TV channels.")
            } catch(error:Exception) {
                dialog.dismiss()
                showMessage("Guide import failed. Existing schedules remain unchanged. ${error.message?.take(110)}")
            }
        }
    }
    private fun refreshSource(source:Source) {
        val (dialog,progress)=TvUi.progress(this,"Refreshing ${source.name}","Connecting to playlist…")
        lifecycleScope.launch {
            try {
                val channels=repository.scan(source){_ ->progress.text="Updating live channels…"}
                if(source.type==SourceType.STALKER) {
                    withContext(Dispatchers.IO){db.invalidateStalkerVodVerification(source.id)}
                    progress.text="Checking library categories and totals…"
                    repository.prepareStalkerVod(source){state ->
                        progress.text="${state.stage} · ${state.requestsFinished}/${state.requestsPlanned} categories"
                    }
                }
                dialog.dismiss()
                sourcePrefs.edit().putLong("active_source_id",source.id)
                    .putLong("catalog_revision",sourcePrefs.getLong("catalog_revision",0L)+1L).apply()
                refreshSourceLabel()
                Toast.makeText(this@SettingsActivity,"Playlist updated · $channels channels",Toast.LENGTH_LONG).show()
            } catch(error:Exception) {
                dialog.dismiss()
                showMessage("Refresh failed. Existing library retained.")
            }
        }
    }
    private fun showMessage(message:String) {
        TvUi.message(this,"Settings",message)
    }
}
