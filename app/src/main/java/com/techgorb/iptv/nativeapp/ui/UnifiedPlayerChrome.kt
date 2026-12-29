package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.mediarouter.app.MediaRouteButton
import com.techgorb.iptv.nativeapp.R

/**
 * Shared, backend-neutral on-screen player interface.
 *
 * Both the Media3 and LibVLC playback paths use this exact view hierarchy. The
 * backend supplies only action callbacks and timeline state; it never owns or
 * replaces the visible controls. This keeps menus, touch targets, aspect-ratio
 * access and playback chrome consistent when the decoder changes.
 */
class UnifiedPlayerChrome(
    context: Context,
    host: FrameLayout,
    title: String,
    isLive: Boolean,
    callbacks: Callbacks
) {
    data class Callbacks(
        val onClose: () -> Unit,
        val onPlayPause: () -> Unit,
        val onSeekBackward: () -> Unit,
        val onSeekForward: () -> Unit,
        val onPreviousChannel: () -> Unit,
        val onNextChannel: () -> Unit,
        val onAudio: (View) -> Unit,
        val onSubtitles: (View) -> Unit,
        val onSpeed: (View) -> Unit,
        val onAspectRatio: (View) -> Unit,
        val onMore: (View) -> Unit,
        val onToggleRotationLock: () -> Unit = {},
        val onToggleFullscreen: () -> Unit = {},
        val onPreviousEpisode: () -> Unit = {},
        val onNextEpisode: () -> Unit = {},
        val onEpisodes: (View) -> Unit = {}
    )

    val overlay = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val topControls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val middleControls = FrameLayout(context).apply { clipChildren = false; clipToPadding = false }
    private var centreRow: LinearLayout? = null
    val bottomControls = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val titleView: TextView
    val playPauseButton: TextView
    val seekBar: SeekBar
    val elapsedView: TextView
    val durationView: TextView
    val previousChannelButton: TextView
    val nextChannelButton: TextView
    /** Series only: previous / next episode either side of the seek buttons. */
    val previousEpisodeButton: TextView
    val nextEpisodeButton: TextView
    /** Series only: opens the season and episode list. */
    val episodesButton: TextView
    /** The row of buttons under the timeline (Down from here opens the episode row). */
    lateinit var actionsRow: LinearLayout
    val episodeRailHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    /** TV, series: a small "⌄ Episodes" under the buttons, saying that Down shows them. */
    val episodeHint: TextView = TextView(context).apply {
        text = "⌄  Episodes"; textSize = 11f; setTextColor(0xB3FFFFFF.toInt()); gravity = Gravity.CENTER
        isFocusable = false; visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    /** Live: the guide's now / next line under the title. */
    val infoView: TextView
    private val playPauseParams: LinearLayout.LayoutParams
    val audioButton: TextView
    val subtitlesButton: TextView
    val speedButton: TextView
    val aspectButton: TextView
    val moreButton: TextView
    val rotationLockButton: TextView
    val fullscreenButton: TextView
    /** Google Cast route selector shown in the top-right player toolbar. */
    val castButton: MediaRouteButton
    private val topShade: LinearLayout

    private var isLive = false
    private var controlsShown = true
    private var clockSize = 0
    private var timeMode = 0
    private val infoContext = context
    private fun infoText(ctx: Context) = TextView(ctx).apply {
        setTextColor(Color.WHITE)
        setShadowLayer(6f, 0f, 1f, 0xE6000000.toInt())
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        isFocusable = false; isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    private val clockView = android.widget.TextClock(context).apply {
        format12Hour = "h:mm a"; format24Hour = "HH:mm"
        setTextColor(Color.WHITE)
        setShadowLayer(6f, 0f, 1f, 0xE6000000.toInt())
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        isFocusable = false; isClickable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.GONE
    }
    private val timeView = infoText(context)
    private lateinit var topControlsRef: LinearLayout
    private val endsAt = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)

    init {
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        // TV: everything sits in one slim bottom bar, so the picture is never covered in the middle.
        val tv = TvFocus.isTvContextPublic(context)
        fun icon(res: Int, description: String, padding: Int = 9, action: (View) -> Unit) =
            MobileUi.iconButton(context, res, description, Color.WHITE, padding, action)

        // ---- Top: back · title · cast · rotation lock -------------------------
        topShade = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xB3000000.toInt(), 0x00000000))
            setPadding(dp(8), dp(6), dp(8), dp(22))
        }
        topControls.addView(icon(R.drawable.ic_ui_back, "Close player") { callbacks.onClose() },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        titleView = MobileUi.text(context, title.ifBlank { "Now playing" }, if (tv) 20f else 15f, true).apply {
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(6), 0, dp(6), 0)
            setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
        }
        topControls.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
        castButton = MediaRouteButton(context).apply {
            contentDescription = "Cast to a TV or speaker"
            minimumWidth = dp(44)
            minimumHeight = dp(44)
            isFocusable = true
        }
        topControls.addView(castButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        rotationLockButton = icon(R.drawable.ic_ui_rotate, "Lock screen rotation", 11) { callbacks.onToggleRotationLock() }
        topControls.addView(rotationLockButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        topShade.addView(topControls, LinearLayout.LayoutParams(-1, -2))
        infoView = MobileUi.text(context, "", 11.5f).apply {
            setTextColor(0xE6FFFFFF.toInt())
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(50), 0, dp(12), 0)
            setShadowLayer(4f, 0f, 1f, 0x99000000.toInt())
            visibility = View.GONE
        }
        topShade.addView(infoView, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(topShade, LinearLayout.LayoutParams(-1, -2))

        // ---- Centre: big play/pause with seek (VOD) or channel (Live) either side --
        val centre = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val sideFill = 0x59000000
        previousChannelButton = icon(R.drawable.ic_ui_prev, "Previous channel", 12) { callbacks.onPreviousChannel() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_prev, Color.WHITE, 12, sideFill)
            visibility = if (isLive) View.VISIBLE else View.GONE
        }
        nextChannelButton = icon(R.drawable.ic_ui_next, "Next channel", 12) { callbacks.onNextChannel() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_next, Color.WHITE, 12, sideFill)
            visibility = if (isLive) View.VISIBLE else View.GONE
        }
        val rewind = icon(R.drawable.ic_ui_rewind, "Back 10 seconds", 12) { callbacks.onSeekBackward() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_rewind, Color.WHITE, 12, sideFill)
            visibility = if (isLive) View.GONE else View.VISIBLE
        }
        val forward = icon(R.drawable.ic_ui_forward, "Forward 10 seconds", 12) { callbacks.onSeekForward() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_forward, Color.WHITE, 12, sideFill)
            visibility = if (isLive) View.GONE else View.VISIBLE
        }
        previousEpisodeButton = icon(R.drawable.ic_ui_prev, "Previous episode", 12) { callbacks.onPreviousEpisode() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_prev, Color.WHITE, 12, sideFill)
            visibility = View.GONE
        }
        nextEpisodeButton = icon(R.drawable.ic_ui_next, "Next episode", 12) { callbacks.onNextEpisode() }.apply {
            MobileUi.setIconBackground(this, R.drawable.ic_ui_next, Color.WHITE, 12, sideFill)
            visibility = View.GONE
        }
        playPauseButton = icon(R.drawable.ic_ui_play, "Play", 16) { callbacks.onPlayPause() }.apply {
            setTag(R.id.tv_initial_focus, true)   // TV: the player opens with Play / Pause selected
            MobileUi.setIconBackground(this, R.drawable.ic_ui_play, MobileUi.PRIMARY_INK, 16, MobileUi.ACCENT)
        }
        val side = if (tv) 40 else 52
        val small = if (tv) 40 else 44
        centre.addView(previousEpisodeButton, LinearLayout.LayoutParams(dp(small), dp(small)).apply { marginEnd = dp(if (tv) 8 else 14) })
        centre.addView(previousChannelButton, LinearLayout.LayoutParams(dp(side), dp(side)))
        centre.addView(rewind, LinearLayout.LayoutParams(dp(side), dp(side)))
        playPauseParams = (if (tv) LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12); marginEnd = dp(12) }
            else LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginStart = dp(34); marginEnd = dp(34) })
        centre.addView(playPauseButton, playPauseParams)
        centre.addView(forward, LinearLayout.LayoutParams(dp(side), dp(side)))
        centre.addView(nextChannelButton, LinearLayout.LayoutParams(dp(side), dp(side)))
        centre.addView(nextEpisodeButton, LinearLayout.LayoutParams(dp(small), dp(small)).apply { marginStart = dp(if (tv) 8 else 14) })
        centreRow = centre
        if (!tv) middleControls.addView(centre, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        overlay.addView(middleControls, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- Bottom: timeline + compact icon actions ---------------------------
        val bottomShade = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(0xCC000000.toInt(), 0x00000000))
            setPadding(dp(12), dp(24), dp(8), dp(4))
        }
        val seekRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        elapsedView = MobileUi.text(context, "0:00", 11f, true).apply { setTextColor(Color.WHITE) }
        durationView = MobileUi.text(context, if (isLive) "LIVE" else "--:--", 11f, true).apply {
            setTextColor(if (isLive) 0xFFFF6B6B.toInt() else Color.WHITE)
            gravity = Gravity.END
        }
        seekBar = SeekBar(context).apply {
            max = 1000
            isEnabled = !isLive
            visibility = if (isLive) View.INVISIBLE else View.VISIBLE
            progressTintList = android.content.res.ColorStateList.valueOf(MobileUi.ACCENT_STRONG)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
        }
        seekRow.addView(elapsedView, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(4) })
        seekRow.addView(seekBar, LinearLayout.LayoutParams(0, dp(28), 1f))
        seekRow.addView(durationView, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
        bottomShade.addView(seekRow, LinearLayout.LayoutParams(-1, -2))
        // TV: Down from the progress bar goes to Play / Pause (not the nearest button, Subtitles).
        if (tv) {
            if (playPauseButton.id == View.NO_ID) playPauseButton.id = View.generateViewId()
            seekBar.nextFocusDownId = playPauseButton.id
        }

        val actions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL or Gravity.END }
        subtitlesButton = icon(R.drawable.ic_ui_subtitles, "Subtitles", 10, callbacks.onSubtitles)
        audioButton = icon(R.drawable.ic_ui_audio, "Audio track", 10, callbacks.onAudio)
        speedButton = MobileUi.text(context, "1×", 13f, true).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            contentDescription = "Playback speed"
            isClickable = true; isFocusable = true
            background = MobileUi.ripple(context)
            setOnClickListener { callbacks.onSpeed(it) }
            visibility = if (isLive) View.GONE else View.VISIBLE
            tag = if (isLive) "live" else null
        }
        aspectButton = icon(R.drawable.ic_ui_aspect, "Picture size", 10, callbacks.onAspectRatio)
        fullscreenButton = icon(R.drawable.ic_ui_fullscreen, "Full screen", 9) { callbacks.onToggleFullscreen() }
        moreButton = icon(R.drawable.ic_ui_more, "More options", 9, callbacks.onMore)
        // TV: a labelled button ("Episodes" / "Channels"), easy to spot next to Subtitles and Audio.
        episodesButton = (if (tv) MobileUi.text(context, "☰  Episodes", 13f, true).apply {
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
            contentDescription = "Episodes"
            setPadding(dp(14), 0, dp(14), 0)
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(22).toFloat() }
            isClickable = true; isFocusable = true
            setOnClickListener { callbacks.onEpisodes(it) }
        } else icon(R.drawable.ic_ui_guide, "Episodes", 10, callbacks.onEpisodes)).apply { visibility = View.GONE }
        if (tv) {
            // Transport on the left, options on the right, one row; phone-only buttons hidden.
            fullscreenButton.visibility = View.GONE
            rotationLockButton.visibility = View.GONE
            castButton.visibility = View.GONE
            actions.addView(centre, LinearLayout.LayoutParams(-2, -2))
            actions.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        }
        listOf<View>(episodesButton, subtitlesButton, audioButton, speedButton, aspectButton, fullscreenButton, moreButton).forEach {
            actions.addView(it, LinearLayout.LayoutParams(if (tv && it === episodesButton) -2 else dp(44), dp(44)).apply {
                if (tv && it === episodesButton) marginEnd = dp(8)
            })
        }
        if (tv) {
            // Redesign: option buttons sit on small round see-through discs, like the rest of the TV app.
            val disc = 0x26FFFFFF
            MobileUi.setIconBackground(subtitlesButton, R.drawable.ic_ui_subtitles, Color.WHITE, 10, disc)
            MobileUi.setIconBackground(audioButton, R.drawable.ic_ui_audio, Color.WHITE, 10, disc)
            MobileUi.setIconBackground(aspectButton, R.drawable.ic_ui_aspect, Color.WHITE, 10, disc)
            MobileUi.setIconBackground(moreButton, R.drawable.ic_ui_more, Color.WHITE, 9, disc)
            speedButton.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(disc) }
            for (i in 0 until actions.childCount) (actions.getChildAt(i).layoutParams as? LinearLayout.LayoutParams)?.let {
                if (actions.getChildAt(i) !== centre) it.marginStart = dp(6)
            }
        }
        bottomShade.addView(actions, LinearLayout.LayoutParams(-1, if (tv) -2 else dp(46)))
        actionsRow = actions
        // TV, series: Down from the controls shows the season's episodes here (EpisodeRail).
        if (tv) bottomShade.addView(episodeHint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        bottomShade.addView(episodeRailHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        bottomControls.addView(bottomShade, LinearLayout.LayoutParams(-1, -2))
        overlay.addView(bottomControls, LinearLayout.LayoutParams(-1, -2))
        host.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        // Clock (top corner) and playing time (bottom corner), shown while the controls are hidden.
        val edge = dp(if (tv) 28 else 12)
        host.addView(clockView, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(if (tv) 22 else 10); marginEnd = edge })
        host.addView(timeView, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = dp(if (tv) 22 else 10); marginEnd = edge })
        this.isLive = isLive
        topControlsRef = topControls
        // TV: the progress bar keeps the selection while seeking. Left / Right never move it off
        // the bar (they seek), so if it leaves without Up / Down / OK / Back (the player
        // reloading after a seek, a button reappearing, the first seek of a video) it goes back.
        if (tv) host.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            if (old !== seekBar || new === seekBar || !controlsShown) return@addOnGlobalFocusChangeListener
            if (android.os.SystemClock.uptimeMillis() - TvFocus.lastLeaveKeyAt < 600L) return@addOnGlobalFocusChangeListener
            if (new != null && !generateSequence(new as View?) { it.parent as? View }.any { it === overlay }) return@addOnGlobalFocusChangeListener   // a panel opened
            seekBar.post { if (seekBar.isShown && seekBar.isEnabled && controlsShown) seekBar.requestFocus() }
        }
        applyInfoOverlays()
    }

    /** Shows the series controls (previous / next episode and the episode list). */
    fun setEpisodeMode(enabled: Boolean) {
        val v = if (enabled) View.VISIBLE else View.GONE
        previousEpisodeButton.visibility = v
        nextEpisodeButton.visibility = v
        episodesButton.visibility = v
        if (TvFocus.isTvContextPublic(episodeHint.context)) episodeHint.visibility = if (enabled && episodeRailHost.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        val density = playPauseButton.resources.displayMetrics.density
        val tv = TvFocus.isTvContextPublic(playPauseButton.context)
        val margin = ((if (tv) 12 else if (enabled) 20 else 34) * density + 0.5f).toInt()
        playPauseParams.marginStart = margin
        playPauseParams.marginEnd = margin
        playPauseButton.layoutParams = playPauseParams
    }

    /** Live TV: no Subtitles button; the list button opens the channel list instead of episodes. */
    fun setChannelListMode(live: Boolean) {
        if (!live) return
        subtitlesButton.visibility = View.GONE
        episodesButton.visibility = View.VISIBLE
        episodesButton.contentDescription = "Channel list"
        if (TvFocus.isTvContextPublic(episodesButton.context)) episodesButton.text = "☰  Channels"
    }

    /** Live guide line ("Now: … / Next: …"); blank hides it. */
    fun setInfo(text: String) {
        infoView.text = text
        infoView.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private var shownBefore = false
    /** Re-reads the clock / time choices (after the viewer changes them). */
    fun applyInfoOverlays() {
        clockSize = PlaybackPreferences.playerClock(infoContext)
        timeMode = PlaybackPreferences.playerTime(infoContext)
        clockCorner = PlaybackPreferences.playerClockCorner(infoContext)
        val timeCorner = PlaybackPreferences.playerTimeCorner(infoContext)
        val tv = TvFocus.isTvContextPublic(infoContext)
        val d = infoContext.resources.displayMetrics.density
        fun dp(v: Int) = (v * d + 0.5f).toInt()
        val size = PlaybackPreferences.playerInfoSize(infoContext)
        clockView.textSize = (if (tv) floatArrayOf(0f, 16f, 22f, 30f) else floatArrayOf(0f, 13f, 17f, 23f))[clockSize]
            .takeIf { it > 0f } ?: 16f
        timeView.textSize = (if (tv) floatArrayOf(14f, 18f, 24f) else floatArrayOf(12f, 15f, 19f))[size - 1]
        val edge = dp(if (tv) 28 else 12)
        val vertical = dp(if (tv) 22 else 10)
        fun place(view: View, corner: Int, extra: Int) {
            val lp = (view.layoutParams as? FrameLayout.LayoutParams) ?: return
            lp.gravity = (if (corner < 2) Gravity.TOP else Gravity.BOTTOM) or (if (corner % 2 == 0) Gravity.START else Gravity.END)
            lp.topMargin = if (corner < 2) vertical + extra else 0
            lp.bottomMargin = if (corner >= 2) vertical + extra else 0
            lp.marginStart = edge; lp.marginEnd = edge
            view.layoutParams = lp
        }
        place(clockView, clockCorner, 0)
        // Same corner: the time sits just inside the clock instead of on top of it.
        place(timeView, timeCorner, if (clockSize > 0 && timeCorner == clockCorner) (clockView.textSize * 1.5f).toInt() else 0)
        // TV: a long title in the top bar never runs under a clock in a top corner.
        if (tv && ::topControlsRef.isInitialized) {
            val room = if (clockSize > 0 && clockCorner < 2) (clockView.textSize * 5f).toInt() else 0
            topControlsRef.setPadding(if (clockCorner == 0) room else 0, topControlsRef.paddingTop,
                if (clockCorner == 1) room else 0, topControlsRef.paddingBottom)
        }
        updateInfoVisibility()
    }

    private var clockCorner = 1

    private fun updateInfoVisibility() {
        // TV, top corner: the clock stays up with the controls (the top bar has room for it).
        // Phone, or a bottom corner: it steps aside for the buttons and the timeline.
        val tv = TvFocus.isTvContextPublic(infoContext)
        val clock = if (clockSize > 0 && ((tv && clockCorner < 2) || !controlsShown)) View.VISIBLE else View.GONE
        if (clockView.visibility != clock) clockView.visibility = clock
        val time = if (timeMode > 0 && !isLive && !controlsShown && !timeView.text.isNullOrEmpty()) View.VISIBLE else View.GONE
        if (timeView.visibility != time) timeView.visibility = time
    }

    /** Called with the player's position on each timeline tick (no timer of its own). */
    fun setTime(positionMs: Long, durationMs: Long) {
        if (timeMode == 0 || isLive) return
        val text = if (durationMs <= 0L) "" else when (timeMode) {
            1 -> "${clockText(positionMs)} / ${clockText(durationMs)}"
            2 -> "−" + clockText((durationMs - positionMs).coerceAtLeast(0L))
            else -> "Ends at " + endsAt.format(java.util.Date(System.currentTimeMillis() + (durationMs - positionMs).coerceAtLeast(0L)))
        }
        if (timeView.text?.toString() != text) timeView.text = text
        updateInfoVisibility()
    }

    private fun clockText(ms: Long): String {
        val total = ms / 1000L
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", total / 3600, (total / 60) % 60, total % 60)
    }

    /** When the controls last hid with the progress bar selected (TV: they come back on it). */
    private var seekHiddenAt = 0L

    fun setControlsVisible(visible: Boolean) {
        if (!visible && controlsShown && seekBar.hasFocus()) seekHiddenAt = android.os.SystemClock.uptimeMillis()
        val appearing = visible && !shownBefore
        shownBefore = visible
        controlsShown = visible
        updateInfoVisibility()
        topShade.visibility = if (visible) View.VISIBLE else View.GONE
        middleControls.visibility = if (visible) View.VISIBLE else View.GONE
        bottomControls.visibility = if (visible) View.VISIBLE else View.GONE
        // Remote: controls always appear with Play/Pause selected (never Back, where OK would
        // leave the player); while they stay up, the selection stays where the viewer put it.
        if (visible && TvFocus.isTvContextPublic(playPauseButton.context) &&
            (appearing || listOf(topShade, middleControls, bottomControls).none { it.hasFocus() })) playPauseButton.post {
            // Not when a player panel (subtitles, audio, options…) has the selection.
            val focused = playPauseButton.rootView.findFocus()
            if (focused == null || generateSequence(focused as View?) { it.parent as? View }.any { it === overlay }) {
                // Still seeking (the bar was selected a moment ago): stay on the bar.
                val backToSeek = appearing && seekBar.isShown && android.os.SystemClock.uptimeMillis() - seekHiddenAt < 8_000L
                if (backToSeek) seekBar.requestFocus() else playPauseButton.requestFocus()
            }
        }
    }

    fun setPlaying(playing: Boolean) {
        MobileUi.setIconBackground(playPauseButton, if (playing) R.drawable.ic_ui_pause else R.drawable.ic_ui_play,
            MobileUi.PRIMARY_INK, 16, MobileUi.ACCENT)
        playPauseButton.contentDescription = if (playing) "Pause" else "Play"
    }

    fun setSpeed(speed: Float) {
        speedButton.text = if (kotlin.math.abs(speed - 1f) < 0.01f) "1×" else "${speed}×"
    }

    fun setAspectLabel(label: String) {
        aspectButton.contentDescription = "Change picture size. Current mode: ${label.ifBlank { "Auto" }}"
    }

    fun setRotationLocked(locked: Boolean) {
        MobileUi.setIconBackground(rotationLockButton, if (locked) R.drawable.ic_ui_lock else R.drawable.ic_ui_rotate, Color.WHITE, 11)
        rotationLockButton.contentDescription = if (locked) "Unlock screen rotation" else "Lock screen rotation"
    }

    fun setFullscreen(fullscreen: Boolean) {
        MobileUi.setIconBackground(fullscreenButton, if (fullscreen) R.drawable.ic_ui_fullscreen_exit else R.drawable.ic_ui_fullscreen, Color.WHITE, 9)
        fullscreenButton.contentDescription = if (fullscreen) "Exit full screen" else "Enter full screen"
    }

    /** Reduce the control row for a portrait VOD window while keeping key actions visible. */
    fun setCompactMode(compact: Boolean) {
        audioButton.visibility = if (compact) View.GONE else View.VISIBLE
        if (speedButton.tag != "live") speedButton.visibility = if (compact) View.GONE else View.VISIBLE
        // The small portrait video leaves little height between the top bar and the timeline:
        // smaller round buttons there, so the play / pause circle is never cut off.
        val row = centreRow ?: return
        if (TvFocus.isTvContextPublic(row.context)) return
        // Scaled as a whole (circle and icon together) so the icons keep their proportions.
        val scale = if (compact) 0.75f else 1f
        row.scaleX = scale
        row.scaleY = scale
    }


}
