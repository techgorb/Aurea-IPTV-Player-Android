package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.app.AlertDialog
import android.widget.EditText
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.data.CatalogRepository
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceRefreshWorker
import com.techgorb.iptv.nativeapp.data.SourceHealth
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.StalkerCatalogIndexWorker
import com.techgorb.iptv.nativeapp.data.TvDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Local-first source management, intentionally separate from online auth. */
class SourceManagerActivity:AppCompatActivity() {
    private lateinit var database:TvDatabase
    private lateinit var sourceList:RecyclerView
    private lateinit var sourceAdapter:TvListAdapter<Source>
    private lateinit var detail:LinearLayout
    private var selectedId=-1L
    private var firstAction:TextView?=null
    private fun d(n:Int)=TvUi.dp(this,n)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        database=TvDatabase(this)
        selectedId=savedInstanceState?.getLong("source_id",-1L) ?: -1L
        val root=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setBackgroundColor(TvUi.background)
            setPadding(d(33),d(23),d(33),d(27))
        }
        root.addView(AureaStyle.kicker(this,"SETTINGS   /   LIBRARY"),LinearLayout.LayoutParams(-1,d(31)))
        root.addView(TvUi.text(this,"Your sources",30f,true),LinearLayout.LayoutParams(-1,d(52)))
        root.addView(TvUi.text(this,"Manage connections, refresh your library or disable a source.",14f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,d(40)))
        val columns=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        val left=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(d(9),d(9),d(16),d(10))
            background=AureaStyle.backdrop(this@SourceManagerActivity,false,16)
        }
        left.addView(AureaStyle.kicker(this,"SAVED PLAYLISTS"),LinearLayout.LayoutParams(-1,d(39)))
        sourceList=TvUi.paneList(this).apply {setBackgroundColor(android.graphics.Color.TRANSPARENT)}
        sourceAdapter=TvListAdapter(label={src->
            (if(SourceSelection.isEnabled(this,src.id))"●  " else "○  ")+src.name+"  ·  "+src.type.name
        },onClick={src->
            selectedId=src.id
            renderDetails(src)
            firstAction?.requestFocus()
        },compactPlain=true)
        sourceList.adapter=sourceAdapter
        left.addView(sourceList,LinearLayout.LayoutParams(-1,0,1f))
        left.addView(AureaStyle.action(this,"+  Add IPTV source",14f).apply {
            setOnClickListener {startActivity(Intent(this@SourceManagerActivity,SourceActivity::class.java))}
        },LinearLayout.LayoutParams(-1,d(50)))
        detail=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(d(24),d(20),d(24),d(22))
            background=AureaStyle.backdrop(this@SourceManagerActivity,false,16)
        }
        columns.addView(left,LinearLayout.LayoutParams(d(350),-1).apply {rightMargin=d(15)})
        columns.addView(detail,LinearLayout.LayoutParams(0,-1,1f))
        root.addView(columns,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
    }
    override fun onResume() {
        super.onResume()
        refresh()
    }
    private fun refresh() {
        val saved=database.sources()
        sourceAdapter.submit(saved)
        val selected=saved.firstOrNull {it.id==selectedId} ?: saved.firstOrNull()
        selectedId=selected?.id ?: -1L
        renderDetails(selected)
    }
    private fun configurePlaybackNetwork(source:Source) {
        val prefs=getSharedPreferences("native_tv_playback_network",MODE_PRIVATE)
        TvUi.choices(this,"Player connection · ${source.name}",listOf(
            "Use Aurea player user agent",
            "Use VLC-compatible user agent",
            "Custom user agent…",
            "${if(prefs.getBoolean("allow_cross_protocol_${source.id}",com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.CROSS_PROTOCOL_DEFAULT))"Disable" else "Enable"} cross-protocol redirects (advanced)"
        )) {option ->
            when(option) {
                0 -> prefs.edit().remove("user_agent_${source.id}").apply()
                1 -> prefs.edit().putString("user_agent_${source.id}","VLC/3.0.20 LibVLC/3.0.20").apply()
                2 -> {
                    val field=EditText(this).apply {
                        setSingleLine(true)
                        setText(prefs.getString("user_agent_${source.id}",""))
                        hint="Custom player user agent"
                    }
                    AlertDialog.Builder(this).setTitle("Custom player user agent").setView(field)
                        .setNegativeButton("Cancel",null).setPositiveButton("Save") {_,_ ->
                            val agent=field.text.toString().trim()
                            if(agent.length in 1..150 && !agent.contains('\r') && !agent.contains('\n'))
                                prefs.edit().putString("user_agent_${source.id}",agent).apply()
                            else TvUi.message(this,"Invalid user agent","Enter 1–150 characters on a single line")
                        }.show()
                }
                3 -> prefs.edit().putBoolean("allow_cross_protocol_${source.id}",
                    !prefs.getBoolean("allow_cross_protocol_${source.id}",com.techgorb.iptv.nativeapp.provider.IptvPlaybackFactory.CROSS_PROTOCOL_DEFAULT)).apply()
            }
        }
    }
    private fun configureDownloadNetwork(source:Source) {
        val prefs=getSharedPreferences("native_tv_playback_network",MODE_PRIVATE)
        val key="download_user_agent_${source.id}"
        val current=prefs.getString(key,"").orEmpty()
        TvUi.choices(this,"Download connection · ${source.name}",listOf(
            "Use captured Xtream download profile (default)",
            "Match player user agent",
            "Custom download user agent…"
        )) { option ->
            when(option) {
                0 -> prefs.edit().remove(key).apply()
                1 -> prefs.edit().putString(key,"@MATCH_PLAYER").apply()
                2 -> {
                    val field=EditText(this).apply {
                        setSingleLine(true)
                        setText(current.takeUnless { it=="@MATCH_PLAYER" })
                        hint="Custom download user agent"
                    }
                    AlertDialog.Builder(this).setTitle("Custom download user agent").setView(field)
                        .setNegativeButton("Cancel",null).setPositiveButton("Save") {_,_ ->
                            val agent=field.text.toString().trim()
                            if(agent.length in 1..150 && !agent.contains('\r') && !agent.contains('\n'))
                                prefs.edit().putString(key,agent).apply()
                            else TvUi.message(this,"Invalid user agent","Enter 1–150 characters on a single line")
                        }.show()
                }
            }
        }
    }

    private fun renderDetails(source:Source?) {
        detail.removeAllViews()
        firstAction=null
        if(source==null) {
            detail.addView(TvUi.text(this,"No saved sources",19f,true))
            detail.addView(TvUi.text(this,"Choose Add IPTV source to begin.",14f))
            return
        }
        if(source.credentialRecoveryNeeded) {
            detail.addView(TvUi.text(this,"Connection credentials need to be re-entered. Use Edit source connection.",14f).apply {
                setTextColor(TvUi.accent)
            },LinearLayout.LayoutParams(-1,d(65)))
        }
        detail.addView(AureaStyle.kicker(this,"SOURCE DETAILS"),LinearLayout.LayoutParams(-1,d(38)))
        detail.addView(TvUi.text(this,source.name,25f,true).apply {maxLines=2},LinearLayout.LayoutParams(-1,d(66)))
        detail.addView(TvUi.text(this,"${source.type}  ·  ${if(SourceSelection.isEnabled(this,source.id))"Enabled" else "Disabled"}",13f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,d(43)))
        fun action(title:String,click:()->Unit) {
            val button=AureaStyle.listAction(this,title,14.5f).apply {setOnClickListener {click()}}
            if(firstAction==null)firstAction=button
            detail.addView(button,LinearLayout.LayoutParams(-1,d(48)).apply {bottomMargin=d(4)})
        }
        action("✓  Use as current source") {
            getSharedPreferences("native_tv_sources",MODE_PRIVATE).edit().putLong("active_source_id",source.id).apply()
            renderDetails(source)
        }
        action(if(SourceSelection.isEnabled(this,source.id))"Disable this source" else "Enable this source") {
            SourceSelection.setEnabled(this,database.sources(),source.id,!SourceSelection.isEnabled(this,source.id))
            refresh()
        }
        action("✎  Edit source connection") {
            startActivity(Intent(this,SourceActivity::class.java).putExtra("sourceId",source.id))
        }
        action("Playback connection options") {configurePlaybackNetwork(source)}
        action("Download connection options") {configureDownloadNetwork(source)}
        action("Test connection · no rescan") {
            val (dialog,progress)=TvUi.progress(this,"Checking source","Testing connection without refreshing library…")
            lifecycleScope.launch {
                val result=SourceHealth.test(source,applicationContext)
                if (!isFinishing && !isDestroyed) {
                    if (dialog.isShowing) dialog.dismiss()
                    TvUi.message(this@SourceManagerActivity,"Source connection",result)
                }
            }
        }
        action("↻  Refresh source library") {refreshLibrary(source)}
        action("Remove source…") {
            TvUi.choices(this,"Remove ${source.name}?",listOf("Cancel","Remove source and its local content")) {option->
                if(option==1)lifecycleScope.launch {
                    SourceSelection.forget(this@SourceManagerActivity,database.sources(),source.id)
                    withContext(Dispatchers.IO){database.removeSource(source.id)}
                    getSharedPreferences("native_tv_epg",MODE_PRIVATE).edit().remove("xmltv_${source.id}").apply()
                    SourceRefreshWorker.remove(this@SourceManagerActivity,source.id)
                    WatchHistory.removeSource(this@SourceManagerActivity,source.id)
                    getSharedPreferences("native_tv_parental",MODE_PRIVATE).edit()
                        .remove("locked_${source.id}").apply()
                    val pref=getSharedPreferences("native_tv_sources",MODE_PRIVATE)
                    if(pref.getLong("active_source_id",-1L)==source.id)pref.edit().remove("active_source_id").apply()
                    selectedId=-1L
                    refresh()
                }
            }
        }
    }
    private fun refreshLibrary(source:Source) {
        val (dialog,message)=TvUi.progress(this,"Updating ${source.name}","Connecting to source…")
        lifecycleScope.launch {
            try {
                val repository=CatalogRepository(database)
                val result=repository.scan(source) {_ -> message.text="Refreshing Live TV and categories…"}
                if(source.type==SourceType.STALKER) {
                    withContext(Dispatchers.IO){database.invalidateStalkerVodVerification(source.id)}
                    repository.prepareStalkerVod(source){progress ->
                        message.text="${progress.stage} · ${progress.requestsFinished}/${progress.requestsPlanned} categories"
                    }
                    StalkerCatalogIndexWorker.schedule(this@SourceManagerActivity, source.id)
                }
                dialog.dismiss()
                TvUi.message(this@SourceManagerActivity,"Source updated","${result} live channels. Your previous data is preserved.")
            } catch(_:Exception) {
                dialog.dismiss()
                TvUi.message(this@SourceManagerActivity,"Refresh failed","Existing library retained. Check source connectivity.")
            }
        }
    }
    override fun onKeyDown(keyCode:Int,event:KeyEvent?):Boolean {
        if(keyCode==KeyEvent.KEYCODE_DPAD_RIGHT && sourceList.hasFocus()) {
            firstAction?.requestFocus();return true
        }
        if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT && detail.hasFocus()) {
            val index=sourceAdapter.indexOf {it.id==selectedId}.coerceAtLeast(0)
            sourceAdapter.focusIndex(sourceList,index)
            return true
        }
        return super.onKeyDown(keyCode,event)
    }
    override fun onSaveInstanceState(outState:Bundle) {
        outState.putLong("source_id",selectedId)
        super.onSaveInstanceState(outState)
    }
}
