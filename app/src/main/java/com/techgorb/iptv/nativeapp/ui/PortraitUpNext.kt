package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.ProviderTitleLookup
import com.techgorb.iptv.nativeapp.data.Source

import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbEpisodes
import com.techgorb.iptv.nativeapp.data.TmdbSettings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phone player in portrait (video on top, details below, like YouTube): what to watch next,
 * right under the title.
 *
 * - Series: the season's episodes as a list (picture, number, name, short summary), the
 *   playing one marked; season chips above when there are several. Tap one to play it.
 *   A long season (a daily show) shows 30 at a time around the playing episode, with
 *   "Earlier episodes" / "More episodes".
 * - Movies (TMDB set up): the other parts of its film series that are in your sources
 *   (sequel / prequel, in release order), then "More like this" from your sources.
 *   Tap one to play it.
 *
 * Everything loads after the video has started, one small request at a time.
 */
class PortraitUpNext(
    private val activity: AppCompatActivity,
    private val db: CatalogDatabase,
    private val play: (MediaEntry) -> Unit
) {
    private var job: Job? = null
    private var namesJob: Job? = null
    private val tmdbNames = HashMap<String, Pair<String, String>>()   // uid → (name, summary)
    private fun dp(v: Int) = MobileUi.dp(activity, v)

    fun clear() { job?.cancel(); namesJob?.cancel() }

    // ---------------------------------------------------------------- series

    fun showEpisodes(host: LinearLayout, source: Source, current: MediaEntry) {
        clear()
        host.removeAllViews()
        if (current.kind != Kind.SERIES || current.parentId.isBlank()) { host.visibility = View.GONE; return }
        host.visibility = View.VISIBLE
        val header = sectionTitle("EPISODES")
        host.addView(header)
        val chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val chipScroll = HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(chips); visibility = View.GONE
        }
        host.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        host.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        list.addView(muted("Loading episodes…"))
        job = activity.lifecycleScope.launch {
            val seasons = runCatching { EpisodeNavigator.seasons(db, source, current) }.getOrDefault(emptyList())
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val playingSeason = EpisodeNavigator.seasonOf(current, seasons) ?: seasons.firstOrNull()
            fun load(season: EpisodeNavigator.SeasonRef?) {
                job = activity.lifecycleScope.launch {
                    list.removeAllViews(); list.addView(muted("Loading episodes…"))
                    val episodes = if (season == null) emptyList() else
                        runCatching { EpisodeNavigator.episodes(db, source, current, season) }.getOrDefault(emptyList())
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    header.text = listOfNotNull("EPISODES", season?.label?.uppercase()?.takeIf { seasons.size > 1 }, "${episodes.size}")
                        .joinToString(" · ")
                    renderEpisodes(list, episodes, current, season)
                }
            }
            if (seasons.size > 1) {
                chipScroll.visibility = View.VISIBLE
                seasons.forEach { s ->
                    chips.addView(chip(s.label, s == playingSeason) { chosen ->
                        for (i in 0 until chips.childCount) styleChip(chips.getChildAt(i) as TextView, chips.getChildAt(i) === chosen)
                        load(s)
                    }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(8) })
                }
                // The playing season's chip in view.
                val at = seasons.indexOf(playingSeason).coerceAtLeast(0)
                chipScroll.post { chips.getChildAt(at)?.let { chipScroll.smoothScrollTo((it.left - dp(16)).coerceAtLeast(0), 0) } }
            }
            load(playingSeason)
        }
    }

    private fun renderEpisodes(list: LinearLayout, episodes: List<EpisodeNavigator.Positioned>, current: MediaEntry,
                               season: EpisodeNavigator.SeasonRef?) {
        list.removeAllViews()
        if (episodes.isEmpty()) { list.addView(muted("The provider gave no episode list.")); return }
        val at = episodes.indexOfFirst { it.entry.uid == current.uid }.coerceAtLeast(0)
        var from = (at - 5).coerceAtLeast(0)
        var to = minOf(episodes.size, from + PAGE)
        fun draw() {
            list.removeAllViews()
            if (from > 0) list.addView(moreButton("Earlier episodes") {
                from = (from - PAGE).coerceAtLeast(0); draw()
            })
            episodes.subList(from, to).forEach { ep -> list.addView(episodeRow(ep, ep.entry.uid == current.uid)) }
            if (to < episodes.size) list.addView(moreButton("More episodes (${episodes.size - to} left)") {
                to = minOf(episodes.size, to + PAGE); draw()
            })
            loadNames(list, episodes.subList(from, to).map { it.entry }, current, season, episodes.size)
        }
        draw()
    }

    private fun episodeRow(ep: EpisodeNavigator.Positioned, playing: Boolean): View {
        val known = tmdbNames[ep.entry.uid]
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            tag = ep.entry.uid
            setPadding(dp(4), dp(7), dp(4), dp(7))
            isClickable = true; isFocusable = true
            background = if (playing) GradientDrawable().apply { setColor(0x22F2B640); cornerRadius = dp(10).toFloat() }
                else MobileUi.ripple(activity)
            setOnClickListener { if (!playing) play(ep.entry) }
            contentDescription = "Episode ${ep.episode}: ${known?.first?.ifBlank { null } ?: ep.entry.name}" + if (playing) ", playing" else ""
        }
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable().apply { setColor(0xFF1A2027.toInt()); cornerRadius = dp(8).toFloat() }
            clipToOutline = true
        }
        val art = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(art, FrameLayout.LayoutParams(-1, -1))
        ep.entry.artwork.takeIf { it.startsWith("http") }?.let { art.load(it) { crossfade(false); size(256, 144) } }
        frame.addView(MobileUi.text(activity, if (playing) "▶ Playing" else "E${ep.episode}", 10.5f, true).apply {
            setTextColor(if (playing) Color.BLACK else Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(if (playing) 0xFFF4F0DF.toInt() else 0xCC000000.toInt()); cornerRadius = dp(6).toFloat() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(5); bottomMargin = dp(5) })
        row.addView(frame, LinearLayout.LayoutParams(dp(128), dp(72)))
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(MobileUi.text(activity, known?.first?.ifBlank { null } ?: ep.entry.name, 13f, true).apply {
            setTextColor(if (playing) MobileUi.ACCENT else Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        val about = known?.second?.ifBlank { null }
            ?: runCatching { VodMetadata.parse(ep.entry.stalkerMeta).description.trim() }.getOrDefault("")
        texts.addView(MobileUi.text(activity, about, 11f).apply {
            setTextColor(MobileUi.MUTED); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            visibility = if (about.isBlank()) View.GONE else View.VISIBLE
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        return row
    }

    /** TMDB names and summaries for the episodes shown whose provider name is only a number. */
    private fun loadNames(list: LinearLayout, shown: List<MediaEntry>, current: MediaEntry,
                          season: EpisodeNavigator.SeasonRef?, total: Int) {
        if (!TmdbEpisodes.available(activity)) return
        val missing = shown.filter { it.uid !in tmdbNames }
        if (missing.isEmpty()) return
        namesJob?.cancel()
        namesJob = activity.lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                val show = db.mediaById(current.sourceId, Kind.SERIES, current.parentId) ?: return@withContext emptyMap()
                val info = runCatching { TmdbEpisodes.match(activity, show, season?.number?.takeIf { it in 1..999 }, total, missing) }
                    .getOrDefault(emptyMap())
                missing.associate { e ->
                    val i = info[e.uid]
                    e.uid to ((i?.name?.takeIf { it.isNotBlank() && TmdbEpisodes.isGenericName(e.name, show.name) } ?: "") to (i?.overview ?: ""))
                }
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            tmdbNames.putAll(found)
            for (i in 0 until list.childCount) {
                val row = list.getChildAt(i) as? LinearLayout ?: continue
                val uid = row.tag as? String ?: continue
                val (name, about) = tmdbNames[uid] ?: continue
                val texts = row.getChildAt(1) as? LinearLayout ?: continue
                if (name.isNotBlank()) (texts.getChildAt(0) as? TextView)?.text = name
                if (about.isNotBlank()) (texts.getChildAt(1) as? TextView)?.let { it.text = about; it.visibility = View.VISIBLE }
            }
        }
    }

    // ---------------------------------------------------------------- movies

    fun showMovieExtras(host: LinearLayout, item: MediaEntry) {
        clear()
        host.removeAllViews()
        if (item.kind != Kind.MOVIE || !TmdbSettings.enabled(activity) || TmdbSettings.apiKey(activity).isBlank()) {
            host.visibility = View.GONE; return
        }
        host.visibility = View.GONE   // shown once something from your sources is found
        job = activity.lifecycleScope.launch {
            data class Found(val parts: List<Pair<MediaEntry, String>>, val partLabels: Map<String, String>, val like: List<Pair<MediaEntry, String>>)
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val match = TmdbClient.cachedMatch(activity, item) ?: TmdbClient.lookup(activity, item) ?: return@runCatching null
                    if (match.mediaType != "movie" || match.tmdbId <= 0L) return@runCatching null
                    val sources = SourceSelection.enabled(activity, db.sources()).ifEmpty { listOfNotNull(db.source(item.sourceId)) }
                    val budget = ProviderTitleLookup.Budget(16, interactive = true, label = "player_up_next")
                    // The film series this movie belongs to (sequels / prequels), in release order.
                    val parts = ArrayList<Pair<MediaEntry, String>>()
                    val labels = HashMap<String, String>()
                    val details = TmdbClient.json(activity, "movie/${match.tmdbId}")
                    val collectionId = details?.optJSONObject("belongs_to_collection")?.optLong("id") ?: 0L
                    if (collectionId > 0L) {
                        val rows = TmdbClient.json(activity, "collection/$collectionId")?.optJSONArray("parts")
                        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                        val ordered = if (rows == null) emptyList() else (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                            .filter { val d = it.optString("release_date"); d.isNotBlank() && d <= today }
                            .sortedBy { it.optString("release_date") }
                        val mine = ordered.indexOfFirst { it.optLong("id") == match.tmdbId }
                        ordered.forEachIndexed { index, row ->
                            if (row.optLong("id") == match.tmdbId || parts.size >= 8) return@forEachIndexed
                            val hit = ProviderTitleLookup.find(activity, db, sources, Kind.MOVIE, row.optString("title"),
                                row.optString("release_date").take(4), budget) ?: return@forEachIndexed
                            if (hit.uid == item.uid || parts.any { it.first.uid == hit.uid }) return@forEachIndexed
                            parts += hit to TmdbClient.posterUrl(row.optString("poster_path"))
                            labels[hit.uid] = when {
                                mine < 0 -> "Part ${index + 1}"
                                index == mine + 1 -> "Sequel · next"
                                index > mine -> "Part ${index + 1} · later"
                                index == mine - 1 -> "Prequel · before"
                                else -> "Part ${index + 1} · earlier"
                            }
                        }
                    }
                    // More like this, from your sources.
                    val like = ArrayList<Pair<MediaEntry, String>>()
                    TmdbClient.extras(activity, match.tmdbId, "movie")?.recommendationItems?.forEach { rec ->
                        if (like.size >= 10) return@forEach
                        val hit = ProviderTitleLookup.find(activity, db, sources, Kind.MOVIE, rec.title, rec.year, budget) ?: return@forEach
                        if (hit.uid != item.uid && like.none { it.first.uid == hit.uid } && parts.none { it.first.uid == hit.uid })
                            like += hit to rec.posterUrl
                    }
                    budget.report(activity)
                    Found(parts, labels, like)
                }.getOrNull()
            }
            if (activity.isFinishing || activity.isDestroyed || found == null) return@launch
            if (found.parts.isEmpty() && found.like.isEmpty()) return@launch
            host.visibility = View.VISIBLE
            if (found.parts.isNotEmpty()) {
                host.addView(sectionTitle("IN THIS FILM SERIES"))
                host.addView(posterRail(found.parts, found.partLabels), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            if (found.like.isNotEmpty()) {
                host.addView(sectionTitle("MORE LIKE THIS · IN YOUR LIBRARY"), LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = if (found.parts.isNotEmpty()) dp(16) else 0
                })
                host.addView(posterRail(found.like, emptyMap()), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
        }
    }

    private fun posterRail(items: List<Pair<MediaEntry, String>>, labels: Map<String, String>): HorizontalScrollView {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val w = dp(112); val h = dp(160)
        items.forEach { (entry, tmdbPoster) ->
            val tile = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; isClickable = true; isFocusable = true
                contentDescription = listOfNotNull(entry.name, labels[entry.uid]).joinToString(", ")
                setOnClickListener { play(entry) }
            }
            val frame = FrameLayout(activity).apply { background = MobileUi.card(activity, 12); clipToOutline = true }
            val poster = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT) }
            val url = entry.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: tmdbPoster.takeIf { it.isNotBlank() }
            if (url != null) poster.load(url) { crossfade(true) }
            frame.addView(poster, FrameLayout.LayoutParams(-1, -1))
            labels[entry.uid]?.let { label ->
                frame.addView(MobileUi.text(activity, label, 9.5f, true).apply {
                    setTextColor(Color.BLACK); setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = GradientDrawable().apply { setColor(0xFFF4F0DF.toInt()); cornerRadius = dp(6).toFloat() }
                }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { leftMargin = dp(5); topMargin = dp(5) })
            }
            tile.addView(frame, LinearLayout.LayoutParams(w, h))
            tile.addView(MobileUi.text(activity, entry.name, 11.5f, true).apply {
                setLines(2); ellipsize = TextUtils.TruncateAt.END; setTextColor(Color.WHITE)
                setPadding(dp(2), dp(5), dp(2), 0)
            }, LinearLayout.LayoutParams(w, -2))
            row.addView(tile, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(9) })
        }
        return HorizontalScrollView(activity).apply {
            isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(row)
        }
    }

    // ---------------------------------------------------------------- bits

    private fun sectionTitle(text: String) = MobileUi.text(activity, text, 10.5f, true).apply {
        setTextColor(MobileUi.ACCENT); letterSpacing = 0.10f
    }

    private fun muted(text: String) = MobileUi.text(activity, text, 11.5f).apply {
        setTextColor(MobileUi.MUTED); setPadding(0, dp(8), 0, dp(8))
    }

    private fun moreButton(label: String, onClick: () -> Unit) = MobileUi.text(activity, label, 12.5f, true).apply {
        setTextColor(MobileUi.ACCENT); gravity = Gravity.CENTER
        setPadding(0, dp(12), 0, dp(12)); isClickable = true; isFocusable = true
        background = MobileUi.ripple(activity)
        setOnClickListener { onClick() }
    }

    private fun chip(label: String, selected: Boolean, onClick: (View) -> Unit) = TextView(activity).apply {
        text = label; textSize = 12.5f; gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        isClickable = true; isFocusable = true
        styleChip(this, selected)
        setOnClickListener { onClick(it) }
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        chip.setTextColor(if (selected) Color.BLACK else Color.WHITE)
        chip.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        chip.background = GradientDrawable().apply {
            setColor(if (selected) 0xFFF4F0DF.toInt() else 0x2EFFFFFF); cornerRadius = dp(17).toFloat()
        }
    }

    private companion object { const val PAGE = 30 }
}
