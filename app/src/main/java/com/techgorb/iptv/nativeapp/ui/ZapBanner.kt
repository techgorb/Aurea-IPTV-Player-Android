package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * TV channel banner: after a channel change, the channel's number, name and Now / Next show
 * along the bottom for a few seconds (the player's controls stay hidden, so Up / Down keep
 * changing channel).
 */
class ZapBanner(private val activity: Activity) {
    private var box: LinearLayout? = null
    private lateinit var title: TextView
    private lateinit var info: TextView
    private val hide = Runnable { box?.visibility = View.GONE }

    fun show(name: String, number: Int?, details: String) {
        val view = box ?: build()
        title.text = if (number != null && number > 0) "$number   $name" else name
        info.text = details
        info.visibility = if (details.isBlank()) View.GONE else View.VISIBLE
        view.visibility = View.VISIBLE
        view.bringToFront()
        view.removeCallbacks(hide)
        view.postDelayed(hide, 4_000L)
    }

    /** Updates the programme line if the banner is still showing this channel. */
    fun update(name: String, details: String) {
        val view = box ?: return
        if (view.visibility != View.VISIBLE || !title.text.endsWith(name)) return
        info.text = details
        info.visibility = if (details.isBlank()) View.GONE else View.VISIBLE
    }

    fun dismiss() { box?.removeCallbacks(hide); box?.visibility = View.GONE }

    private fun build(): LinearLayout {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(14))
            // A small card in the bottom-left corner: the picture stays visible.
            background = GradientDrawable().apply {
                setColor(0xD90B0D10.toInt()); cornerRadius = dp(14).toFloat()
                setStroke(dp(1), 0x33FFFFFF)
            }
            isClickable = false; isFocusable = false
        }
        title = TextView(activity).apply {
            setTextColor(Color.WHITE); textSize = 19f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        info = TextView(activity).apply {
            setTextColor(0xFFC9D6E0.toInt()); textSize = 13.5f
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }
        layout.addView(title)
        layout.addView(info)
        activity.findViewById<FrameLayout>(android.R.id.content)
            ?.addView(layout, FrameLayout.LayoutParams(
                (activity.resources.displayMetrics.widthPixels * 0.45f).toInt(), -2, Gravity.BOTTOM or Gravity.START
            ).apply { leftMargin = dp(40); bottomMargin = dp(32) })
        box = layout
        return layout
    }
}
