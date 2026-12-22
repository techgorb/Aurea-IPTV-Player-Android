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
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * TV player, series: Down from the controls shows the season's episodes as a row of small
 * pictures under the buttons. OK plays one, Up goes back to the buttons. Shared by both players.
 */
class EpisodeRail(private val activity: AppCompatActivity, private val chrome: UnifiedPlayerChrome) {
    private var job: Job? = null
    private var loadedFor: String? = null
    private val cards = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    private val title = MobileUi.label(activity, "EPISODES")
    private val strip = HorizontalScrollView(activity).apply {
        isHorizontalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; clipToPadding = false
        addView(cards)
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
        if (hadFocus) chrome.episodesButton.takeIf { it.isShown }?.requestFocus()
    }

    /** Opens the row with the playing episode selected; [play] runs on OK. */
    fun show(db: CatalogDatabase, source: Source, current: MediaEntry, play: (MediaEntry) -> Unit) {
        chrome.episodeRailHost.visibility = View.VISIBLE
        if (loadedFor == current.uid && cards.childCount > 0) { focusCurrent(current.uid); return }
        loadedFor = current.uid
        cards.removeAllViews()
        title.text = "EPISODES · LOADING…"
        job?.cancel()
        job = activity.lifecycleScope.launch {
            val (season, episodes) = runCatching {
                val seasons = EpisodeNavigator.seasons(db, source, current)
                val season = EpisodeNavigator.seasonOf(current, seasons) ?: seasons.firstOrNull()
                season to (if (season == null) emptyList() else EpisodeNavigator.episodes(db, source, current, season))
            }.getOrDefault(null to emptyList())
            if (activity.isFinishing || activity.isDestroyed || loadedFor != current.uid) return@launch
            title.text = listOfNotNull(season?.label?.uppercase(), "${episodes.size} EPISODES").joinToString(" · ")
            if (episodes.isEmpty()) { title.text = "NO EPISODE LIST FROM THE PROVIDER"; return@launch }
            // A daily show can have 1000+ episodes: the row holds the ones around the playing
            // episode (the full list is under the Episodes button).
            val at = episodes.indexOfFirst { it.entry.uid == current.uid }.coerceAtLeast(0)
            val from = (at - 20).coerceAtLeast(0)
            episodes.subList(from, minOf(episodes.size, from + 60)).forEach { ep -> cards.addView(card(ep, ep.entry.uid == current.uid, play),
                LinearLayout.LayoutParams(dp(168), -2).apply { marginEnd = dp(10) }) }
            if (isShown) focusCurrent(current.uid)
        }
    }

    private fun focusCurrent(uid: String) {
        val target = (0 until cards.childCount).map { cards.getChildAt(it) }.firstOrNull { it.tag == uid } ?: cards.getChildAt(0)
        target?.post { target.requestFocus() }
    }

    private fun card(ep: EpisodeNavigator.Positioned, playing: Boolean, play: (MediaEntry) -> Unit): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            tag = ep.entry.uid
            isFocusable = true; isClickable = true
            setPadding(dp(4), dp(4), dp(4), dp(6))
            background = GradientDrawable().apply { setColor(0x55101418); cornerRadius = dp(10).toFloat() }
            contentDescription = "Episode ${ep.episode}: ${ep.entry.name}" + if (playing) ", playing" else ""
            setOnClickListener { if (!playing) play(ep.entry) else hide() }
            setOnKeyListener { _, code, event ->
                // Up goes back to the buttons and closes the row.
                if (code == KeyEvent.KEYCODE_DPAD_UP && event.action == KeyEvent.ACTION_DOWN) { hide(); true } else false
            }
        }
        val frame = FrameLayout(activity).apply {
            background = GradientDrawable().apply { setColor(0xFF1A2027.toInt()); cornerRadius = dp(8).toFloat() }
            clipToOutline = true
        }
        val art = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(art, FrameLayout.LayoutParams(-1, -1))
        ep.entry.artwork.takeIf { it.startsWith("http") }?.let { url -> art.load(url) { crossfade(false); size(320, 180) } }
        frame.addView(MobileUi.text(activity, "E${ep.episode}", 11f, true).apply {
            setTextColor(Color.WHITE); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = dp(6).toFloat() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = dp(6); bottomMargin = dp(6) })
        if (playing) frame.addView(MobileUi.text(activity, "▶ Playing", 10.5f, true).apply {
            setTextColor(Color.BLACK); setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply { setColor(0xFFF4F0DF.toInt()); cornerRadius = dp(6).toFloat() }
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = dp(6); topMargin = dp(6) })
        card.addView(frame, LinearLayout.LayoutParams(-1, dp(90)))
        card.addView(MobileUi.text(activity, ep.entry.name, 11.5f, playing).apply {
            setTextColor(Color.WHITE); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5); leftMargin = dp(2); rightMargin = dp(2) })
        return card
    }
}
