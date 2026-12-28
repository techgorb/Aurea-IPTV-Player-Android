package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * TV: Settings opens as a panel down the right of the screen, over the screen it was opened
 * from (which stays in view, dimmed), instead of filling the whole screen. Its pages open in
 * the same place. Back closes the panel.
 */
object TvSidePanel {
    const val WIDTH_DP = 460
    val SCREENS = setOf("MobileSourceManagerActivity", "MobileSettingsActivity")

    /** Call right after setContentView. [dim]: dim the screen behind (the first panel only). */
    fun wrap(activity: Activity, dim: Boolean) {
        if (!TvFocus.isTv(activity)) {
            // Phones: the panel theme is see-through; keep the page solid and full screen.
            activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(MobileUi.BG))
            return
        }
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val page = content.getChildAt(0) ?: return
        fun dp(v: Int) = MobileUi.dp(activity, v)
        content.removeView(page)
        val holder = FrameLayout(activity)
        holder.addView(View(activity).apply {
            setBackgroundColor(if (dim) 0x99000000.toInt() else 0x00000000)
            isClickable = true
            setOnClickListener { activity.finish() }
        }, FrameLayout.LayoutParams(-1, -1))
        val panel = FrameLayout(activity).apply {
            setBackgroundColor(MobileUi.BG)
            elevation = dp(16).toFloat()
        }
        // A soft edge on the left of the panel.
        holder.addView(View(activity).apply {
            background = GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, intArrayOf(0x66000000, 0x00000000))
        }, FrameLayout.LayoutParams(dp(24), -1, Gravity.END).apply { marginEnd = dp(WIDTH_DP) })
        panel.addView(page, FrameLayout.LayoutParams(-1, -1))
        holder.addView(panel, FrameLayout.LayoutParams(dp(WIDTH_DP), -1, Gravity.END))
        content.addView(holder, FrameLayout.LayoutParams(-1, -1))
        content.setBackgroundColor(0x00000000)
        (page as? LinearLayout)?.setBackgroundColor(MobileUi.BG)
    }
}
