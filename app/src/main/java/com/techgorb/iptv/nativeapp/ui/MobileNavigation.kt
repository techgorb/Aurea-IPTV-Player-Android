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
            Destination("Favourites", R.drawable.ic_nav_favorites),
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
                    setOnClickListener {
                        // Home on Home still goes "home" (ends a search, back to the top).
                        if (!(active && isTabRoot(activity)) || activity is MobileHomeActivity) navigate(activity, destination.label, liveSourceId, this)
                    }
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
                    // Six tabs: a long name ("Favourites") shrinks a little on a narrow phone
                    // instead of being cut off.
                    androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        this, 8, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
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
        activity is MobileLiveActivity || activity is MobileSourceManagerActivity || activity is FavoritesActivity

    private var lastNavigationAt = 0L

    /**
     * Returns an empty, hidden placeholder for the caller's layout, and puts the real menu
     * beside the screen's content once it's laid out (content | menu).
     */
    /**
     * TV: the menu down the left edge (Home · Live · Movies · Series · Search · Settings), the
     * same place on every screen. Hidden while browsing; Left at the left edge of a screen, or
     * Back on a main tab, opens it over the screen. Up / Down move through it, Right or Back go
     * back to where the selection was. A screen can show it slim (icons only) beside its own
     * left-hand list ([showTvStrip]). It floats over the screen: opening it never moves the page.
     */
    private val menuOpeners = java.util.WeakHashMap<android.app.Activity, () -> Unit>()
    private val stripSetters = java.util.WeakHashMap<android.app.Activity, (Boolean) -> Unit>()
    private val menuOpen = java.util.WeakHashMap<android.app.Activity, () -> Boolean>()

    fun hasTvMenu(activity: android.app.Activity) = menuOpeners[activity] != null

    /** The side menu is open (its options selectable). */
    fun isTvMenuOpen(activity: android.app.Activity) = menuOpen[activity]?.invoke() == true
    private val menuClosers = java.util.WeakHashMap<android.app.Activity, () -> Unit>()
    /** TV: closes the side menu (if open) and clears any option left highlighted in it. */
    fun closeTvMenu(activity: android.app.Activity) { menuClosers[activity]?.invoke() }

    /** Width of the slim (icons only) side menu, for screens that lay out beside it. */
    const val TV_STRIP_DP = 64

    /** TV: show or hide the slim icons-only side menu at the left edge. */
    fun showTvStrip(activity: android.app.Activity, shown: Boolean) { stripSetters[activity]?.invoke(shown) }

    /** Kept for screens that still ask: the menu's first option. */
    interface TvMenuLeft { fun menuLeft(): Boolean }

    /** TV: a screen that knows where the selection goes when the side menu closes. */
    interface TvMenuReturn { fun focusFromMenu(): Boolean }

    /** TV: open the side menu at this screen's option. False when the screen has no menu. */
    fun openTvMenu(activity: android.app.Activity): Boolean {
        val open = menuOpeners[activity] ?: return false
        open(); return true
    }

    private fun tvRail(activity: AppCompatActivity, selected: String, liveSourceId: Long?): LinearLayout {
        val placeholder = LinearLayout(activity).apply { visibility = View.GONE }
        val destinations = listOf(
            Destination("Search", R.drawable.ic_ui_search),
            Destination("Home", R.drawable.ic_nav_home),
            Destination("Live", R.drawable.ic_nav_live),
            Destination("Movies", R.drawable.ic_nav_movies),
            Destination("Series", R.drawable.ic_nav_series),
            Destination("Favourites", R.drawable.ic_nav_favorites),
            Destination("Settings", R.drawable.ic_nav_settings)
        )
        activity.window.decorView.post {
            val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return@post
            val screen = content.getChildAt(0) ?: return@post
            if (screen.getTag(R.id.tv_focus_room) == "rail") return@post
            fun dp(v: Int) = MobileUi.dp(activity, v)
            val room = FrameLayout(activity).apply { setTag(R.id.tv_focus_room, "rail") }
            // Dims the screen while the menu is open.
            val scrim = View(activity).apply {
                setBackgroundColor(0x99000000.toInt()); visibility = View.GONE; isClickable = true; isFocusable = false
            }
            val drawer = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFA0B0E13.toInt(), 0xF20B0E13.toInt()))
                setPadding(dp(10), dp(24), dp(10), dp(24))
                elevation = dp(12).toFloat()
                visibility = View.GONE
            }
            val rail = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                tag = TvFocus.RAIL_TAG
            }
            // Options centred; the download in progress (if any) at the bottom.
            drawer.addView(rail, LinearLayout.LayoutParams(-1, -1))
            rail.addView(View(activity), LinearLayout.LayoutParams(-1, 0, 1f))
            drawer.setTag(R.id.tv_menu_bar, true)
            var lastContent: java.lang.ref.WeakReference<View>? = null
            var selectedTab: View? = null
            var expanded = false
            var stripWanted = false
            // Another screen was opened from this menu: when this screen comes back, the menu is
            // closed and the selection is on the screen (not on the menu's option for that screen).
            var leftViaMenu = false
            val labels = mutableListOf<View>()
            val tabs = mutableListOf<View>()
            var menuDownload: TvMenuDownload? = null
            fun layoutDrawer() {
                val lp = drawer.layoutParams as? FrameLayout.LayoutParams ?: return
                val w = dp(if (expanded) 236 else TV_STRIP_DP)
                if (lp.width != w) { lp.width = w; drawer.layoutParams = lp }
                labels.forEach { it.visibility = if (expanded) View.VISIBLE else View.GONE }
                menuDownload?.setExpanded(expanded)
                tabs.forEach { it.isFocusable = expanded }
                drawer.background = if (expanded || stripWanted)
                    GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xFA0B0E13.toInt(), 0xF20B0E13.toInt())) else null
                drawer.elevation = if (expanded) dp(12).toFloat() else 0f
                drawer.visibility = if (expanded || stripWanted) View.VISIBLE else View.GONE
                scrim.visibility = if (expanded) View.VISIBLE else View.GONE
                // Only the selected option is highlighted: an option left highlighted when this
                // screen opened another one (Series, then back to Home) loses it.
                rail.post { TvFocus.clearStaleMarks(rail) }
            }
            fun closeMenu() { if (!expanded) return; expanded = false; layoutDrawer() }
            fun backToScreen(): Boolean {
                val back = lastContent?.get()?.takeIf { it.isAttachedToWindow && it.isShown && isInside(it, screen) }
                closeMenu()
                // Screens with a category list (Live, Movies, Series): Right from the menu goes one
                // step, to the list with the current category selected, never straight to a channel.
                if ((activity as? TvMenuReturn)?.focusFromMenu() == true) return true
                if (back != null && back.requestFocus()) return true
                return screen.requestFocus(View.FOCUS_RIGHT) || screen.requestFocus(View.FOCUS_DOWN) ||
                    ((screen as? android.view.ViewGroup)?.getFocusables(View.FOCUS_FORWARD)?.firstOrNull { it.isShown }?.requestFocus() == true)
            }
            fun openMenu() {
                if (!expanded) { expanded = true; layoutDrawer() }
                rail.post { (selectedTab ?: tabs.firstOrNull())?.requestFocus(); TvFocus.clearStaleMarks(rail) }
            }
            scrim.setOnClickListener { backToScreen() }
            scrim.isFocusable = false
            destinations.forEach { destination ->
                val active = destination.label == selected
                val ink = if (active) MobileUi.ACCENT else MobileUi.TEXT
                val tab = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true; isFocusable = false
                    setPadding(dp(12), 0, dp(12), 0)
                    background = GradientDrawable().apply { setColor(0x00000000); cornerRadius = dp(12).toFloat() }
                    contentDescription = if (active) "${destination.label}, selected" else destination.label
                    setOnClickListener {
                        when {
                            destination.label == "Search" -> { closeMenu(); openSearch(activity) }
                            // Home on Home still goes "home": ends a search, back to the top.
                            active && activity is MobileHomeActivity -> { closeMenu(); navigate(activity, destination.label, liveSourceId, this) }
                            active -> backToScreen()
                            // Settings opens as a panel over this screen: close the menu first so
                            // its dimming doesn't stay on top of the screen behind the panel.
                            destination.label == "Settings" -> { backToScreen(); navigate(activity, destination.label, liveSourceId, this) }
                            else -> { leftViaMenu = true; navigate(activity, destination.label, liveSourceId, this) }
                        }
                    }
                }
                tab.addView(ImageView(activity).apply {
                    setImageResource(destination.icon); setColorFilter(ink); scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = null
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                val label = TextView(activity).apply {
                    text = destination.label; textSize = 16f; setTextColor(ink); maxLines = 1
                    setTypeface(typeface, if (active) Typeface.BOLD else Typeface.NORMAL)
                    visibility = View.GONE
                }
                labels += label
                tab.addView(label, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(16) })
                rail.addView(tab, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(4) })
                tabs += tab
                if (active) selectedTab = tab
            }
            content.removeView(screen)
            room.addView(screen, FrameLayout.LayoutParams(-1, -1))
            room.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            room.addView(drawer, FrameLayout.LayoutParams(dp(TV_STRIP_DP), -1, Gravity.START))
            content.addView(room, FrameLayout.LayoutParams(-1, -1))
            // The download bubble lives in the rail (so the menu stays open while it is selected).
            menuDownload = TvMenuDownload(activity, onUpFromButtons = { tabs.lastOrNull()?.requestFocus() },
                onRight = { backToScreen() }).also {
                    rail.addView(View(activity), LinearLayout.LayoutParams(-1, 0, 1f))
                    rail.addView(it.view, LinearLayout.LayoutParams(-1, -2))
                }
            menuOpeners[activity] = { openMenu() }
            menuOpen[activity] = { expanded }
            menuClosers[activity] = { leftViaMenu = false; closeMenu(); TvFocus.clearStaleMarks(rail) }
            stripSetters[activity] = { shown -> if (stripWanted != shown) { stripWanted = shown; layoutDrawer() } }
            // Keys inside the menu: Up / Down through the options (stopping at the ends), Right
            // back into the screen; Left stays.
            tabs.forEach { tab ->
                tab.setOnKeyListener { v, keyCode, event ->
                    if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener keyCode in DPAD_KEYS
                    val at = tabs.indexOf(v)
                    when (keyCode) {
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> { tabs.getOrNull(at - 1)?.requestFocus(); true }
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (at == tabs.size - 1) menuDownload?.focusButtons() else tabs.getOrNull(at + 1)?.requestFocus(); true
                        }
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (event.repeatCount == 0) backToScreen(); true }
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> true
                        else -> false
                    }
                }
            }
            room.viewTreeObserver.addOnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) rail.post { TvFocus.clearStaleMarks(rail) }
                if (!hasFocus || !leftViaMenu) return@addOnWindowFocusChangeListener
                leftViaMenu = false
                val f = activity.currentFocus
                if (expanded || f == null || isInside(f, rail)) backToScreen()
            }
            MenuTip.maybeShow(activity, room, drawer)
            // A screen with nothing to select opens the menu, so the remote is never stuck; a
            // screen still loading gets a moment first (the menu no longer flashes up on start).
            // Only before the viewer has pressed anything, and only if the screen is still empty
            // a second later (a screen redrawing its list, e.g. Downloads while a download
            // runs, is briefly empty: the menu opened by itself there).
            val openedAt = android.os.SystemClock.uptimeMillis()
            fun nothingToSelect(): Boolean {
                val f = activity.currentFocus
                return (f == null || !isInside(f, screen)) && screen.findFocus() == null &&
                    (screen as? android.view.ViewGroup)?.getFocusables(View.FOCUS_FORWARD).isNullOrEmpty()
            }
            // Main tabs only: a page opened from somewhere (Downloads from "View downloads", a
            // title…) never opens the menu by itself.
            val autoOpenAllowed = activity is MobileHomeActivity || activity is MobileLiveActivity ||
                activity is MobileAllLibraryActivity || activity is FavoritesActivity
            if (autoOpenAllowed) room.postDelayed({
                if (TvFocus.lastLeaveKeyAt > openedAt || TvFocus.lastUserKeyAt > openedAt || !nothingToSelect()) return@postDelayed
                room.postDelayed({
                    if (TvFocus.lastLeaveKeyAt > openedAt || TvFocus.lastUserKeyAt > openedAt || !nothingToSelect() || expanded) return@postDelayed
                    openMenu()
                }, 1000)
            }, 2500)
            // Remember the last item selected in the screen, for Right / Back from the menu; the
            // selection leaving the menu any other way (touch, the screen moving it) closes it.
            activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
                if (new == null || isInside(new, rail)) return@addOnGlobalFocusChangeListener
                if (isInside(new, screen)) lastContent = java.lang.ref.WeakReference(new)
                closeMenu()
            }
            // Back: the screen's own steps first (posters → categories, channels → categories);
            // then, on a main tab, the menu; Back in the menu goes out. On a page opened from a
            // tab (a title, a settings page, Add source) Back simply goes back.
            // (Settings is a panel on TV: Back closes it.)
            val mainTab = activity is MobileHomeActivity || activity is MobileLiveActivity ||
                activity is MobileAllLibraryActivity || activity is FavoritesActivity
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
                    if (isBack && !expanded && mainTab && room.isAttachedToWindow) {
                        val focus = activity.currentFocus
                        val inScreen = focus != null && isInside(focus, screen)
                        if (inScreen && (activity as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.hasEnabledCallbacks() != true) {
                            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                                // The screen takes a step back itself (it moves the selection): that's all.
                                original.dispatchKeyEvent(event)
                                if (activity.currentFocus !== focus) { backStepped = true; return true }
                            }
                            if (event.action == android.view.KeyEvent.ACTION_UP) openMenu()
                            return true
                        }
                    }
                    return original.dispatchKeyEvent(event)
                }
            }
        }
        return placeholder
    }

    private val DPAD_KEYS = setOf(android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)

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
            "Home" -> go(activity, Intent(activity, MobileHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MobileHomeActivity.EXTRA_FROM_MENU, true), aboveHome = false)
            "Favourites" -> go(activity, Intent(activity, FavoritesActivity::class.java))
            "Movies", "Series" -> go(activity, Intent(activity, MobileAllLibraryActivity::class.java).putExtra("kind", if (tab == "Movies") Kind.MOVIE.name else Kind.SERIES.name))
            // TV: Settings opens as a panel over this screen (Back closes it, back to here).
            "Settings" -> if (TvFocus.isTv(activity) && activity !is MobileSettingsActivity) go(activity, Intent(activity, MobileSourceManagerActivity::class.java), aboveHome = false)
                else go(activity, Intent(activity, MobileSourceManagerActivity::class.java)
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
