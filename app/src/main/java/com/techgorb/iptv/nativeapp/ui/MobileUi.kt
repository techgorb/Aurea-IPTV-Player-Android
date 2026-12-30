package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Shared, lightweight phone UI primitives and Minimal Dark design tokens. */
object MobileUi {
    // Keep these tokens shared by screens, menus, dialogs, overlays and player sheets.
    const val BG = 0xFF0A0D12.toInt()              // --bg
    const val PANEL = 0xFF141920.toInt()           // --surface
    const val PANEL_ALT = 0xFF1A2029.toInt()       // --surface-2
    const val PANEL_RAISED = 0xFF222A34.toInt()    // --surface-3
    const val PANEL_OVERLAY = 0xF5141920.toInt()     // translucent player-sheet surface
    const val TEXT = 0xFFF2F4F7.toInt()            // --text
    const val MUTED = 0xFFA9B2BD.toInt()           // --muted
    const val SUBTLE = 0xFF7F8A96.toInt()          // --subtle
    const val ACCENT = 0xFFF2B640.toInt()          // --accent
    const val ACCENT_STRONG = 0xFFF5C668.toInt()   // --accent-strong
    const val ACCENT_SOFT = 0xFF3A2F17.toInt()     // --accent-soft
    const val CYAN = ACCENT_STRONG                // compatibility alias; no neon cyan
    const val WARM = 0xFFCBB995.toInt()            // --warm
    const val SUCCESS = 0xFF87BDA6.toInt()         // --success
    const val DANGER = 0xFFD17C7C.toInt()          // --danger
    const val STROKE = 0xFF26303B.toInt()          // --line
    const val PRIMARY_BUTTON = 0xFFF2B640.toInt()
    const val PRIMARY_INK = 0xFF16120A.toInt()

    fun dp(context: Context, value: Int): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()
    fun text(context: Context, value: CharSequence, size: Float = 15f, bold: Boolean = false): TextView =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(TEXT)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = true
        }

    fun card(context: Context, radius: Int = 18): GradientDrawable = GradientDrawable().apply {
        setColor(PANEL)
        cornerRadius = dp(context, radius).toFloat()
        setStroke(dp(context, 1), STROKE)
    }

    fun button(context: Context, label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 14f
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            setPadding(dp(context, 15), dp(context, 12), dp(context, 15), dp(context, 12))
            // Pill shape, like the rest of the redesign (no extra drawing cost).
            background = GradientDrawable().apply {
                setColor(PANEL_RAISED)
                cornerRadius = dp(context, 999).toFloat()
                setStroke(dp(context, 1), STROKE)
            }
            // Same size as before when it sizes itself (44 dp tall), but with little padding above
            // and below the text: a button given a set height (34–40 dp) used to cut its text.
            setPadding(dp(context, 20), dp(context, 5), dp(context, 20), dp(context, 5))
            minHeight = dp(context, 44)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    fun primaryButton(context: Context, label: String, onClick: () -> Unit): TextView =
        button(context, label, onClick).apply {
            setTextColor(PRIMARY_INK)
            background = GradientDrawable().apply {
                setColor(PRIMARY_BUTTON)
                cornerRadius = dp(context, 999).toFloat()
            }
            setTypeface(typeface, Typeface.BOLD)
        }

    fun input(context: Context, hintText: String, secret: Boolean = false): EditText = EditText(context).apply {
        hint = hintText
        textSize = 15f
        setTextColor(TEXT)
        setHintTextColor(MUTED)
        setSingleLine(true)
        // TV: the keyboard never covers the whole screen with a full-width typing bar.
        imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
        setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
        background = GradientDrawable().apply {
            setColor(PANEL_ALT)
            cornerRadius = dp(context, 14).toFloat()
            setStroke(dp(context, 1), STROKE)
        }
        if (secret) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    /** A hidden field (API key, password) with a Show / Hide button beside it, usable with the remote too. */
    fun withShowButton(context: Context, field: EditText): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        addView(field, LinearLayout.LayoutParams(0, -1, 1f))
        val hidden = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        val shown = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        lateinit var toggle: android.widget.TextView
        toggle = button(context, "Show") {
            val reveal = field.inputType != shown
            val end = field.text?.length ?: 0
            field.inputType = if (reveal) shown else hidden
            field.typeface = android.graphics.Typeface.DEFAULT
            field.setSelection(end)
            toggle.text = if (reveal) "Hide" else "Show"
            toggle.contentDescription = if (reveal) "Hide key" else "Show key"
        }
        toggle.contentDescription = "Show key"
        toggle.isFocusable = true
        addView(toggle, LinearLayout.LayoutParams(dp(context, 76), -1).apply { marginStart = dp(context, 8) })
    }

    fun vertical(context: Context, padding: Int = 18): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
        setBackgroundColor(BG)
    }

    /** Tinted copy of a vector icon. */
    fun icon(context: Context, res: Int, color: Int = TEXT, sizeDp: Int = 24): android.graphics.drawable.Drawable =
        (androidx.core.content.ContextCompat.getDrawable(context, res) ?: GradientDrawable()).mutate().apply {
            setTint(color)
            setBounds(0, 0, dp(context, sizeDp), dp(context, sizeDp))
        }

    /** Touch ripple kept inside the view: an unbounded ripple draws a giant moving circle on TV focus. */
    fun ripple(context: Context): android.graphics.drawable.RippleDrawable {
        // No focus shade of its own: the TV selection highlight is the only one (two shades
        // of grey on one row looked like two selections). A press ripples on a phone only:
        // on TV, OK on a selected row showed a second, offset shade under the highlight.
        val press = if (TvFocus.isTvContextPublic(context)) 0x00FFFFFF else 0x33FFFFFF
        return android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf(android.R.attr.state_focused), intArrayOf()),
            intArrayOf(press, 0x00FFFFFF, press)), null,
            GradientDrawable().apply { setColor(android.graphics.Color.WHITE); cornerRadius = dp(context, 12).toFloat() })
    }

    /** Touch feedback for a row's foreground: the system one on a phone, none on TV (the TV
     * selection highlight is the only one there). */
    fun touchForeground(context: Context): android.graphics.drawable.Drawable? {
        if (TvFocus.isTvContextPublic(context)) return null
        val a = context.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        return try { a.getDrawable(0) } finally { a.recycle() }
    }

    /** Borderless icon-only button (keeps TextView type so existing code can hold it). */
    fun iconButton(context: Context, res: Int, description: String, color: Int = TEXT, paddingDp: Int = 9,
                   onClick: (View) -> Unit): TextView = TextView(context).apply {
        contentDescription = description
        isClickable = true; isFocusable = true
        setIconBackground(this, res, color, paddingDp)
        setOnClickListener { onClick(it) }
        setOnLongClickListener { android.widget.Toast.makeText(context, description, android.widget.Toast.LENGTH_SHORT).show(); true }
    }

    /** Square icon button on the same raised card as [button]: replaces emoji / text glyphs. */
    fun cardIconButton(context: Context, res: Int, description: String, fill: Int = PANEL_RAISED,
                       stroke: Boolean = true, paddingDp: Int = 10, onClick: (View) -> Unit): TextView = TextView(context).apply {
        contentDescription = description
        isClickable = true; isFocusable = true
        val card = GradientDrawable().apply {
            setColor(fill); cornerRadius = dp(context, 12).toFloat()
            if (stroke) setStroke(dp(context, 1), STROKE)
        }
        background = android.graphics.drawable.LayerDrawable(arrayOf(card,
            android.graphics.drawable.InsetDrawable(icon(context, res, TEXT), dp(context, paddingDp)), ripple(context)))
        setOnClickListener { onClick(it) }
        setOnLongClickListener { android.widget.Toast.makeText(context, description, android.widget.Toast.LENGTH_SHORT).show(); true }
    }

    fun setIconBackground(view: View, res: Int, color: Int = TEXT, paddingDp: Int = 9, fill: Int = 0) {
        val ctx = view.context
        val layers = ArrayList<android.graphics.drawable.Drawable>()
        if (fill != 0) layers += GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }
        layers += android.graphics.drawable.InsetDrawable(icon(ctx, res, color), dp(ctx, paddingDp))
        layers += ripple(ctx)
        view.background = android.graphics.drawable.LayerDrawable(layers.toTypedArray())
    }

    /** Icon above a short label: compact action for rows of 3-5 actions. */
    fun actionChip(context: Context, res: Int, label: String, color: Int = TEXT, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 11.5f
            setTextColor(color)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setCompoundDrawables(null, icon(context, res, color, 22), null, null)
            compoundDrawablePadding = dp(context, 4)
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 6))
            background = ripple(context)
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    /** Full-width settings row: a rounded tile with the icon in a small box, title, optional value, chevron. */
    fun settingsRow(context: Context, res: Int, title: String, value: String = "", onClick: () -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // TV: roomier rows (read from across the room) with a clearer gap between them.
            val tv = TvFocus.isTvContextPublic(context)
            val gap = dp(context, if (tv) 5 else 3)
            if (tv) setPadding(dp(context, 20), dp(context, 19), dp(context, 20), dp(context, 19))
            else setPadding(dp(context, 14), dp(context, 14), dp(context, 14), dp(context, 14))
            // The tile is inset top and bottom so stacked rows have a small gap between them.
            val tile = GradientDrawable().apply { setColor(0x0AFFFFFF); cornerRadius = dp(context, 14).toFloat() }
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.InsetDrawable(tile, 0, gap, 0, gap),
                android.graphics.drawable.InsetDrawable(ripple(context), 0, gap, 0, gap)))
            setTag(com.techgorb.iptv.nativeapp.R.id.tv_outline_inset, gap)
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
            addView(android.widget.ImageView(context).apply {
                setImageDrawable(icon(context, res, ACCENT, 20))
                scaleType = android.widget.ImageView.ScaleType.CENTER
                // TV: no box of its own (the row's highlight is the only box when selected).
                if (!tv) background = GradientDrawable().apply { setColor(0x14FFFFFF); cornerRadius = dp(context, 10).toFloat() }
            }, LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)).apply { marginEnd = dp(context, 14) })
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(text(context, title, 15f, true))
            if (value.isNotBlank()) texts.addView(text(context, value, 12f).apply {
                setTextColor(MUTED); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            // TV: no arrow (it sat out of line with the text); the row itself says it opens.
            if (!tv) addView(text(context, "›", 20f).apply { setTextColor(SUBTLE) })
        }

    const val SWITCH_ON = 0xFF2FBF71.toInt()      // clear "on" green
    /** On = green track + white knob; Off = dark track + grey knob, so state is obvious. */
    fun styleSwitch(view: android.widget.CompoundButton) {
        val checked = intArrayOf(android.R.attr.state_checked)
        val unchecked = intArrayOf()
        view.buttonTintList = null
        if (view is android.widget.Switch) {
            view.thumbTintList = android.content.res.ColorStateList(arrayOf(checked, unchecked), intArrayOf(0xFFFFFFFF.toInt(), 0xFF9AA4AE.toInt()))
            view.trackTintList = android.content.res.ColorStateList(arrayOf(checked, unchecked), intArrayOf(SWITCH_ON, 0xFF3A444E.toInt()))
            view.trackTintMode = android.graphics.PorterDuff.Mode.SRC_IN
        }
    }

    /** Card row with a title, optional subtitle and a coloured on/off switch. */
    fun switchRow(context: Context, title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = card(context, 12)
            setPadding(dp(context, 13), dp(context, 8), dp(context, 10), dp(context, 8))
            val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(text(context, title, 14f, true))
            if (subtitle.isNotBlank()) texts.addView(text(context, subtitle, 11f).apply { setTextColor(MUTED) })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            val toggle = android.widget.Switch(context).apply { isChecked = checked; styleSwitch(this); isFocusable = false }
            toggle.setOnCheckedChangeListener { _, on -> onChange(on) }
            addView(toggle)
            isClickable = true; isFocusable = true
            setOnClickListener { toggle.isChecked = !toggle.isChecked }
        }

    fun label(context: Context, value: String): TextView =
        // TV: section headings are plain white words at a readable size; the accent colour is
        // kept for the selection and the main buttons.
        if (TvFocus.isTvContextPublic(context)) text(context, value, 16f, true).apply { setTextColor(TEXT); letterSpacing = 0.01f }
        else text(context, value.uppercase(), 11f, true).apply {
            setTextColor(ACCENT)
            letterSpacing = 0.08f
        }
}
