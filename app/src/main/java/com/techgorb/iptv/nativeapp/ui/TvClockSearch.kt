package com.techgorb.iptv.nativeapp.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.techgorb.iptv.nativeapp.R

/**
 * TV: the same search on every screen, in the same place as Home: a magnifying glass just left
 * of the clock that grows into the search box (and shrinks back when you leave it empty).
 * A screen's own buttons (Sort, guide options) sit left of the glass in the same bar, in the
 * same dark round look.
 *
 * Bar, right to left: clock · glass / box · the screen's buttons.
 */
class TvClockSearch private constructor(
    private val activity: Activity,
    val bar: LinearLayout,
    val box: EditText,
    val glass: ImageView
) {
    private val d = activity.resources.displayMetrics.density
    private val openWidth = (260 * d).toInt()
    var isOpen = false; private set
    /** The recent-searches chips under the box, when the box has them. */
    var strip: View? = null; internal set

    /** What Up from a screen's top row selects: the box while it is open, else the glass. */
    fun focusEntry(): Boolean = if (isOpen) box.requestFocus() else glass.requestFocus()

    fun open() {
        if (isOpen) { box.requestFocus(); return }
        isOpen = true
        val start = glass.width.coerceAtLeast((32 * d).toInt())
        glass.visibility = View.GONE
        val lp = box.layoutParams as LinearLayout.LayoutParams
        lp.width = start; box.layoutParams = lp
        box.visibility = View.VISIBLE
        box.requestFocus()
        ValueAnimator.ofInt(start, openWidth).apply {
            duration = 220; interpolator = DecelerateInterpolator()
            addUpdateListener { lp.width = it.animatedValue as Int; box.layoutParams = lp }
            start()
        }
    }

    /** Called when the box shrinks back to the glass. */
    var onClosed: (() -> Unit)? = null

    fun close(keepFocus: Boolean = false) {
        if (!isOpen) return
        isOpen = false
        onClosed?.invoke()
        val hadFocus = box.hasFocus()
        box.visibility = View.GONE
        glass.visibility = View.VISIBLE
        if (hadFocus || keepFocus) glass.requestFocus()
    }

    companion object {
        const val GLASS_TAG = "tv_clock_search"

        /** Round dark button look of the glass, for the screen's buttons in the bar. */
        fun pill(view: View, d: Float) {
            view.background = GradientDrawable().apply { setColor(0x8C0B0D10.toInt()); cornerRadius = 999f }
            view.minimumHeight = (32 * d).toInt()
        }

        /**
         * Puts [box] (already made by the screen, with its text listener) and a glass into the
         * clock bar, with [leading] to their left. Tries for a moment if the clock is not up yet.
         * [recentsKey]: recent searches under the box, as elsewhere.
         */
        fun install(activity: Activity, box: EditText, leading: List<View>, recentsKey: String?,
                    onReady: (TvClockSearch) -> Unit) {
            fun attempt(tries: Int) {
                val bar = TvFocus.clockBar(activity)
                if (bar == null) {
                    if (tries > 0) activity.window.decorView.postDelayed({ attempt(tries - 1) }, 100)
                    return
                }
                val d = activity.resources.displayMetrics.density
                val glass = ImageView(activity).apply {
                    tag = GLASS_TAG
                    setImageResource(R.drawable.ic_ui_search)
                    setColorFilter(MobileUi.TEXT)
                    background = GradientDrawable().apply { setColor(0x8C0B0D10.toInt()); shape = GradientDrawable.OVAL }
                    val pad = (7 * d).toInt(); setPadding(pad, pad, pad, pad)
                    isFocusable = true; isClickable = true
                    contentDescription = box.hint?.toString() ?: "Search"
                }
                (box.parent as? ViewGroup)?.removeView(box)
                box.textSize = 13f
                box.visibility = View.GONE
                val size = (32 * d).toInt()
                var at = 0
                leading.forEach { v ->
                    (v.parent as? ViewGroup)?.removeView(v)
                    bar.addView(v, at++, LinearLayout.LayoutParams(-2, size).apply { marginEnd = (8 * d).toInt() })
                }
                bar.addView(box, at++, LinearLayout.LayoutParams(size, (36 * d).toInt()).apply { marginEnd = (8 * d).toInt() })
                bar.addView(glass, at, LinearLayout.LayoutParams(size, size).apply { marginEnd = (8 * d).toInt() })
                val search = TvClockSearch(activity, bar, box, glass)
                glass.setOnClickListener { search.open() }
                if (recentsKey != null) {
                    // The chips land beside the bar in the window; put them under the box.
                    RecentSearches.attach(box, recentsKey)
                    val decor = activity.window.decorView as? ViewGroup
                    val strip = (0 until (decor?.childCount ?: 0)).map { decor!!.getChildAt(it) }
                        .lastOrNull { it.tag == "recent_searches_strip" }
                    if (strip != null) {
                        strip.layoutParams = FrameLayout.LayoutParams((420 * d).toInt(), -2,
                            android.view.Gravity.TOP or android.view.Gravity.END).apply {
                            topMargin = (52 * d).toInt(); marginEnd = (28 * d).toInt()
                        }
                        strip.elevation = 30 * d
                        search.strip = strip
                    }
                }
                // Leaving an empty box shrinks it back to the glass.
                activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
                    if (!search.isOpen || now === box) return@addOnGlobalFocusChangeListener
                    val s = search.strip
                    var v: View? = now
                    while (v != null) { if (v === s) return@addOnGlobalFocusChangeListener; v = v.parent as? View }
                    if (box.text.isNullOrBlank()) box.post { if (!box.hasFocus() && box.text.isNullOrBlank()) search.close() }
                }
                onReady(search)
            }
            attempt(20)
        }
    }
}
