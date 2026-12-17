package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.techgorb.iptv.nativeapp.data.AutoStart

/** Settings › Start with the TV (TVs and boxes only), TiviMate style. */
object AutoStartSettings {
    fun summary(activity: Activity): String {
        val parts = buildList {
            if (AutoStart.onBoot(activity)) add("when the TV turns on")
            if (AutoStart.onWake(activity)) add("when it wakes up")
        }
        return if (parts.isEmpty()) "Off" else "Opens " + parts.joinToString(" and ") + " · " + AutoStart.openOnLabel(activity)
    }

    fun show(activity: Activity, onChanged: () -> Unit = {}) {
        fun onOff(v: Boolean) = if (v) "On" else "Off"
        val items = arrayOf(
            "Open when the TV turns on: ${onOff(AutoStart.onBoot(activity))}",
            "Open when the TV wakes up: ${onOff(AutoStart.onWake(activity))}",
            "Open on: ${AutoStart.openOnLabel(activity)}"
        )
        AlertDialog.Builder(activity)
            .setTitle("Start with the TV")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggle(activity, !AutoStart.onBoot(activity), { AutoStart.setOnBoot(activity, it) }) { show(activity, onChanged); onChanged() }
                    1 -> toggle(activity, !AutoStart.onWake(activity), { AutoStart.setOnWake(activity, it) }) { show(activity, onChanged); onChanged() }
                    2 -> chooseOpenOn(activity) { show(activity, onChanged); onChanged() }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun toggle(activity: Activity, turnOn: Boolean, set: (Boolean) -> Unit, done: () -> Unit) {
        if (!turnOn) { set(false); done(); return }
        if (AutoStart.canOpenFromBackground(activity)) { set(true); done(); return }
        val settings = AutoStart.permissionIntent(activity)
        if (settings == null) {
            AlertDialog.Builder(activity)
                .setTitle("This TV doesn't allow it")
                .setMessage("Android needs \"Display over other apps\" for an app to open itself, and this TV doesn't offer that setting. " +
                    "The switch stays off so it doesn't look on while doing nothing.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("One permission needed")
            .setMessage("To open by itself, Aurea needs \"Display over other apps\". On the next screen, find Aurea IPTV Player and turn it on, then come back.")
            .setPositiveButton("Open settings") { _, _ ->
                set(true) // takes effect once allowed; checked again at each start
                runCatching { activity.startActivity(settings) }
                    .onFailure { Toast.makeText(activity, "Couldn't open that settings screen on this TV", Toast.LENGTH_LONG).show() }
                done()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun chooseOpenOn(activity: Activity, done: () -> Unit) {
        val values = listOf(AutoStart.OPEN_LIVE_FULL, AutoStart.OPEN_LIVE, AutoStart.OPEN_HOME)
        val labels = arrayOf("Last channel, full screen", "Live TV, last channel", "Home")
        AlertDialog.Builder(activity)
            .setTitle("Open on")
            .setSingleChoiceItems(labels, values.indexOf(AutoStart.openOn(activity)).coerceAtLeast(0)) { d, which ->
                AutoStart.setOpenOn(activity, values[which]); d.dismiss(); done()
            }
            .setNegativeButton("Cancel", null).show()
    }
}
