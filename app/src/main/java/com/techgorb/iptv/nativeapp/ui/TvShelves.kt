package com.techgorb.iptv.nativeapp.ui

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TmdbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * TV: rows of posters stacked one under another, one row per category ("All" in Movies /
 * Series). The selected row always sits at the top of the area, the next row's heading
 * showing below it; Up / Down go a whole row at a time, back to the title last selected in
 * that row. A row loads its titles when it comes into view, and more as you go right.
 */
class TvShelves(
    private val activity: AppCompatActivity,
    private val loader: suspend (Shelf, Int, Int) -> List<MediaEntry>,
    private val counter: suspend (Shelf) -> Int,
    private val fetchRemote: suspend (Shelf) -> Unit,
    private val listener: Listener
) {
    data class Shelf(val sourceId: Long, val categoryId: String, val label: String)

    interface Listener {
        fun onTitleFocused(item: MediaEntry)
        fun onOpen(item: MediaEntry)
        fun onLongPress(item: MediaEntry)
        /** Left on the first title of a row. */
        fun onLeftEdge()
        /** Up on the first row. */
        fun onTopEdge()
    }

    private class State(val shelf: Shelf) {
        val items = ArrayList<MediaEntry>()
        var started = false
        var loading = false
        var hasMore = true
        var fetched = false
        var total = -1
        var lastPos = 0
        var done = false
    }

    private fun dp(v: Int) = MobileUi.dp(activity, v)
    private var states: List<State> = emptyList()
    private var generation = 0
    private val jobs = mutableListOf<Job>()
    private val remoteLock = Mutex()
    private val pool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(0, 40) }
    private var current = 0
    private var movingSince = 0L
    var onFirstReady: (() -> Unit)? = null

    private val lm = object : LinearLayoutManager(activity, RecyclerView.VERTICAL, false) {
        // One more row drawn above and below the visible area (off screen), so the row Up / Down
        // goes to is always there to select: the selection never drops off the list.
        override fun calculateExtraLayoutSpace(state: RecyclerView.State, extraLayoutSpace: IntArray) {
            val extra = MobileUi.dp(activity, 260)
            extraLayoutSpace[0] = extra; extraLayoutSpace[1] = extra
        }
        // The rows move only when Up / Down asks (the selected row stays at the top).
        // Whatever asks, the row holding the selection is put at the top, nowhere else.
        override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: android.graphics.Rect, immediate: Boolean, focusedChildVisible: Boolean): Boolean {
            val dy = getDecoratedTop(child) - paddingTop
            if (dy == 0) return false
            parent.scrollBy(0, dy)
            return true
        }
        override fun requestChildRectangleOnScreen(parent: RecyclerView, child: View, rect: android.graphics.Rect, immediate: Boolean) =
            requestChildRectangleOnScreen(parent, child, rect, immediate, false)
    }

    val view: RecyclerView = RecyclerView(activity).apply {
        layoutManager = lm
        overScrollMode = View.OVER_SCROLL_NEVER
        itemAnimator = null
        isVerticalScrollBarEnabled = false
        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        setItemViewCacheSize(3)
        adapter = RowsAdapter()
    }

    fun setShelves(list: List<Shelf>) {
        if (list == states.map { it.shelf }) return
        generation++
        jobs.forEach { it.cancel() }; jobs.clear()
        states = list.map { State(it) }
        current = 0
        view.adapter?.notifyDataSetChanged()
        lm.scrollToPositionWithOffset(0, 0)
    }

    fun isEmpty() = states.isEmpty()

    fun hasFocus(): Boolean = view.hasFocus()

    /** Selects the title last selected in the current row (or its first). */
    fun focusCurrent(): Boolean {
        if (states.isEmpty()) return false
        current = current.coerceIn(0, states.size - 1)
        lm.scrollToPositionWithOffset(current, 0)
        focusRow(current, 10)
        return true
    }

    private fun focusRow(index: Int, tries: Int) {
        view.post {
            val holder = view.findViewHolderForAdapterPosition(index) as? RowHolder
            if (holder == null || !holder.focusAt(states.getOrNull(index)?.lastPos ?: 0)) {
                if (tries > 0) view.postOnAnimation { focusRow(index, tries - 1) }
            }
        }
    }

    private fun rowOf(v: View): Int {
        var c: View? = v
        while (c != null && c.parent !== view) c = c.parent as? View
        return if (c == null) -1 else view.getChildAdapterPosition(c)
    }

    /** Up / Down a row; Left on a row's first title; Right at its end stays. True when used. */
    fun handleKey(event: KeyEvent): Boolean {
        val focus = activity.currentFocus ?: return false
        if (!isInside(focus, view)) return false
        val row = rowOf(focus).takeIf { it >= 0 } ?: return false
        val isDown = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!isDown) return true
                // A row still coming in: wait for it (a held key never skips ahead or escapes).
                if (android.os.SystemClock.uptimeMillis() - movingSince < 300 && current != row) return true
                val to = row + if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                if (to < 0) { if (event.repeatCount == 0) listener.onTopEdge(); return true }
                if (to >= states.size) return true
                current = to
                // The next row is usually drawn (it peeks below): select it first, and the row
                // then comes to the top. Scrolling first would drop the selection off screen,
                // where Android hands it to the search box.
                val holder = view.findViewHolderForAdapterPosition(to) as? RowHolder
                if (holder != null && holder.focusAt(states[to].lastPos)) return true
                movingSince = android.os.SystemClock.uptimeMillis()
                lm.scrollToPositionWithOffset(to, 0)
                focusRow(to, 10)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!isDown) return false
                val holder = view.findViewHolderForAdapterPosition(row) as? RowHolder ?: return false
                if (holder.positionOf(focus) <= 0) { if (event.repeatCount == 0) listener.onLeftEdge(); return true }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!isDown) return false
                val holder = view.findViewHolderForAdapterPosition(row) as? RowHolder ?: return false
                val state = states.getOrNull(row) ?: return false
                if (holder.positionOf(focus) >= state.items.size - 1) return true
            }
        }
        return false
    }

    private fun isInside(v: View, ancestor: View): Boolean {
        var p: View? = v
        while (p != null) { if (p === ancestor) return true; p = p.parent as? View }
        return false
    }

    private fun load(index: Int, state: State, more: Boolean) {
        if (state.loading || state.done) return
        state.loading = true; state.started = true
        val token = generation
        jobs += activity.lifecycleScope.launch {
            try {
                var page = withContext(Dispatchers.IO) { runCatching { loader(state.shelf, state.items.size, 40) }.getOrDefault(emptyList()) }
                // Nothing saved yet for this category (Xtream / Stalker load categories when
                // opened): ask the provider once, one row at a time.
                if (page.isEmpty() && !state.fetched && state.items.isEmpty()) {
                    state.fetched = true
                    withContext(Dispatchers.IO) { remoteLock.withLock { runCatching { fetchRemote(state.shelf) } } }
                    if (token != generation) return@launch
                    page = withContext(Dispatchers.IO) { runCatching { loader(state.shelf, 0, 40) }.getOrDefault(emptyList()) }
                }
                if (token != generation) return@launch
                if (state.total < 0) state.total = withContext(Dispatchers.IO) { runCatching { counter(state.shelf) }.getOrDefault(-1) }
                if (token != generation) return@launch
                val known = state.items.mapTo(HashSet()) { "${it.sourceId}:${it.uid}" }
                val fresh = page.filter { known.add("${it.sourceId}:${it.uid}") }
                state.hasMore = page.size >= 40
                if (!state.hasMore) state.done = true
                val holder = view.findViewHolderForAdapterPosition(index) as? RowHolder
                val wasPlaceholder = holder?.placeholderFocused() == true
                val start = state.items.size
                state.items.addAll(fresh)
                if (holder != null && holder.state === state) holder.added(start, fresh.size, wasPlaceholder)
                if (index == 0 && start == 0 && fresh.isNotEmpty()) onFirstReady?.let { onFirstReady = null; it() }
            } finally { state.loading = false }
        }
    }

    private inner class RowsAdapter : RecyclerView.Adapter<RowHolder>() {
        override fun getItemCount() = states.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RowHolder()
        override fun onBindViewHolder(holder: RowHolder, position: Int) {
            val state = states[position]
            holder.bind(state)
            if (!state.started) load(position, state, false)
        }
    }

    private inner class RowHolder : RecyclerView.ViewHolder(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = RecyclerView.LayoutParams(-1, -2)
    }) {
        val box = itemView as LinearLayout
        val label = MobileUi.text(activity, "", 13f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val count = MobileUi.text(activity, "", 12f).apply { setTextColor(MobileUi.MUTED) }
        val frame = FrameLayout(activity)
        val posters = PosterAdapter()
        val row = RecyclerView(activity).apply {
            layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false).apply { initialPrefetchItemCount = 8 }
            setRecycledViewPool(pool)
            adapter = posters
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            clipToPadding = false
            setPadding(0, 0, dp(60), 0)
            setHasFixedSize(true)
        }
        // Grey cards while the row loads; the first one can be selected so Up / Down never stop.
        val placeholder = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val note = MobileUi.text(activity, "", 13f).apply { setTextColor(MobileUi.MUTED); gravity = Gravity.CENTER_VERTICAL; isFocusable = true; setPadding(dp(14), 0, dp(14), 0) }
        var state: State? = null

        init {
            val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(count, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(24) })
            box.addView(head, LinearLayout.LayoutParams(-1, dp(24)))
            repeat(8) { i ->
                placeholder.addView(View(activity).apply {
                    background = GradientDrawable().apply { setColor(0xFF1F252D.toInt()); cornerRadius = dp(10).toFloat() }
                    isFocusable = i == 0
                }, LinearLayout.LayoutParams(dp(118), dp(168)).apply { setMargins(dp(4), dp(4), dp(6), dp(4)) })
            }
            frame.addView(row, FrameLayout.LayoutParams(-1, dp(206)))
            frame.addView(placeholder, FrameLayout.LayoutParams(-1, dp(206)))
            frame.addView(note, FrameLayout.LayoutParams(-2, dp(48), Gravity.CENTER_VERTICAL))
            box.addView(frame, LinearLayout.LayoutParams(-1, dp(206)))
            box.addView(View(activity), LinearLayout.LayoutParams(-1, dp(14)))
            row.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val s = state ?: return
                    val last = (recyclerView.layoutManager as LinearLayoutManager).findLastVisibleItemPosition()
                    if (s.hasMore && last >= s.items.size - 12) load(bindingAdapterPosition, s, true)
                }
            })
        }

        fun bind(s: State) {
            state = s
            label.text = s.shelf.label
            posters.notifyDataSetChanged()
            (row.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(s.lastPos.coerceAtLeast(0), 0)
            showCount(-1)
            showState()
        }

        fun showState() {
            val s = state ?: return
            val empty = s.items.isEmpty()
            val nothing = empty && !s.loading && s.started && s.done
            placeholder.visibility = if (empty && !nothing) View.VISIBLE else View.GONE
            row.visibility = if (empty) View.INVISIBLE else View.VISIBLE
            note.visibility = if (nothing) View.VISIBLE else View.GONE
            note.text = if (nothing) "Nothing in this category yet" else ""
        }

        fun showCount(pos: Int) {
            val s = state ?: return
            val total = if (s.total > 0) s.total else s.items.size
            count.text = when {
                total <= 0 -> ""
                pos >= 0 -> "${pos + 1} / $total"
                else -> "$total"
            }
        }

        fun placeholderFocused() = placeholder.hasFocus() || note.hasFocus()

        fun added(start: Int, n: Int, wasPlaceholder: Boolean) {
            if (n > 0) { if (start == 0) posters.notifyDataSetChanged() else posters.notifyItemRangeInserted(start, n) }
            showCount(-1)
            if (!wasPlaceholder) { showState(); return }
            // The grey card is selected: move the selection to the first title before the grey
            // cards go, so it never drops elsewhere on the screen.
            row.visibility = View.VISIBLE
            fun settle(tries: Int) {
                if (focusAt(0) || tries <= 0) showState() else row.postOnAnimation { settle(tries - 1) }
            }
            row.post { settle(8) }
        }

        fun positionOf(v: View): Int {
            var c: View? = v
            while (c != null && c.parent !== row) c = c.parent as? View
            return if (c == null) 0 else row.getChildAdapterPosition(c)
        }

        fun focusAt(pos: Int): Boolean {
            val s = state ?: return false
            if (s.items.isEmpty()) {
                val target = if (note.visibility == View.VISIBLE) note else placeholder.getChildAt(0)
                return target?.requestFocus() == true
            }
            val p = pos.coerceIn(0, s.items.size - 1)
            row.findViewHolderForAdapterPosition(p)?.itemView?.let { if (it.requestFocus()) return true }
            (row.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(p, 0)
            return false
        }

        inner class PosterAdapter : RecyclerView.Adapter<PosterHolder>() {
            override fun getItemCount() = state?.items?.size ?: 0
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PosterHolder()
            override fun onBindViewHolder(holder: PosterHolder, position: Int) {
                val item = state?.items?.getOrNull(position) ?: return
                holder.bind(item)
                holder.itemView.setOnFocusChangeListener { _, has ->
                    if (!has) return@setOnFocusChangeListener
                    val p = holder.bindingAdapterPosition
                    state?.lastPos = p
                    current = bindingAdapterPosition.coerceAtLeast(0)
                    showCount(p)
                    listener.onTitleFocused(item)
                }
                holder.itemView.setOnClickListener { listener.onOpen(item) }
                holder.itemView.setOnLongClickListener { listener.onLongPress(item); true }
            }
            override fun onViewRecycled(holder: PosterHolder) { holder.poster.dispose(); holder.poster.setImageDrawable(null) }
        }
    }

    private inner class PosterHolder : RecyclerView.ViewHolder(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        background = MobileUi.card(activity, 14); clipToOutline = true
        isClickable = true; isFocusable = true
        layoutParams = RecyclerView.LayoutParams(dp(118), -2).apply { setMargins(dp(4), dp(4), dp(6), dp(4)) }
    }) {
        val poster = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(MobileUi.PANEL_ALT) }
        val title = MobileUi.text(activity, "", 11.5f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(8), dp(5), dp(6), dp(5)) }
        init {
            val card = itemView as LinearLayout
            card.addView(poster, LinearLayout.LayoutParams(-1, dp(168)))
            card.addView(title)
        }
        fun bind(item: MediaEntry) {
            title.text = item.name
            itemView.contentDescription = item.name
            poster.dispose(); poster.setImageDrawable(null)
            val url = item.artwork.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?: TmdbClient.cachedArtwork(activity, item).takeIf { it.isNotBlank() }
            if (url != null) poster.load(url) {
                crossfade(0)
                size(dp(118), dp(168))
                scale(coil.size.Scale.FILL)
                error(android.graphics.drawable.ColorDrawable(MobileUi.PANEL_ALT))
            } else poster.setImageDrawable(GradientDrawable().apply {
                colors = intArrayOf(MobileUi.PANEL_ALT, MobileUi.PANEL); orientation = GradientDrawable.Orientation.TL_BR
            })
        }
    }
}
