package com.techgorb.iptv.nativeapp.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.CheckBox
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SourceActivity : AppCompatActivity() {
    private lateinit var db: TvDatabase
    private lateinit var repo: CatalogRepository
    private lateinit var url: EditText
    private lateinit var name: EditText
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var mac: EditText
    private lateinit var copy: TextView
    private lateinit var scan: TextView
    private lateinit var save: TextView
    private lateinit var status: TextView
    private lateinit var followRedirects: CheckBox
    private lateinit var allowInsecureHttp: CheckBox
    private lateinit var helpContent:TextView
    private lateinit var sourceFormView:View
    private val fieldGroups = mutableMapOf<View,LinearLayout>()
    private val orderedTypes = listOf(SourceType.STALKER,SourceType.XTREAM,SourceType.M3U)
    private val tabs = ArrayList<TextView>()
    private var type = SourceType.STALKER
    private var busy = false
    private var editing: Source? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = TvDatabase(this);repo = CatalogRepository(db)
        val editId = intent.getLongExtra("sourceId", -1L)
        if (editId > 0) editing = db.source(editId)
        val root = ScrollView(this).apply { setBackgroundColor(TvUi.background);isFillViewport=true }
        val content = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(TvUi.dp(this@SourceActivity,30),TvUi.dp(this@SourceActivity,18),TvUi.dp(this@SourceActivity,30),TvUi.dp(this@SourceActivity,22)) }
        root.addView(content)
        content.addView(TvUi.text(this,"YOUR SOURCES    /    CONNECTION",11f,true).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,31)))
        content.addView(TvUi.text(this,if(editing!=null) "Edit Source" else "Add Source",29f,true),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,42)))
        content.addView(TvUi.text(this,"Choose how to connect your IPTV service, then enter your details.",14f).apply {setTextColor(TvUi.grey);setPadding(0,0,0,TvUi.dp(this@SourceActivity,10))})
        val tabRow = TvUi.row(this)
        content.addView(tabRow, LinearLayout.LayoutParams(-1,TvUi.dp(this,80)).apply { bottomMargin=TvUi.dp(this@SourceActivity,10) })
        val protocolIcons=intArrayOf(
            com.techgorb.iptv.nativeapp.R.drawable.ic_protocol_stalker,
            com.techgorb.iptv.nativeapp.R.drawable.ic_protocol_xtream,
            com.techgorb.iptv.nativeapp.R.drawable.ic_protocol_m3u
        )
        listOf("Stalker Portal","Xtream Codes","M3U Playlist").forEachIndexed { i,label ->
            val b = TvUi.focusableText(this,label).apply {
                gravity=Gravity.CENTER_VERTICAL;textSize=15f
                setPadding(TvUi.dp(this@SourceActivity,16),0,TvUi.dp(this@SourceActivity,9),0)
                setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_source_tab)
                setCompoundDrawablesWithIntrinsicBounds(protocolIcons[i],0,0,0)
                compoundDrawablePadding=TvUi.dp(this@SourceActivity,11)
                maxLines=2
            }
            tabs.add(b)
            tabRow.addView(b,LinearLayout.LayoutParams(0,TvUi.dp(this,64),1f).apply {marginEnd=TvUi.dp(this@SourceActivity,5)})
            b.setOnClickListener { select(orderedTypes[i]) }
        }
        val formArea=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.TOP
        }
        val formPanel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.surface(this@SourceActivity,true,18)
            setPadding(TvUi.dp(this@SourceActivity,19),TvUi.dp(this@SourceActivity,15),
                TvUi.dp(this@SourceActivity,19),TvUi.dp(this@SourceActivity,18))
        }
        formPanel.addView(AureaStyle.kicker(this,"CONNECTION DETAILS"),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,34)))
        formArea.addView(formPanel,LinearLayout.LayoutParams(0,-2,2.25f).apply {
            rightMargin=TvUi.dp(this@SourceActivity,16)
        })
        val helpPanel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.backdrop(this@SourceActivity,true,17)
            setPadding(TvUi.dp(this@SourceActivity,19),TvUi.dp(this@SourceActivity,19),
                TvUi.dp(this@SourceActivity,17),TvUi.dp(this@SourceActivity,16))
        }
        helpPanel.addView(AureaStyle.kicker(this,"SETUP HELP"),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,39)))
        helpContent=TvUi.text(this,"",14f).apply {
            maxLines=12;setTextColor(TvUi.grey)
            setLineSpacing(TvUi.dp(this@SourceActivity,6).toFloat(),1.06f)
        }
        helpPanel.addView(helpContent,LinearLayout.LayoutParams(-1,-2))
        formArea.addView(helpPanel,LinearLayout.LayoutParams(0,-2,1f))
        content.addView(formArea,LinearLayout.LayoutParams(-1,-2))
        name=field(formPanel,"Source name", "My IPTV")
        url=field(formPanel,"Portal or playlist URL","").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_NEXT
        }
        username=field(formPanel,"Xtream username","")
        password=field(formPanel,"Xtream password","")
        password.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        // Never default to a random/generated device MAC: Stalker providers typically
        // authorize the subscriber's registered STB MAC, which can differ from this TV.
        mac=field(formPanel,"Stalker MAC (the full address registered with your provider)","")
        mac.hint="00:1A:79:XX:XX:XX (enter your own full MAC)"
        mac.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        fieldGroups[mac]?.addView(TvUi.text(this,
            "Use the MAC registered with your provider.",
            12.5f).apply { setTextColor(TvUi.grey); setPadding(0,0,0,TvUi.dp(this@SourceActivity,7)) })
        copy=button(formPanel,"Copy MAC") {
            val address = MacAddress.normalize(mac.text.toString())
            if (address == null) {
                showError("Enter a six-byte MAC address, for example 00:1A:79:12:34:56")
            } else {
                mac.setText(address)
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("IPTV MAC", address))
                Toast.makeText(this,"MAC copied",Toast.LENGTH_SHORT).show()
            }
        }
        followRedirects=CheckBox(this).apply { isChecked=true; visibility=View.GONE }
        allowInsecureHttp=CheckBox(this).apply { isChecked=false; visibility=View.GONE }
        formPanel.addView(TvUi.text(this,
            "AUREA automatically follows provider redirects and uses the protocol entered for the source. HTTPS is never silently downgraded.",
            12f).apply { setTextColor(TvUi.grey) },LinearLayout.LayoutParams(-1,-2))
        status=TvUi.text(this,"Connect to a playlist you are authorized to use.",13f).apply { setTextColor(TvUi.grey);setPadding(0,16,0,16) }
        formPanel.addView(status)
        scan=button(formPanel,if(editing!=null) "Save & scan  →" else "Save & scan  →") { submit(true) }
        // One primary action stays visibly distinct; secondary rows remain flat.
        scan.setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_home_search)
        save=button(formPanel,if(editing!=null) "Save without refreshing" else "Save for later") { submit(false) }
        button(formPanel,"Cancel") { finish() }
        // A compact left rail leaves the main canvas for the setup cards and help.
        val shell=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;setBackgroundColor(TvUi.background)}
        val aside=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(TvUi.dp(this@SourceActivity,21),TvUi.dp(this@SourceActivity,38),TvUi.dp(this@SourceActivity,12),0)
            background=AureaStyle.surface(this@SourceActivity, elevated=false, radius=0)
        }
        aside.addView(TvUi.text(this,"AUREA  /  CONNECT",12f,true).apply {
            setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,74)))
        aside.addView(TvUi.text(this,if(editing!=null)"Your playlist,\nyour rules" else "Your TV.\nYour way.",25f,true).apply {
            maxLines=3
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,120)))
        aside.addView(TvUi.text(this,"LIVE TV   ·   MOVIES   ·   SERIES",12f).apply {
            maxLines=2;setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,57)))
        aside.addView(TvUi.text(this,"Stalker · Xtream · M3U",13f).apply {
            maxLines=5;setTextColor(TvUi.grey)
        })
        shell.addView(aside,LinearLayout.LayoutParams(TvUi.dp(this,148),-1))
        shell.addView(root,LinearLayout.LayoutParams(0,-1,1f))
        sourceFormView=shell
        setContentView(shell)
        editing?.let { old ->
            name.setText(old.name)
            url.setText(old.server)
            username.setText(old.username)
            password.setText(old.password)
            mac.setText(old.mac)
            followRedirects.isChecked=old.followRedirects
            allowInsecureHttp.isChecked=old.allowInsecureHttp
        }
        select(editing?.type ?: SourceType.STALKER)
        if(editing?.credentialRecoveryNeeded==true)
            status.text="Saved credentials could not be decrypted. Re-enter the missing connection fields before saving."
        tabs[orderedTypes.indexOf(editing?.type ?: SourceType.STALKER)].requestFocus()
    }
    private fun field(parent:LinearLayout,label:String,initial:String): EditText {
        val group=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        group.addView(TvUi.text(this,label,15f).apply { setTextColor(TvUi.grey) })
        val f=EditText(this).apply {
            id=View.generateViewId();setSingleLine(true);setText(initial);setSelectAllOnFocus(true)
            setTextColor(TvUi.white);setHintTextColor(TvUi.grey)
            textSize=16f;isFocusable=true;isFocusableInTouchMode=true
            setPadding(TvUi.dp(this@SourceActivity,12),0,TvUi.dp(this@SourceActivity,12),0)
            setBackgroundResource(com.techgorb.iptv.nativeapp.R.drawable.tv_focus_field)
            imeOptions=EditorInfo.IME_ACTION_NEXT
            setOnEditorActionListener { v,action,_ ->
                if(action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_DONE) {
                    v.focusSearch(View.FOCUS_DOWN)?.requestFocus();true
                } else false
            }
        }
        group.addView(f,LinearLayout.LayoutParams(-1,TvUi.dp(this,46)).apply { bottomMargin=TvUi.dp(this@SourceActivity,11) })
        parent.addView(group)
        fieldGroups[f]=group
        return f
    }
    private fun button(parent:LinearLayout, text:String,action:()->Unit):TextView {
        val btn=TvUi.focusableText(this,text,14f).apply {
            id=View.generateViewId();gravity=Gravity.CENTER;setOnClickListener { if(!busy) action() }
        }
        parent.addView(btn,LinearLayout.LayoutParams(-1,TvUi.dp(this,42)).apply { bottomMargin=TvUi.dp(this@SourceActivity,8) })
        return btn
    }
    private fun select(value:SourceType) {
        type=value
        fieldGroups[username]?.visibility=if(value==SourceType.XTREAM) View.VISIBLE else View.GONE
        fieldGroups[password]?.visibility=if(value==SourceType.XTREAM) View.VISIBLE else View.GONE
        fieldGroups[mac]?.visibility=if(value==SourceType.STALKER) View.VISIBLE else View.GONE
        copy.visibility=if(value==SourceType.STALKER) View.VISIBLE else View.GONE
        helpContent.text=when(value) {
            SourceType.STALKER -> "1  Enter the portal address supplied by your service.\n\n2  Enter the full registered MAC address.\n\n3  Select Connect to scan the library."
            SourceType.XTREAM -> "1  Enter the server address.\n\n2  Add the username and password from your provider.\n\n3  Connect and index the library."
            SourceType.M3U -> "1  Paste the direct HTTP(S) playlist URL.\n\n2  Choose a source name.\n\n3  Connect and import available channels."
        }
        // The selected tab is indicated by a label, not a filled blue block which can obscure text.
        tabs.forEachIndexed { i,t ->
            val selected=orderedTypes[i]==value
            t.isSelected=selected
            t.text=listOf("STALKER PORTAL\nURL + registered MAC", "XTREAM CODES\nHost + login", "M3U PLAYLIST\nPlaylist URL")[i]
            t.setTextColor(if(t.hasFocus())TvUi.focusInk else if(selected)TvUi.accent else TvUi.grey)
            t.setOnFocusChangeListener {_,focused ->
                t.setTextColor(if(focused)TvUi.focusInk else if(orderedTypes[i]==type)TvUi.accent else TvUi.grey)
            }
            t.setTypeface(null,if(selected)android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        val order=buildList<View> {
            add(name);add(url)
            if(value==SourceType.XTREAM) {add(username);add(password)}
            if(value==SourceType.STALKER) {add(mac);add(copy)}
            add(scan);add(save)
        }
        // Explicit Android-native nextFocus for every visible control, including MAC -> Copy -> Scan.
        order.forEachIndexed { i,v ->
            if(v.id==View.NO_ID) v.id=View.generateViewId()
            v.nextFocusDownId=order.getOrNull(i+1)?.id ?: v.id
            v.nextFocusUpId=order.getOrNull(i-1)?.id ?: tabs[orderedTypes.indexOf(value)].id
        }
        tabs.forEachIndexed { i,v ->
            v.nextFocusDownId=name.id
            v.nextFocusUpId=v.id
            v.nextFocusRightId=tabs.getOrNull(i+1)?.id ?: v.id
            v.nextFocusLeftId=tabs.getOrNull(i-1)?.id ?: v.id
        }
    }
    private fun submit(withScan:Boolean) {
        if(busy)return
        val endpoint=url.text.toString().trim()
        val endpointUrl=if(type==SourceType.M3U)
            com.techgorb.iptv.nativeapp.provider.PlaylistUrls.parse(
                com.techgorb.iptv.nativeapp.provider.PlaylistUrls.normalizeM3uEndpoint(endpoint)).url else endpoint
        val embeddedCredentials=if(type==SourceType.XTREAM)
            com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer.xtreamCredentials(endpoint) else "" to ""
        val xtreamUsername=username.text.toString().trim().ifBlank { embeddedCredentials.first }
        val xtreamPassword=password.text.toString().ifBlank { embeddedCredentials.second }
        val normalizedServer=when(type) {
            SourceType.XTREAM -> com.techgorb.iptv.nativeapp.provider.ProviderUrlNormalizer.normalizeXtreamServer(endpoint)
            SourceType.M3U -> com.techgorb.iptv.nativeapp.provider.PlaylistUrls.normalizeM3uEndpoint(endpoint)
            SourceType.STALKER -> Network.normalize(endpoint)
        }
        if(!Network.validHttp(Network.normalize(endpointUrl))) {
            showError("Enter a complete provider address beginning with http:// or https://. Credential-bearing M3U and Xtream URLs are supported.");return
        }
        if(type==SourceType.XTREAM && (xtreamUsername.isBlank() || xtreamPassword.isBlank())) { showError("Enter username and password, or paste a full Xtream API URL containing both");return }
        val validatedMac = if (type == SourceType.STALKER) MacAddress.normalize(mac.text.toString()) else null
        if (type == SourceType.STALKER && validatedMac == null) {
            showError("Enter a six-byte Stalker MAC address (for example 00:1A:79:12:34:56). " +
                "Paste the MAC address from your IPTV portal or another player; colons, dashes, periods and 12 hexadecimal characters are accepted.")
            return
        }
        if (validatedMac != null) mac.setText(validatedMac)
        busy=true;scan.isEnabled=false;save.isEnabled=false
        // Show a calm inline status rather than a blocking system dialog that
        // exposes provider request numbers and internal category IDs.
        status.visibility=View.VISIBLE
        status.text=if(withScan) "Connecting and preparing your library…" else "Saving source…"
        // While scanning, use a dedicated lightweight TV dashboard. Real phases
        // are shown instead of an invented percentage or fabricated title counts.
        val progressLabel=if(withScan)showScanDashboard() else status
        val wasEditing=editing!=null
        lifecycleScope.launch {
            var savedId:Long?=null
            try {
                val pending=Source(
                    id=editing?.id ?: 0L,
                    name=name.text.toString().ifBlank { type.name }, type=type,
                    server=Network.normalize(normalizedServer), username=xtreamUsername,
                    password=xtreamPassword, mac=validatedMac.orEmpty(),
                    m3uMode=editing?.m3uMode ?: "auto",
                    followRedirects=true,
                    allowInsecureHttp=true)
                val id=withContext(Dispatchers.IO) {
                    if(editing!=null) { db.updateSource(pending); pending.id } else db.saveSource(pending)
                }
                savedId=id
                val src=pending.copy(id=id)
                // Retrying after a failed first scan must UPDATE this source,
                // not create another duplicate row with the same credentials.
                editing=src
                scan.text="Save & scan  →"
                save.text="Save without refreshing"
                // A failed scan still leaves the saved settings and earlier working catalog intact.
                getSharedPreferences("native_tv_sources",MODE_PRIVATE).edit()
                    .putLong("active_source_id",id).apply()
                if(withScan) {
                    repo.scan(src) { message -> withContext(Dispatchers.Main) {
                        // Display provider-neutral scan progress, not account details.
                        progressLabel.text=message
                    } }
                    getSharedPreferences("native_tv_sources",MODE_PRIVATE).let {prefs ->
                        prefs.edit().putLong("catalog_revision",prefs.getLong("catalog_revision",0L)+1L).apply()
                    }
                    if(src.type==SourceType.STALKER) {
                        progressLabel.text="Discovering Movies and Series category pages…"
                        if(wasEditing)withContext(Dispatchers.IO) {
                            db.invalidateStalkerVodVerification(id)
                        }
                        // Do not stop after an arbitrary 15–55 second timeout:
                        // an unfinished directory would leave setup counts incomplete.
                        val discovery=repo.prepareStalkerVod(src) { progress -> withContext(Dispatchers.Main) {
                            progressLabel.text=buildString {
                                append("${progress.stage} · ${progress.requestsFinished}/${progress.requestsPlanned} categories")
                                append("\n${progress.movies} movie previews · ${progress.series} series previews")
                                if(progress.retryableFailures>0) append("\n${progress.retryableFailures} categories remain retryable")
                            }
                        } }
                        StalkerCatalogIndexWorker.schedule(this@SourceActivity, id)
                        val provider=withContext(Dispatchers.IO){db.providerVodTotals(id)}
                        showReadySummary(provider,id,src.type,discovery)
                    } else {
                        showReadySummary(withContext(Dispatchers.IO){db.providerVodTotals(id)},id,src.type)
                    }
                } else {
                    finish()
                }
            } catch (e:Exception) {
                if(withScan && ::sourceFormView.isInitialized)setContentView(sourceFormView)
                if(savedId!=null) {
                    // Never show raw exceptions: provider/network messages may
                    // contain sensitive URLs, MACs or bearer tokens. Distinguish
                    // redirect/handshake failures from account authorization.
                    val reason=when(type) {
                        SourceType.STALKER -> stalkerFailureAdvice(e)
                        SourceType.M3U -> m3uFailureAdvice(e)
                        SourceType.XTREAM -> "Some Xtream module responses may be unavailable or incomplete. Check the credentials and refresh again."
                    }
                    TvUi.message(this@SourceActivity,"Couldn't update the library",
                        "The source was saved, and earlier content was preserved. $reason")
                } else showError("Could not save source. Please check the URL and try again.")
            }
            finally { busy=false;scan.isEnabled=true;save.isEnabled=true }
        }
    }
    /** Original mockup's scanner layout, with actual progress phases but no fake %.
     * Indeterminate animation is Android's system drawable, not a custom GPU effect. */
    private fun showScanDashboard():TextView {
        val base=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_VERTICAL
            setBackgroundColor(TvUi.background)
            setPadding(TvUi.dp(this@SourceActivity,78),TvUi.dp(this@SourceActivity,24),
                TvUi.dp(this@SourceActivity,78),TvUi.dp(this@SourceActivity,24))
        }
        base.addView(AureaStyle.kicker(this,"AUREA TV    /    CONNECTING"),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,48)))
        base.addView(TvUi.text(this,"Building your library",34f,true),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,59)))
        base.addView(TvUi.text(this,"Reading the categories and titles available from your source.",15f).apply {
            maxLines=2;setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,56)))
        val card=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=AureaStyle.backdrop(this@SourceActivity,true,20)
            setPadding(TvUi.dp(this@SourceActivity,28),TvUi.dp(this@SourceActivity,26),
                TvUi.dp(this@SourceActivity,28),TvUi.dp(this@SourceActivity,25))
        }
        card.addView(TvUi.text(this,name.text.toString().ifBlank {type.name},23f,true),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,49)))
        val phase=TvUi.text(this,"Connecting to the source…",16f).apply {
            setTextColor(TvUi.accent);maxLines=3
        }
        card.addView(phase,LinearLayout.LayoutParams(-1,TvUi.dp(this,75)))
        card.addView(ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate=true
            progressTintList=android.content.res.ColorStateList.valueOf(TvUi.accent)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,7)))
        card.addView(TvUi.text(this,"Connecting   ·   Importing   ·   Preparing catalogue",13f).apply {
            setTextColor(TvUi.grey);maxLines=2
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,47)).apply {
            topMargin=TvUi.dp(this@SourceActivity,12)
        })
        base.addView(card,LinearLayout.LayoutParams(-1,TvUi.dp(this,245)).apply {
            topMargin=TvUi.dp(this@SourceActivity,20)
        })
        base.addView(TvUi.text(this,"Only actual provider counts are shown when the scan finishes.",13f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,54)).apply {
            topMargin=TvUi.dp(this@SourceActivity,12)
        })
        setContentView(base)
        return phase
    }
    private fun showReadySummary(totals:TvDatabase.ProviderVodTotals,sourceId:Long,sourceType:SourceType,
        discovery:CatalogRepository.VodIndexProgress?=null) {
        val screen=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER_VERTICAL
            setBackgroundColor(TvUi.background)
            setPadding(TvUi.dp(this@SourceActivity,60),TvUi.dp(this@SourceActivity,28),
                TvUi.dp(this@SourceActivity,60),TvUi.dp(this@SourceActivity,28))
        }
        screen.addView(TvUi.text(this,if(discovery?.retryableFailures?.let {it>0}==true) "Your library is ready to browse" else "Your library is ready",32f,true),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,64)))
        screen.addView(TvUi.text(this,"Connection complete. Here is what is available to browse.",14f).apply {
            setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,65)))
        val fmt=java.text.NumberFormat.getIntegerInstance()
        fun total(value:Long?,estimated:Boolean):String = when {
            value==null -> "Not reported"
            estimated -> "${fmt.format(value)} (estimated)"
            else -> fmt.format(value)
        }
        // Keep provider-reported module totals, overlapping category estimates,
        // and actual locally indexed unique titles visibly distinct.
        val rawIndexedLive=db.countBrowseTitles(sourceId,Kind.LIVE)
        val indexedMovies=db.countBrowseTitles(sourceId,Kind.MOVIE)
        val indexedSeries=db.countBrowseTitles(sourceId,Kind.SERIES)
        val estimates=db.categoryTotalSummary(sourceId)
        val providerCounts=CatalogCountPresentation.ProviderCounts(totals.vod,totals.series,
            totals.vodEstimated,totals.seriesEstimated,totals.movie,totals.movieEstimated)
        val liveLine=CatalogCountPresentation.forKind(sourceType,Kind.LIVE,rawIndexedLive,providerCounts,estimates)
        val movieLine=CatalogCountPresentation.forKind(sourceType,Kind.MOVIE,indexedMovies,providerCounts,estimates)
        val seriesLine=CatalogCountPresentation.forKind(sourceType,Kind.SERIES,indexedSeries,providerCounts,estimates)
        val counts=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL}
        listOf(
            "Live TV" to liveLine.value,
            "Movies" to movieLine.value,
            "Series" to seriesLine.value
        ).forEachIndexed {index,(title,value) ->
            counts.addView(AureaStyle.countTile(this,title,value),
                LinearLayout.LayoutParams(0,TvUi.dp(this,119),1f).apply {
                    if(index!=2)rightMargin=TvUi.dp(this@SourceActivity,13)
                })
        }
        screen.addView(AureaStyle.kicker(this,"YOUR CATALOGUE"),
            LinearLayout.LayoutParams(-1,TvUi.dp(this,40)))
        screen.addView(counts,LinearLayout.LayoutParams(-1,TvUi.dp(this,122)).apply {
            bottomMargin=TvUi.dp(this@SourceActivity,16)
        })
        listOf(liveLine.detail,movieLine.detail,seriesLine.detail).forEach { detail ->
            screen.addView(TvUi.text(this,detail,12f).apply {setTextColor(TvUi.grey)},
                LinearLayout.LayoutParams(-1,TvUi.dp(this,24)))
        }
        CatalogCountPresentation.combinedVod(providerCounts)?.let { combined ->
            screen.addView(TvUi.text(this,"Mixed VOD total: ${combined.value} · ${combined.detail}",12f).apply {
                maxLines=2;setTextColor(TvUi.grey)
            },LinearLayout.LayoutParams(-1,TvUi.dp(this,42)))
        }
        val directory=db.rawVodDirectory(sourceId).size
        val checked=db.checkedVodRoutes(sourceId).size
        screen.addView(TvUi.text(this,
            if(directory==0) "The provider did not expose a VOD category directory. You can retry discovery from Refresh."
            else "$checked/$directory category first pages verified. Remaining titles are fetched progressively as you browse; the app does not download the full catalogue during setup.",13f).apply {
            maxLines=3;setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,TvUi.dp(this,58)))
        val proceed=AureaStyle.primaryAction(this,"Enter library  →",16f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {finish()}
        }
        screen.addView(proceed,LinearLayout.LayoutParams(TvUi.dp(this,265),TvUi.dp(this,54)))
        setContentView(screen)
        proceed.requestFocus()
    }

    private fun stalkerFailureAdvice(error:Throwable):String {
        val reasons=generateSequence(error) {it.cause}.take(5)
            .mapNotNull{it.message}.joinToString(" ").lowercase()
        return when {
            reasons.contains("authorization") || reasons.contains("profile was rejected") ->
                "The portal was contacted, but the MAC/profile was rejected. Check the MAC registered with your provider."
            reasons.contains("handshake") || reasons.contains("portal") ->
                "The Stalker handshake did not complete. Check whether the original address currently redirects to the working portal."
            reasons.contains("timeout") || reasons.contains("connect") || reasons.contains("unable to resolve host") ->
                "The server could not be reached. Check the source hostname, network and provider status."
            else -> "The provider did not finish responding. Check the portal connection and try refreshing again."
        }
    }
    private fun m3uFailureAdvice(error:Throwable):String {
        val detail=generateSequence(error) {it.cause}.take(4)
            .mapNotNull {it.message}.joinToString(" ").lowercase()
        return when {
            "no #extinf" in detail || "no playable" in detail ->
                "The URL did not return an IPTV channel list. Verify that it is the full M3U playlist URL, not a single video stream."
            "http 401" in detail || "http 403" in detail ->
                "The playlist server rejected the request. Check the playlist access and any required request headers."
            else -> "The playlist could not be read completely. Check the link, network connection, and provider access."
        }
    }

    private fun showError(message:String) {TvUi.message(this,"Playlist setup",message)}
}
