package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** One type scale for the TV screens (sp). */
object TvType {
    const val DISPLAY = 40f   // hero titles on Home
    const val TITLE = 34f     // detail page titles
    const val HEADING = 20f   // row and section headings
    const val BODY = 16f      // descriptions
    const val LABEL = 14f     // buttons, chips
    const val CAPTION = 13f   // metadata, hints
}

/**
 * The shared TV layout of the movie and series pages: a backdrop across the whole screen,
 * the title block low on the first screen, one large Play / Resume and small round icons
 * for everything else, named under the row when selected.
 */
object TvDetailsLayout {
    private const val SECONDARY_BG = 0x2EFFFFFF

    /** Shows only the mark before the two spaces ("✓  Watched" → "✓"). */
    private object FirstPart : android.text.method.TransformationMethod {
        override fun getTransformation(source: CharSequence?, view: View?): CharSequence =
            source?.toString()?.substringBefore("  ")?.trim() ?: ""
        override fun onFocusChanged(view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int,
                                    previouslyFocusedRect: android.graphics.Rect?) {}
    }

    /** Backdrop behind the whole page, fading into the background on the left and at the bottom. */
    fun stage(context: Context, artwork: ImageView, page: View): FrameLayout {
        val metrics = context.resources.displayMetrics
        val stage = FrameLayout(context).apply { setBackgroundColor(MobileUi.BG) }
        (artwork.parent as? android.view.ViewGroup)?.removeView(artwork)
        artwork.alpha = 0.6f
        artwork.scaleType = ImageView.ScaleType.CENTER_CROP
        stage.addView(artwork, FrameLayout.LayoutParams(-1, metrics.heightPixels, Gravity.TOP))
        stage.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(MobileUi.BG, 0xD90B0D10.toInt(), 0x400B0D10, 0x000B0D10))
        }, FrameLayout.LayoutParams(-1, metrics.heightPixels, Gravity.TOP))
        stage.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(MobileUi.BG, 0x000B0D10))
        }, FrameLayout.LayoutParams(-1, (metrics.heightPixels * 0.45f).toInt(), Gravity.BOTTOM))
        stage.addView(page, FrameLayout.LayoutParams(-1, -1))
        return stage
    }

    /** Names the selected icon under the row (keeps its space, so nothing moves). */
    fun caption(context: Context): TextView = MobileUi.text(context, " ", TvType.CAPTION).apply {
        setTextColor(MobileUi.MUTED)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(context, 10) }
    }

    /** The caption sits centred under the selected button (not at the start of the row). */
    private fun placeUnder(caption: TextView, button: View) {
        caption.post {
            val b = IntArray(2).also { button.getLocationInWindow(it) }
            val c = IntArray(2).also { caption.getLocationInWindow(it) }
            val textW = caption.paint.measureText(caption.text.toString())
            val centre = b[0] - (c[0] - caption.translationX) + button.width / 2f
            caption.translationX = (centre - caption.paddingLeft - textW / 2f).coerceAtLeast(0f)
        }
    }

    /** The one large button. */
    /** Marks a details page's Play button (Up from the trailer and the TMDB lines comes back to it). */
    const val PLAY_TAG = "tv_details_play"

    fun play(chip: TextView) {
        chip.tag = PLAY_TAG
        val d = chip.resources.displayMetrics.density
        chip.compoundDrawables[1]?.let { icon -> icon.mutate().setTint(MobileUi.PRIMARY_INK); chip.setCompoundDrawablesRelative(icon, null, null, null) }
        chip.compoundDrawablePadding = (10 * d).toInt()
        chip.textSize = TvType.LABEL + 3f
        chip.setTypeface(chip.typeface, android.graphics.Typeface.BOLD)
        chip.setTextColor(MobileUi.PRIMARY_INK)
        chip.setPadding((26 * d).toInt(), 0, (30 * d).toInt(), 0)
        chip.background = GradientDrawable().apply { setColor(MobileUi.PRIMARY_BUTTON); cornerRadius = 28 * d }
        chip.layoutParams = LinearLayout.LayoutParams(-2, (56 * d).toInt()).apply { marginEnd = (22 * d).toInt() }
    }

    /**
     * A small round icon. Chips with an icon keep their label (the caption reads it, and later
     * label changes such as "Queued" still work) but draw only the icon; glyph buttons
     * (♥, ✓) keep their glyph.
     */
    fun icon(button: TextView, caption: TextView) {
        val d = button.resources.displayMetrics.density
        val size = (46 * d).toInt()
        val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(SECONDARY_BG) }
        val icon = button.compoundDrawables[1]
        if (icon != null) {
            icon.mutate().setTint(Color.WHITE)
            button.setCompoundDrawables(null, null, null, null)
            button.background = LayerDrawable(arrayOf(circle, icon)).apply {
                setLayerGravity(1, Gravity.CENTER)
                setLayerSize(1, (22 * d).toInt(), (22 * d).toInt())
            }
            button.setTextColor(Color.TRANSPARENT)
            button.textSize = 1f
        } else {
            button.background = circle
            button.textSize = 18f
            // "✓  Watched": the circle shows the mark, the caption the words.
            if (button.text.contains("  ")) button.transformationMethod = FirstPart
        }
        button.elevation = 0f
        button.setPadding(0, 0, 0, 0)
        button.gravity = Gravity.CENTER
        button.layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = (12 * d).toInt() }
        val worded = icon != null || button.text.contains("  ")
        fun label(): CharSequence = if (worded) button.text.toString().substringAfter("  ").trim() else button.contentDescription ?: ""
        if (worded) button.contentDescription = label()
        val previous = button.onFocusChangeListener
        button.setOnFocusChangeListener { v, has ->
            previous?.onFocusChange(v, has)
            if (has) { caption.text = label(); placeUnder(caption, button) }
            else if (caption.text.toString() == label().toString()) caption.text = " "
        }
        button.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (worded) button.contentDescription = label()
                if (button.isFocused) caption.text = label()
            }
        })
    }
}
