package com.techgorb.iptv.nativeapp.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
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
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.TmdbEpisodes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TV player, series: Down from the controls (or the Episodes button) shows the season's episodes
 * as a row of small pictures under the buttons. OK plays one, Up goes back to the buttons.
 *
 * - Before episode 1: a "previous season" card; after the last episode: "next season" (only
 *   when there is one). The row wraps round: Right on the last card goes to the first.
 * - A long season (a daily show with 1000+ episodes and no seasons) shows 60 at a time, with
 *   "earlier" / "later" cards at the ends of that window.
 * - Episode names come from TMDB (when it is set up) where the provider only says "Episode 4".
 */
class EpisodeRail(private val activity: AppCompatActivity, private val chrome: UnifiedPlayerChrome) {
    private var job: Job? = null
    private var namesJob: Job? = null
    private var loadedFor: String? = null
    private var playingUid = ""
    private var seasons: List<EpisodeNavigator.SeasonRef> = emptyList()
    private var seasonIndex = 0
    private var episodes: List<EpisodeNavigator.Positioned> = emptyList()
    private var windowFrom = 0
    private var db: CatalogDatabase? = null
    private var source: Source? = null
    private var current: MediaEntry? = null
    private var play: (MediaEntry) -> Unit = {}
    /** TMDB names and pictures already found (uid → name, still). */
    private val tmdb = HashMap<String, Pair<String, String>>()

    private val cards = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    private val title = MobileUi.label(activity, "EPISODES")
    private val strip = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false
        addView(cards)
        TvFocus.wrapsRound(this)
    }
    private fun dp(v: Int) = MobileUi.dp(activity, v)

    init {
        chrome.episodeRailHost.removeAllViews()
        chrome.episodeRailHost.addView(title, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(10) })
        chrome.episodeRailHost.addView(strip, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    val isShown: Boolean get() = chrome.episodeRailHost.visibility == View.VISIBLE

    fun hasFocus(): Boolean = chrome.episodeRailHost.hasFocus()

    fun hide() {
        if (!isShown) return
        val hadFocus = hasFocus()
        chrome.episodeRailHost.visibility = View.GONE
        if (chrome.episodesButton.visibility == View.VISIBLE) chrome.episodeHint.visibility = View.VISIBLE
        if (hadFocus) chrome.episodesButton.takeIf { it.isShown }?.requestFocus()
    }

    /** Opens the row with the playing episode selected; [play] runs on OK. */
    fun show(db: CatalogDatabase, source: Source, current: MediaEntry, play: (MediaEntry) -> Unit) {
        this.db = db; this.source = source; this.current = current; this.play = play
        chrome.episodeRailHost.visibility = View.VISIBLE
        chrome.episodeHint.visibility = View.GONE
        // Opened again: on the playing episode (its season is reloaded if another was browsed).
        if (loadedFor == current.uid && cards.childCount > 0 && episodes.any { it.entry.uid == current.uid }) {
            val at = episodes.indexOfFirst { it.entry.uid == current.uid }
            if (at < windowFrom || at >= windowFrom + WINDOW) { windowFrom = windowStart(at); render(current.uid) } else focusUid(current.uid)
            return
        }
        loadedFor = current.uid
        playingUid = current.uid
        cards.removeAllViews()
        title.text = "EPISODES · LOADING…"
        job?.cancel()
        job = activity.lifecycleScope.launch {
            val list = runCatching { EpisodeNavigator.seasons(db, source, current) }.getOrDefault(emptyList())
            if (gone(current.uid)) return@launch
            seasons = list
            val season = EpisodeNavigator.seasonOf(current, list) ?: list.firstOrNull()
            seasonIndex = list.indexOf(season).coerceAtLeast(0)
            loadSeason(focus = Focus.Uid(current.uid))
        }
    }

    private sealed class Focus {
        data class Uid(val uid: String) : Focus()
        object First : Focus()
        object Last : Focus()
    }

    private fun gone(uid: String) = activity.isFinishing || activity.isDestroyed || loadedFor != uid

    private fun loadSeason(focus: Focus) {
        val db = db ?: return; val source = source ?: return; val current = current ?: return
        val season = seasons.getOrNull(seasonIndex)
        job?.cancel()
        job = activity.lifecycleScope.launch {
            if (seasons.size > 1) title.text = "${season?.label?.uppercase() ?: "EPISODES"} · LOADING…"
            val list = if (season == null) emptyList() else
                runCatching { EpisodeNavigator.episodes(db, source, current, season) }.getOrDefault(emptyList())
            if (gone(current.uid)) return@launch
            episodes = list
            if (list.isEmpty()) { cards.removeAllViews(); title.text = "NO EPISODE LIST FROM THE PROVIDER"; addSeasonCards(); focusFirstCard(); return@launch }
            val at = when (focus) {
                is Focus.Uid -> list.indexOfFirst { it.entry.uid == focus.uid }.coerceAtLeast(0)
                Focus.First -> 0
                Focus.Last -> list.size - 1
            }
            windowFrom = windowStart(at)
            render(list[at].entry.uid)
        }
    }

    /** The 60 episodes shown: from 20 before the one wanted. */
    private fun windowStart(at: Int) = (at - 20).coerceIn(0, (episodes.size - WINDOW).coerceAtLeast(0))

    private fun render(focusUid: String?) {
        val season = seasons.getOrNull(seasonIndex)
        title.text = listOfNotNull(season?.label?.uppercase()?.takeIf { seasons.size > 1 || !it.startsWith("SEASON 1") },
            "${episodes.size} EPISODES").joinToString(" · ")
        cards.removeAllViews()
        val to = minOf(episodes.size, windowFrom + WINDOW)
        // Start of the row: earlier episodes of this season, else the previous season.
        if (windowFrom > 0) cards.addView(jumpCard("‹", "Earlier episodes", "E${episodes[(windowFrom - WINDOW).coerceAtLeast(0)].episode}–${episodes[windowFrom - 1].episode}") {
            val last = windowFrom - 1; windowFrom = (last - WINDOW + 1).coerceAtLeast(0)
            render(episodes[last].entry.uid)
        }, cardParams())
        else if (seasonIndex > 0) cards.addView(jumpCard("‹", "Previous season", seasons[seasonIndex - 1].label) {
            seasonIndex--; loadSeason(Focus.Last)
        }, cardParams())
        episodes.subList(windowFrom, to).forEach { ep -> cards.addView(card(ep, ep.entry.uid == playingUid), cardParams()) }
        // End of the row: later episodes, else the next season.
        if (to < episodes.size) cards.addView(jumpCard("›", "Later episodes", "E${episodes[to].episode}–${episodes[minOf(episodes.size, to + WINDOW) - 1].episode}") {
            windowFrom = to; render(episodes[to].entry.uid)
        }, cardParams())
        else addSeasonCards(onlyNext = true)
        if (isShown) focusUid(focusUid ?: playingUid)
        loadTmdbNames(episodes.subList(windowFrom, to).map { it.entry })
    }

    private fun addSeasonCards(onlyNext: Boolean = false) {
        if (!onlyNext && seasonIndex > 0 && episodes.isEmpty()) cards.addView(jumpCard("‹", "Previous season", seasons[seasonIndex - 1].label) {
            seasonIndex--; loadSeason(Focus.Last)
        }, cardParams())
        if (seasonIndex < seasons.size - 1) cards.addView(jumpCard("›", "Next season", seasons[seasonIndex + 1].label) {
            seasonIndex++; loadSeason(Focus.First)
        }, cardParams())
    }

    private fun cardParams() = LinearLayout.LayoutParams(dp(168), -2).apply { marginEnd = dp(10) }

    private fun focusUid(uid: String) {
        val target = (0 until cards.childCount).map { cards.getChildAt(it) }.firstOrNull { it.tag == uid }
            ?: (0 until cards.childCount).map { cards.getChildAt(it) }.firstOrNull { it.tag is String } ?: cards.getChildAt(0)
        target?.post { target.requestFocus() }
    }

    private fun focusFirstCard() { cards.getChildAt(0)?.let { it.post { it.requestFocus() } } }

    /** TMDB names for the episodes shown whose provider name is only a number. */
    private fun loadTmdbNames(shown: List<MediaEntry>) {
        val ctx = activity.applicationContext
        if (!TmdbEpisodes.available(ctx)) return
        val db = db ?: return; val source = source ?: return; val current = current ?: return
        val season = seasons.getOrNull(seasonIndex)
        val missing = shown.filter { it.uid !in tmdb }
        if (missing.isEmpty()) { applyTmdb(); return }
        namesJob?.cancel()
        namesJob = activity.lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                val show = db.mediaById(source.id, Kind.SERIES, current.parentId) ?: return@withContext emptyMap()
                val info = runCatching { TmdbEpisodes.match(ctx, show, season?.number?.takeIf { it in 1..999 } ?: if (seasons.size <= 1) 1 else null,
                    episodes.size, missing) }.getOrDefault(emptyMap())
                missing.associate { e ->
                    val i = info[e.uid]
                    e.uid to ((i?.name?.takeIf { it.isNotBlank() && TmdbEpisodes.isGenericName(e.name, show.name) } ?: "") to (i?.still ?: ""))
                }
            }
            if (gone(current.uid)) return@launch
            tmdb.putAll(found)
            applyTmdb()
        }
    }

    private fun applyTmdb() {
        for (i in 0 until cards.childCount) {
            val card = cards.getChildAt(i) as? LinearLayout ?: continue
            val uid = card.tag as? String ?: continue
            val (name, still) = tmdb[uid] ?: continue
            if (name.isNotBlank()) (card.getChildAt(1) as? TextView)?.let { t ->
                if (t.text.toString() != name) { t.text = name; card.contentDescription = "${card.contentDescription?.toString()?.substringBefore(':')}: $name" }
            }
            if (still.isNotBlank()) ((card.getChildAt(0) as? FrameLayout)?.getChildAt(0) as? ImageView)?.let { art ->
                if (art.tag != true) { art.tag = true; art.load(still) { crossfade(false); size(320, 180) } }
            }
        }
    }

    private fun upCloses(v: View) = v.setOnKeyListener { card, code, event ->
        when (code) {
            // Up goes back to the buttons and closes the row.
            KeyEvent.KEYCODE_DPAD_UP -> { if (event.action == KeyEvent.ACTION_DOWN) hide(); true }
            // Wraps round: Right on the last card goes to the first, Left on the first to the last.
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                val right = code == KeyEvent.KEYCODE_DPAD_RIGHT
                val at = cards.indexOfChild(card)
                val edge = if (right) at == cards.childCount - 1 else at == 0
                if (!edge || cards.childCount < 2) return@setOnKeyListener false
                // Only on a fresh press: holding the key stops at the end instead of spinning round.
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val target = cards.getChildAt(if (right) 0 else cards.childCount - 1)
                    strip.scrollTo(if (right) 0 else cards.width, 0)
                    target.post { target.requestFocus() }
                }
                true
            }
            else -> false
        }
    }

    /** A card at an end of the row: previous / next season, or earlier / later episodes. */
    private fun jumpCard(arrow: String, label: String, detail: String, go: () -> Unit): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true; isClickable = true
            setPadding(dp(4), dp(4), dp(4), dp(6))
            background = GradientDrawable().apply { setColor(0x55101418); cornerRadius = dp(10).toFloat() }
            contentDescription = "$label: $detail"
            setOnClickListener { go() }
            upCloses(this)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xFF1A2027.toInt()); cornerRadius = dp(8).toFloat() }
            addView(MobileUi.text(activity, arrow, 26f, true).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER })
            addView(MobileUi.text(activity, label, 12f, true).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER })
        }
        card.addView(box, LinearLayout.LayoutParams(-1, dp(90)))
        card.addView(MobileUi.text(activity, detail, 11.5f).apply {
            setTextColor(0xB3FFFFFF.toInt()); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        return card
    }

    private fun card(ep: EpisodeNavigator.Positioned, playing: Boolean): View {
        val known = tmdb[ep.entry.uid]
        val name = known?.first?.takeIf { it.isNotBlank() } ?: ep.entry.name
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            tag = ep.entry.uid
            isFocusable = true; isClickable = true
            setPadding(dp(4), dp(4), dp(4), dp(6))
            background = GradientDrawable().apply { setColor(0x55101418); cornerRadius = dp(10).toFloat() }
            contentDescription = "Episode ${ep.episode}: $name" + if (playing) ", playing" else ""
            setOnClickListener { if (!playing) play(ep.entry) else hide() }
            upCloses(this)
        }
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable().apply { setColor(0xFF1A2027.toInt()); cornerRadius = dp(8).toFloat() }
            clipToOutline = true
        }
        val art = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(art, FrameLayout.LayoutParams(-1, -1))
        val picture = ep.entry.artwork.takeIf { it.startsWith("http") } ?: known?.second?.takeIf { it.isNotBlank() }
        art.tag = picture != null
        picture?.let { url -> art.load(url) { crossfade(false); size(320, 180) } }
        frame.addView(MobileUi.text(activity, "E${ep.episode}", 11f, true).apply {
            setTextColor(Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = dp(6).toFloat() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(6); bottomMargin = dp(6) })
        if (playing) frame.addView(MobileUi.text(activity, "▶ Playing", 10.5f, true).apply {
            setTextColor(Color.BLACK); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(0xFFF4F0DF.toInt()); cornerRadius = dp(6).toFloat() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = dp(6); topMargin = dp(6) })
        card.addView(frame, LinearLayout.LayoutParams(-1, dp(90)))
        card.addView(MobileUi.text(activity, name, 11.5f, playing).apply {
            setTextColor(Color.WHITE); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5); leftMargin = dp(2); rightMargin = dp(2) })
        return card
    }

    private companion object { const val WINDOW = 60 }
}
