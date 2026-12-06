package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper

/** "Next episode in 10 s" prompt shown when an episode ends. Play now / Cancel. */
object NextEpisodeCountdown {
    fun show(activity: Activity, nextTitle: String, seconds: Int = 10, onPlay: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (android.os.Build.VERSION.SDK_INT >= 24 && activity.isInPictureInPictureMode) { onPlay(); return }
        var left = seconds
        var done = false
        val handler = Handler(Looper.getMainLooper())
        fun body() = "$nextTitle\n\nStarting in $left s"
        val dialog = androidx.appcompat.app.AlertDialog.Builder(activity)
            .setTitle("Next episode")
            .setMessage(body())
            .setPositiveButton("Play now", null)
            .setNegativeButton("Cancel", null)
            .create()
        lateinit var tick: Runnable
        fun go() { if (done) return; done = true; handler.removeCallbacks(tick); runCatching { dialog.dismiss() }; onPlay() }
        tick = Runnable {
            if (done) return@Runnable
            left -= 1
            if (left <= 0) go() else { runCatching { dialog.setMessage(body()) }; handler.postDelayed(tick, 1000L) }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener { go() }
            dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setOnClickListener {
                done = true; handler.removeCallbacks(tick); dialog.dismiss()
            }
        }
        dialog.setOnCancelListener { done = true; handler.removeCallbacks(tick) }
        dialog.show()
        handler.postDelayed(tick, 1000L)
    }
}
