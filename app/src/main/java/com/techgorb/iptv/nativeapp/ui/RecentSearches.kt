package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Recent search terms per screen, shown as chips under the search box while it is
 * focused and empty. Clear all comes first; select a term to search again, or its × to remove it. Terms are saved
 * once typing pauses, so each keystroke is not stored. Kept only on this device.
 */
object RecentSearches {
    private const val PREFS = "aurea_recent_searches"
    private const val MAX = 8

    fun list(context: Context, key: String): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "").orEmpty()
            .split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    private fun save(context: Context, key: String, items: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(key, items.take(MAX).joinToString("\n")).apply()
    }

    fun add(context: Context, key: String, term: String) {
        val t = term.trim().replace('\n', ' ')
        if (t.length < 2) return
        // Typing "brea" then "breaking bad" keeps only the longer, final term.
        val rest = list(context, key).filterNot { it.equals(t, true) || t.startsWith(it, true) }
        save(context, key, listOf(t) + rest)
    }

    fun remove(context: Context, key: String, term: String) =
        save(context, key, list(context, key).filterNot { it == term })

    fun attach(field: EditText, key: String) {
        val ctx = field.context
        val parent = field.parent as? ViewGroup ?: return
        val anchor: View = if (parent is LinearLayout && parent.orientation == LinearLayout.HORIZONTAL) parent else field
        val container = anchor.parent as? ViewGroup ?: return
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val strip = HorizontalScrollView(ctx).apply {
            tag = "recent_searches_strip"
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(chips)
        }
        container.addView(strip, container.indexOfChild(anchor) + 1,
            if (container is LinearLayout) LinearLayout.LayoutParams(-1, -2).apply { topMargin = MobileUi.dp(ctx, 6) }
            else ViewGroup.LayoutParams(-1, -2))

        var shownTerms: List<String>? = null
        lateinit var refreshRef: () -> Unit
        // Stays open while the selection is in the box or on one of its chips (the remote moves
        // Down from the box onto them).
        val chipFocus = View.OnFocusChangeListener { _, _ -> strip.post { refreshRef() } }
        fun refresh() {
            val terms = list(ctx, key)
            val show = (field.hasFocus() || strip.hasFocus()) && field.text.isNullOrBlank() && terms.isNotEmpty()
            strip.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) { shownTerms = null; return }
            if (terms == shownTerms) return   // already drawn: don't rebuild under the selection
            shownTerms = terms
            chips.removeAllViews()
            val tv = TvFocus.isTvContextPublic(ctx)
            fun afterRemove(index: Int = -1) {
                // Nothing left: the selection goes back to the box. Otherwise it stays in the
                // strip, on the × now in the removed term's place (or the last one).
                if (list(ctx, key).isEmpty()) { field.requestFocus(); shownTerms = null; refresh(); return }
                shownTerms = null; refresh()
                if (index >= 0) {
                    val chip = chips.getChildAt((index + 1).coerceAtMost(chips.childCount - 1)) as? ViewGroup
                    (chip?.getChildAt(chip.childCount - 1) ?: chips.getChildAt(0))?.requestFocus()
                }
            }
            // First: Clear all, then the terms (newest first).
            chips.addView(MobileUi.text(ctx, "Clear all", 12.5f, true).apply {
                setTextColor(MobileUi.MUTED)
                gravity = Gravity.CENTER
                background = MobileUi.card(ctx, 16)
                setPadding(MobileUi.dp(ctx, 14), 0, MobileUi.dp(ctx, 14), 0)
                isClickable = true; isFocusable = true
                contentDescription = "Clear all recent searches"
                onFocusChangeListener = chipFocus
                setOnClickListener { save(ctx, key, emptyList()); afterRemove() }
            }, LinearLayout.LayoutParams(-2, MobileUi.dp(ctx, 34)).apply { marginEnd = MobileUi.dp(ctx, 10) })
            terms.forEachIndexed { index, term ->
                val chip = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    // TV: the word and its × are separate stops, each with its own pill, so the
                    // remote can go Right from a term onto its × (and the selection fits each one).
                    if (!tv) { background = MobileUi.card(ctx, 16); setPadding(MobileUi.dp(ctx, 12), 0, MobileUi.dp(ctx, 2), 0) }
                }
                chip.addView(MobileUi.text(ctx, term, 12.5f).apply {
                    maxLines = 1
                    isClickable = true
                    isFocusable = true
                    gravity = Gravity.CENTER_VERTICAL
                    contentDescription = "Search $term"
                    if (tv) { background = MobileUi.card(ctx, 16); setPadding(MobileUi.dp(ctx, 14), 0, MobileUi.dp(ctx, 14), 0) }
                    onFocusChangeListener = chipFocus
                    setOnClickListener { field.requestFocus(); field.setText(term); field.setSelection(term.length) }
                    if (tv) setOnLongClickListener { remove(ctx, key, term); afterRemove(); true }
                }, LinearLayout.LayoutParams(-2, -1))
                chip.addView(TextView(ctx).apply {
                    text = "×"
                    textSize = 16f
                    setTextColor(MobileUi.MUTED)
                    gravity = Gravity.CENTER
                    contentDescription = "Remove $term"
                    isClickable = true
                    isFocusable = true
                    if (tv) background = MobileUi.card(ctx, 17)
                    onFocusChangeListener = chipFocus
                    setOnClickListener { remove(ctx, key, term); afterRemove(index) }
                }, LinearLayout.LayoutParams(MobileUi.dp(ctx, if (tv) 34 else 32), MobileUi.dp(ctx, 34)).apply {
                    if (tv) marginStart = MobileUi.dp(ctx, 4)
                })
                chips.addView(chip, LinearLayout.LayoutParams(-2, MobileUi.dp(ctx, 34)).apply { marginEnd = MobileUi.dp(ctx, if (tv) 12 else 7) })
            }
        }

        refreshRef = { refresh() }
        val handler = Handler(Looper.getMainLooper())
        val commit = Runnable { add(ctx, key, field.text?.toString().orEmpty()) }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                handler.removeCallbacks(commit)
                if (!s.isNullOrBlank()) handler.postDelayed(commit, 2_000L)
                refresh()
            }
        })
        val previousFocus = field.onFocusChangeListener
        field.setOnFocusChangeListener { v, has ->
            previousFocus?.onFocusChange(v, has)
            if (!has && !field.text.isNullOrBlank()) { handler.removeCallbacks(commit); commit.run() }
            // Leaving the box: decide after the selection lands (it may be moving onto a chip).
            if (has) refresh() else strip.post { refresh() }
        }
        field.setOnEditorActionListener { _, _, _ -> handler.removeCallbacks(commit); commit.run(); false }
        refresh()
    }
}
