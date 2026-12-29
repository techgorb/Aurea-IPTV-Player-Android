package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Favourites (side menu / bottom bar): every favourite from every enabled source, one
 * sideways row each for Movies, Series and Live TV, under a backdrop showing the title
 * that's selected (TV) or the latest one (phone). Touch and hold (OK hold) for its options,
 * such as removing it from favourites.
 */
class FavoritesActivity : AppCompatActivity() {
    private val db by lazy { CatalogDatabase(this) }
    private val tv by lazy { TvFocus.isTv(this) }
    private lateinit var body: LinearLayout
    private lateinit var backdrop: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroPlot: TextView
    private var heroJob: Job? = null
    private var heroShown: String? = null
    private var signature: String? = null

    private fun dp(v: Int) = MobileUi.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val heroHeight = (resources.displayMetrics.heightPixels * if (tv) 0.42f else 0.30f).toInt()
        val hero = FrameLayout(this)
        backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.65f }
        hero.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(MobileUi.BG, 0xB30B0D10.toInt(), 0x000B0D10))
        }, FrameLayout.LayoutParams(-1, -1))
        hero.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(MobileUi.BG, 0x000B0D10))
        }, FrameLayout.LayoutParams(-1, heroHeight / 2, Gravity.BOTTOM))
        val heroText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM
            setPadding(dp(if (tv) 40 else 18), dp(16), dp(if (tv) 40 else 18), dp(10))
        }
        heroText.addView(MobileUi.text(this, "FAVOURITES", 11f, true).apply { setTextColor(MobileUi.ACCENT); letterSpacing = 0.12f })
        heroTitle = MobileUi.text(this, "", if (tv) TvType.TITLE else 24f, true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        heroMeta = MobileUi.text(this, "", if (tv) TvType.CAPTION else 12.5f).apply { setTextColor(MobileUi.MUTED); maxLines = 1 }
        heroPlot = MobileUi.text(this, "", if (tv) TvType.CAPTION else 12.5f).apply {
            setTextColor(0xFFD5DDE4.toInt()); maxLines = if (tv) 3 else 2; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heroText.addView(heroTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        heroText.addView(heroMeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        heroText.addView(heroPlot, LinearLayout.LayoutParams((resources.displayMetrics.widthPixels * if (tv) 0.5f else 0.9f).toInt(), -2).apply { topMargin = dp(6) })
        hero.addView(heroText, FrameLayout.LayoutParams(-1, -1))

        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (tv) 40 else 14), dp(4), dp(if (tv) 24 else 14), dp(24))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(body) }
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        page.addView(hero, LinearLayout.LayoutParams(-1, heroHeight))
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(MobileUi.BG) }
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(MobileNavigation.create(this, "Favourites"), LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    /** Left on the first tile of a row opens the side menu (TV). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && tv && !MobileNavigation.isTvMenuOpen(this) && firstInRow(currentFocus)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) MobileNavigation.openTvMenu(this)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun firstInRow(focus: View?): Boolean {
        var child: View = focus ?: return false
        var parent = child.parent as? android.view.ViewGroup
        while (parent != null && parent !== body) {
            val row = parent
            if (row is LinearLayout && row.orientation == LinearLayout.HORIZONTAL && row.parent is HorizontalScrollView)
                return row.indexOfChild(child) == 0
            child = parent; parent = parent.parent as? android.view.ViewGroup
        }
        return false
    }

    private fun render() {
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val ids = SourceSelection.enabled(this@FavoritesActivity, db.sources()).map { it.id }
                listOf(Kind.MOVIE to "Movies", Kind.SERIES to "Series", Kind.LIVE to "Live TV").map { (kind, name) ->
                    // Newest first: the one just added is at the start of its row.
                    Triple(kind, name, HiddenContentStore.visible(this@FavoritesActivity,
                        runCatching { db.favoriteMedia(ids, kind) }.getOrDefault(emptyList()).asReversed()))
                }
            }
            if (isFinishing || isDestroyed) return@launch
            val sig = rows.joinToString("|") { (k, _, list) -> k.name + ":" + list.joinToString(",") { "${it.sourceId}:${it.uid}" } }
            if (sig == signature) return@launch   // nothing changed: keep the remote's place
            signature = sig
            TvFocus.rebuildKeepingPlace(body, null) { build(rows) }
            if (tv && currentFocus == null) body.post { firstTile()?.requestFocus() }
        }
    }

    private fun firstTile(): View? {
        for (i in 0 until body.childCount) {
            val scroller = body.getChildAt(i) as? HorizontalScrollView ?: continue
            return (scroller.getChildAt(0) as? LinearLayout)?.getChildAt(0)
        }
        return null
    }

    private fun build(rows: List<Triple<Kind, String, List<MediaEntry>>>) {
        body.removeAllViews()
        val any = rows.any { it.third.isNotEmpty() }
        if (!any) {
            heroShown = null
            heroTitle.text = "No favourites yet"
            heroMeta.text = ""
            heroPlot.text = if (tv) "Press and hold OK on a movie, series or channel and choose Add to favourites."
                else "Tap ♡ on a movie, series or channel to add it here."
            backdrop.setImageDrawable(null)
            return
        }
        rows.forEach { (kind, name, list) ->
            if (list.isEmpty()) return@forEach
            body.addView(MobileUi.text(this, "$name  ·  ${list.size}", if (tv) TvType.HEADING else 16f, true),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(8) })
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4), dp(16), dp(6)) }
            list.forEachIndexed { i, item ->
                val tile = if (kind == Kind.LIVE) channelTile(item) else posterTile(item)
                line.addView(tile, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(10) })
            }
            body.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false; clipToPadding = false; isFocusable = false
                addView(line)
            }, LinearLayout.LayoutParams(-1, -2))
        }
        // Phone (and TV until something is selected): the newest favourite is in the backdrop.
        val first = rows.firstOrNull { it.third.isNotEmpty() }?.third?.firstOrNull()
        val shownStillThere = rows.any { r -> r.third.any { "${it.sourceId}:${it.uid}" == heroShown } }
        if (first != null && !shownStillThere) { heroShown = null; showHero(first) }
    }

    private fun tileFrame(item: MediaEntry, width: Int, height: Int, content: FrameLayout.() -> Unit): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isClickable = true; isFocusable = true
            background = MobileUi.card(this@FavoritesActivity, 13); clipToOutline = true
            setOnClickListener { open(item) }
            setOnLongClickListener { ContentActions.show(this@FavoritesActivity, item) { signature = null; render() }; true }
            setOnFocusChangeListener { _, has -> if (has) showHero(item) }
        }
        val frame = FrameLayout(this).apply { clipToOutline = true; background = MobileUi.card(this@FavoritesActivity, 13) }
        frame.content()
        tile.addView(frame, LinearLayout.LayoutParams(width, height))
        tile.addView(MobileUi.text(this, item.name, 12.5f, true).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), dp(7), dp(8), dp(8))
        }, LinearLayout.LayoutParams(width, -2))
        return tile
    }

    private fun posterTile(item: MediaEntry): View {
        val w = dp(if (tv) 118 else 108)
        return tileFrame(item, w, (w * 1.45f).toInt()) {
            val poster = ImageView(this@FavoritesActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT); contentDescription = item.name
            }
            val url = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(this@FavoritesActivity, item).takeIf { it.isNotBlank() }
            if (url != null) poster.load(url) { crossfade(if (tv) 0 else 150) }
            addView(poster, FrameLayout.LayoutParams(-1, -1))
            addView(heart(), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply { topMargin = dp(6); marginEnd = dp(6) })
        }
    }

    private fun channelTile(item: MediaEntry): View {
        val w = dp(if (tv) 168 else 150)
        return tileFrame(item, w, (w * 0.6f).toInt()) {
            setBackgroundColor(MobileUi.PANEL_ALT)
            val logo = ImageView(this@FavoritesActivity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = item.name
                setPadding(dp(18), dp(14), dp(18), dp(14))
            }
            val url = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            if (url != null) logo.load(url) { crossfade(if (tv) 0 else 150) }
            else addView(MobileUi.text(this@FavoritesActivity, item.name.take(14), 15f, true).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
            addView(logo, FrameLayout.LayoutParams(-1, -1))
            addView(heart(), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { topMargin = dp(5); marginEnd = dp(5) })
        }
    }

    private fun heart() = TextView(this).apply {
        text = "♥\uFE0E"; textSize = 13f; gravity = Gravity.CENTER; setTextColor(MobileUi.ACCENT)
        isFocusable = false; isClickable = false
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC141920.toInt()) }
    }

    /** The backdrop and title for the selected favourite (TMDB artwork and details if known). */
    private fun showHero(item: MediaEntry) {
        val key = "${item.sourceId}:${item.uid}"
        if (key == heroShown) return
        heroShown = key
        heroTitle.text = item.name
        heroMeta.text = when (item.kind) { Kind.MOVIE -> "Movie"; Kind.SERIES -> "Series"; Kind.LIVE -> "Live TV" } +
            item.categoryName.takeIf { it.isNotBlank() }?.let { "  ·  $it" }.orEmpty()
        heroPlot.text = ""
        heroJob?.cancel()
        heroJob = lifecycleScope.launch {
            delay(120)   // moving quickly along a row: only the title changes
            val logo = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
            if (item.kind == Kind.LIVE) {
                if (logo != null) backdrop.load(logo) { crossfade(180) } else backdrop.setImageDrawable(null)
                backdrop.scaleType = ImageView.ScaleType.FIT_END
                return@launch
            }
            backdrop.scaleType = ImageView.ScaleType.CENTER_CROP
            var meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.cachedMatch(this@FavoritesActivity, item) }.getOrNull() }
            if (meta == null && TmdbSettings.enabled(this@FavoritesActivity) && TmdbSettings.apiKey(this@FavoritesActivity).isNotBlank()) {
                val art = logo ?: TmdbClient.cachedArtwork(this@FavoritesActivity, item).takeIf { it.isNotBlank() }
                if (art != null) backdrop.load(art) { crossfade(180) }
                delay(500)
                meta = withContext(Dispatchers.IO) { runCatching { TmdbClient.lookup(this@FavoritesActivity, item) }.getOrNull() }
            }
            if (heroShown != key) return@launch
            heroMeta.text = listOfNotNull(
                if (item.kind == Kind.MOVIE) "Movie" else "Series",
                meta?.releaseDate?.take(4)?.takeIf { it.isNotBlank() },
                meta?.runtime?.takeIf { it.isNotBlank() },
                meta?.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) },
                meta?.genres?.takeIf { it.isNotBlank() }
            ).joinToString("  ·  ")
            heroPlot.text = meta?.overview.orEmpty()
            val art = meta?.backdropUrl?.takeIf { it.isNotBlank() } ?: logo
                ?: TmdbClient.cachedArtwork(this@FavoritesActivity, item).takeIf { it.isNotBlank() }
            if (art != null) backdrop.load(art) { crossfade(180) } else backdrop.setImageDrawable(null)
        }
    }

    private fun open(item: MediaEntry) {
        val offline = runCatching { OfflineContentStore.find(this, item.sourceId, item.kind, item.uid) != null }.getOrDefault(false)
        when (item.kind) {
            Kind.MOVIE -> startActivity(Intent(this, MobileVodDetailsActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("kind", item.kind.name).putExtra("offlineOnly", offline))
            Kind.SERIES -> startActivity(Intent(this, MobileSeriesActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("categoryId", item.categoryId).putExtra("title", item.name))
            Kind.LIVE -> startActivity(Intent(this, MobilePlayerActivity::class.java)
                .putExtra("sourceId", item.sourceId).putExtra("itemId", item.uid)
                .putExtra("kind", item.kind.name))
        }
    }

}
