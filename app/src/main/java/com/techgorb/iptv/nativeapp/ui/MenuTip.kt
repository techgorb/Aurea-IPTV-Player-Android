package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/**
 * TV, first start only: a small note under the top menu saying how to reach it, faded out
 * after a few seconds. Shown once per install.
 */
object MenuTip {
    private const val PREFS = "aurea_tv_tips"
    private const val KEY = "menu_tip_shown"

    fun maybeShow(activity: Activity, room: FrameLayout, bar: View) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY, false)) return
        prefs.edit().putBoolean(KEY, true).apply()
        fun dp(v: Int) = MobileUi.dp(activity, v)
        val tip = TextView(activity).apply {
            text = "Press Back anytime for the menu"
            textSize = 13f
            setTextColor(MobileUi.PRIMARY_INK)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply { setColor(MobileUi.ACCENT); cornerRadius = dp(999).toFloat() }
            isFocusable = false; isClickable = false
            alpha = 0f
        }
        room.addView(tip, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        bar.post {
            tip.translationY = (bar.height + dp(4)).toFloat()   // the menu sits at the top of the room
            tip.animate().alpha(1f).setDuration(250).start()
            tip.postDelayed({
                tip.animate().alpha(0f).setDuration(400).withEndAction { room.removeView(tip) }.start()
            }, 6000)
        }
    }
}
