package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Consistent, lightweight player-side panel used by LibVLC and Media3. */
class PlayerActionSheet(
    private val context: Context,
    private val host: FrameLayout,
    private val onDismissed: (() -> Unit)? = null
) {
    data class Item(
        val title: String,
        val detail: String = "",
        val selected: Boolean = false,
        val destructive: Boolean = false,
        val trailingAction: (() -> Unit)? = null,
        val trailingDescription: String = "",
        /** Called when the remote selects this row (e.g. to show its details beside the panel). */
        val onFocus: (() -> Unit)? = null,
        /** Remote keys on this row (key down); true when handled, e.g. Right into a side box. */
        val onKey: ((keyCode: Int) -> Boolean)? = null,
        /** A setting that changes in place: OK runs [action], the panel stays open with this row
         *  selected, and its value line shows what this returns. */
        val stepper: (() -> String)? = null,
        val action: () -> Unit
    )

    private var scrim: View? = null
    private var panel: LinearLayout? = null
    private var body: LinearLayout? = null
    private var selectedRow: View? = null
    private var firstRow: View? = null
    private var currentTitle: String = ""
    /** After a redraw of the same panel: which option to select again (-1: the usual one). */
    private var restoreIndex = -1
    val isShowing: Boolean get() = panel != null

    /** A panel opened from another one (e.g. More options › Subtitles): Back returns to it. */
    private class Level(val panel: LinearLayout, val body: LinearLayout?, val title: String,
                        val selectedRow: View?, val firstRow: View?, val focused: View?)
    private val parents = ArrayList<Level>()

    /** An optional second box to the left of the panel (e.g. the selected channel's programmes). */
    private var side: View? = null
    private var panelWidth = 0

    /**
     * The next panels open on the left edge (with their side box to the right of them), e.g.
     * the Live channel list, like a TV guide. Back to the right edge when the panels close.
     */
    var atStart = false
    private fun removeSide() { side?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; side = null }

    fun showSidePane(view: View, seeThrough: Boolean = false) {
        removeSide()
        if (panel == null) return
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        val availableWidth = host.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val availableHeight = host.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        val width = minOf(dp(400), availableWidth - panelWidth - dp(40))
        if (width < dp(200)) return
        val card = android.widget.FrameLayout(context).apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                // See-through (the channel's schedule over the picture, like a TV guide).
                setColor(if (seeThrough) 0xB30A0D12.toInt() else MobileUi.PANEL_OVERLAY); cornerRadius = dp(18).toFloat(); setStroke(dp(1), MobileUi.STROKE.toInt())
            }
            elevation = dp(22).toFloat()
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            addView(view, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        side = card
        host.addView(card, FrameLayout.LayoutParams(width, minOf(dp(610), availableHeight - dp(24)),
            (if (atStart) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL).apply {
                if (atStart) leftMargin = panelWidth + dp(20) else rightMargin = panelWidth + dp(20)
            })
    }

    /** The player button that opened the first panel: the selection goes back to it on close. */
    private var opener: java.lang.ref.WeakReference<View>? = null

    fun dismiss() {
        removeSide()
        val wasShowing = panel != null || scrim != null
        val back = opener?.get(); opener = null
        scrim?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        panel?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        parents.forEach { level -> (level.panel.parent as? android.view.ViewGroup)?.removeView(level.panel) }
        parents.clear()
        scrim = null
        panel = null
        body = null
        selectedRow = null
        firstRow = null
        currentTitle = ""
        restoreIndex = -1
        atStart = false
        if (wasShowing) onDismissed?.invoke()
        // TV: back on the button it was opened from (not the player's Back arrow at the top).
        if (wasShowing && back != null && TvFocus.isTvContextPublic(context)) back.post {
            if (panel == null && back.isAttachedToWindow && back.isShown && !back.isFocused) back.requestFocus()
        }
    }

    /**
     * Back (remote or phone): one step at a time. A panel opened from another panel returns to
     * it, with the option that opened it selected; the first panel closes. False if none is open.
     */
    /**
     * TV: while one panel is swapped for another, the selection waits on the dimmed backdrop
     * (never outlined: it covers the screen) instead of falling to the player's buttons behind,
     * where it flashed an outline for a moment.
     */
    private fun parkSelection() {
        val s = scrim ?: return
        if (s.isFocused) return
        s.isFocusable = true
        s.setOnFocusChangeListener { v, has -> if (!has) v.isFocusable = false }
        s.requestFocus()
    }

    fun back(): Boolean {
        if (panel == null) return false
        if (parents.isNotEmpty()) parkSelection()
        removeSide()
        val parent = parents.removeLastOrNull() ?: run { dismiss(); return true }
        panel?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        panel = parent.panel
        body = parent.body
        currentTitle = parent.title
        selectedRow = parent.selectedRow
        firstRow = parent.firstRow
        parent.panel.visibility = View.VISIBLE
        val target = parent.focused?.takeIf { it.isAttachedToWindow }
            ?: parent.selectedRow ?: parent.firstRow
            ?: parent.body?.getFocusables(View.FOCUS_DOWN)?.firstOrNull { it !== parent.body && it.isShown }
        target?.post { if (panel === parent.panel) target.requestFocus() }
        return true
    }

    fun show(title: String, subtitle: String = ""): LinearLayout {
        val current = panel
        if (current != null && title != currentTitle) {
            // Opened from the panel on screen: keep it underneath, Back returns to it.
            val focused = current.findFocus()
            parkSelection()
            current.visibility = View.GONE
            parents += Level(current, body, currentTitle, selectedRow, firstRow, focused)
            panel = null; body = null; selectedRow = null; firstRow = null
        } else if (current != null) {
            // The same panel redrawn (e.g. after a change): replace it in place, and keep the
            // selection on the option that was just pressed (not back on the first/ticked one).
            val focused = current.findFocus()
            restoreIndex = body?.getFocusables(View.FOCUS_FORWARD)?.indexOf(focused) ?: -1
            parkSelection()
            (current.parent as? android.view.ViewGroup)?.removeView(current)
            panel = null; body = null; selectedRow = null; firstRow = null
        } else {
            val start = atStart   // set by the caller for this panel; dismiss() clears it
            val from = host.rootView.findFocus()
            dismiss()
            opener = from?.let { java.lang.ref.WeakReference(it) }
            atStart = start
        }
        currentTitle = title
        removeSide()
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        if (scrim == null) {
            val back = View(context).apply {
                setBackgroundColor(0x66000000)
                isClickable = true
                // TV: the dimmed backdrop is never a stop for the remote.
                isFocusable = !TvFocus.isTvContextPublic(context)
                setOnClickListener { dismiss() }
            }
            scrim = back
            host.addView(back, FrameLayout.LayoutParams(-1, -1))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(13))
            background = GradientDrawable().apply {
                setColor(MobileUi.PANEL_OVERLAY)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), MobileUi.STROKE.toInt())
            }
            elevation = dp(22).toFloat()
            isClickable = true
            // TV: the remote selects the options, not the whole box.
            isFocusable = !TvFocus.isTvContextPublic(context)
        }
        panel = card
        val availableWidth = host.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val availableHeight = host.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        val width = minOf(dp(360), (availableWidth - dp(20)).coerceAtLeast(dp(1)))
        panelWidth = width
        val height = minOf(dp(610), (availableHeight - dp(24)).coerceAtLeast(dp(1)))
        host.addView(card, FrameLayout.LayoutParams(width, height,
            (if (atStart) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL).apply {
                if (atStart) leftMargin = dp(10) else rightMargin = dp(10)
            })

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(MobileUi.text(context, title, 16f, true).apply { setTextColor(MobileUi.TEXT) })
        if (subtitle.isNotBlank()) heading.addView(MobileUi.text(context, subtitle, 10.5f).apply {
            setTextColor(MobileUi.MUTED)
            maxLines = 2
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val close = MobileUi.button(context, "×") { dismiss() }.apply {
            textSize = 21f
            setTextColor(MobileUi.TEXT)
            contentDescription = "Close $title"
            setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                setColor(MobileUi.PANEL_RAISED)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), MobileUi.STROKE.toInt())
            }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(36), dp(34)))
        card.addView(header)
        card.addView(View(context).apply { setBackgroundColor(0x3326303B) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(8) })

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        body = content
        val scroll = ScrollView(context).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(content)
        }
        TvFocus.centred(scroll)   // TV: the selected option stays in the middle
        card.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // TV: whatever the panel holds, the remote starts on its first option (not on the
        // control behind it, and not on the close button).
        // One decision, once everything is added: the option it was on before a redraw, else
        // the ticked one, else the first. (Three separate tries used to run one after another,
        // so the outline flickered across options.)
        if (TvFocus.isTvContextPublic(context)) card.post {
            if (panel !== card) return@post
            val options = content.getFocusables(View.FOCUS_FORWARD).filter { it !== content && it.isShown }
            val restore = restoreIndex
            restoreIndex = -1
            val target = (if (restore >= 0) options.getOrNull(restore) ?: options.lastOrNull() else null)
                ?: selectedRow?.takeIf { it.isShown } ?: firstRow?.takeIf { it.isShown } ?: options.firstOrNull()
            if (target != null && !target.isFocused) target.requestFocus()
        }
        return content
    }

    /** Move the same themed panel above the on-screen keyboard while editing fields. */
    fun updateImeInset(bottomInsetPx: Int) {
        val card = panel ?: return
        val params = card.layoutParams as? FrameLayout.LayoutParams ?: return
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        if (bottomInsetPx > 0) {
            params.gravity = (if (atStart) Gravity.START else Gravity.END) or Gravity.BOTTOM
            params.bottomMargin = bottomInsetPx + dp(10)
            val available = (host.height - bottomInsetPx - dp(20)).coerceAtLeast(dp(160))
            params.height = minOf(dp(610), available)
        } else {
            params.gravity = (if (atStart) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
            params.bottomMargin = 0
            val available = (host.height - dp(24)).coerceAtLeast(dp(160))
            params.height = minOf(dp(610), available)
        }
        card.layoutParams = params
    }

    fun addItems(items: List<Item>) {
        val container = body ?: return
        items.forEachIndexed { index, item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(MobileUi.dp(context, 11), MobileUi.dp(context, 9), MobileUi.dp(context, 10), MobileUi.dp(context, 9))
                // A row with a × (a downloaded subtitle) is never filled yellow: on the remote that
                // looked like the selection and hid which of the row and the × was selected.
                // Its ✓ and title colour show it's the one in use.
                val filled = item.selected && item.trailingAction == null
                background = GradientDrawable().apply {
                    setColor(if (filled) 0x33F2B640 else MobileUi.PANEL_ALT)
                    cornerRadius = MobileUi.dp(context, 11).toFloat()
                    setStroke(MobileUi.dp(context, 1), if (filled) MobileUi.ACCENT else MobileUi.STROKE)
                }
                isClickable = true
                isFocusable = true
                if (item.onFocus != null) setOnFocusChangeListener { _, has -> if (has) item.onFocus.invoke() }
                if (item.onKey != null) setOnKeyListener { _, code, event ->
                    event.action == android.view.KeyEvent.ACTION_DOWN && item.onKey.invoke(code)
                }
            }
            var valueView: android.widget.TextView? = null
            row.setOnClickListener {
                if (item.stepper != null) {
                    item.action()
                    valueView?.text = item.stepper.invoke()
                    return@setOnClickListener
                }
                // An option that opens another panel keeps this one underneath (Back returns
                // here); any other option closes the panels.
                val before = panel
                item.action()
                if (panel === before) dismiss()
            }
            val labels = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(MobileUi.text(context, item.title, 13f, true).apply {
                setTextColor(when {
                    item.destructive -> MobileUi.DANGER
                    item.selected -> MobileUi.ACCENT
                    else -> MobileUi.TEXT
                })
                maxLines = 2
            })
            if (item.detail.isNotBlank() || item.stepper != null) labels.addView(MobileUi.text(context, item.detail, 10f).apply {
                setTextColor(if (item.stepper != null) MobileUi.ACCENT else MobileUi.MUTED)
                maxLines = 2
                valueView = this
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(context, 2) })
            row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            if (item.trailingAction != null) {
                val trailing = MobileUi.button(context, "×") {
                    item.trailingAction.invoke()
                    // The row goes at once (it used to stay, as if nothing was deleted);
                    // the selection moves to the next row.
                    val list = row.parent as? android.view.ViewGroup
                    val at = list?.indexOfChild(row) ?: -1
                    row.visibility = android.view.View.GONE
                    if (list != null) ((at + 1 until list.childCount) + (at - 1 downTo 0)).asSequence()
                        .map { list.getChildAt(it) }.firstOrNull { it.isShown && it.isFocusable }?.requestFocus()
                }.apply {
                    textSize = 20f
                    setTextColor(MobileUi.DANGER)
                    contentDescription = item.trailingDescription.ifBlank { "Remove item" }
                    setPadding(0, 0, 0, 0)
                    background = GradientDrawable().apply {
                        setColor(MobileUi.PANEL_RAISED)
                        cornerRadius = MobileUi.dp(context, 9).toFloat()
                        setStroke(MobileUi.dp(context, 1), MobileUi.STROKE.toInt())
                    }
                    // Selected on the remote: solid red with a white ×, clearly not the row.
                    setOnFocusChangeListener { v, has ->
                        (v as android.widget.TextView).setTextColor(if (has) android.graphics.Color.WHITE else MobileUi.DANGER)
                        v.background = GradientDrawable().apply {
                            setColor(if (has) MobileUi.DANGER else MobileUi.PANEL_RAISED)
                            cornerRadius = MobileUi.dp(context, 9).toFloat()
                            setStroke(MobileUi.dp(context, if (has) 2 else 1), if (has) android.graphics.Color.WHITE else MobileUi.STROKE.toInt())
                        }
                        v.animate().scaleX(if (has) 1.12f else 1f).scaleY(if (has) 1.12f else 1f).setDuration(90).start()
                    }
                }
                row.addView(trailing, LinearLayout.LayoutParams(MobileUi.dp(context, 34), MobileUi.dp(context, 34)).apply {
                    marginEnd = MobileUi.dp(context, 5)
                })
                // Remote: the × (delete) sits inside the row, where Android's own Right never
                // goes. Right from the row selects it, Left goes back to the row.
                if (TvFocus.isTvContextPublic(context) && item.onKey == null) {
                    row.setOnKeyListener { _, code, event ->
                        if (code != android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
                        if (event.action == android.view.KeyEvent.ACTION_DOWN) trailing.requestFocus()
                        true
                    }
                    trailing.setOnKeyListener { _, code, event ->
                        if (code != android.view.KeyEvent.KEYCODE_DPAD_LEFT && code != android.view.KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
                        if (event.action == android.view.KeyEvent.ACTION_DOWN && code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) row.requestFocus()
                        true
                    }
                    row.contentDescription = "${item.title}. Right: ${trailing.contentDescription}"
                }
            }
            row.addView(MobileUi.text(context, if (item.selected) "✓" else "", 15f, true).apply {
                setTextColor(MobileUi.CYAN)
                gravity = Gravity.CENTER
                background = if (item.selected) GradientDrawable().apply {
                    setColor(0x33F2B640)
                    shape = GradientDrawable.OVAL
                    setStroke(MobileUi.dp(context, 1), MobileUi.CYAN)
                } else null
            }, LinearLayout.LayoutParams(MobileUi.dp(context, 24), MobileUi.dp(context, 24)))
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = if (index == 0) MobileUi.dp(context, 2) else MobileUi.dp(context, 6)
            })
            if (item.selected) selectedRow = row
            if (index == 0 && firstRow == null) firstRow = row
        }
        // TV: which option is selected is decided once, by show() (after all options are added).
    }

    fun addCustom(view: View, topMarginDp: Int = 4) {
        body?.addView(view, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = MobileUi.dp(context, topMarginDp)
        })
    }

}
