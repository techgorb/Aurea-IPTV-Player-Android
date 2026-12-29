package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import androidx.recyclerview.widget.RecyclerView
import com.techgorb.iptv.nativeapp.R
import com.techgorb.iptv.nativeapp.data.AutoStart

/**
 * Remote-control focus for every screen on TVs and boxes, added once per activity:
 *  - the selected item gets a bright outline and grows slightly (cards and tiles), like
 *    a TV launcher, so it's always clear where you are;
 *  - focus always starts on something when a screen opens;
 *  - the selected item is kept on screen with a margin, so rows scroll smoothly
 *    instead of jumping and nothing is skipped at the edges.
 * One listener per screen and no per-item work, so it costs nothing on weak boxes.
 * Phones are unchanged.
 */
/** A screen (the players) that handles the remote itself at the moment, before any focus rules. */
interface TvRemoteKeys { fun handlesRemoteKeysItself(): Boolean }

object TvFocus {
    private const val TAG_ATTACHED = R.id.tv_focus_attached
    private const val TAG_FOREGROUND = R.id.tv_focus_foreground
    private const val TAG_CENTRED = R.id.tv_focus_centred
    /** One focus motion for the whole TV app: short, consistent. */
    const val FOCUS_MS = 160L
    private var lastMove = 0L
    /** When the remote last moved (uptime ms): automatic selections never override a viewer who is browsing. */
    @Volatile var lastUserKeyAt = 0L
    /** Last Up / Down / OK / Back press (the keys that move the selection on purpose off a slider). */
    @Volatile var lastLeaveKeyAt = 0L
    private var keyPresses = 0L

    @Volatile private var tvCache: Boolean? = null
    fun isTv(activity: Activity): Boolean = tvCache ?: AutoStart.isTv(activity).also { tvCache = it }

    fun attach(activity: Activity) {
        if (!isTv(activity)) return
        val decor = activity.window?.decorView ?: return
        if (decor.getTag(TAG_ATTACHED) == true) { ensureInitialFocus(activity); return }
        decor.setTag(TAG_ATTACHED, true)
        // The keyboard floats over the full screen (the screen is not shrunk above it, which left
        // an empty dark area beside the keyboard); it only slides up if the field would be covered.
        activity.window?.let { w ->
            val state = w.attributes.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE
            w.setSoftInputMode(state or android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        }
        addClock(activity)
        // Left/right stay in the same row: never jump up to the header or down to the menu bar.
        activity.window?.let { window ->
            val original = window.callback
            if (original != null && original !is RowLockingCallback) window.callback = RowLockingCallback(original, activity)
        }
        // Where the remote was: the list and position, or the pane and row. When that item
        // disappears (a list refreshed, a pane rebuilt) the selection goes back to the same
        // place instead of Android's default (the first item at the top of the screen).
        val memory = FocusMemory()
        decor.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            old?.let { unmark(it) }
            // A text box selected with the remote doesn't open the keyboard (it would take the
            // arrow keys and trap the selection); OK opens it.
            (new as? EditText)?.let { field ->
                field.showSoftInputOnFocus = false
                noFullscreenKeyboard(field)
            }
            // The selected item was removed and Android jumped elsewhere: put it back where it was.
            if (old != null && new != null && !old.isAttachedToWindow && memory.canRestore(new)) {
                val jumpedTo = new
                val place = memory.copy()
                decor.post { if (activity.currentFocus === jumpedTo && !activity.isFinishing) place.restore() }
            } else if (old != null && new != null && !old.isAttachedToWindow && memory.rect != null) {
                // The whole pane or row was replaced (a redraw): Android put the selection on the
                // first item of the screen (often the top menu or the first poster). Once the
                // screen has settled, select whatever now sits where the selection was.
                val jumpedTo = new
                val was = android.graphics.Rect(memory.rect)
                val wasInMenu = memory.inMenu
                if (far(jumpedTo, was)) decor.postDelayed({
                    if (activity.isFinishing || activity.currentFocus !== jumpedTo) return@postDelayed
                    nearestTo(decor, was, wasInMenu)?.takeIf { it !== jumpedTo }?.requestFocus()
                }, 60)
            }
            val before = memory.copy()
            if (new != null && new.isAttachedToWindow && highlightable(new)) {
                memory.remember(new)
                // Its place on screen once it has scrolled into view.
                decor.post { if (new.isFocused && new.isAttachedToWindow) memory.place(new) }
            }
            when {
                // A whole list took the selection (it refreshed): its item at the same position.
                new is RecyclerView ->
                    new.postOnAnimation { if (new.isFocused && !before.restoreIn(new)) firstVisibleFocusable(new)?.requestFocus() }
                // A whole page took the selection: hand it to its first item on screen.
                new is ViewGroup && !highlightable(new) && new !is GuideGridView ->
                    new.post { if (new.isFocused) firstVisibleFocusable(new)?.requestFocus() }
                // A panel or pop-up box (no action of its own) took the selection: its first option instead.
                new is ViewGroup && !new.hasOnClickListeners() && new.focusables(View.FOCUS_DOWN).size > 1 ->
                    new.post { if (new.isFocused) firstVisibleFocusable(new)?.requestFocus() }
                new != null -> {
                    // Arriving in a list from outside onto a button inside a row (e.g. the ♡):
                    // select the row itself, so the channel/card is what you land on.
                    val row = rowOf(new)
                    if (row != null && row !== new && row.isFocusable && (old == null || rowListOf(old) !== row.parent)) row.requestFocus()
                    else { mark(new); keepVisible(new) }
                }
                // The selected item was removed (list refreshed): select the same place again.
                else -> decor.postDelayed({
                    if (activity.isFinishing || activity.currentFocus != null) return@postDelayed
                    if (!before.restore()) ensureInitialFocus(activity)
                }, 40)
            }
        }
        ensureInitialFocus(activity)
    }

    /** Test builds: why Up at this item doesn't count as the top of the screen. */
    fun whyNotTop(activity: Activity): String {
        val focus = activity.currentFocus ?: return "no selection"
        val content = activity.findViewById<View>(android.R.id.content) ?: return "no content"
        var p: View? = focus.parent as? View
        while (p != null && p !== content) { if (p is RecyclerView && p.canScrollVertically(-1)) return "list can scroll up: ${p.javaClass.simpleName}"; p = p.parent as? View }
        val loc = IntArray(2); focus.getLocationOnScreen(loc); val top = loc[1]
        val d = activity.resources.displayMetrics.density
        val above = content.getFocusables(View.FOCUS_UP).filter {
            if (it === focus || !it.isShown || inTopMenu(it) || it.height == 0) return@filter false
            it.getLocationOnScreen(loc); loc[1] + it.height <= top + 4 * d
        }.take(3).joinToString { v -> v.getLocationOnScreen(loc); "${v.javaClass.simpleName}'${v.contentDescription ?: (v as? android.widget.TextView)?.text ?: ""}'@${loc[1]}+${v.height}" }
        return "top=$top menu=${MobileNavigation.hasTvMenu(activity)} above=[$above] focus=${focus.javaClass.simpleName}"
    }

    /**
     * A fresh Left that moved nothing (neither the selection nor the page): the left edge of
     * the screen was reached, so the side menu opens. Text boxes with the cursor inside, the
     * guide and seek bars use Left themselves.
     */
    private fun watchLeftAtEdge(activity: Activity) {
        val focus = activity.currentFocus ?: return
        if (inTopMenu(focus) || focus is GuideGridView || focus is android.widget.SeekBar || focus is RecyclerView) return
        if (focus is EditText && focus.selectionStart > 0) return
        if (!MobileNavigation.hasTvMenu(activity) || MobileNavigation.isTvMenuOpen(activity)) return
        // Settings panels: Left at a row does nothing (Back closes the panel).
        if (activity.javaClass.simpleName in TvSidePanel.SCREENS) return
        val before = IntArray(2); focus.getLocationOnScreen(before)
        val pressedAt = keyPresses
        focus.postDelayed({
            if (activity.isFinishing || activity.currentFocus !== focus || keyPresses != pressedAt || !focus.isShown) return@postDelayed
            val after = IntArray(2); focus.getLocationOnScreen(after)
            if (after[0] == before[0] && after[1] == before[1]) MobileNavigation.openTvMenu(activity)
        }, 200)
    }

    @Suppress("unused")
    private fun watchUpAtTop(activity: Activity) {
        val focus = activity.currentFocus ?: return
        if (inTopMenu(focus) || focus is GuideGridView || focus is android.widget.SeekBar || focus is RecyclerView) return
        val before = IntArray(2); focus.getLocationOnScreen(before)
        val pressedAt = keyPresses
        focus.postDelayed({
            if (activity.isFinishing || activity.currentFocus !== focus || keyPresses != pressedAt || !focus.isShown) return@postDelayed
            val after = IntArray(2); focus.getLocationOnScreen(after)
            if (after[0] == before[0] && after[1] == before[1]) MobileNavigation.openTvMenu(activity)
        }, 220)
    }

    /** The selected item has nothing selectable drawn above it on the screen (the top menu aside). */
    @Suppress("unused")
    private fun atScreenTop(activity: Activity): Boolean {
        val focus = activity.currentFocus ?: return false
        if (inTopMenu(focus) || !focus.isShown) return false
        val content = activity.findViewById<View>(android.R.id.content) ?: return false
        // In a list whose earlier rows aren't drawn yet (a list that can still scroll up): not
        // the top. A plain scrolling page lays out all its items, so those are checked below
        // by where they are, even scrolled off the screen.
        var p: View? = focus.parent as? View
        while (p != null && p !== content) { if (p is RecyclerView && p.canScrollVertically(-1)) return false; p = p.parent as? View }
        val loc = IntArray(2)
        focus.getLocationOnScreen(loc)
        val top = loc[1]
        val d = activity.resources.displayMetrics.density
        return content.getFocusables(View.FOCUS_UP).none {
            if (it === focus || !it.isShown || inTopMenu(it) || it.height == 0) return@none false
            it.getLocationOnScreen(loc)
            loc[1] + it.height <= top + 4 * d
        }
    }

    private fun inTopMenu(v: View): Boolean {
        var p: View? = v
        while (p != null) { if (p.getTag(R.id.tv_menu_bar) == true) return true; p = p.parent as? View }
        return false
    }

    /** Whether [v] is more than about one item away from [r]. */
    private fun far(v: View, r: android.graphics.Rect): Boolean {
        val n = android.graphics.Rect()
        if (!v.getGlobalVisibleRect(n)) return true
        val d = v.resources.displayMetrics.density
        return kotlin.math.abs(n.centerY() - r.centerY()) > 60 * d || kotlin.math.abs(n.centerX() - r.centerX()) > 160 * d
    }

    /** The selectable item now closest to where the selection was (the top menu only if it was there). */
    private fun nearestTo(root: View, r: android.graphics.Rect, menuToo: Boolean): View? {
        val box = android.graphics.Rect()
        return root.getFocusables(View.FOCUS_DOWN).asSequence()
            .filter { it !== root && it.isShown && it.isAttachedToWindow && highlightable(it) && (menuToo || !inTopMenu(it)) }
            .filter { it.getGlobalVisibleRect(box) && box.width() > 0 }
            .minByOrNull {
                it.getGlobalVisibleRect(box)
                val dx = (box.centerX() - r.centerX()).toLong(); val dy = (box.centerY() - r.centerY()).toLong()
                dx * dx + 4 * dy * dy   // staying in the same row counts more than staying in the column
            }
    }

    /** The remote's last place on a screen: a list and position, or a pane and row index. */
    private class FocusMemory {
        private var list: java.lang.ref.WeakReference<RecyclerView>? = null
        private var position = -1
        private var pane: java.lang.ref.WeakReference<ViewGroup>? = null
        private var index = -1

        var rect: android.graphics.Rect? = null
        var inMenu = false

        fun copy() = FocusMemory().also { it.list = list; it.position = position; it.pane = pane; it.index = index; it.rect = rect; it.inMenu = inMenu }

        fun place(view: View) {
            val r = android.graphics.Rect()
            if (view.getGlobalVisibleRect(r)) { rect = r; inMenu = inTopMenu(view) }
        }

        fun remember(view: View) {
            val row = rowOf(view)
            val rv = row?.parent as? RecyclerView
            if (rv != null) {
                val p = rv.getChildAdapterPosition(row)
                if (p != RecyclerView.NO_POSITION) { list = java.lang.ref.WeakReference(rv); position = p; pane = null }
                return
            }
            val parent = view.parent as? ViewGroup ?: return
            pane = java.lang.ref.WeakReference(parent); index = parent.indexOfChild(view); list = null
        }

        /** Only when the place still exists and the jump went somewhere else. */
        fun canRestore(jumpedTo: View): Boolean {
            list?.get()?.let { rv -> return rv.isAttachedToWindow && rv.isShown && (rv.adapter?.itemCount ?: 0) > 0 && !isIn(jumpedTo, rv) }
            pane?.get()?.let { g -> return g.isAttachedToWindow && g.isShown && g.childCount > 0 && !isIn(jumpedTo, g) }
            return false
        }

        fun restoreIn(rv: RecyclerView): Boolean = list?.get() === rv && restore()

        fun restore(): Boolean {
            list?.get()?.let { rv ->
                val count = rv.adapter?.itemCount ?: 0
                if (!rv.isAttachedToWindow || !rv.isShown || count == 0) return false
                val p = position.coerceIn(0, count - 1)
                val item = rv.findViewHolderForAdapterPosition(p)?.itemView
                if (item != null && item.isFocusable) return item.requestFocus()
                rv.scrollToPosition(p)
                rv.postOnAnimation { (rv.findViewHolderForAdapterPosition(p)?.itemView ?: rv.getChildAt(0))?.requestFocus() }
                return true
            }
            pane?.get()?.let { g ->
                if (!g.isAttachedToWindow || !g.isShown || g.childCount == 0) return false
                val start = index.coerceIn(0, g.childCount - 1)
                val near = (start downTo 0).asSequence().map { g.getChildAt(it) }.firstOrNull { it.isFocusable && it.isShown }
                    ?: (start until g.childCount).asSequence().map { g.getChildAt(it) }.firstOrNull { it.isFocusable && it.isShown }
                return near?.requestFocus() ?: false
            }
            return false
        }

        private fun isIn(view: View, ancestor: View): Boolean {
            var v: View? = view
            while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
            return false
        }
    }

    /**
     * Rebuilds a pane of rows (e.g. categories) without losing the remote's place: the same
     * row stays selected and the pane keeps its scroll, so nothing jumps to the top.
     */
    fun rebuildKeepingPlace(container: ViewGroup, scroll: View?, rebuild: () -> Unit) {
        // Remember the last row selected in this pane: an action that opens a dialog (Delete,
        // Refresh…) takes the selection away before the pane is rebuilt, and without this the
        // selection came back at the top of the screen.
        if (container.getTag(R.id.tv_last_focus) == null) {
            container.setTag(R.id.tv_last_focus, java.lang.ref.WeakReference<View>(null))
            container.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
                if (new != null && new !== container && isInsidePublic(new, container))
                    container.setTag(R.id.tv_last_focus, java.lang.ref.WeakReference(new))
            }
        }
        @Suppress("UNCHECKED_CAST")
        val remembered = (container.getTag(R.id.tv_last_focus) as? java.lang.ref.WeakReference<View>)?.get()
            ?.takeIf { it.isAttachedToWindow && isInsidePublic(it, container) }
        // The selection is somewhere else on the screen (the top menu, another pane): leave it
        // there. Only a selection inside this pane, or one lost to a pop-up, is put back.
        // (Also while another screen is still closing over this one, e.g. back from Add source:
        // the window has no keys yet, but its selection is already on the row that opened it.)
        val elsewhere = container.findFocus() == null &&
            container.rootView.findFocus()?.let { it !== container && !isInsidePublic(it, container) } == true
        val focused = container.findFocus() ?: remembered?.takeIf { !elsewhere }
        var index = -1
        var inner = -1
        // A tile in a list (a rail of posters): its position, to select the same tile once the
        // new list has laid it out (right after the rebuild the list has no tiles yet, and the
        // selection fell to its first one).
        var listPos = -1
        focused?.let { f -> rowOf(f)?.let { row -> (row.parent as? RecyclerView)?.let { rv -> listPos = rv.getChildAdapterPosition(row) } } }
        if (focused != null && focused !== container) {
            var c: View = focused
            while (c.parent !== container) c = c.parent as? View ?: break
            if (c.parent === container) {
                index = container.indexOfChild(c)
                // Inside a row of its own (e.g. a rail of posters): which item of it.
                if (c !== focused) inner = (c as? ViewGroup)?.getFocusables(View.FOCUS_FORWARD)?.indexOf(focused) ?: -1
            }
        }
        val y = scroll?.scrollY ?: 0
        // Park the selection on the pane itself while its rows are replaced, so Android
        // doesn't hand it to the first item at the top of the screen.
        val wasFocusable = container.isFocusable
        val wasDescendants = container.descendantFocusability
        if (index >= 0) {
            container.isFocusable = true
            container.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            container.requestFocus()
        }
        try { rebuild() } catch (error: Throwable) {
            if (index >= 0) { container.isFocusable = wasFocusable; container.descendantFocusability = wasDescendants }
            throw error
        }
        scroll?.let { s -> s.scrollTo(0, y); s.post { s.scrollTo(0, y) } }
        if (index >= 0 && listPos >= 0 && container.childCount > 0) {
            val row = container.getChildAt(index.coerceAtMost(container.childCount - 1))
            val list = firstList(row)
            val count = list?.adapter?.itemCount ?: 0
            if (list != null && count > 0) {
                val pos = listPos.coerceAtMost(count - 1)
                list.scrollToPosition(pos)
                // The pane keeps the selection until the tile exists, then hands it over.
                fun release() { container.descendantFocusability = wasDescendants; container.isFocusable = wasFocusable }
                fun attempt(triesLeft: Int) {
                    val tile = list.findViewHolderForAdapterPosition(pos)?.itemView
                    if (tile != null && tile.isAttachedToWindow) {
                        val ok = tile.requestFocus()
                        release()
                        if (!ok && container.isFocused) container.focusSearch(View.FOCUS_DOWN)?.requestFocus()
                    } else if (triesLeft > 0 && container.isAttachedToWindow) list.postDelayed({ attempt(triesLeft - 1) }, 32)
                    else { release(); list.getChildAt(0)?.requestFocus() }
                }
                list.post { attempt(15) }
                return
            }
        }
        if (index >= 0 && container.childCount > 0) {
            val row = container.getChildAt(index.coerceAtMost(container.childCount - 1))
            val target = when {
                row.isFocusable -> row
                row is ViewGroup -> row.getFocusables(View.FOCUS_FORWARD).let { list -> list.getOrNull(inner.coerceAtLeast(0)) ?: list.lastOrNull() }
                else -> null
            } ?: (0 until container.childCount).reversed().asSequence().map { container.getChildAt(it) }.firstOrNull { it.isFocusable }
            if (target?.requestFocus() != true && container.isFocused) container.focusSearch(View.FOCUS_DOWN)?.requestFocus()
            // Redrawn behind a pop-up (a choice was made in it): when the pop-up closes, Android
            // gives the screen back its old selection, which no longer exists, and picked the top
            // item instead. Select the same place again once the screen has the keys back.
            if (target != null && !container.hasWindowFocus()) reselectWhenBack(container, target)
        }
        if (index >= 0) {
            // Only now (the row is selected again) may the pane stop being selectable.
            container.descendantFocusability = wasDescendants
            container.isFocusable = wasFocusable
        }
    }

    private fun reselectWhenBack(container: View, target: View) {
        val tree = container.viewTreeObserver
        val listener = object : android.view.ViewTreeObserver.OnWindowFocusChangeListener {
            override fun onWindowFocusChanged(hasFocus: Boolean) {
                if (!hasFocus) return
                if (container.viewTreeObserver.isAlive) container.viewTreeObserver.removeOnWindowFocusChangeListener(this)
                container.post { if (target.isAttachedToWindow && target.isShown && !target.isFocused) target.requestFocus() }
            }
        }
        if (tree.isAlive) tree.addOnWindowFocusChangeListener(listener)
    }

    private fun firstList(v: View): RecyclerView? {
        if (v is RecyclerView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) firstList(v.getChildAt(i))?.let { return it }
        return null
    }

    /** The list row (direct child of a RecyclerView) holding this view, if any. */
    private fun isInsidePublic(view: View, ancestor: View): Boolean {
        var v: View? = view
        while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
        return false
    }

    private fun rowOf(view: View): View? {
        var child: View = view
        var parent = view.parent
        repeat(6) {
            if (parent is RecyclerView) return child
            child = parent as? View ?: return null
            parent = child.parent
        }
        return null
    }

    private fun rowListOf(view: View): RecyclerView? = rowOf(view)?.parent as? RecyclerView

    /** Same outline inside a dialog or pop-up (they are separate windows). Call after show(). */
    fun attachWindow(root: View?) {
        root ?: return
        if (!isTvContext(root.context) || root.getTag(TAG_ATTACHED) == true) return
        root.setTag(TAG_ATTACHED, true)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            old?.let { unmark(it) }
            (new as? EditText)?.let { noFullscreenKeyboard(it) }
            new?.let { mark(it); keepVisible(it) }
        }
        root.post {
            root.findFocus()?.let { mark(it) } ?: run {
                val rect = android.graphics.Rect()
                (root as? ViewGroup)?.getFocusables(View.FOCUS_DOWN)
                    ?.firstOrNull { it.isShown && it.getGlobalVisibleRect(rect) && it !is EditText }?.requestFocus()
            }
        }
    }

    fun isTvContextPublic(c: android.content.Context) = isTvContext(c)

    private val LEAVE_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_TAB)

    /** Height of the top strip on TV screens that holds the clock. */
    const val CLOCK_STRIP_DP = 44

    /**
     * TV: the current time in the top-right corner of every screen except the players.
     * Android's own clock view redraws once a minute (no timer of ours). On Live TV it hides
     * while a channel fills the screen.
     */
    /** Screens laid out with the clock's corner free, so the clock floats over their picture. */
    // Live TV keeps its own top room for the clock (its panes start below it): no second strip.
    private val CLOCK_OVER_PICTURE = setOf("MobileHomeActivity", "MobileAllLibraryActivity", "MobileLiveActivity",
        "MobileVodDetailsActivity", "MobileSeriesActivity")

    const val CLOCK_BAR_TAG = "tv_clock_bar"

    /** The bar that holds the TV clock (null on a phone, a player or a Settings panel). */
    fun clockBar(activity: Activity): android.widget.LinearLayout? =
        activity.window?.decorView?.findViewWithTag(CLOCK_BAR_TAG)

    private fun addClock(activity: Activity) {
        val name = activity.javaClass.simpleName
        if (name in setOf("MobilePlayerActivity", "VlcFallbackActivity", "TrailerActivity", "ContinueFromHomeActivity",
                "AppLockActivity", "CaptureActivity")) return
        // Settings is a panel over the screen it was opened from: that screen's clock shows.
        if (name in TvSidePanel.SCREENS) return
        val decor = activity.window?.decorView as? android.widget.FrameLayout ?: return
        val d = activity.resources.displayMetrics.density
        val clock = android.widget.TextClock(activity).apply {
            format12Hour = "h:mm a"; format24Hour = "HH:mm"
            textSize = 17f
            setTextColor(MobileUi.TEXT)
            setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
            // A soft dark pill: readable over pictures and over a list scrolled under it.
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0x8C0B0D10.toInt()); cornerRadius = 999f }
            setPadding((12 * d).toInt(), (4 * d).toInt(), (12 * d).toInt(), (4 * d).toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isFocusable = false; isClickable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            elevation = 30 * d
        }
        // Inside the TV's safe area (overscan), level with the top menu.
        // The clock sits in a small bar, so a screen can put a button beside it (Home: search).
        val bar = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            tag = CLOCK_BAR_TAG
            elevation = 30 * d
            addView(clock, android.widget.LinearLayout.LayoutParams(-2, -2))
        }
        decor.addView(bar, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.END).apply {
            // Centred in the top strip, inside the TV's safe area (overscan).
            topMargin = (8 * d).toInt(); marginEnd = (28 * d).toInt()   // inside the 44 dp strip
        })
        // A fixed strip along the top of every TV screen holds the clock (and the top menu when
        // it opens), so nothing on a screen can ever sit under it. No checking, no shifting.
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val strip = (CLOCK_STRIP_DP * d).toInt()
        val baseTop = content?.paddingTop ?: 0
        fun reserve(on: Boolean) {
            val c = content ?: return
            val top = if (on) baseTop + strip else baseTop
            if (c.paddingTop != top) c.setPadding(c.paddingLeft, top, c.paddingRight, c.paddingBottom)
        }
        // Screens whose picture runs to the top: the clock sits on the picture (like a wallpaper
        // clock) instead of above it in a plain band; their top-right corner is kept clear.
        // Screens with a picture run edge to edge: the clock floats on it. Plain screens (lists,
        // settings) keep a strip for the clock in their own colour (no visible band), so no row
        // or button sits under the clock.
        if (name !in CLOCK_OVER_PICTURE) { content?.setBackgroundColor(MobileUi.BG); reserve(true) } else reserve(false)
        if (name == "MobileLiveActivity") {
            val screen = activity.resources.displayMetrics
            val r = android.graphics.Rect()
            fun coversScreen(v: View): Boolean {
                if (!v.isShown) return false
                if (v is android.view.SurfaceView || v is android.view.TextureView || v.javaClass.simpleName == "PlayerView")
                    return v.getGlobalVisibleRect(r) && r.width() * r.height() > screen.widthPixels * screen.heightPixels * 0.8f
                val g = v as? ViewGroup ?: return false
                if (g is RecyclerView) return false
                for (i in 0 until g.childCount) if (coversScreen(g.getChildAt(i))) return true
                return false
            }
            decor.viewTreeObserver.addOnGlobalLayoutListener {
                val content = activity.findViewById<View>(android.R.id.content) ?: return@addOnGlobalLayoutListener
                val hide = coversScreen(content)
                val want = if (hide) View.GONE else View.VISIBLE
                if (bar.visibility != want) { bar.visibility = want; }
            }
        }
    }

    /** The keyboard opens over the bottom of the screen only, never as a full-width typing bar that hides it. */
    fun noFullscreenKeyboard(field: EditText) {
        val flags = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (field.imeOptions and flags != flags) {
            field.imeOptions = field.imeOptions or flags
            // Already connected to the keyboard: reconnect so the new setting applies.
            if (field.isFocused) (field.context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager)?.restartInput(field)
        }
    }

    private fun ViewGroup.focusables(direction: Int): List<View> = getFocusables(direction).filter { it !== this }

    /**
     * TV: a form (e.g. Add source) as a centred column no wider than [maxDp], with TV-safe side
     * margins, instead of fields stretched to the screen edges (which TVs can crop).
     */
    fun centredForm(root: View, maxDp: Int = 760) {
        if (!isTvContext(root.context)) return
        val density = root.resources.displayMetrics.density
        var lastWidth = -1
        root.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val width = r - l
            if (width == lastWidth || width <= 0) return@addOnLayoutChangeListener
            lastWidth = width
            val side = maxOf((48 * density).toInt(), (width - (maxDp * density).toInt()) / 2)
            if (v.paddingLeft != side || v.paddingRight != side) v.post { v.setPadding(side, v.paddingTop, side, v.paddingBottom) }
        }
    }

    /**
     * TV: when a screen's grid or list first fills, select its first item (not the back
     * button or the search box), once per screen, unless the viewer is already in the list.
     */
    fun focusFirstItemOnce(list: RecyclerView) {
        if (!isTvContext(list.context) || list.getTag(R.id.tv_focus_first) == true) return
        list.setTag(R.id.tv_focus_first, true)
        list.postDelayed({
            val activity = list.context as? Activity ?: return@postDelayed
            val current = activity.currentFocus
            if (current is EditText && current.text.isNotEmpty()) return@postDelayed   // typing a search
            if (current != null && list.findContainingItemView(current) != null) return@postDelayed
            // The viewer is already moving around (e.g. through the categories): leave them there.
            if (current != null && current.isShown && android.os.SystemClock.uptimeMillis() - lastUserKeyAt < 3_000L) return@postDelayed
            list.getChildAt(0)?.requestFocus()
        }, 200)
    }

    /** TV: a heart shows only on favourites (added with OK-hold); no empty hearts cluttering every tile. */
    fun favouriteBadge(view: View, isFavourite: Boolean) {
        if (isTvContext(view.context)) view.visibility = if (isFavourite) View.VISIBLE else View.GONE
    }
    private fun isTvContext(c: android.content.Context): Boolean = tvCache ?: AutoStart.isTv(c).also { tvCache = it }

    /** A screen opened (or its list refreshed) with nothing selected: select an item that is on screen. */
    fun ensureInitialFocus(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        decor.postDelayed({
            if (activity.isFinishing) return@postDelayed
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return@postDelayed
            // Once per screen: the item it names to open on (Android gives the selection to the first
            // item, e.g. the player's Back, where OK would leave the screen).
            if (decor.getTag(R.id.tv_initial_focus) != true) {
                val preferred = content.focusables(View.FOCUS_DOWN).firstOrNull { it.getTag(R.id.tv_initial_focus) == true && it.isShown }
                if (preferred != null) { decor.setTag(R.id.tv_initial_focus, true); preferred.requestFocus(); return@postDelayed }
            }
            val current = activity.currentFocus
            // Android gives the first focus to the first item on screen, which is the side menu
            // (it sits on the left): a screen opens on its own content instead.
            val onMenu = current != null && inRail(current)
            if (current != null && !onMenu && current.isShown && (highlightable(current) || current is GuideGridView || current is EditText)) {
                mark(current); return@postDelayed
            }
            if (onMenu && decor.getTag(R.id.tv_screen_opened) == true) { mark(current!!); return@postDelayed }
            decor.setTag(R.id.tv_screen_opened, true)
            (firstVisibleFocusable(content) ?: current)?.requestFocus()
        }, 120)
    }

    /** First item actually on screen, preferring buttons and cards over text boxes (which would open the keyboard). */
    private fun firstVisibleFocusable(content: ViewGroup): View? {
        val rect = android.graphics.Rect()
        val visible = content.focusables(View.FOCUS_DOWN).filter { v ->
            v !== content && v.isShown && v.getGlobalVisibleRect(rect) && rect.width() > 0 && rect.height() > 0 &&
                (highlightable(v) || v is GuideGridView)
        }
        // A screen can name the item it opens on (the players: Play / Pause, never Back).
        // The side menu is never the first choice: the screen's own items come first.
        // Nor is a page's Back arrow (OK there would just leave): its first option is.
        val content = visible.filterNot { inRail(it) }.ifEmpty { visible }
        val options = content.filterNot { isBackArrow(it) }.ifEmpty { content }
        return content.firstOrNull { it.getTag(R.id.tv_initial_focus) == true }
            ?: options.firstOrNull { it !is EditText } ?: options.firstOrNull()
    }

    private fun isBackArrow(view: View): Boolean =
        view.contentDescription?.toString()?.trim()?.equals("Back", ignoreCase = true) == true

    /** Inside the TV side menu. */
    private fun inRail(view: View): Boolean {
        var v: View? = view
        while (v != null) { if (v.tag == RAIL_TAG) return true; v = v.parent as? View }
        return false
    }

    private fun highlightable(view: View): Boolean {
        if (view is GuideGridView) return false   // draws its own selection
        if (view is RecyclerView || view is ScrollView || view is HorizontalScrollView || view is AbsListView) return false
        val screen = view.resources.displayMetrics
        // A whole pane taking focus is not an item to outline.
        return view.width * view.height < screen.widthPixels * screen.heightPixels * 0.5f
    }

    /**
     * One focus style everywhere: the selected item gets a brighter fill and a clear light
     * outline that follows its shape (round ends on pills). Posters and pictures keep the
     * picture clear: a thin wash and a white ring, and they grow very slightly (3%) so the
     * selection is easy to follow from the sofa.
     */
    private fun outline(view: View): Drawable {
        val d = view.resources.displayMetrics.density
        val picture = isPicture(view)
        // A row drawn as a tile with a gap above and below: the outline follows the tile, not the gap.
        val inset = view.getTag(R.id.tv_outline_inset) as? Int ?: 0
        // No border: only a lighter fill on the selected item (posters also grow slightly).
        // The fill takes the item's own shape: its own rounded corners, or a pill for round items.
        val own = ((view.background as? android.graphics.drawable.LayerDrawable)?.takeIf { it.numberOfLayers > 0 }?.getDrawable(0)
            ?: view.background).let { (it as? android.graphics.drawable.InsetDrawable)?.drawable ?: it } as? GradientDrawable
        val ring = GradientDrawable().apply {
            // Posters need a much stronger shade than text rows to read over the picture.
            setColor(if (picture) 0x5CFFFFFF else 0x47FFFFFF)
            cornerRadius = when {
                isRound(view) -> view.height / 2f
                own != null -> own.cornerRadius
                else -> 12 * d
            }
        }
        return if (inset > 0) android.graphics.drawable.InsetDrawable(ring, 0, inset, 0, inset) else ring
    }

    /** A circle or a pill: its highlight follows the same shape. */
    private fun isRound(view: View): Boolean {
        val bg = (view.background as? android.graphics.drawable.LayerDrawable)?.takeIf { it.numberOfLayers > 0 }?.getDrawable(0)
            ?: view.background
        val shape = bg as? GradientDrawable ?: return false
        return shape.shape == GradientDrawable.OVAL || (view.height > 0 && shape.cornerRadius >= view.height / 2f - 2)
    }

    /** A poster, logo or still: an image fills most of the item. */
    private fun isPicture(view: View): Boolean {
        if (view is android.widget.ImageView) return true
        val group = view as? android.view.ViewGroup ?: return false
        val area = view.width * view.height
        if (area <= 0) return false
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c is android.widget.ImageView && c.width * c.height >= area * 0.4f) return true
            if (c is android.view.ViewGroup && c !is RecyclerView) for (j in 0 until c.childCount) {
                val g = c.getChildAt(j)
                if (g is android.widget.ImageView && g.width * g.height >= area * 0.4f) return true
            }
        }
        return false
    }

    private fun mark(view: View) {
        if (!highlightable(view)) return
        // A text box scrolls its text sideways once it's longer than the box (an API key):
        // a foreground would slide with the text and only cover part of the box. The
        // background stays put, so the outline goes on top of the box's own background.
        if (view is EditText) {
            if (view.getTag(R.id.tv_focus_background) == null) view.setTag(R.id.tv_focus_background, view.background ?: NONE)
            val base = view.getTag(R.id.tv_focus_background).let { if (it === NONE) null else it as? Drawable }
            val l = view.paddingLeft; val t = view.paddingTop; val r = view.paddingRight; val b = view.paddingBottom
            view.background = if (base != null) android.graphics.drawable.LayerDrawable(arrayOf(base, outline(view))) else outline(view)
            view.setPadding(l, t, r, b)
            return
        }
        if (view.getTag(TAG_FOREGROUND) == null) view.setTag(TAG_FOREGROUND, view.foreground ?: NONE)
        view.foreground = outline(view)
        // No unclipping: the outline is inside the item, and lists keep their edges (turning the
        // clip off let scrolled-away posters and categories draw over the panels beside them).
        // Nothing grows: the outline is drawn inside the item's own edges, so no row, list or
        // screen edge can ever cut it off (a grown poster was clipped at its row's top and bottom).
    }

    /**
     * A selected picture grows a little and has an outline: its row (and the row's holders) must
     * not cut it off at their edges. Set once per container; nothing changes while scrolling.
     */
    private fun unclip(view: View) {
        var p = view.parent as? ViewGroup
        var depth = 0
        while (p != null && depth < 6 && p.id != android.R.id.content) {
            if (p.getTag(R.id.tv_unclipped) == true) break
            // A list that scrolls up/down (or a wide text, like the log) must keep its clip: its
            // off-screen part would otherwise be drawn over the rest of the screen.
            if (p is android.widget.ScrollView || p is androidx.core.widget.NestedScrollView || p.getTag(R.id.tv_keep_clip) == true) {
                p = p.parent as? ViewGroup; depth++; continue
            }
            p.clipChildren = false
            if (p is RecyclerView || p is HorizontalScrollView) p.clipToPadding = false
            p.setTag(R.id.tv_unclipped, true)
            p.invalidate()   // redraw without the old clip, or the change shows only later
            p = p.parent as? ViewGroup
            depth++
        }
    }

    /** Takes the outline off any item that isn't the selected one (left over after a redraw). */
    fun clearStaleMarks(root: View) {
        val focused = root.findFocus()
        fun walk(v: View) {
            if (v !== focused && (v.getTag(TAG_FOREGROUND) != null || v.getTag(R.id.tv_focus_background) != null)) unmark(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
    }

    /** A pop-up opened over [view]: only the pop-up shows a selection (not two at once). */
    fun dimWhileCovered(view: View) { unmark(view) }
    /** The pop-up closed: [view] shows its selection again if it still has it. */
    fun restoreAfterCover(view: View) { if (view.isFocused && view.isShown) mark(view) }

    private fun unmark(view: View) {
        view.getTag(R.id.tv_focus_background)?.let { saved ->
            val l = view.paddingLeft; val t = view.paddingTop; val r = view.paddingRight; val b = view.paddingBottom
            view.background = if (saved === NONE) null else saved as? Drawable
            view.setPadding(l, t, r, b)
            view.setTag(R.id.tv_focus_background, null)
        }
        val saved = view.getTag(TAG_FOREGROUND) ?: return
        view.foreground = if (saved === NONE) null else saved as? Drawable
        view.setTag(TAG_FOREGROUND, null)
        if (view.scaleX != 1f) view.animate().scaleX(1f).scaleY(1f).setDuration(FOCUS_MS).start()
        view.translationZ = 0f
    }

    /** Scroll so the item and a bit of its neighbours stay visible (no edge-hugging, no jumps). */
    private fun keepVisible(view: View) {
        if (centre(view)) return
        val margin = (48 * view.resources.displayMetrics.density).toInt()
        val rect = android.graphics.Rect(-margin / 2, -margin, view.width + margin / 2, view.height + margin)
        view.requestRectangleOnScreen(rect, false)
    }

    /**
     * Lists and menus marked "centred": the selected item stays in the middle and the
     * list moves under it (like a TV guide). Quick repeated presses scroll instantly so
     * holding the button never falls behind; a single press glides.
     */
    private fun centre(view: View): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        val quick = now - lastMove < 220
        lastMove = now
        val row = rowOf(view)
        val list = row?.parent as? RecyclerView
        if (row != null && list != null && list.getTag(TAG_CENTRED) == true) {
            val dy = (row.top + row.height / 2) - list.height / 2
            if (dy != 0) { if (quick) list.scrollBy(0, dy) else list.smoothScrollBy(0, dy) }
            return true
        }
        var child: View = view
        var parent = view.parent
        repeat(4) {
            val p = parent
            if (p is ScrollView && p.getTag(TAG_CENTRED) == true) {
                // After the ScrollView's own scrolling for this key press (moving Up, it scrolls
                // the new row just into view first), so the row always ends in the middle.
                p.post {
                    if (!view.isFocused) return@post
                    val top = run { var y = 0; var v: View? = view; while (v != null && v !== p) { y += v.top; v = v.parent as? View }; y }
                    val y = (top + view.height / 2 - p.height / 2).coerceAtLeast(0)
                    if (y != p.scrollY) { if (quick) p.scrollTo(0, y) else p.smoothScrollTo(0, y) }
                }
                return true
            }
            child = p as? View ?: return false
            parent = child.parent
        }
        return false
    }

    /**
     * A menu (dialog or pop-up) built as a ScrollView of rows: the selection stays in the
     * middle, and Up on the first row goes to the last one (Down on the last, to the first).
     */
    /** A list (ScrollView of rows) whose selection stays in the middle while the list moves under it. */
    fun centred(scroll: ScrollView) {
        if (isTvContext(scroll.context)) scroll.setTag(TAG_CENTRED, true)
    }

    /** Scroll [scroll] so [row] (inside it) sits in the middle, at once. */
    fun centreNow(scroll: ScrollView, row: View) {
        var y = 0; var v: View? = row
        while (v != null && v !== scroll) { y += v.top; v = v.parent as? View }
        scroll.scrollTo(0, (y + row.height / 2 - scroll.height / 2).coerceAtLeast(0))
    }

    fun centredMenu(scroll: ScrollView) {
        if (!isTvContext(scroll.context)) return
        scroll.setTag(TAG_CENTRED, true)
        scroll.post {
            val rows = (scroll as ViewGroup).getFocusables(View.FOCUS_DOWN).filter { it.isShown }
            if (rows.size < 2) return@post
            val first = rows.first(); val last = rows.last()
            first.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP) { last.requestFocus(); true } else false
            }
            last.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { first.requestFocus(); true } else false
            }
        }
    }

    /**
     * For a vertical list or grid of cards: moving down/up to an item that isn't laid
     * out yet scrolls it in and selects it, instead of focus leaping to another pane
     * or skipping rows. Left/right keep Android's normal behaviour.
     */
    fun holdFocusAtEnds(list: RecyclerView, centre: Boolean = false, canWrap: (() -> Boolean)? = null, onLeft: (() -> Boolean)? = null,
                        above: (() -> View?)? = null, onTopUp: (() -> Boolean)? = null) {
        if (centre) list.setTag(TAG_CENTRED, true)
        // Up/down from a row, or from a button inside it (e.g. the ♡), go to the row above/below
        // itself, not to the same button in the next row.
        val listener = View.OnKeyListener { v, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && onLeft != null) return@OnKeyListener onLeft()
            if (keyCode != KeyEvent.KEYCODE_DPAD_DOWN && keyCode != KeyEvent.KEYCODE_DPAD_UP) return@OnKeyListener false
            val row = list.findContainingItemView(v) ?: return@OnKeyListener false
            val position = list.getChildAdapterPosition(row)
            val count = list.adapter?.itemCount ?: 0
            if (position == RecyclerView.NO_POSITION) return@OnKeyListener false
            val span = (list.layoutManager as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount ?: 1
            val wrap = canWrap?.invoke() == true && count > 1
            val target = if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                // Last row of a grid: the shorter row's last item.
                if (position + span < count) position + span
                else if (position / span < (count - 1) / span) count - 1
                else if (wrap) 0                            // end of the list: back to the top
                else if (canWrap != null) return@OnKeyListener true   // more still loading: stay put
                else return@OnKeyListener false
            } else {
                if (position - span >= 0) position - span
                else if (wrap) count - 1                    // top of the list: round to the last item
                else if (onTopUp?.invoke() == true) return@OnKeyListener true
                else {
                    // Top row: go to the control just above the list (never skip over it).
                    val up = above?.invoke()?.takeIf { it.isShown && it.isFocusable }
                    if (up != null) { up.requestFocus(); return@OnKeyListener true }
                    return@OnKeyListener false
                }
            }
            val holder = list.findViewHolderForAdapterPosition(target)?.itemView
            if (holder != null && holder.isShown) {
                // Laid out: select the row itself (not an inner button).
                holder.requestFocus(); return@OnKeyListener true
            }
            val lm = list.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
            if (centre && lm != null) lm.scrollToPositionWithOffset(target, list.height / 3) else list.scrollToPosition(target)
            list.post { list.findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() }
            true
        }
        fun each(view: View, action: (View) -> Unit) {
            action(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) each(view.getChildAt(i), action)
        }
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(child: View) {
                each(child) { if (it === child || it.isFocusable) it.setOnKeyListener(listener) }
            }
            override fun onChildViewDetachedFromWindow(view: View) {
                each(view) { if (it === view || it.isFocusable) it.setOnKeyListener(null) }
            }
        })
    }

    private val NONE = Any()

    /** Tag of the TV side menu (left edge): Left from the first item of a row goes into it. */
    const val RAIL_TAG = "aurea_tv_rail"

    /** A screen that steers some remote keys itself before the app-wide rules (TV). */
    interface ScreenKeysFirst { fun screenKeyFirst(event: KeyEvent): Boolean }

    // Screen-specific remote routes, e.g. "Up from the poster row goes to the search box".
    // A route on a view applies while it, or anything inside it, is selected.
    private val routes = java.util.WeakHashMap<View, (View, Int) -> Boolean>()
    fun route(view: View, handler: (focused: View, keyCode: Int) -> Boolean) { routes[view] = handler }
    private val DPAD_KEYS = intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

    private fun routed(activity: Activity, keyCode: Int): Boolean {
        val current = activity.currentFocus ?: return false
        var v: View? = current
        while (v != null) {
            routes[v]?.let { if (it(current, keyCode)) return true }
            v = v.parent as? View
        }
        return false
    }

    /**
     * Wraps the screen's key handling. A left/right press whose nearest target is in
     * another row (no vertical overlap with the selected item) is ignored, which is
     * how TV launchers behave. Up/down and everything else pass through unchanged.
     */
    private class RowLockingCallback(private val original: android.view.Window.Callback, private val activity: Activity) :
        android.view.Window.Callback by original {
        private val a = android.graphics.Rect()
        private val c = android.graphics.Rect()
        private fun isIn(view: View, ancestor: View): Boolean {
            var v: View? = view
            while (v != null) { if (v === ancestor) return true; v = v.parent as? View }
            return false
        }

        private fun sameRowNeighbour(root: ViewGroup, current: View, from: android.graphics.Rect, direction: Int): View? {
            val r = android.graphics.Rect()
            var best: View? = null
            var bestGap = Int.MAX_VALUE
            var bestDy = Int.MAX_VALUE
            for (v in root.getFocusables(direction)) {
                if (v === current || !v.isShown || !v.getGlobalVisibleRect(r)) continue
                if (r.contains(from) || from.contains(r)) continue
                val gap = if (direction == View.FOCUS_RIGHT) r.left - from.right else from.left - r.right
                if (gap < -4) continue
                if (minOf(from.bottom, r.bottom) - maxOf(from.top, r.top) <= 0) continue
                val dy = kotlin.math.abs(r.centerY() - from.centerY())
                if (gap < bestGap || (gap == bestGap && dy < bestDy)) { best = v; bestGap = gap; bestDy = dy }
            }
            return best
        }

        /** The nearest selectable item above / below, outside the side menu. */
        private fun verticalNeighbour(root: ViewGroup, rail: View, current: View, direction: Int): View? {
            fun bounds(v: View, out: android.graphics.Rect) {
                val loc = IntArray(2); v.getLocationOnScreen(loc)
                out.set(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
            }
            val from = android.graphics.Rect()
            bounds(current, from)
            val r = android.graphics.Rect()
            var best: View? = null
            var bestScore = Long.MAX_VALUE
            for (v in root.getFocusables(direction)) {
                if (v === current || !v.isShown || isIn(v, rail) || v.width == 0) continue
                bounds(v, r)
                val gap = if (direction == View.FOCUS_DOWN) r.top - from.bottom else from.top - r.bottom
                if (gap < -4) continue
                val dx = kotlin.math.abs(r.centerX() - from.centerX()).toLong()
                val score = gap.toLong() * 4 + dx
                if (score < bestScore) { best = v; bestScore = score }
            }
            return best
        }

        private var pendingList: RecyclerView? = null
        private var pendingSince = 0L

        /**
         * Moving through a list or grid with the remote, above all with a button held down:
         * the next item is always the next one in the list. If it isn't laid out yet, the list
         * scrolls to it and selects it, and further presses wait for it, so the selection never
         * leaps into another pane, the search box or the sort button. A held button stops at
         * the end of the list; a fresh press there may leave it as usual.
         * Returns null when this isn't a move along a list.
         */
        private fun keepInList(event: KeyEvent): Boolean? {
            val direction = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
                KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
                KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
                KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
                else -> return null
            }
            val current = activity.currentFocus ?: return null
            if (current is EditText || current is GuideGridView || current is android.widget.SeekBar) return null
            // A move is still arriving in a list: wait for it (at most a few frames).
            pendingList?.let { rv ->
                if (android.os.SystemClock.uptimeMillis() - pendingSince < 250 && rv.isAttachedToWindow) return true
                pendingList = null
            }
            // Rows of titles (Home): Right on the last one stays there, Left on the first goes
            // on to the menu as usual. And Left / Right never drop diagonally into a row below.
            if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                val root = activity.window?.decorView as? ViewGroup
                val row = ancestorRow(current)
                val finder = android.view.FocusFinder.getInstance()
                if (row != null) {
                    if (direction == View.FOCUS_RIGHT && finder.findNextFocus(row, current, direction) == null) return true
                } else if (root != null && !inRecycler(current)) {
                    // (Not for list rows: their screens use Left / Right themselves, e.g. the
                    // Live guide steps through a channel's programmes with Right.)
                    val next = finder.findNextFocus(root, current, direction)
                    if (next != null && ancestorRow(next) != null) {
                        val a = android.graphics.Rect(); val b = android.graphics.Rect()
                        current.getGlobalVisibleRect(a); next.getGlobalVisibleRect(b)
                        if (b.top >= a.bottom || b.bottom <= a.top) return true
                    }
                }
            }
            var child: View = current
            var parent = current.parent
            while (parent is View) {
                if (parent is RecyclerView) {
                    val rv = parent
                    val lm = rv.layoutManager as? androidx.recyclerview.widget.LinearLayoutManager
                    if (lm != null) moveAlong(rv, lm, child, direction, event)?.let { return it }
                }
                child = parent
                parent = parent.parent
            }
            return null
        }

        private fun inRecycler(view: View): Boolean {
            var p = view.parent
            while (p is View) { if (p is RecyclerView) return true; p = p.parent }
            return false
        }

        private fun ancestorRow(view: View): android.widget.HorizontalScrollView? {
            var p = view.parent
            while (p is View) { if (p is android.widget.HorizontalScrollView) return p; p = p.parent }
            return null
        }

        private fun moveAlong(rv: RecyclerView, lm: androidx.recyclerview.widget.LinearLayoutManager, item: View, direction: Int, event: KeyEvent): Boolean? {
            if (!item.isFocusable) return null
            val vertical = lm.orientation == RecyclerView.VERTICAL
            val span = (lm as? androidx.recyclerview.widget.GridLayoutManager)?.spanCount ?: 1
            val position = rv.getChildAdapterPosition(item)
            if (position == RecyclerView.NO_POSITION) return if (event.repeatCount > 0) true else null
            val count = rv.adapter?.itemCount ?: 0
            val step = when {
                vertical && direction == View.FOCUS_DOWN -> span
                vertical && direction == View.FOCUS_UP -> -span
                !vertical && direction == View.FOCUS_RIGHT -> 1
                !vertical && direction == View.FOCUS_LEFT -> -1
                vertical && span > 1 && direction == View.FOCUS_RIGHT -> if ((position + 1) % span == 0) return null else 1
                vertical && span > 1 && direction == View.FOCUS_LEFT -> if (position % span == 0) return null else -1
                else -> return null
            }
            var target = position + step
            // Last row of a grid: the shorter row's last item.
            if (step == span && span > 1 && target >= count && position / span < (count - 1) / span) target = count - 1
            if (target !in 0 until count) return if (event.repeatCount > 0) true else false
            val next = rv.findViewHolderForAdapterPosition(target)?.itemView
            if (next != null && next.isAttachedToWindow && next.isFocusable) {
                next.requestFocus(direction)
                return true
            }
            if (next != null && !next.isFocusable) return null   // a header row: Android's normal behaviour
            // Not laid out yet: bring it in, then select it.
            pendingList = rv; pendingSince = android.os.SystemClock.uptimeMillis()
            rv.scrollToPosition(target)
            fun select(tries: Int) {
                val view = rv.findViewHolderForAdapterPosition(target)?.itemView
                if (view != null && view.isAttachedToWindow) { view.requestFocus(direction); pendingList = null }
                else if (tries > 0) rv.postOnAnimation { select(tries - 1) } else pendingList = null
            }
            rv.postOnAnimation { select(6) }
            return true
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in LEAVE_KEYS) lastLeaveKeyAt = android.os.SystemClock.uptimeMillis()
            // Players handle the remote themselves while their controls are hidden (seek, channel, …).
            if ((activity as? TvRemoteKeys)?.handlesRemoteKeysItself() == true) return original.dispatchKeyEvent(event)
            // Whatever the layout: a fresh Up that moved nothing (neither the selection nor the
            // page) means the top was reached, so the top menu opens.
            if (event.action == KeyEvent.ACTION_DOWN) keyPresses++
            // A slider (subtitle size, volume…) keeps Left / Right to itself, even at its ends:
            // never off to a button somewhere else on the screen.
            val focusNow = activity.currentFocus
            if (focusNow is android.widget.SeekBar && activity !is TvRemoteKeys && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                focusNow.dispatchKeyEvent(event); return true
            }
            // Whatever handles an arrow key below, the selection must never end up nowhere.
            if (event.action == KeyEvent.ACTION_DOWN && focusNow != null && event.keyCode in DPAD_KEYS) guardAgainstLoss(focusNow)
            // A screen's own rules for its layout come before the general ones below.
            if ((activity as? ScreenKeysFirst)?.screenKeyFirst(event) == true) return true
            if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    lastUserKeyAt = android.os.SystemClock.uptimeMillis()
                    // Up on the top item of a screen (nothing selectable drawn above it): the top
                    // menu. Checked here, first, because the rules below hold Up at the top item.
                    // The side menu handles its own keys (Up / Down through it, Right out).
                    activity.currentFocus?.let { if (inTopMenu(it)) return original.dispatchKeyEvent(event) }
                    if (routed(activity, event.keyCode)) return true
                    keepInList(event)?.let { handled -> if (handled) return true }
                }
            }
            // OK on a text box opens the keyboard (selecting it doesn't).
            val field = activity.currentFocus as? EditText
            if (field != null && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    ((event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && field.text.isEmpty()))) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    field.showSoftInputOnFocus = true
                    val imm = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                    imm?.showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                    field.setSelection(field.text.length)
                }
                return true
            }
            // Text fields: up/down always go to the field or button above/below (a text
            // field would otherwise keep them to move its cursor, trapping the remote).
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                val current = activity.currentFocus
                val root = activity.window?.decorView as? ViewGroup
                if (current is EditText && root != null && (current.maxLines <= 1 || current.lineCount <= 1)) {
                    val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN
                    // Look inside the scrolling page first: items below the fold come before
                    // the menu bar that is always on screen.
                    var page: View? = current.parent as? View
                    while (page != null && page !is ScrollView && page !is androidx.core.widget.NestedScrollView) page = page.parent as? View
                    val finder = android.view.FocusFinder.getInstance()
                    val rail = root.findViewWithTag<ViewGroup>(RAIL_TAG)
                    var next = (page as? ViewGroup)?.let { finder.findNextFocus(it, current, direction) } ?: finder.findNextFocus(root, current, direction)
                    if (next != null && rail != null && isIn(next, rail)) next = verticalNeighbour(root, rail, current, direction)
                    next?.let { it.requestFocus(direction); return true }
                }
            }
            // Up / down inside the screen never jump into the side menu (Left goes there).
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
                val current = activity.currentFocus
                val root = activity.window?.decorView as? ViewGroup
                val rail = root?.findViewWithTag<ViewGroup>(RAIL_TAG)
                if (current != null && root != null && rail != null && rail.isShown && !isIn(current, rail)) {
                    val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN
                    val next = android.view.FocusFinder.getInstance().findNextFocus(root, current, direction)
                    if (next != null && isIn(next, rail)) {
                        if (current.dispatchKeyEvent(event)) return true
                        verticalNeighbour(root, rail, current, direction)?.let { it.requestFocus(direction); return true }
                        return true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                val field = activity.currentFocus as? EditText
                val decor = activity.window?.decorView as? ViewGroup
                if (field != null && decor != null) {
                    val right = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    val atEdge = if (right) field.selectionEnd >= field.length() else field.selectionStart <= 0
                    if (atEdge) {
                        val direction = if (right) View.FOCUS_RIGHT else View.FOCUS_LEFT
                        val r = android.graphics.Rect()
                        if (field.getGlobalVisibleRect(r)) sameRowNeighbour(decor, field, r, direction)?.let { it.requestFocus(); return true }
                        // Nothing beside the box: Right stays put (it used to drop into the field below).
                        if (right) return true
                    }
                }
            }
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                val current = activity.currentFocus
                val root = activity.window?.decorView as? ViewGroup
                if (current != null && root != null && current.isShown && current !is EditText && current !is GuideGridView &&
                    current !is android.widget.SeekBar) {
                    val direction = if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) View.FOCUS_LEFT else View.FOCUS_RIGHT
                    val next = android.view.FocusFinder.getInstance().findNextFocus(root, current, direction)
                    // The target's real position, even when it is scrolled off screen (e.g. the
                    // Back button at the top of a long title page): a hidden target in another
                    // row must not be reachable sideways.
                    if (next != null && current.getGlobalVisibleRect(a) && next.isShown && next.width > 0) {
                        val loc = IntArray(2); next.getLocationOnScreen(loc)
                        c.set(loc[0], loc[1], loc[0] + next.width, loc[1] + next.height)
                        val overlap = minOf(a.bottom, c.bottom) - maxOf(a.top, c.top)
                        if (overlap <= 0) {
                            // Let the view handle it itself first (e.g. a player seek, a list scroll).
                            if (current.dispatchKeyEvent(event)) return true
                            // Otherwise go to the nearest item at the same height on that side
                            // (e.g. from the left pane into a list on the right); never jump rows.
                            sameRowNeighbour(root, current, a, direction)?.let { it.requestFocus(); return true }
                            // Nothing further that way in this row: stay; at the left edge, the menu.
                            if (direction == View.FOCUS_LEFT) leftEdge(event)
                            return true
                        }
                    }
                }
            }
            val handled = original.dispatchKeyEvent(event)
            // A Left nothing used (nothing that way on the screen): the side menu.
            if (!handled && event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) leftEdge(event)
            return handled
        }

        private fun guardAgainstLoss(from: View) {
            val ref = java.lang.ref.WeakReference(from)
            activity.window?.decorView?.postDelayed({
                if (activity.isFinishing || activity.currentFocus != null) return@postDelayed
                val back = ref.get()?.takeIf { it.isAttachedToWindow && it.isShown }
                if (back != null) back.requestFocus()
                else (activity.window?.decorView as? ViewGroup)?.getFocusables(View.FOCUS_FORWARD)?.firstOrNull { it.isShown && !inTopMenu(it) }?.requestFocus()
            }, 250)
        }

        private fun leftEdge(event: KeyEvent) {
            if (event.repeatCount != 0) return
            val focus = activity.currentFocus ?: return
            if (inTopMenu(focus) || focus is GuideGridView || focus is android.widget.SeekBar) return
            if (focus is EditText && focus.selectionStart > 0) return
            if (activity.javaClass.simpleName in TvSidePanel.SCREENS) return
            if (MobileNavigation.isTvMenuOpen(activity)) return
            // Only when nothing on the screen lies that way (Android would not move either).
            val next = focus.focusSearch(View.FOCUS_LEFT)
            if (next != null && next !== focus && !inTopMenu(next) && next.isShown) return
            MobileNavigation.openTvMenu(activity)
        }
    }
}
