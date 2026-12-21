package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher

/**
 * Opens the system file picker. Many Android TV devices ship without one; launching it there
 * throws instead of opening, so say so rather than crash or do nothing.
 */
object Pickers {
    fun <I> launch(activity: Activity, launcher: ActivityResultLauncher<I>, input: I) {
        val ok = runCatching { launcher.launch(input) }.isSuccess
        if (!ok) Toast.makeText(activity,
            if (TvFocus.isTvContextPublic(activity)) "This TV has no file browser. Install a file manager app, or use a link instead."
            else "No app here can open files", Toast.LENGTH_LONG).show()
    }
}
