package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TvDatabase
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.XtreamVodExtensionPolicy
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lightweight, TV-first detail view. Artwork is decoded once and bounded in size. */
class VodDetailsActivity:AppCompatActivity() {
    private lateinit var database:TvDatabase
    private lateinit var item:MediaEntry
    private fun d(n:Int)=TvUi.dp(this,n)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        database=TvDatabase(this)
        val sourceId=intent.getLongExtra("sourceId",-1L)
        val id=intent.getStringExtra("id").orEmpty()
        val uid=intent.getStringExtra("uid") ?: id
        val kind=runCatching {Kind.valueOf(intent.getStringExtra("kind") ?: "MOVIE")}.getOrDefault(Kind.MOVIE)
        val stored=database.mediaById(sourceId,kind,uid)
        item=stored ?: MediaEntry(sourceId,id,kind,
            intent.getStringExtra("categoryId").orEmpty(),intent.getStringExtra("categoryName").orEmpty(),
            intent.getStringExtra("name").orEmpty(),intent.getStringExtra("url").orEmpty(),
            artwork=intent.getStringExtra("artwork").orEmpty(),
            stalkerMeta=intent.getStringExtra("stalkerMeta").orEmpty(),uid=uid)
        if(database.source(sourceId)==null) {finish();return}
        if(ParentalControls.needsUnlock(this,sourceId,item.kind,item.categoryId)) {
            setContentView(TvUi.text(this,"Restricted content · Enter PIN to continue",17f).apply {
                gravity=Gravity.CENTER
                setBackgroundColor(TvUi.background)
            })
        }
        ParentalControls.requireUnlock(this,sourceId,item.kind,item.categoryId) {showDetails()}
    }
    private fun resolveBackdrop(value:String):String? {
        if(value.isBlank())return null
        if(value.startsWith("https://") || value.startsWith("http://"))return value
        val sourceUrl=database.source(item.sourceId)?.server ?:return null
        return runCatching {
            val base=java.net.URI(sourceUrl)
            val resolved=if(value.startsWith("//"))"${base.scheme}:$value" else base.resolve(value).toString()
            resolved.takeIf {it.startsWith("http://") || it.startsWith("https://")}
        }.getOrNull()
    }
    /** Cinematic but bounded: one low-resolution backdrop and one portrait poster.
     * No animated blur or background video preview on a details screen. */
    private fun showDetails() {
        val info=VodMetadata.parse(item.stalkerMeta)
        val base=FrameLayout(this).apply {setBackgroundColor(TvUi.background)}
        val backdrop=resolveBackdrop(info.backdrop)
            ?:item.artwork.takeIf {it.startsWith("https://") || it.startsWith("http://")}
        if(backdrop!=null)base.addView(ImageView(this).apply {
            scaleType=ImageView.ScaleType.CENTER_CROP
            alpha=0.48f
            load(backdrop) {size(TvUi.dp(this@VodDetailsActivity,960).coerceAtMost(1920),TvUi.dp(this@VodDetailsActivity,540).coerceAtMost(1080));crossfade(false)}
        },FrameLayout.LayoutParams(-1,-1))
        base.addView(View(this).apply {
            setBackgroundColor(Color.argb(188,11,13,16))
        },FrameLayout.LayoutParams(-1,-1))
        val body=LinearLayout(this).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(d(54),d(23),d(53),d(24))
        }
        val details=LinearLayout(this).apply {orientation=LinearLayout.VERTICAL}
        details.addView(AureaStyle.kicker(this,
            if(item.kind==Kind.SERIES)"AUREA TV   /   SERIES" else "AUREA TV   /   MOVIES"),
            LinearLayout.LayoutParams(-1,d(33)))
        details.addView(TvUi.text(this,item.name,43f,true).apply {
            maxLines=2
            setLineSpacing(d(2).toFloat(),1.0f)
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=d(16)})
        val tokens=listOfNotNull(
            info.year.takeIf {it.isNotBlank()},
            info.rating.takeIf {it.isNotBlank() && it!="0"}?.let {"★ $it"},
            info.duration.takeIf {it.isNotBlank()},
            item.categoryName.takeIf {it.isNotBlank()})
        details.addView(TvUi.text(this,tokens.joinToString("    ·    "),13f).apply {
            maxLines=2;setTextColor(TvUi.accent)
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=d(18)})
        val description=info.description.ifBlank {
            if(item.kind==Kind.SERIES) "Choose a season to start watching." else "Ready to play."
        }
        details.addView(TvUi.text(this,description,15f).apply {
            maxLines=5;ellipsize=android.text.TextUtils.TruncateAt.END
            setTextColor(TvUi.white)
            setLineSpacing(d(3).toFloat(),1.05f)
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=d(14)})
        if(info.genres.isNotBlank())details.addView(TvUi.text(this,"GENRES    ${info.genres}",12.5f).apply {
            maxLines=2;setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=d(9)})
        if(info.cast.isNotBlank())details.addView(TvUi.text(this,"CAST    ${info.cast}",12.5f).apply {
            maxLines=2;setTextColor(TvUi.grey)
        },LinearLayout.LayoutParams(-1,-2).apply {bottomMargin=d(20)})
        val buttons=LinearLayout(this).apply {orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        fun action(label:String,width:Int,click:()->Unit):TextView=AureaStyle.action(this,label,15f).apply {
            gravity=Gravity.CENTER
            setOnClickListener {click()}
            buttons.addView(this,LinearLayout.LayoutParams(d(width),d(49)).apply {rightMargin=d(10)})
        }
        // Resume is the primary action once the viewer has an unfinished item.
        // Movies save a title cursor; series save a particular episode cursor.
        val recentEpisode=if(item.kind==Kind.SERIES)WatchHistory.list(this).firstOrNull {entry ->
            entry.sourceId==item.sourceId && entry.kind==Kind.SERIES.name &&
                (entry.parentId==item.uid || entry.parentId==item.id) &&
                entry.position>=5_000L && (entry.duration<=0L || entry.position<entry.duration*95L/100L)
        } else null
        val movieCursor=if(item.kind==Kind.MOVIE)
            WatchHistory.resume(this,item.sourceId,item.uid,item.kind.name,item.id) else 0L
        val canContinue=movieCursor>=5_000L || recentEpisode!=null
        val primary=action(if(canContinue)"↻  Continue watching" else
            if(item.kind==Kind.SERIES)"▶  Browse episodes" else "▶  Play",208) {
            when {
                recentEpisode!=null -> continueSeries(recentEpisode)
                movieCursor>=5_000L -> startSelected(forceResume=true)
                else -> startSelected(startFromBeginning=item.kind==Kind.MOVIE)
            }
        }
        primary.background=AureaStyle.focusBackground(this,13)
        if(canContinue) {
            if(item.kind==Kind.SERIES)action("Episodes",122) {startSelected()}
            else action("Start over",122) {startSelected(startFromBeginning=true)}
        }
        val favorite=action(if(database.favorite(item))"♥  Favorite" else "♡  Favorite",150) {}
        favorite.setOnClickListener {
            val saved=database.toggleFavorite(item)
            favorite.text=if(saved)"♥  Favorite" else "♡  Favorite"
            Toast.makeText(this,if(saved)"Added to favorites" else "Removed from favorites",Toast.LENGTH_SHORT).show()
        }
        details.addView(buttons,LinearLayout.LayoutParams(-1,d(56)).apply {topMargin=d(14)})
        details.addView(TvUi.text(this,
            if(item.kind==Kind.SERIES)"Continue your last episode or browse seasons · Back returns to your library"
            else "OK to play · Back to return to your library",11.5f).apply {
            setTextColor(TvUi.grey);maxLines=2
        },LinearLayout.LayoutParams(-1,-2).apply {topMargin=d(15)})
        body.addView(ScrollView(this).apply {
            isFillViewport=false
            isVerticalScrollBarEnabled=false
            addView(details)
        },LinearLayout.LayoutParams(0,-2,1f))
        if(item.artwork.startsWith("https://") || item.artwork.startsWith("http://")) {
            val cover=ImageView(this).apply {
                scaleType=ImageView.ScaleType.CENTER_CROP
                background=AureaStyle.surface(this@VodDetailsActivity,true,12)
                clipToOutline=true
                load(item.artwork) {size(TvUi.dp(this@VodDetailsActivity,360).coerceAtMost(720),TvUi.dp(this@VodDetailsActivity,540).coerceAtMost(1080));crossfade(false)}
                isFocusable=false
            }
            body.addView(cover,LinearLayout.LayoutParams(d(214),d(321)).apply {leftMargin=d(38)})
        }
        base.addView(body,FrameLayout.LayoutParams(-1,-1))
        setContentView(base)
        primary.requestFocus()
        // Use the provider detail response to select stream ID and container extension before constructing the movie request.
        // This runs after the details page is visible and never blocks the Play action.
        prefetchXtreamMovieExtension()
    }
    private fun prefetchXtreamMovieExtension() {
        val current = item
        val source = database.source(current.sourceId) ?: return
        val hasVerifiedXtreamApi = XtreamM3uApiCapability.providerSource(this, source) != null
        if (!XtreamVodExtensionPolicy.shouldPrefetch(hasVerifiedXtreamApi, current.kind)) return
        lifecycleScope.launch {
            val refreshed = try {
                withContext(Dispatchers.IO) {
                    XtreamM3uApiCapability.refreshMediaExtension(this@VodDetailsActivity, source, current)?.also {
                        database.putMedia(listOf(it))
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The player retains its one-shot 404 extension-recovery path.
                null
            } ?: return@launch
            if (!isFinishing && !isDestroyed && item.sourceId == current.sourceId && item.uid == current.uid) {
                item = refreshed
            }
        }
    }
    private fun continueSeries(history:WatchHistory.Entry) {
        // Episodes already cached locally can resume immediately. The player
        // uses the saved playback position for this exact episode identity.
        val episode=database.mediaById(item.sourceId,Kind.SERIES,history.id)
        if(episode!=null && episode.parentId.isNotBlank() &&
            (episode.parentId==item.uid || episode.parentId==item.id)) {
            startActivity(Intent(this,PlayerActivity::class.java)
                .putExtra("sourceId",episode.sourceId).putExtra("uid",episode.uid)
                .putExtra("id",episode.id).putExtra("extension",episode.extension).putExtra("kind",Kind.SERIES.name)
                .putExtra("categoryId",item.categoryId).putExtra("name",episode.name)
                .putExtra("parentId",episode.parentId)
                .putExtra("stalkerMeta",episode.stalkerMeta)
                .putExtra("forceResume",true))
        } else {
            // We must never fabricate an episode playback URL if a portal has
            // not cached the selected episode yet. Find it after paging loads.
            startActivity(Intent(this,SeriesEpisodesActivity::class.java)
                .putExtra("sourceId",item.sourceId).putExtra("uid",item.uid)
                .putExtra("id",item.id).putExtra("kind",Kind.SERIES.name)
                .putExtra("categoryId",item.categoryId).putExtra("categoryName",item.categoryName)
                .putExtra("name",item.name)
                .putExtra("artwork",item.artwork).putExtra("stalkerMeta",item.stalkerMeta)
                .putExtra("resume_episode_uid",history.id))
        }
    }
    private fun startSelected(startFromBeginning:Boolean=false,forceResume:Boolean=false) {
        if(item.kind==Kind.SERIES && item.parentId.isBlank()) {
            startActivity(Intent(this,SeriesEpisodesActivity::class.java)
                .putExtra("sourceId",item.sourceId).putExtra("uid",item.uid)
                .putExtra("id",item.id).putExtra("kind",item.kind.name).putExtra("extension",item.extension)
                .putExtra("categoryId",item.categoryId).putExtra("categoryName",item.categoryName)
                .putExtra("name",item.name)
                .putExtra("artwork",item.artwork).putExtra("stalkerMeta",item.stalkerMeta))
        } else {
            startActivity(Intent(this,PlayerActivity::class.java)
                .putExtra("sourceId",item.sourceId).putExtra("uid",item.uid)
                .putExtra("id",item.id).putExtra("kind",item.kind.name).putExtra("extension",item.extension)
                .putExtra("categoryId",item.categoryId).putExtra("name",item.name)
                .putExtra("parentId",item.parentId)
                .putExtra("stalkerMeta",item.stalkerMeta)
                .putExtra("startFromBeginning",startFromBeginning)
                .putExtra("forceResume",forceResume))
        }
    }
}
