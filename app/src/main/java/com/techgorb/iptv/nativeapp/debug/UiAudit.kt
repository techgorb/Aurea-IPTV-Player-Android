package com.techgorb.iptv.nativeapp.debug

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference

/**
 * Emulator test builds only (BuildConfig.EMULATOR_TEST): watches the app the way a viewer
 * would and writes what looks wrong to files/audit.jsonl, for the TV and phone crawl tests.
 *
 * After every D-pad press: the selection moved the wrong way, got lost, left the screen,
 * jumped to another row or panel, skipped an item, or did not move although something lies
 * that way. Without a key press: the selection jumped by itself (e.g. back to the top after
 * an action). On every screen once it settles: a selectable item is covered by something
 * else (a list drawing outside its edges, text over buttons), a button's label is cut, text
 * is cut off vertically, two texts overlap, an item is too small to select.
 *
 * Never active in released APKs.
 */
object UiAudit {
    const val ACTION_CHECK = "com.techgorb.aurea.TEST_AUDIT"
    const val ACTION_FOCUS = "com.techgorb.aurea.TEST_FOCUS"
    private val main = Handler(Looper.getMainLooper())
    private var file: File? = null
    private val seen = HashSet<String>()
    private var lastKeyAt = 0L
    private var resumed: WeakReference<Activity>? = null
    private var resumedAt = 0L
    private val hooked = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Activity, Boolean>())

    fun install(app: Application) {
        file = File(app.filesDir, "audit.jsonl").also { it.delete() }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed = WeakReference(activity)
                resumedAt = SystemClock.uptimeMillis()
                hook(activity)
                main.postDelayed({ if (resumed?.get() === activity) layoutCheck(activity, "open") }, 2500)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // The crawl asks for a check of whatever is on screen now (after opening a dialog, etc.).
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                resumed?.get()?.let { layoutCheck(it, intent.getStringExtra("why") ?: "asked") }
            }
        }
        val filter = IntentFilter(ACTION_CHECK)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, filter)
        // The crawl selects each item of the screen in turn (by number, or the first whose label
        // starts with some text) and then presses the remote from it. Writes files/focus.txt:
        // how many items there are, and the one now selected.
        val focuser = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val activity = resumed?.get() ?: return
                val items = selectable(activity)
                val want = intent.getStringExtra("label")
                val index = intent.getIntExtra("index", -1)
                val target = when {
                    // A text box (matched by its hint too) before a button with the same word.
                    want != null -> items.filter { v ->
                        label(v).startsWith(want, ignoreCase = true) ||
                            (v as? android.widget.EditText)?.hint?.toString()?.startsWith(want, ignoreCase = true) == true
                    }.let { m -> m.firstOrNull { it is android.widget.EditText } ?: m.firstOrNull() }
                    index in items.indices -> items[index]
                    else -> null
                }
                // A selection set by the test, not a jump the viewer would see.
                lastKeyAt = SystemClock.uptimeMillis()
                target?.let { t ->
                    if (t is android.widget.EditText) t.showSoftInputOnFocus = false
                    t.requestFocus()
                }
                val now = activity.currentFocus
                runCatching {
                    File(activity.filesDir, "focus.txt").writeText("${items.size}\t${now?.let { label(it) } ?: ""}\t${target != null && now === target}\n")
                }
            }
        }
        val focusFilter = IntentFilter(ACTION_FOCUS)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(focuser, focusFilter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(focuser, focusFilter)
    }

    /** Every item the remote can select on the window in front, top to bottom, left to right. */
    private fun selectable(activity: Activity): List<View> {
        val top = windowRoots(activity).lastOrNull() as? ViewGroup ?: return emptyList()
        val screen = screenRect(activity)
        return top.getFocusables(View.FOCUS_FORWARD).filter { v ->
            v.isShown && v.width > 0 && v.height > 0 && Rect.intersects(rectOf(v), screen)
        }.sortedWith(compareBy({ rectOf(it).top / 8 }, { rectOf(it).left }))
    }

    // ---- keys -------------------------------------------------------------------------------

    private fun hook(activity: Activity) {
        val window = activity.window
        if (!hooked.add(activity)) return
        window.callback = Watcher(window.callback, activity)
        // Selection moves that no key caused (an action, a dialog closing, a list reloading).
        var last: WeakReference<View>? = null
        activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { old, new ->
            val before = old ?: last?.get()
            if (new != null) last = WeakReference(new)
            if (new == null || before == null || before === new) return@addOnGlobalFocusChangeListener
            // Out of the top menu with no key of its own: who moved it (the app's calls on the way).
            fun inMenu(v: View): Boolean { var p: View? = v; while (p != null) { if (p.getTag(com.techgorb.iptv.nativeapp.R.id.tv_menu_bar) == true) return true; p = p.parent as? View }; return false }
            if (inMenu(before) && !inMenu(new) && SystemClock.uptimeMillis() - lastKeyAt > 120) {
                val frames = Thread.currentThread().stackTrace.filter { it.className.startsWith("com.techgorb") && !it.className.contains("UiAudit") }
                    .take(6).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                report(activity, "LEFT_MENU", null, label(before), label(new), frames.ifBlank { "android" })
            }
            if (SystemClock.uptimeMillis() - lastKeyAt < 1500) return@addOnGlobalFocusChangeListener
            // The first selection settling as a screen opens or comes back is not a jump.
            if (SystemClock.uptimeMillis() - resumedAt < 2500) return@addOnGlobalFocusChangeListener
            if (!before.isAttachedToWindow && !new.isShown) return@addOnGlobalFocusChangeListener
            val a = rectOf(before); val b = rectOf(new)
            val h = activity.resources.displayMetrics.heightPixels
            if (before.isAttachedToWindow && Math.abs(a.centerY() - b.centerY()) > h * 0.25f)
                report(activity, "JUMP_WITHOUT_KEY", null, label(before), label(new), "selection moved ${a.centerY()}→${b.centerY()} with no key pressed")
        }
    }

    private class Watcher(private val inner: Window.Callback, activity: Activity) : Window.Callback by inner {
        private val ref = WeakReference(activity)
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val activity = ref.get() ?: return inner.dispatchKeyEvent(event)
            val dir = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> "UP"; KeyEvent.KEYCODE_DPAD_DOWN -> "DOWN"
                KeyEvent.KEYCODE_DPAD_LEFT -> "LEFT"; KeyEvent.KEYCODE_DPAD_RIGHT -> "RIGHT"
                else -> null
            }
            lastKeyAt = SystemClock.uptimeMillis()
            if (dir == null || event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) {
                val handled = inner.dispatchKeyEvent(event)
                if (event.action == KeyEvent.ACTION_UP && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_BACK))
                    main.postDelayed({ if (resumed?.get() === activity) layoutCheck(activity, "after ${KeyEvent.keyCodeToString(event.keyCode)}") }, 1200)
                return handled
            }
            val before = activity.currentFocus
            val beforeRect = before?.let { rectOf(it) }
            val searched = before?.let { runCatching { it.focusSearch(focusDir(dir)) }.getOrNull() }
            val candidates = if (before != null) visibleFocusables(activity) else emptyList()
            val handled = inner.dispatchKeyEvent(event)
            main.postDelayed({ afterKey(activity, dir, before, beforeRect, searched, candidates) }, 350)
            return handled
        }
    }

    private fun focusDir(dir: String) = when (dir) {
        "UP" -> View.FOCUS_UP; "DOWN" -> View.FOCUS_DOWN; "LEFT" -> View.FOCUS_LEFT; else -> View.FOCUS_RIGHT
    }

    private fun afterKey(activity: Activity, dir: String, before: View?, beforeRectThen: Rect?, searched: View?, candidates: List<View>) {
        if (activity.isFinishing || resumed?.get() !== activity) return
        val after = activity.currentFocus
        val from = before?.let { label(it) } ?: "nothing"
        if (after == null || !after.isShown) {
            if (activity.window.decorView.hasWindowFocus())
                report(activity, "LOST", dir, from, "nothing", "nothing selected after the press")
            return
        }
        val screen = screenRect(activity)
        val b = rectOf(after)
        if (!Rect(screen).apply { inset(-2, -2) }.contains(b) && b.width() < screen.width() && b.height() < screen.height())
            report(activity, "OFFSCREEN", dir, from, label(after), "selected item ends outside the screen: $b")
        // Clipped: part of the selected item (and so its outline) is cut off by a list, panel or
        // card around it, instead of being scrolled fully into view.
        run {
            val vis = Rect()
            if (b.width() < screen.width() && b.height() < screen.height() && after.getGlobalVisibleRect(vis)) {
                val cutW = b.width() - vis.width(); val cutH = b.height() - vis.height()
                val px = (2 * activity.resources.displayMetrics.density).toInt()
                if (cutW > px || cutH > px)
                    report(activity, "FOCUS_CLIPPED", dir, from, label(after),
                        "selected item cut off by ${cutW}px across, ${cutH}px down (shows $vis of $b)")
            }
        }
        if (before == null || !before.isAttachedToWindow) return
        // Where the old item is now (its list may have scrolled).
        val a = rectOf(before)
        if (after === before && dir == "UP")
            report(activity, "UP_TRACE", dir, from, null, com.techgorb.iptv.nativeapp.ui.TvFocus.whyNotTop(activity))
        if (after === before) {
            if ((dir == "UP" || dir == "DOWN") && searched != null && searched !== before && searched.isShown &&
                Rect.intersects(rectOf(searched), screen) && !isAncestor(before, searched) && !isAncestor(searched, before))
                report(activity, "STUCK", dir, from, label(searched), "the press did nothing, though '${label(searched)}' lies that way")
            return
        }
        val dx = b.centerX() - a.centerX(); val dy = b.centerY() - a.centerY()
        val backward = when (dir) { "UP" -> dy > 24; "DOWN" -> dy < -24; "LEFT" -> dx > 24; else -> dx < -24 }
        // A list going round (last → first) on purpose is not "backward".
        val wrapped = backward && sameList(before, after)
        if (backward && !wrapped) report(activity, "BACKWARD", dir, from, label(after), "moved the opposite way (dx=$dx, dy=$dy)")
        val h = screen.height(); val w = screen.width()
        // Into or out of the side menu is its own way in and out, not a jump.
        if (!inSideMenu(before) && !inSideMenu(after)) when (dir) {
            "LEFT", "RIGHT" -> if (Math.abs(dy) > h * 0.30f && !sameColumnish(a, b))
                report(activity, "JUMP_ROW", dir, from, label(after), "sideways press landed in another row (dy=$dy)")
            // Up into the top menu (or Down out of it) is the menu's own way in and out.
            else -> if (Math.abs(dx) > w * 0.35f && !overlapsX(a, b) && !inTopMenu(before) && !inTopMenu(after))
                report(activity, "JUMP_PANEL", dir, from, label(after), "up/down press jumped across to another panel (dx=$dx)")
        }
        // Skipped over something selectable that lay in between, in the same column / row.
        if (beforeRectThen != null && !backward && !wrapped) {
            val skipped = candidates.firstOrNull { v ->
                v !== before && v !== after && v.isShown && !isAncestor(v, after) && !isAncestor(after, v) &&
                    !isAncestor(v, before) && !isAncestor(before, v) && between(dir, beforeRectThen, rectOfThen(v), rectOf(after), a)
            }
            if (skipped != null) report(activity, "SKIPPED", dir, from, label(after), "passed over '${label(skipped)}'")
        }
    }

    private val thenRects = HashMap<View, Rect>()
    private fun rectOfThen(v: View): Rect = thenRects[v] ?: rectOf(v)

    private fun between(dir: String, from: Rect, mid: Rect, to: Rect, fromNow: Rect): Boolean {
        // Compare in the current positions only (lists scroll): from = where the old item is now.
        val f = fromNow
        return when (dir) {
            "DOWN" -> mid.top >= f.bottom - 4 && mid.bottom <= to.top + 4 && overlapsX(f, mid) && overlapsX(mid, to)
            "UP" -> mid.bottom <= f.top + 4 && mid.top >= to.bottom - 4 && overlapsX(f, mid) && overlapsX(mid, to)
            "RIGHT" -> mid.left >= f.right - 4 && mid.right <= to.left + 4 && overlapsY(f, mid) && overlapsY(mid, to)
            else -> mid.right <= f.left + 4 && mid.left >= to.right - 4 && overlapsY(f, mid) && overlapsY(mid, to)
        }
    }

    private fun sameColumnish(a: Rect, b: Rect) = false

    private fun sameList(a: View, b: View): Boolean {
        val pa = a.parent; val pb = b.parent
        if (pa != null && pa === pb) return true
        fun scroller(v: View): Any? { var p: Any? = v.parent; while (p is View) { if (p is RecyclerView || p is ScrollView) return p; p = p.parent }; return null }
        val sa = scroller(a); return sa != null && sa === scroller(b)
    }
    /** Where a text's letters are on screen (a tall or wide text box is mostly empty). */
    private fun inkOf(v: TextView): Rect {
        val box = rectOf(v)
        val layout = v.layout ?: return box
        val lines = layout.lineCount.coerceAtLeast(1)
        val textH = layout.getLineBottom(lines - 1)
        val textW = (0 until lines).maxOf { layout.getLineWidth(it) }.toInt()
        val availH = v.height - v.compoundPaddingTop - v.compoundPaddingBottom
        val availW = v.width - v.compoundPaddingLeft - v.compoundPaddingRight
        val vg = v.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK
        val hg = android.view.Gravity.getAbsoluteGravity(v.gravity, v.layoutDirection) and android.view.Gravity.HORIZONTAL_GRAVITY_MASK
        val top = box.top + v.compoundPaddingTop + when (vg) {
            android.view.Gravity.CENTER_VERTICAL -> (availH - textH) / 2
            android.view.Gravity.BOTTOM -> availH - textH
            else -> 0
        }.coerceAtLeast(0)
        val left = box.left + v.compoundPaddingLeft + when (hg) {
            android.view.Gravity.CENTER_HORIZONTAL -> (availW - textW) / 2
            android.view.Gravity.RIGHT -> availW - textW
            else -> 0
        }.coerceAtLeast(0)
        return Rect(left, top, (left + textW).coerceAtMost(box.right), (top + textH).coerceAtMost(box.bottom))
    }

    private fun inTopMenu(v: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p.tag == com.techgorb.iptv.nativeapp.ui.TvFocus.RAIL_TAG) return true; p = p.parent }
        return false
    }
    private fun scrollsClear(v: View, over: View): Boolean {
        var p: Any? = v.parent
        while (p is View) {
            // Any list or page round it that scrolls (an inner list may not, the page around it does).
            if ((p is ScrollView || p is RecyclerView || p is androidx.core.widget.NestedScrollView) && !isAncestor(p, over) &&
                (p.canScrollVertically(1) || p.canScrollVertically(-1))) return true
            p = p.parent
        }
        return false
    }
    /** Inside the TV side menu: it opens over the screen on purpose (Left at the edge, Back). */
    private fun inSideMenu(v: View): Boolean {
        var p: View? = v
        while (p != null) { if (p.getTag(com.techgorb.iptv.nativeapp.R.id.tv_menu_bar) == true) return true; p = p.parent as? View }
        return false
    }
    private fun overlapsX(a: Rect, b: Rect) = a.left < b.right && b.left < a.right
    private fun overlapsY(a: Rect, b: Rect) = a.top < b.bottom && b.top < a.bottom

    // ---- layout -----------------------------------------------------------------------------

    private fun layoutCheck(activity: Activity, why: String) {
        if (activity.isFinishing) return
        val roots = windowRoots(activity)
        val screen = screenRect(activity)
        val density = activity.resources.displayMetrics.density
        val tv = activity.packageManager.hasSystemFeature("android.software.leanback")
        // The window on top (a dialog over the screen) is the one the viewer uses.
        val top = roots.lastOrNull() ?: return
        val views = ArrayList<View>()
        collect(top, views)
        for (v in views) {
            if (!v.isShown || v.width <= 0 || v.height <= 0) continue
            val r = rectOf(v)
            if (!Rect.intersects(r, screen)) continue
            val selectable = v.isFocusable && (v.isClickable || v is TextView && v.isFocusable)
            if (selectable) {
                // Covered: what is drawn on top at the item's centre is something unrelated.
                val cx = r.centerX().coerceIn(screen.left, screen.right - 1); val cy = r.centerY().coerceIn(screen.top, screen.bottom - 1)
                if (screen.contains(cx, cy)) {
                    val hit = hitTest(top, cx, cy)
                    // Only something that takes the press counts (a plain picture lets it through), and
                    // not a bar floating over a list the viewer can still scroll the item out from under.
                    if (hit != null && hit !== v && !isAncestor(v, hit) && !isAncestor(hit, v) &&
                        (hit.isClickable || hit.isFocusable) && !scrollsClear(v, hit) && !inSideMenu(hit))
                        report(activity, "COVERED", null, label(v), label(hit), "selectable item is under '${label(hit)}' ($why)")
                }
                if (tv && (r.width() < 28 * density || r.height() < 24 * density) && v !is RecyclerView)
                    report(activity, "TOO_SMALL", null, label(v), null, "only ${(r.width() / density).toInt()}×${(r.height() / density).toInt()} dp")
            }
            if (v is TextView && !v.text.isNullOrBlank()) {
                val layout = v.layout
                if (layout != null) {
                    val ellipsized = (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }
                    if (ellipsized && (v is Button || (v.isClickable && v.text.length < 40)))
                        report(activity, "LABEL_CUT", null, label(v), null, "button text cut: '${v.text}'")
                    val room = v.height - v.compoundPaddingTop - v.compoundPaddingBottom
                    val lines = if (v.maxLines in 1 until Int.MAX_VALUE) minOf(v.maxLines, layout.lineCount) else layout.lineCount
                    val need = if (lines > 0) layout.getLineBottom(lines - 1) else 0
                    if (!ellipsized && need > room + 3 && v !is android.widget.EditText)
                        report(activity, "TEXT_CUT", null, label(v), null, "text needs ${need}px, has ${room}px: '${v.text.take(40)}'")
                }
            }
        }
        // TV: the clock floats on every screen (no band above the content): nothing the viewer
        // reads or selects may sit under it.
        windowRoots(activity).firstOrNull()?.let { decor ->
            val all = ArrayList<View>(); collect(decor, all)
            val clock = all.firstOrNull { it is android.widget.TextClock && it.isShown } ?: return@let
            val rc = rectOf(clock).apply { inset(-(4 * density).toInt(), -(4 * density).toInt()) }
            for (v in views) {
                if (v === clock || !v.isShown || v.width <= 0 || isAncestor(v, clock)) continue
                val selectable = v.isFocusable && v.isClickable
                val text = v is TextView && !v.text.isNullOrBlank()
                if (!selectable && !text) continue
                val r = if (text && !selectable) inkOf(v as TextView) else rectOf(v)
                val inter = Rect()
                if (inter.setIntersect(r, rc) && visibleAt(v, inter))
                    report(activity, "UNDER_CLOCK", null, label(v), "clock", "under the clock at the top right: $r ($why)")
            }
        }
        // Overlapping texts (not inside each other), e.g. a list drawing over a heading.
        val texts = views.filter { it is TextView && !it.text.isNullOrBlank() && it.isShown && it.width > 0 }
        for (i in texts.indices) for (j in i + 1 until texts.size) {
            val a = texts[i]; val b = texts[j]
            if (isAncestor(a, b) || isAncestor(b, a)) continue
            if (inSideMenu(a) != inSideMenu(b)) continue   // the menu drawn over the screen
            val ra = inkOf(a as TextView); val rb = inkOf(b as TextView)
            val inter = Rect()
            if (!inter.setIntersect(ra, rb) || !Rect.intersects(inter, screen)) continue
            val smaller = minOf(ra.width() * ra.height(), rb.width() * rb.height()).coerceAtLeast(1)
            // Only what is really drawn: a scrolled-away text inside a clipping list is not visible.
            if (inter.width() * inter.height() > smaller * 0.25f && visibleAt(a, inter) && visibleAt(b, inter))
                report(activity, "TEXT_OVERLAP", null, label(a), label(b), "two texts drawn over each other ($why)")
        }
    }

    /** Whether [v] is really drawn somewhere in [area] (not clipped away by a list it is in). */
    private fun visibleAt(v: View, area: Rect): Boolean {
        val visible = Rect()
        if (!v.getGlobalVisibleRect(visible)) return false
        val off = IntArray(2); v.rootView.getLocationOnScreen(off)
        visible.offset(off[0], off[1])
        return Rect.intersects(visible, area)
    }

    /** The view drawn on top at (x, y): later and higher-Z children first, clips respected. */
    private fun hitTest(view: View, x: Int, y: Int): View? {
        if (view.visibility != View.VISIBLE || view.alpha < 0.05f) return null
        val r = rectOf(view)
        val inside = r.contains(x, y)
        if (view is ViewGroup) {
            if (inside || !view.clipChildren) {
                val kids = (0 until view.childCount).map { view.getChildAt(it) }.withIndex()
                    .sortedWith(compareBy({ it.value.z }, { it.index })).map { it.value }
                for (child in kids.asReversed()) {
                    // A clipping parent hides a child's parts outside the parent.
                    if (view.clipChildren && !inside) continue
                    hitTest(child, x, y)?.let { return it }
                }
            }
        }
        if (!inside) return null
        val paints = view.background != null || (view is TextView && !view.text.isNullOrBlank()) ||
            (view is ImageView && view.drawable != null) || view is android.view.SurfaceView || view is android.view.TextureView
        return if (paints) view else null
    }

    // ---- helpers ----------------------------------------------------------------------------

    private fun visibleFocusables(activity: Activity): List<View> {
        val out = ArrayList<View>()
        val root = activity.window.decorView
        root.findFocus()?.rootView?.let { r -> collect(r, out) }
        val screen = screenRect(activity)
        val list = out.filter { it.isFocusable && it.isShown && it.width > 0 && Rect.intersects(rectOf(it), screen) }
        thenRects.clear(); list.forEach { thenRects[it] = rectOf(it) }
        return list
    }

    private fun collect(v: View, out: MutableList<View>) {
        if (v.visibility != View.VISIBLE) return
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i), out)
    }

    private fun windowRoots(activity: Activity): List<View> = runCatching {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val field = global.getDeclaredField("mViews").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(instance) as List<View>).filter { it.isShown && it.isAttachedToWindow }
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: listOf(activity.window.decorView)

    private fun screenRect(activity: Activity): Rect {
        val dm = activity.resources.displayMetrics
        return Rect(0, 0, dm.widthPixels, dm.heightPixels)
    }

    private fun rectOf(v: View): Rect {
        val loc = IntArray(2); v.getLocationOnScreen(loc)
        return Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height)
    }

    private fun isAncestor(ancestor: View, view: View): Boolean {
        var p: Any? = view.parent
        while (p is View) { if (p === ancestor) return true; p = p.parent }
        return false
    }

    private fun label(v: View): String {
        fun text(x: View): String? = when {
            x is TextView && !x.text.isNullOrBlank() -> x.text.toString()
            !x.contentDescription.isNullOrBlank() -> x.contentDescription.toString()
            else -> null
        }
        text(v)?.let { return it.replace('\n', ' ').take(50) }
        if (v is ViewGroup) {
            val q = ArrayDeque<View>(); q.add(v)
            while (q.isNotEmpty()) {
                val x = q.removeFirst()
                if (x !== v) text(x)?.let { return it.replace('\n', ' ').take(50) }
                if (x is ViewGroup) for (i in 0 until x.childCount) q.add(x.getChildAt(i))
            }
        }
        return v.javaClass.simpleName
    }

    private fun report(activity: Activity, kind: String, dir: String?, from: String?, to: String?, detail: String) {
        val screen = activity.javaClass.simpleName
        val key = "$screen|$kind|$dir|$from|$to"
        synchronized(seen) { if (!seen.add(key) || seen.size > 4000) return }
        val line = JSONObject().apply {
            put("screen", screen); put("kind", kind); dir?.let { put("dir", it) }
            from?.let { put("from", it) }; to?.let { put("to", it) }; put("detail", detail)
        }.toString()
        runCatching { file?.appendText(line + "\n") }
    }

    @Suppress("unused") private fun isScroller(v: View) = v is ScrollView || v is HorizontalScrollView || v is RecyclerView
}
