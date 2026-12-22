package com.techgorb.iptv.nativeapp.ui

import android.app.Dialog
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.EditText

/**
 * On TV, menus, pickers and forms open as a full-height panel on the right of the screen
 * instead of a small box in the middle. Short yes/no questions stay as centred boxes.
 * Phones are unchanged.
 */
object TvPanels {
    /** Panel width: wide enough for a form, never more than half the screen. */
    fun width(context: Context): Int {
        val screen = context.resources.displayMetrics.widthPixels
        return maxOf(MobileUi.dp(context, 440), (screen * 0.38f).toInt()).coerceAtMost((screen * 0.6f).toInt())
    }

    /** Make [dialog] a right-hand panel when it is shown, if it is a menu or form. */
    fun watch(dialog: Dialog) {
        if (!TvFocus.isTvContextPublic(dialog.context)) return
        val window = dialog.window ?: return
        val original = window.callback ?: return
        if (original is DockOnAttach) return
        window.callback = DockOnAttach(original, dialog)
    }

    /** Dock [dialog] (already shown or being shown) as a right-hand panel. */
    fun dock(dialog: Dialog) {
        val context = dialog.context
        if (!TvFocus.isTvContextPublic(context)) return
        val window = dialog.window ?: return
        window.setBackgroundDrawable(ColorDrawable(PANEL))
        window.setGravity(Gravity.END or Gravity.FILL_VERTICAL)
        window.setLayout(width(context), WindowManager.LayoutParams.MATCH_PARENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.55f)
        val pad = MobileUi.dp(context, 28)
        (window.decorView.findViewById<View>(android.R.id.content) ?: window.decorView)
            .setPadding(pad, MobileUi.dp(context, 36), pad, MobileUi.dp(context, 24))
        TvFocus.attachWindow(window.decorView)
    }

    /** A menu, list or form; not a two-button question. */
    private fun isPanel(dialog: Dialog): Boolean {
        val root = dialog.window?.decorView as? ViewGroup ?: return false
        if (contains(root) { it is EditText || (it is AbsListView && (it.adapter?.count ?: 0) > 0) }) return true
        val focusables = root.getFocusables(View.FOCUS_DOWN).filter { it.visibility == View.VISIBLE }
        return focusables.size > 3
    }

    private fun contains(view: View, test: (View) -> Boolean): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (test(view)) return true
        val group = view as? ViewGroup ?: return false
        for (i in 0 until group.childCount) if (contains(group.getChildAt(i), test)) return true
        return false
    }

    private const val PANEL = 0xFA141920.toInt()

    private class DockOnAttach(private val original: android.view.Window.Callback, private val dialog: Dialog) :
        android.view.Window.Callback by original {
        override fun onAttachedToWindow() {
            original.onAttachedToWindow()
            runCatching { if (isPanel(dialog)) dock(dialog) else TvFocus.attachWindow(dialog.window?.decorView) }
        }
    }
}

/** AlertDialog.Builder whose dialogs open as a TV side panel (menus and forms) on TV. */
class TvAlertBuilder(context: Context) : androidx.appcompat.app.AlertDialog.Builder(context) {
    override fun create(): androidx.appcompat.app.AlertDialog = super.create().also { TvPanels.watch(it) }
}
