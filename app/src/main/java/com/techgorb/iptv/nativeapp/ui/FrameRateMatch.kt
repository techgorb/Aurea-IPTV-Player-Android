package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.os.Build
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * TV only: switch the screen's refresh rate to suit the video (24p films on a 24 Hz or
 * 120 Hz mode, 25/50 fps on 50 Hz), so frames are shown evenly instead of juddering.
 * Only modes of the current resolution are used; the system restores the normal mode
 * when the player closes.
 */
object FrameRateMatch {
    /** Returns a short note of what was done (for the app log), or null when nothing changed. */
    fun apply(activity: Activity, fps: Float): String? {
        if (fps < 10f || fps > 121f || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        @Suppress("DEPRECATION")
        val display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) activity.display else activity.windowManager.defaultDisplay) ?: return null
        val current = display.mode
        fun error(rate: Float): Float {
            val multiple = (rate / fps).roundToInt()
            return if (multiple < 1) 1f else abs(rate - multiple * fps) / rate
        }
        if (error(current.refreshRate) < 0.002f) return "already ${"%.2f".format(current.refreshRate)}Hz"
        val best = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .filter { error(it.refreshRate) < 0.002f }
            .minByOrNull { it.refreshRate } ?: return "no ${"%.3f".format(fps)}fps mode"
        val attrs = activity.window.attributes
        attrs.preferredDisplayModeId = best.modeId
        activity.window.attributes = attrs
        return "${"%.2f".format(current.refreshRate)}Hz -> ${"%.2f".format(best.refreshRate)}Hz"
    }
}
