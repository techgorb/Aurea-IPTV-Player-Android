package com.techgorb.iptv.nativeapp.ui

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import coil.load
import androidx.appcompat.app.AppCompatActivity
import androidx.annotation.OptIn
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Kind

/** Shared bottom navigation with a session-aware compact player above the tabs. */
@OptIn(UnstableApi::class)
object MobileNavigation {
    private data class Destination(val label: String, val icon: Int)

    fun create(activity: AppCompatActivity, selected: String, liveSourceId: Long? = null): LinearLayout {
        // TV: a slim menu down the left edge instead of a bar at the bottom, so it's one
        // press to the right from any screen rather than a long way down past every row.
        if (TvFocus.isTv(activity)) return tvRail(activity, selected, liveSourceId)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(MobileUi.BG)
        }
        val miniHost = FrameLayout(activity).apply { visibility = View.GONE }
        root.addView(miniHost, LinearLayout.LayoutParams(-1, 0))

        val destinations = listOf(
            Destination("Home", R.drawable.ic_nav_home),
            Destination("Live", R.drawable.ic_nav_live),
            Destination("Movies", R.drawable.ic_nav_movies),
            Destination("Series", R.drawable.ic_nav_series),
            Destination("Settings", R.drawable.ic_nav_settings)
        )
        val tabs = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(MobileUi.BG)
            setPadding(MobileUi.dp(activity, 5), MobileUi.dp(activity, 5), MobileUi.dp(activity, 5), MobileUi.dp(activity, 4))
            elevation = MobileUi.dp(activity, 8).toFloat()
            destinations.forEach { destination ->
                val active = destination.label == selected
                val tint = if (active) MobileUi.ACCENT else MobileUi.SUBTLE
                val tab = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    background = GradientDrawable().apply {
                        setColor(if (active) MobileUi.ACCENT_SOFT else 0x00000000)
                        cornerRadius = MobileUi.dp(activity, 13).toFloat()
                    }
                    setPadding(0, MobileUi.dp(activity, 3), 0, MobileUi.dp(activity, 2))
                    contentDescription = if (active) "${destination.label}, selected" else destination.label
                    setOnClickListener { if (!(active && isTabRoot(activity))) navigate(activity, destination.label, liveSourceId, this) }
                }
                val icon = ImageView(activity).apply {
                    setImageResource(destination.icon)
                    setColorFilter(tint)
                    contentDescription = null
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                tab.addView(icon, LinearLayout.LayoutParams(MobileUi.dp(activity, 24), MobileUi.dp(activity, 24)))
                tab.addView(TextView(activity).apply {
                    text = destination.label
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setTextColor(tint)
                    setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                    maxLines = 1
                }, LinearLayout.LayoutParams(-1, MobileUi.dp(activity, 17)))
                addView(tab, LinearLayout.LayoutParams(0, MobileUi.dp(activity, 50), 1f).apply {
                    marginStart = MobileUi.dp(activity, 2)
                    marginEnd = MobileUi.dp(activity, 2)
                })
            }
        }
        root.addView(tabs, LinearLayout.LayoutParams(-1, -2))

        var observedPlayer: Player? = null
        var observedListener: Player.Listener? = null
        var miniPlayPause: TextView? = null
        var miniClose: TextView? = null
        var miniTitle: TextView? = null
        var miniStatus: TextView? = null
        var miniContainer: View? = null

        fun detachPlayerListener() {
            observedListener?.let { listener -> observedPlayer?.removeListener(listener) }
            observedListener = null
            observedPlayer = null
        }

        fun updateMiniPlaybackButton(player: Player) {
            miniPlayPause?.apply {
                val ready = player.currentMediaItem != null && player.playbackState != Player.STATE_IDLE
                text = if (!ready) "…" else if (player.playWhenReady) "Ⅱ" else "▶\uFE0E"
                isEnabled = ready
                alpha = if (ready) 1f else 0.55f
                contentDescription = when {
                    !ready -> "Playback connecting"
                    player.playWhenReady -> "Pause playback"
                    else -> "Resume playback"
                }
            }
            miniStatus?.text = when (player.playbackState) {
                Player.STATE_BUFFERING, Player.STATE_IDLE -> "CONNECTING"
                Player.STATE_READY -> if (player.playWhenReady) "NOW PLAYING" else "PAUSED"
                Player.STATE_ENDED -> "ENDED"
                else -> "NOW PLAYING"
            }
        }

        fun openCurrentPlayer() {
            val snapshot = PlayerBackgroundRuntime.snapshot() ?: return
            if (snapshot.kind == Kind.LIVE) {
                // Back to the Live screen: it re-attaches the running session to its
                // preview without re-tuning, so playback never stops.
                activity.startActivity(
                    Intent(activity, MobileLiveActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        .putExtra("sourceId", snapshot.source.id)
                )
                activity.overridePendingTransition(0, 0)
                return
            }
            activity.startActivity(
                Intent(activity, MobilePlayerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("sourceId", snapshot.source.id)
                    .putExtra("itemId", snapshot.item.uid)
                    .putExtra("kind", snapshot.kind.name)
                    .putExtra("title", snapshot.title)
            )
        }

        fun renderMiniPlayer() {
            val snapshot = PlayerBackgroundRuntime.snapshot()
            val active = snapshot?.player
            if (snapshot == null || active == null || PlayerBackgroundRuntime.isPlayerUiVisible() ||
                active.playbackState == Player.STATE_ENDED) {
                detachPlayerListener()
                miniHost.removeAllViews()
                miniHost.visibility = View.GONE
                miniHost.layoutParams = miniHost.layoutParams.apply { height = 0 }
                miniContainer = null
                miniPlayPause = null
                miniClose = null
                miniTitle = null
                miniStatus = null
                return
            }
            miniHost.visibility = View.VISIBLE
            miniHost.layoutParams = miniHost.layoutParams.apply { height = MobileUi.dp(activity, 56) }
            if (miniContainer == null || observedPlayer !== active) {
                detachPlayerListener()
                miniHost.removeAllViews()
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        setColor(0xF511151A.toInt())
                        cornerRadius = MobileUi.dp(activity, 16).toFloat()
                        setStroke(MobileUi.dp(activity, 1), 0x5528313A)
                    }
                    elevation = MobileUi.dp(activity, 7).toFloat()
                    setPadding(MobileUi.dp(activity, 12), 0, MobileUi.dp(activity, 8), 0)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openCurrentPlayer() }
                }
                val poster = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = "Open full player"
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openCurrentPlayer() }
                    setBackgroundColor(MobileUi.PANEL_RAISED)
                    snapshot.item.artwork.takeIf { it.isNotBlank() }?.let { load(it) }
                }
                card.addView(poster, LinearLayout.LayoutParams(MobileUi.dp(activity, 38), MobileUi.dp(activity, 38)).apply {
                    marginEnd = MobileUi.dp(activity, 10)
                })
                val info = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    setOnClickListener { openCurrentPlayer() }
                }
                val eyebrow = MobileUi.text(activity, "CONNECTING", 8.5f, true).apply {
                    setTextColor(MobileUi.ACCENT)
                    letterSpacing = 0.1f
                    isClickable = true
                    setOnClickListener { openCurrentPlayer() }
                }
                val title = MobileUi.text(activity, snapshot.title, 12.5f, true).apply {
                    setTextColor(MobileUi.TEXT)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    isClickable = true
                    setOnClickListener { openCurrentPlayer() }
                }
                info.addView(eyebrow)
                info.addView(title, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = MobileUi.dp(activity, 2)
                })
                card.addView(info, LinearLayout.LayoutParams(0, -1, 1f))
                val play = TextView(activity).apply {
                    gravity = Gravity.CENTER
                    textSize = 20f
                    setTextColor(MobileUi.TEXT)
                    contentDescription = "Pause playback"
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val current = PlayerBackgroundRuntime.player() ?: return@setOnClickListener
                        if (current.playWhenReady) current.pause() else PlayerBackgroundRuntime.play()
                        updateMiniPlaybackButton(current)
                    }
                }
                card.addView(play, LinearLayout.LayoutParams(MobileUi.dp(activity, 42), -1))
                val close = TextView(activity).apply {
                    text = "×"
                    gravity = Gravity.CENTER
                    textSize = 24f
                    setTextColor(MobileUi.TEXT)
                    contentDescription = "Close floating player"
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        // X means close playback, not merely hide the floating controls.
                        // Stop the foreground service and release the shared Media3 player.
                        PlaybackKeepAliveService.stop(activity)
                        renderMiniPlayer()
                    }
                }
                card.addView(close, LinearLayout.LayoutParams(MobileUi.dp(activity, 34), -1))
                miniHost.addView(card, FrameLayout.LayoutParams(-1, MobileUi.dp(activity, 48), Gravity.CENTER_VERTICAL).apply {
                    marginStart = MobileUi.dp(activity, 10); marginEnd = MobileUi.dp(activity, 10)
                })
                miniContainer = card
                miniPlayPause = play
                miniClose = close
                miniTitle = title
                miniStatus = eyebrow
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) = updateMiniPlaybackButton(active)
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = updateMiniPlaybackButton(active)
                    override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = renderMiniPlayer()
                    override fun onPlaybackStateChanged(playbackState: Int) = renderMiniPlayer()
                }
                observedPlayer = active
                observedListener = listener
                active.addListener(listener)
            }
            miniTitle?.text = snapshot.title
            updateMiniPlaybackButton(active)
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> renderMiniPlayer()
                Lifecycle.Event.ON_DESTROY -> detachPlayerListener()
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        renderMiniPlayer()
        return root
    }

    /** Tab switches are instant: no slide animation, so the bottom bar never moves. */
    private fun go(activity: AppCompatActivity, intent: Intent, aboveHome: Boolean = true) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        // Standard bottom-bar stack: each tab opens directly above Home (everything else is
        // cleared), so fast tab switching never piles up screens and Back always leads to Home.
        if (aboveHome) activity.startActivities(arrayOf(
            Intent(activity, MobileHomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            intent))
        else activity.startActivity(intent)
        @Suppress("DEPRECATION") activity.overridePendingTransition(0, 0)
    }

    /** The screen a tab opens (not one of its sub-screens): tapping that tab again does nothing. */
    private fun isTabRoot(activity: AppCompatActivity) = activity is MobileHomeActivity || activity is MobileAllLibraryActivity ||
        activity is MobileLiveActivity || activity is MobileSourceManagerActivity

    private var lastNavigationAt = 0L

    /**
     * Returns an empty, hidden placeholder for the caller's layout, and puts the real menu
     * beside the screen's content once it's laid out (content | menu).
     */
    private fun tvRail(activity: AppCompatActivity, selected: String, liveSourceId: Long?): LinearLayout {
        val placeholder = LinearLayout(activity).apply { visibility = View.GONE }
        val destinations = listOf(
            Destination("Home", R.drawable.ic_nav_home),
            Destination("Live", R.drawable.ic_nav_live),
            Destination("Movies", R.drawable.ic_nav_movies),
            Destination("Series", R.drawable.ic_nav_series),
            Destination("Settings", R.drawable.ic_nav_settings)
        )
        activity.window.decorView.post {
            val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return@post
            val screen = content.getChildAt(0) ?: return@post
            if (screen.getTag(R.id.tv_focus_room) == "rail") return@post
            val rail = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                setBackgroundColor(0xFF0E1216.toInt())
                setPadding(MobileUi.dp(activity, 6), MobileUi.dp(activity, 12), MobileUi.dp(activity, 6), MobileUi.dp(activity, 12))
                tag = TvFocus.RAIL_TAG
            }
            var lastContent: java.lang.ref.WeakReference<View>? = null
            var selectedTab: View? = null
            destinations.forEach { destination ->
                val active = destination.label == selected
                val tint = if (active) MobileUi.ACCENT else MobileUi.SUBTLE
                val tab = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true; isFocusable = true
                    background = GradientDrawable().apply {
                        setColor(if (active) MobileUi.ACCENT_SOFT else 0x00000000)
                        cornerRadius = MobileUi.dp(activity, 12).toFloat()
                    }
                    contentDescription = if (active) "${destination.label}, selected" else destination.label
                    setOnClickListener { if (!active) navigate(activity, destination.label, liveSourceId, this) }
                    // Right goes back to where you were in the screen.
                    setOnKeyListener { _, keyCode, event ->
                        // The menu is the left edge: Left does nothing (never wraps into the page).
                        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) return@setOnKeyListener true
                        if (event.action == android.view.KeyEvent.ACTION_DOWN && keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
                            val back = lastContent?.get()
                            if (back != null && back.isAttachedToWindow && back.isShown) { back.requestFocus(); true } else false
                        } else false
                    }
                }
                tab.addView(ImageView(activity).apply {
                    setImageResource(destination.icon); setColorFilter(tint); scaleType = ImageView.ScaleType.FIT_CENTER
                }, LinearLayout.LayoutParams(MobileUi.dp(activity, 22), MobileUi.dp(activity, 22)).apply { gravity = Gravity.CENTER_HORIZONTAL })
                tab.addView(TextView(activity).apply {
                    text = destination.label; textSize = 10f; gravity = Gravity.CENTER; setTextColor(tint); maxLines = 1
                    setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(activity, 3) })
                rail.addView(tab, LinearLayout.LayoutParams(MobileUi.dp(activity, 64), MobileUi.dp(activity, 58)).apply {
                    topMargin = MobileUi.dp(activity, 4); gravity = Gravity.CENTER_HORIZONTAL
                })
                if (active) selectedTab = tab
            }
            content.removeView(screen)
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setTag(R.id.tv_focus_room, "rail") }
            // The menu sits on the left, like most TV apps. TVs crop the picture's edges
            // (overscan): it stays inside the safe area.
            // The gap to the edge is part of the menu (same colour), not a black strip.
            rail.setPadding(MobileUi.dp(activity, 6 + 18), rail.paddingTop, MobileUi.dp(activity, 6), rail.paddingBottom)
            row.addView(rail, LinearLayout.LayoutParams(MobileUi.dp(activity, 76 + 18), -1))
            row.addView(screen, LinearLayout.LayoutParams(0, -1, 1f))
            content.addView(row, FrameLayout.LayoutParams(-1, -1))
            fun showRail() { if (rail.visibility != View.VISIBLE) rail.visibility = View.VISIBLE }
            // The menu shows only while it is selected: a screen (or a settings page) opens
            // without it, and it appears with Left at the screen's left edge or Back on a main
            // tab. A screen with nothing to select shows it, so the remote is never stuck.
            rail.visibility = View.GONE
            row.post {
                val f = activity.currentFocus
                if (f == null || !isInside(f, screen)) {
                    if (screen.findFocus() == null && (screen as? android.view.ViewGroup)?.getFocusables(View.FOCUS_FORWARD).isNullOrEmpty()) {
                        showRail(); rail.post { (selectedTab ?: rail.getChildAt(0))?.requestFocus() }
                    }
                }
            }
            // Remember the last item selected in the screen itself, for Right from the menu.
            // Moving up or down through lists hides the menu, so the content gets the full width.
            val at = IntArray(2)
            activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
                if (new == null || isInside(new, rail)) return@addOnGlobalFocusChangeListener
                lastContent = java.lang.ref.WeakReference(new)
                // Leaving the menu for the screen hides it again.
                if (old != null && isInside(old, rail) && rail.visibility == View.VISIBLE) { rail.visibility = View.GONE; return@addOnGlobalFocusChangeListener }
                if (old == null || isInside(old, rail) || !isInside(new, screen) || !isInside(old, screen)) return@addOnGlobalFocusChangeListener
                old.getLocationOnScreen(at); val oldY = at[1]
                new.getLocationOnScreen(at); val newY = at[1]
                // Once hidden it stays hidden while browsing; Back (or Left at the edge) brings it back.
                if (kotlin.math.abs(newY - oldY) > MobileUi.dp(activity, 12) && rail.visibility == View.VISIBLE) rail.visibility = View.GONE
            }
            // Back: the screen's own steps first (posters → categories, channels → categories), then,
            // on a main tab, the menu, then out. On a page opened from a tab (a title, a settings
            // page, Add source) Back simply goes back. Left at the screen's left edge brings the menu.
            val mainTab = activity is MobileHomeActivity || activity is MobileLiveActivity ||
                activity is MobileAllLibraryActivity || activity is MobileSourceManagerActivity
            var backStepped = false
            val original = activity.window.callback
            activity.window.callback = object : android.view.Window.Callback by original {
                override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                    val isBack = event.keyCode == android.view.KeyEvent.KEYCODE_BACK || event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
                    if (isBack && backStepped) {
                        // The release goes to the screen that took the step (Live TV finishes it there).
                        if (event.action == android.view.KeyEvent.ACTION_UP) { backStepped = false; original.dispatchKeyEvent(event) }
                        return true
                    }
                    if (rail.visibility != View.VISIBLE && row.isAttachedToWindow) {
                        val focus = activity.currentFocus
                        val inScreen = focus != null && isInside(focus, screen)
                        when (event.keyCode) {
                            android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_ESCAPE -> if (inScreen && mainTab &&
                                (activity as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.hasEnabledCallbacks() != true) {
                                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                    // The screen takes a step back itself (it moves the selection): that's all.
                                    original.dispatchKeyEvent(event)
                                    if (activity.currentFocus !== focus) { backStepped = true; return true }
                                }
                                if (event.action == android.view.KeyEvent.ACTION_UP) {
                                    showRail()
                                    rail.post { (selectedTab ?: rail.getChildAt(0))?.requestFocus() }
                                }
                                return true
                            }
                            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> if (inScreen && event.action == android.view.KeyEvent.ACTION_DOWN) {
                                // The screen gets the key first (programme stepping, seek bars, its own panes).
                                if (original.dispatchKeyEvent(event)) return true
                                val now = activity.currentFocus ?: focus
                                if (now !== focus || now!!.focusSearch(View.FOCUS_LEFT).let { it != null && isInside(it, screen) }) return false
                                showRail()
                                rail.post { (selectedTab ?: rail.getChildAt(0))?.requestFocus() }
                                return true
                            }
                        }
                    }
                    return original.dispatchKeyEvent(event)
                }
            }
        }
        return placeholder
    }

    private fun isInside(view: View, ancestor: View): Boolean {
        var v: View? = view
        while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
        return false
    }

    private fun navigate(activity: AppCompatActivity, tab: String, liveSourceId: Long?, anchor: View) {
        // A double tap must open one screen, not two.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNavigationAt < 600L) return
        lastNavigationAt = now
        when (tab) {
            "Home" -> go(activity, Intent(activity, MobileHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), aboveHome = false)
            "Movies", "Series" -> go(activity, Intent(activity, MobileAllLibraryActivity::class.java).putExtra("kind", if (tab == "Movies") Kind.MOVIE.name else Kind.SERIES.name))
            "Settings" -> go(activity, Intent(activity, MobileSourceManagerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            "Live" -> {
                val allSources = CatalogDatabase(activity).sources()
                val sources = SourceSelection.enabled(activity, allSources)
                when {
                    sources.isEmpty() && allSources.isEmpty() -> go(activity, Intent(activity, MobileSourceActivity::class.java), aboveHome = false)
                    sources.isEmpty() -> go(activity, Intent(activity, MobileSourceManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    else -> {
                        // Live TV now owns its multi-source browser. Never force a
                        // source chooser on entry; visibility and category selection
                        // are managed independently inside the Live category menu.
                        val launch = Intent(activity, MobileLiveActivity::class.java)
                        liveSourceId?.takeIf { id -> sources.any { it.id == id } }?.let { launch.putExtra("sourceId", it) }
                        go(activity, launch)
                    }
                }
            }
        }
    }
}
