package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import coil.transform.CircleCropTransformation
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TMDB details block shared by the movie and series screens:
 * matched title, facts, overview, trailer (played in the app), a cast rail with
 * photos, and "More like this" posters (only titles your own sources have).
 */
object TmdbExtrasView {

    /** Full details into [container] (the container is cleared first). */
    fun renderFull(activity: AppCompatActivity, container: LinearLayout, metadata: TmdbClient.Metadata,
                   item: MediaEntry, sectionLabel: String, bleedDp: Int = 0, onRefix: () -> Unit) {
        container.removeAllViews()
        addHeader(activity, container, metadata, sectionLabel)
        if (metadata.overview.isNotBlank()) container.addView(MobileUi.text(activity, metadata.overview, 13f).apply { setTextColor(MobileUi.TEXT) }, lp(activity, 9))
        if (metadata.genres.isNotBlank()) container.addView(MobileUi.text(activity, "Genres · ${metadata.genres}", 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 8))
        if (metadata.director.isNotBlank()) container.addView(MobileUi.text(activity,
            (if (item.kind == Kind.SERIES) "Created by · " else "Director · ") + metadata.director, 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 6))
        val extrasHost = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        container.addView(extrasHost, LinearLayout.LayoutParams(-1, -2))
        if (bleedDp > 0) letRailsReachEdges(container)
        container.addView(TmdbFixMatch.link(activity, item, onRefix))
        container.addView(MobileUi.text(activity, "Metadata and images provided by TMDB", 9.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 7))
        renderExtras(activity, extrasHost, metadata, item, fallbackCast = metadata.cast, bleedDp = bleedDp)
    }

    /** Short version for screens where an episode list needs the space; "More" opens the full block. */
    fun renderCompact(activity: AppCompatActivity, container: LinearLayout, metadata: TmdbClient.Metadata,
                      item: MediaEntry, sectionLabel: String, showMore: Boolean = true, onRefix: () -> Unit) {
        container.removeAllViews()
        addHeader(activity, container, metadata, sectionLabel)
        if (metadata.overview.isNotBlank()) container.addView(MobileUi.text(activity, metadata.overview, 12.5f).apply {
            setTextColor(MobileUi.TEXT); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        }, lp(activity, 7))
        if (showMore) container.addView(MobileUi.text(activity, "More · cast, trailer, similar titles  ▾", 12f, true).apply {
            setTextColor(MobileUi.ACCENT); setPadding(0, MobileUi.dp(activity, 8), 0, MobileUi.dp(activity, 2))
            isClickable = true
            setOnClickListener { showFullSheet(activity, metadata, item, sectionLabel, onRefix) }
        })
    }

    /**
     * The rest of the TMDB details for below an episode list: genres, trailer, cast,
     * "More like this", fix match and the TMDB credit (title and plot sit above).
     */
    fun renderBelow(activity: AppCompatActivity, container: LinearLayout, metadata: TmdbClient.Metadata,
                    item: MediaEntry, bleedDp: Int, onRefix: () -> Unit) {
        container.removeAllViews()
        container.clipChildren = false; container.clipToPadding = false
        if (metadata.genres.isNotBlank()) container.addView(MobileUi.text(activity, "Genres · ${metadata.genres}", 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 4))
        if (metadata.director.isNotBlank()) container.addView(MobileUi.text(activity,
            (if (item.kind == Kind.SERIES) "Created by · " else "Director · ") + metadata.director, 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 6))
        val extrasHost = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        container.addView(extrasHost, LinearLayout.LayoutParams(-1, -2))
        container.addView(TmdbFixMatch.link(activity, item, onRefix))
        container.addView(MobileUi.text(activity, "Metadata and images provided by TMDB", 9.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 7))
        if (bleedDp > 0) letRailsReachEdges(container)
        renderExtras(activity, extrasHost, metadata, item, fallbackCast = metadata.cast, bleedDp = bleedDp)
    }

    private fun showFullSheet(activity: AppCompatActivity, metadata: TmdbClient.Metadata, item: MediaEntry,
                              sectionLabel: String, onRefix: () -> Unit) {
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = MobileUi.dp(activity, 18); setPadding(p, p / 2, p, p)
        }
        val scroll = android.widget.ScrollView(activity).apply { addView(body) }
        val dialog = TvAlertBuilder(activity).setView(scroll).setNegativeButton("Close", null).create()
        renderFull(activity, body, metadata, item, sectionLabel, bleedDp = 18) { dialog.dismiss(); onRefix() }
        dialog.show()
    }

    /** "Matched: Oppenheimer (2023)" so you can see TMDB picked the right title. */
    private fun addHeader(activity: AppCompatActivity, container: LinearLayout, metadata: TmdbClient.Metadata, sectionLabel: String) {
        container.addView(MobileUi.text(activity, sectionLabel, 10.5f, true).apply { setTextColor(MobileUi.ACCENT) })
        val year = metadata.releaseDate.take(4)
        container.addView(MobileUi.text(activity, metadata.title + if (year.isNotBlank()) "  ($year)" else "", 16f, true).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }, lp(activity, 5))
        val rating = when {
            metadata.rating <= 0.0 -> ""
            metadata.voteCount >= 20 -> "★ ${"%.1f".format(metadata.rating)} · ${metadata.voteCount} votes"
            else -> "★ ${"%.1f".format(metadata.rating)}"
        }
        val facts = listOf(rating, metadata.runtime).filter { it.isNotBlank() }.joinToString("   ·   ")
        if (facts.isNotBlank()) container.addView(MobileUi.text(activity, facts, 12f, true).apply { setTextColor(MobileUi.ACCENT) }, lp(activity, 4))
    }

    private fun renderExtras(activity: AppCompatActivity, container: LinearLayout, metadata: TmdbClient.Metadata,
                             item: MediaEntry, fallbackCast: String, bleedDp: Int) {
        activity.lifecycleScope.launch {
            val extras = withContext(Dispatchers.IO) { TmdbClient.extras(activity, metadata.tmdbId, metadata.mediaType) }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (extras == null) {
                if (fallbackCast.isNotBlank()) container.addView(MobileUi.text(activity, "Cast · $fallbackCast", 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 7))
                return@launch
            }
            extras.trailerKey?.let { key ->
                container.addView(MobileUi.button(activity, "▶\uFE0E  Watch trailer") { TrailerActivity.open(activity, key, metadata.title) }.apply {
                    // TV: Up goes to the page's Play button (not the nearest small icon above).
                    if (TvFocus.isTvContextPublic(activity)) setOnKeyListener { v, code, event ->
                        if (code != android.view.KeyEvent.KEYCODE_DPAD_UP) return@setOnKeyListener false
                        val play = v.rootView.findViewWithTag<android.view.View>(TvDetailsLayout.PLAY_TAG)?.takeIf { it.isShown }
                            ?: return@setOnKeyListener false
                        if (event.action == android.view.KeyEvent.ACTION_DOWN) play.requestFocus()
                        true
                    }
                },
                    LinearLayout.LayoutParams(-1, MobileUi.dp(activity, 42)).apply { topMargin = MobileUi.dp(activity, 11) })
            }
            if (extras.cast.isNotEmpty()) {
                container.addView(MobileUi.text(activity, "CAST", 10f, true).apply { setTextColor(MobileUi.ACCENT) }, lp(activity, 13))
                container.addView(castRail(activity, extras.cast, bleedDp), bleed(activity, bleedDp, 7))
            } else if (fallbackCast.isNotBlank()) {
                container.addView(MobileUi.text(activity, "Cast · $fallbackCast", 11.5f).apply { setTextColor(MobileUi.MUTED) }, lp(activity, 7))
            }
            val kind = if (metadata.mediaType == "tv") Kind.SERIES else Kind.MOVIE
            val available = withContext(Dispatchers.IO) {
                runCatching {
                    CatalogDatabase(activity).use { db ->
                        val sources = SourceSelection.enabled(activity, db.sources()).ifEmpty { listOfNotNull(db.source(item.sourceId)) }
                        val budget = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.Budget(12, interactive = true, label = "more_like_this")
                        val out = ArrayList<Pair<MediaEntry, String>>()
                        for (rec in extras.recommendationItems) {
                            if (out.size >= 12) break
                            val hit = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.find(activity, db, sources, kind, rec.title, rec.year, budget) ?: continue
                            if (out.none { it.first.uid == hit.uid } && hit.uid != item.uid) out += hit to rec.posterUrl
                        }
                        budget.report(activity)
                        out
                    }
                }.getOrDefault(emptyList())
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (available.isNotEmpty()) {
                container.addView(MobileUi.text(activity, "MORE LIKE THIS · IN YOUR LIBRARY", 10f, true).apply { setTextColor(MobileUi.ACCENT) }, lp(activity, 14))
                container.addView(posterRail(activity, available, bleedDp), bleed(activity, bleedDp, 7))
            }
        }
    }

    private fun castRail(activity: AppCompatActivity, cast: List<TmdbClient.CastMember>, bleedDp: Int): HorizontalScrollView {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val size = MobileUi.dp(activity, 76)
        cast.take(15).forEach { person ->
            val cell = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                // Tap an actor: everything they're in that your sources have.
                if (person.personId > 0L) { isClickable = true; isFocusable = true; setOnClickListener { PersonActivity.open(activity, person.personId, person.name) } }
            }
            val photo = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(MobileUi.PANEL_ALT) }
                contentDescription = person.name
            }
            // Small (185 px) photos, loaded only as the row scrolls into view.
            if (person.photoUrl.isNotBlank()) photo.load(person.photoUrl) { crossfade(true); transformations(CircleCropTransformation()) }
            cell.addView(photo, LinearLayout.LayoutParams(size, size))
            cell.addView(MobileUi.text(activity, person.name, 11f, true).apply {
                gravity = Gravity.CENTER; setLines(2); ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(MobileUi.dp(activity, 86), -2).apply { topMargin = MobileUi.dp(activity, 5) })
            // Always one line (blank when unknown), so every cast card is the same height.
            cell.addView(MobileUi.text(activity, person.character, 10f).apply {
                gravity = Gravity.CENTER; setLines(1); ellipsize = TextUtils.TruncateAt.END; setTextColor(MobileUi.MUTED)
            }, LinearLayout.LayoutParams(MobileUi.dp(activity, 86), -2))
            row.addView(cell, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = MobileUi.dp(activity, 8) })
        }
        return railScroll(activity, row, bleedDp)
    }

    /** Poster row the same size as Home's rows. */
    fun posterRail(activity: AppCompatActivity, items: List<Pair<MediaEntry, String>>, bleedDp: Int = 0): HorizontalScrollView {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val w = MobileUi.dp(activity, 126); val h = MobileUi.dp(activity, 180)
        items.forEach { (entry, tmdbPoster) ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; isClickable = true; isFocusable = true
                tag = "title:${entry.sourceId}:${entry.kind.name}:${entry.uid}"   // to find it again after a refresh
                setOnClickListener { open(activity, entry) }
            }
            val frame = FrameLayout(activity).apply { background = MobileUi.card(activity, 12); clipToOutline = true }
            val poster = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT); contentDescription = entry.name }
            val url = entry.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: tmdbPoster.takeIf { it.isNotBlank() }
            if (url != null) poster.load(url) { crossfade(true) }
            frame.addView(poster, FrameLayout.LayoutParams(-1, -1))
            tile.addView(frame, LinearLayout.LayoutParams(w, h))
            tile.addView(MobileUi.text(activity, entry.name, 11.5f, true).apply {
                setLines(2); ellipsize = TextUtils.TruncateAt.END; setTextColor(Color.WHITE)
                setPadding(MobileUi.dp(activity, 3), MobileUi.dp(activity, 5), MobileUi.dp(activity, 3), 0)
            }, LinearLayout.LayoutParams(w, -2))
            row.addView(tile, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = MobileUi.dp(activity, 9) })
        }
        return railScroll(activity, row, bleedDp)
    }

    /** Horizontal row that scrolls under the page margins to the screen edge, first item lined up with the text. */
    private fun railScroll(activity: AppCompatActivity, row: LinearLayout, bleedDp: Int) = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = android.view.View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(MobileUi.dp(activity, bleedDp), 0, MobileUi.dp(activity, bleedDp), 0)
        addView(row)
    }

    /**
     * Rails use negative side margins; let the page containers draw them past their padding,
     * up to the nearest scrolling container. That one keeps clipping: a scroll view is the
     * column's edge, and without it the rails (whose rows are far wider than the screen) draw
     * over whatever sits beside the column, e.g. the episode list on a landscape series page.
     */
    private fun letRailsReachEdges(container: LinearLayout) {
        var v: android.view.ViewParent? = container
        repeat(4) {
            val group = v as? android.view.ViewGroup ?: return
            if (group is android.widget.ScrollView || group is androidx.core.widget.NestedScrollView) {
                group.clipChildren = true; return
            }
            group.clipChildren = false; group.clipToPadding = false
            v = group.parent
        }
    }

    private fun bleed(activity: AppCompatActivity, bleedDp: Int, top: Int) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = MobileUi.dp(activity, top)
        leftMargin = -MobileUi.dp(activity, bleedDp); rightMargin = -MobileUi.dp(activity, bleedDp)
    }

    private fun lp(activity: AppCompatActivity, top: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, top) }

    fun open(activity: AppCompatActivity, item: MediaEntry) {
        val intent = if (item.kind == Kind.SERIES) Intent(activity, MobileSeriesActivity::class.java)
            .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
            .putExtra("categoryId", item.categoryId).putExtra("title", item.name)
        else Intent(activity, MobileVodDetailsActivity::class.java)
            .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid).putExtra("kind", item.kind.name)
        activity.startActivity(intent)
    }
}
