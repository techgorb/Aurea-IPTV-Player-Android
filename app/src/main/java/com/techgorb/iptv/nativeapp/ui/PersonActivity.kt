package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import coil.transform.CircleCropTransformation
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.ProviderTitleLookup
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * An actor or director (from a cast row): photo, short biography, and every movie
 * and series of theirs that your own sources have. Newest first.
 */
class PersonActivity : AppCompatActivity() {
    companion object {
        fun open(context: Context, personId: Long, name: String) {
            if (personId <= 0L) return
            context.startActivity(Intent(context, PersonActivity::class.java).putExtra("personId", personId).putExtra("name", name))
        }
    }

    private lateinit var body: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val personId = intent.getLongExtra("personId", 0L)
        if (personId <= 0L) { finish(); return }
        val name = intent.getStringExtra("name").orEmpty()
        val dp = { v: Int -> MobileUi.dp(this, v) }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(90))
            clipChildren = false; clipToPadding = false
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(MobileUi.BG); clipToPadding = false; addView(body) }
        body.addView(MobileUi.button(this, "‹  Back") { finish() }, LinearLayout.LayoutParams(-2, dp(44)))
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val photo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MobileUi.PANEL_ALT) }
        }
        head.addView(photo, LinearLayout.LayoutParams(dp(96), dp(96)))
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0) }
        titles.addView(MobileUi.text(this, name, 22f, true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
        val facts = MobileUi.text(this, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        titles.addView(facts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(head, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val bio = MobileUi.text(this, "", 13f).apply {
            setTextColor(MobileUi.TEXT); maxLines = 4; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE
            setOnClickListener { maxLines = if (maxLines == 4) Int.MAX_VALUE else 4 }
        }
        body.addView(bio, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        status = MobileUi.text(this, "Finding their titles in your sources…", 12.5f).apply { setTextColor(MobileUi.MUTED) }
        body.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        val shell = FrameLayout(this).apply { setBackgroundColor(MobileUi.BG) }
        shell.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        setContentView(shell)

        lifecycleScope.launch {
            val person = withContext(Dispatchers.IO) {
                TmdbClient.json(this@PersonActivity, "person/$personId", mapOf("append_to_response" to "combined_credits"))
            }
            if (isFinishing || isDestroyed) return@launch
            if (person == null) { status.text = TmdbClient.lastError ?: "Couldn't load from TMDB."; return@launch }
            TmdbClient.profileUrl(person.optString("profile_path")).takeIf { it.isNotBlank() }?.let { url ->
                photo.load(url) { crossfade(true); transformations(CircleCropTransformation()) }
            }
            val born = person.optString("birthday").take(4)
            facts.text = listOf(person.optString("known_for_department").let { if (it == "Acting") "Actor" else if (it == "Directing") "Director" else it },
                if (born.isNotBlank()) "Born $born" else "", person.optString("place_of_birth")).filter { it.isNotBlank() }.joinToString(" · ")
            person.optString("biography").takeIf { it.isNotBlank() }?.let { bio.text = it; bio.visibility = View.VISIBLE }
            // Rails fill in as titles are found (local ones at once, portal ones one by one).
            val rails = LinearLayout(this@PersonActivity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
            body.addView(rails, LinearLayout.LayoutParams(-1, -2))
            var lastShown = 0L
            val (movies, series) = withContext(Dispatchers.IO) {
                inLibrary(person) { m, s ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - lastShown > 700L) {
                        lastShown = now
                        withContext(Dispatchers.Main) {
                            if (!isFinishing && !isDestroyed && (m.isNotEmpty() || s.isNotEmpty())) {
                                status.text = "Finding more of their titles…"
                                showRails(rails, m, s)
                            }
                        }
                    }
                }
            }
            if (isFinishing || isDestroyed) return@launch
            status.visibility = View.GONE
            showRails(rails, movies, series)
            if (movies.isEmpty() && series.isEmpty()) {
                status.text = "None of their titles are in your sources yet."; status.visibility = View.VISIBLE
                return@launch
            }
            body.addView(MobileUi.text(this@PersonActivity, "Information and images provided by TMDB", 9.5f).apply { setTextColor(MobileUi.MUTED) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }
    }

    /**
     * Rails are redrawn as more titles are found. The selection stays on the same title, at the
     * same place on the screen (it used to jump to the biography above), and the page doesn't move.
     */
    private fun showRails(host: LinearLayout, movies: List<Pair<MediaEntry, String>>, series: List<Pair<MediaEntry, String>>) {
        val focus = currentFocus
        val inRails = focus != null && generateSequence(focus as View?) { it.parent as? View }.any { it === host }
        val key = if (inRails) generateSequence(focus as View?) { it.parent as? View }
            .firstOrNull { (it.tag as? String)?.startsWith("title:") == true }?.tag as? String else null
        val keyView = key?.let { k -> host.findViewWithTag<View>(k) }
        val oldX = keyView?.let { IntArray(2).also { a -> it.getLocationInWindow(a) }[0] } ?: 0
        val pageScroll = host.parent?.parent as? android.widget.ScrollView
        val pageY = pageScroll?.scrollY ?: 0
        if (inRails) {
            // Hold the selection on the rails' box while the tiles are replaced.
            host.isFocusable = true; host.isFocusableInTouchMode = true
            host.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
            host.requestFocus()
        }
        host.removeAllViews()
        if (movies.isNotEmpty()) addRail(host, "MOVIES · IN YOUR LIBRARY · ${movies.size}", movies)
        if (series.isNotEmpty()) addRail(host, "SERIES · IN YOUR LIBRARY · ${series.size}", series)
        if (!inRails) return
        host.post {
            pageScroll?.scrollTo(0, pageY)
            val tile = key?.let { host.findViewWithTag<View>(it) }
            if (tile != null) {
                val rail = generateSequence(tile.parent as? View) { it.parent as? View }
                    .firstOrNull { it is android.widget.HorizontalScrollView } as? android.widget.HorizontalScrollView
                val now = IntArray(2).also { tile.getLocationInWindow(it) }[0]
                rail?.scrollBy(now - oldX, 0)
                tile.requestFocus()
            } else {
                host.getFocusables(View.FOCUS_FORWARD).firstOrNull { it !== host }?.requestFocus()
            }
            host.isFocusable = false; host.isFocusableInTouchMode = false
            pageScroll?.scrollTo(0, pageY)
        }
    }

    private fun addRail(body: LinearLayout, title: String, items: List<Pair<MediaEntry, String>>) {
        body.addView(MobileUi.text(this, title, 10.5f, true).apply { setTextColor(MobileUi.ACCENT) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(this@PersonActivity, 20) })
        body.addView(TmdbExtrasView.posterRail(this, items, 20), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(this@PersonActivity, 8)
            leftMargin = -MobileUi.dp(this@PersonActivity, 20); rightMargin = -MobileUi.dp(this@PersonActivity, 20)
        })
    }

    /** Their credits (acting, or directing for directors), newest first, kept when your sources have them. */
    private suspend fun inLibrary(
        person: JSONObject,
        onProgress: suspend (List<Pair<MediaEntry, String>>, List<Pair<MediaEntry, String>>) -> Unit = { _, _ -> }
    ): Pair<List<Pair<MediaEntry, String>>, List<Pair<MediaEntry, String>>> {
        val credits = person.optJSONObject("combined_credits") ?: return emptyList<Pair<MediaEntry, String>>() to emptyList()
        val director = person.optString("known_for_department") == "Directing"
        val rows = ArrayList<JSONObject>()
        // Acting credits: leave out cameos, guest spots, voice dubs, appearances as
        // themselves and bit parts, which made films they're not really in show up here.
        credits.optJSONArray("cast")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)
            ?.takeIf { com.techgorb.iptv.nativeapp.data.TmdbCredits.isRealRole(it, it.optString("media_type") == "tv") }?.let(rows::add) }
        credits.optJSONArray("crew")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.takeIf { it.optString("job") == "Director" || director && it.optString("department") == "Directing" }?.let(rows::add) }
        val items = rows.mapNotNull { r ->
            val type = r.optString("media_type").takeIf { it == "movie" || it == "tv" } ?: return@mapNotNull null
            val title = r.optString("title").ifBlank { r.optString("name") }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val date = r.optString("release_date").ifBlank { r.optString("first_air_date") }
            TmdbClient.ListItem(r.optLong("id"), type, title, date.take(4), TmdbClient.posterUrl(r.optString("poster_path"))) to date
        }.distinctBy { "${it.first.mediaType}/${it.first.tmdbId}" }.sortedByDescending { it.second }.map { it.first }
        val movies = ArrayList<Pair<MediaEntry, String>>(); val series = ArrayList<Pair<MediaEntry, String>>()
        CatalogDatabase(this).use { db ->
            val sources = SourceSelection.enabled(this, db.sources())
            val budget = ProviderTitleLookup.Budget(60, interactive = true, label = "actor_page")
            val list = items.take(80)
            // Newest first is kept by slotting each hit at its credit position.
            val movieAt = java.util.TreeMap<Int, Pair<MediaEntry, String>>(); val seriesAt = java.util.TreeMap<Int, Pair<MediaEntry, String>>()
            val visible = { m: Collection<Pair<MediaEntry, String>> ->
                HiddenContentStore.visible(this, m.map { it.first }).let { vis -> m.filter { it.first in vis } } }
            ProviderTitleLookup.findEach(this, db, sources,
                list.map { Triple(if (it.mediaType == "tv") Kind.SERIES else Kind.MOVIE, it.title, it.year) }, budget, 80,
                // A same-title film whose provider cast doesn't name this person is another film.
                person = person.optString("name")) { i, hit ->
                val it = list[i]
                if (it.mediaType == "tv") seriesAt[i] = hit to it.posterUrl else movieAt[i] = hit to it.posterUrl
                onProgress(visible(movieAt.values), visible(seriesAt.values))
            }
            movies += movieAt.values; series += seriesAt.values
            budget.report(this)
        }
        return HiddenContentStore.visible(this, movies.map { it.first }).let { vis -> movies.filter { it.first in vis } } to
            HiddenContentStore.visible(this, series.map { it.first }).let { vis -> series.filter { it.first in vis } }
    }
}
