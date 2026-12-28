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

    /**
     * Phone screens whose menu floats over a scrolling list: keep room at the bottom of the
     * list for the whole menu, which grows when the "Now playing" bar shows, so the last
     * rows can always be scrolled out from under it.
     */
    fun keepRoomBelow(menu: View, list: View, extraDp: Int = 8) {
        val apply = {
            val room = menu.height + MobileUi.dp(menu.context, extraDp)
            if (menu.visibility == View.VISIBLE && menu.height > 0 && list.paddingBottom != room)
                list.post { list.setPadding(list.paddingLeft, list.paddingTop, list.paddingRight, room) }
        }
        menu.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) apply()
        }
    }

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
                        setColor(0xF5141920.toInt())
                        cornerRadius = MobileUi.dp(activity, 16).toFloat()
                        setStroke(MobileUi.dp(activity, 1), 0x5526303B)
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
    /**
     * TV: a pill menu across the top (Home · Live · Movies · Series · Search · Settings).
     * It is hidden while browsing and appears with Up from the top of a screen, or Back on a
     * main tab. Down (or picking a tab) goes back into the screen. It floats over the top of
     * the screen, so showing it never re-lays out the page.
     */
    private val menuOpeners = java.util.WeakHashMap<android.app.Activity, () -> Unit>()

    fun hasTvMenu(activity: android.app.Activity) = menuOpeners[activity] != null

    /** TV: Left from the first menu option goes to this screen's category list. */
    interface TvMenuLeft { fun menuLeft(): Boolean }

    /** TV: show the top menu and select this screen's tab. False when the screen has no menu. */
    fun openTvMenu(activity: android.app.Activity): Boolean {
        val open = menuOpeners[activity] ?: return false
        open(); return true
    }

    private fun tvRail(activity: AppCompatActivity, selected: String, liveSourceId: Long?): LinearLayout {
        val placeholder = LinearLayout(activity).apply { visibility = View.GONE }
        val destinations = listOf(
            Destination("Home", R.drawable.ic_nav_home),
            Destination("Live", R.drawable.ic_nav_live),
            Destination("Movies", R.drawable.ic_nav_movies),
            Destination("Series", R.drawable.ic_nav_series),
            Destination("Search", R.drawable.ic_ui_search),
            Destination("Settings", R.drawable.ic_nav_settings)
        )
        activity.window.decorView.post {
            val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return@post
            val screen = content.getChildAt(0) ?: return@post
            if (screen.getTag(R.id.tv_focus_room) == "rail") return@post
            fun dp(v: Int) = MobileUi.dp(activity, v)
            // The bar (full width, a soft dark fade so the menu reads over any picture) holds the pill.
            val bar = FrameLayout(activity).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF00A0D12.toInt(), 0xB30A0D12.toInt(), 0x000A0D12))
                setPadding(dp(24), dp(10), dp(24), dp(12))
            }
            val rail = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(0xEB141920.toInt()); cornerRadius = dp(999).toFloat(); setStroke(dp(1), 0x17FFFFFF)
                }
                setPadding(dp(6), dp(5), dp(6), dp(5))
                tag = TvFocus.RAIL_TAG
            }
            var lastContent: java.lang.ref.WeakReference<View>? = null
            var selectedTab: View? = null
            // Browsing screens (Home, Movies/Series, Settings): the menu is shown on arrival, at the
            // top, pushing the screen down ("peek"). Moving Down into the screen slides it away;
            // moving Up back to the top brings it back; Up again (or Back) goes into it.
            // Live TV keeps the full screen: there the menu only floats over it on Back / Up.
            val peekScreen = activity is MobileHomeActivity || activity is MobileAllLibraryActivity ||
                activity is MobileSourceManagerActivity
            // Movies / Series: the menu floats over the top of the picture instead of pushing the
            // screen down, so the category list never moves and no empty strip opens above it.
            val floatOver = activity is MobileAllLibraryActivity || activity is MobileHomeActivity
            var peeking = false
            var lastMove = 0          // the last key pressed, and when: was this focus move Up or Down?
            var lastMoveAt = 0L
            val room = FrameLayout(activity).apply { setTag(R.id.tv_focus_room, "rail") }
            fun barHeight() = bar.height.takeIf { it > 0 } ?: dp(72)
            fun screenTop(px: Int) {
                val lp = screen.layoutParams as? FrameLayout.LayoutParams ?: return
                if (lp.topMargin != px) { lp.topMargin = px; screen.layoutParams = lp }
            }
            fun hideMenu() {
                if (bar.visibility == View.GONE) return
                if (!peeking) { bar.visibility = View.GONE; return }
                peeking = false
                val h = barHeight().toFloat()
                if (floatOver) {
                    bar.animate().translationY(-h).alpha(0f).setDuration(160).withEndAction {
                        if (!peeking) bar.visibility = View.GONE
                        bar.translationY = 0f; bar.alpha = 1f
                    }.start()
                    return
                }
                screenTop(0)
                screen.translationY = h
                screen.animate().translationY(0f).setDuration(180).start()
                bar.animate().translationY(-h).alpha(0f).setDuration(180).withEndAction {
                    if (!peeking) bar.visibility = View.GONE
                    bar.translationY = 0f; bar.alpha = 1f
                }.start()
            }
            fun peek(animate: Boolean = true) {
                if (!peekScreen || peeking) return
                peeking = true
                bar.animate().cancel(); bar.alpha = 1f; bar.translationY = 0f
                val wasShown = bar.visibility == View.VISIBLE
                bar.visibility = View.VISIBLE
                val h = barHeight()
                if (floatOver) {
                    if (animate && !wasShown) { bar.alpha = 0f; bar.animate().alpha(1f).setDuration(160).start() }
                    return
                }
                screenTop(h)
                bar.post { if (peeking) screenTop(bar.height) }   // the measured height, once laid out
                if (animate && !wasShown) {
                    screen.translationY = -h.toFloat(); screen.animate().translationY(0f).setDuration(180).start()
                    bar.translationY = -h.toFloat(); bar.animate().translationY(0f).setDuration(180).start()
                }
            }
            // Nothing above it in the screen: the top of the screen.
            fun atTop(v: View): Boolean = v.focusSearch(View.FOCUS_UP).let { it == null || !isInside(it, screen) }
            // Nothing selectable on the screen sits above it (by where things are drawn, whatever
            // Android's own search says): the top of the screen, so Up opens the menu.
            fun nothingAbove(v: View): Boolean {
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                val top = loc[1]
                val box = android.graphics.Rect()
                return screen.getFocusables(View.FOCUS_UP).none {
                    it !== v && it.isShown && it.getGlobalVisibleRect(box) && box.bottom <= top + dp(4)
                }
            }
            fun backToScreen(): Boolean {
                val back = lastContent?.get()?.takeIf { it.isAttachedToWindow && it.isShown }
                if (!peekScreen) hideMenu()
                if (back != null) { back.requestFocus(); return true }
                return screen.requestFocus(View.FOCUS_DOWN)
            }
            fun toLeftPane() {
                // A screen with a category list selects its current category itself.
                if ((activity as? TvMenuLeft)?.menuLeft() == true) { if (!peekScreen) hideMenu(); return }
                val loc = IntArray(2)
                fun left(v: View): Int { v.getLocationOnScreen(loc); return loc[0] }
                fun top(v: View): Int { v.getLocationOnScreen(loc); return loc[1] }
                val all = screen.getFocusables(View.FOCUS_DOWN).filter { it.isShown && it.width > 0 }
                if (all.isEmpty()) return
                val minLeft = all.minOf { left(it) }
                val column = all.filter { left(it) - minLeft < dp(24) }
                val visibleRect = android.graphics.Rect()
                val back = lastContent?.get()?.takeIf { it in column }
                val target = back ?: column.filter { it.getGlobalVisibleRect(visibleRect) }.minByOrNull { top(it) } ?: column.first()
                if (!peekScreen) hideMenu()
                target.requestFocus()
            }
            destinations.forEach { destination ->
                val active = destination.label == selected
                val iconOnly = destination.label == "Search" || destination.label == "Settings"
                val ink = if (active) MobileUi.PRIMARY_INK else MobileUi.TEXT
                val tab = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true; isFocusable = true
                    background = GradientDrawable().apply {
                        setColor(if (active) MobileUi.ACCENT else 0x00000000); cornerRadius = dp(999).toFloat()
                    }
                    setPadding(dp(if (iconOnly) 12 else 18), 0, dp(if (iconOnly) 12 else 18), 0)
                    contentDescription = if (active) "${destination.label}, selected" else destination.label
                    setOnClickListener {
                        when {
                            destination.label == "Search" -> { hideMenu(); openSearch(activity) }
                            active -> backToScreen()
                            else -> navigate(activity, destination.label, liveSourceId, this)
                        }
                    }
                    setOnKeyListener { _, keyCode, event ->
                        if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                        when (keyCode) {
                            // The menu is the top edge: Up stays here.
                            android.view.KeyEvent.KEYCODE_DPAD_UP -> true
                            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { backToScreen(); true }
                            // Left from the first option (Home): into the screen's left-hand pane
                            // (categories), at the category last used there, else the top one shown.
                            android.view.KeyEvent.KEYCODE_DPAD_LEFT ->
                                if (rail.indexOfChild(this) == 0) { toLeftPane(); true } else false
                            else -> false
                        }
                    }
                }
                if (iconOnly || destination.label == "Home") tab.addView(ImageView(activity).apply {
                    setImageResource(destination.icon); setColorFilter(ink); scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = null
                }, LinearLayout.LayoutParams(dp(20), dp(20)))
                if (!iconOnly) tab.addView(TextView(activity).apply {
                    text = destination.label; textSize = 15f; setTextColor(ink); maxLines = 1
                    setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                }, LinearLayout.LayoutParams(-2, -2).apply { if (destination.label == "Home") marginStart = dp(8) })
                rail.addView(tab, LinearLayout.LayoutParams(-2, dp(40)).apply { marginStart = dp(2); marginEnd = dp(2) })
                if (active) selectedTab = tab
            }
            bar.addView(rail, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP))
            bar.setTag(com.techgorb.iptv.nativeapp.R.id.tv_menu_bar, true)
            // Floating over the screen: no dark band across the category list, just the pill.
            if (floatOver) bar.background = null
            // Live TV: the pill sits in the top strip above the panes and the search row, not on them.
            if (activity is MobileLiveActivity) bar.setPadding(dp(24), dp(4), dp(24), dp(4))
            content.removeView(screen)
            room.addView(screen, FrameLayout.LayoutParams(-1, -1))
            room.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            content.addView(room, FrameLayout.LayoutParams(-1, -1))
            fun showMenu() {
                if (peekScreen) peek()
                if (bar.visibility != View.VISIBLE) bar.visibility = View.VISIBLE
                rail.post { (selectedTab ?: rail.getChildAt(0))?.requestFocus() }
            }
            menuOpeners[activity] = { showMenu() }
            // The menu shows only while it is selected. A screen with nothing to select shows it,
            // so the remote is never stuck.
            bar.visibility = View.GONE
            if (peekScreen) {
                peek(animate = false)
                MenuTip.maybeShow(activity, room, bar)
            }
            room.post {
                val f = activity.currentFocus
                if ((f == null || !isInside(f, screen)) && screen.findFocus() == null &&
                    (screen as? android.view.ViewGroup)?.getFocusables(View.FOCUS_FORWARD).isNullOrEmpty()) showMenu()
            }
            // Remember the last item selected in the screen itself, for Down from the menu.
            activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
                if (new == null || isInside(new, rail)) return@addOnGlobalFocusChangeListener
                lastContent = java.lang.ref.WeakReference(new)
                if (!isInside(new, screen)) return@addOnGlobalFocusChangeListener
                if (peekScreen) {
                    // Down into the screen: out of the way. Up back to the top (or back from the
                    // menu to the top): the menu shows again.
                    val recent = android.os.SystemClock.uptimeMillis() - lastMoveAt < 400
                    when {
                        old != null && isInside(old, rail) -> if (!atTop(new)) hideMenu()
                        recent && lastMove == android.view.KeyEvent.KEYCODE_DPAD_DOWN -> hideMenu()
                        // Movies/Series: reaching Search / Sort leaves the screen where it is (the
                        // menu comes with one more Up, below), instead of pushing it all down.
                        recent && lastMove == android.view.KeyEvent.KEYCODE_DPAD_UP -> if (atTop(new) && activity !is MobileAllLibraryActivity) peek()
                    }
                } else if (old != null && isInside(old, rail)) hideMenu()   // leaving the menu hides it
            }
            // Back: the screen's own steps first (posters → categories, channels → categories), then,
            // on a main tab, the menu, then out. On a page opened from a tab (a title, a settings
            // page, Add source) Back simply goes back. Up at the top of the screen brings the menu.
            val mainTab = activity is MobileHomeActivity || activity is MobileLiveActivity ||
                activity is MobileAllLibraryActivity || activity is MobileSourceManagerActivity
            var backStepped = false
            val original = activity.window.callback
            activity.window.callback = object : android.view.Window.Callback by original {
                override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
                    if (event.action == android.view.KeyEvent.ACTION_DOWN) { lastMove = event.keyCode; lastMoveAt = android.os.SystemClock.uptimeMillis() }
                    val isBack = event.keyCode == android.view.KeyEvent.KEYCODE_BACK || event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE
                    if (isBack && backStepped) {
                        // The release goes to the screen that took the step (Live TV finishes it there).
                        if (event.action == android.view.KeyEvent.ACTION_UP) { backStepped = false; original.dispatchKeyEvent(event) }
                        return true
                    }
                    val menuFocused = activity.currentFocus?.let { isInside(it, rail) } == true
                    if ((bar.visibility != View.VISIBLE || (peeking && !menuFocused)) && room.isAttachedToWindow) {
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
                                if (event.action == android.view.KeyEvent.ACTION_UP) showMenu()
                                return true
                            }
                            android.view.KeyEvent.KEYCODE_DPAD_UP -> if (inScreen && event.action == android.view.KeyEvent.ACTION_DOWN) {
                                // The screen gets the key first (search box routes, guide rows, its own panes).
                                if (original.dispatchKeyEvent(event)) {
                                    // While the menu shows above, the row rules hold Up at the top
                                    // item (they keep the selection out of the menu): go into the menu.
                                    // On every screen: a fresh Up at the very top that moved nothing opens the menu.
                                    if (activity.currentFocus === focus && focus != null && (atTop(focus) || nothingAbove(focus)) && event.repeatCount == 0) showMenu()
                                    return true
                                }
                                val now = activity.currentFocus ?: focus
                                if (now !== focus || (now!!.focusSearch(View.FOCUS_UP).let { it != null && isInside(it, screen) } && !nothingAbove(now))) return false
                                // A held button stops at the top; a fresh press opens the menu.
                                if (event.repeatCount > 0) return true
                                showMenu()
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

    /** TV Search tab: Home's search box (movies, series and channels), keyboard open. */
    private fun openSearch(activity: AppCompatActivity) {
        if (activity is MobileHomeActivity) { activity.focusSearchBox(); return }
        go(activity, Intent(activity, MobileHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MobileHomeActivity.EXTRA_SEARCH, true), aboveHome = false)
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
