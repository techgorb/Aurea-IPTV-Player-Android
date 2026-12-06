package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.techgorb.iptv.nativeapp.data.ProfileStore

/**
 * Which profile is active when the app starts:
 *  - only the Main profile: nothing to choose, the app just opens;
 *  - "Ask who's watching": a picker, once per app start;
 *  - "Always open …": that profile, silently;
 *  - otherwise the last used profile stays (the old behaviour).
 * Leaving a Kids profile this way still needs the parental PIN.
 */
object ProfileStartup {
    @Volatile private var handledThisProcess = false

    /** [onReady] runs once the profile is settled (at once when there is nothing to choose). */
    fun onAppStart(activity: Activity, onChanged: () -> Unit, onReady: () -> Unit = {}) {
        if (handledThisProcess) { onReady(); return }
        handledThisProcess = true
        val profiles = ProfileStore.list(activity)
        if (profiles.size <= 1) { onReady(); return }
        when (ProfileStore.startMode(activity)) {
            ProfileStore.START_FIXED -> {
                val target = profiles.firstOrNull { it.id == ProfileStore.startProfileId(activity) }
                if (target == null) onReady() else switchTo(activity, target, onChanged, onReady)
            }
            ProfileStore.START_ASK -> ask(activity, profiles, onChanged, onReady)
            else -> onReady()
        }
    }

    private fun ask(activity: Activity, profiles: List<ProfileStore.Profile>, onChanged: () -> Unit, onReady: () -> Unit) {
        val active = ProfileStore.activeId(activity)
        val labels = profiles.map { (if (it.id == active) "✓  " else "     ") + it.name + if (it.kids) "  · Kids" else "" }
        AlertDialog.Builder(activity)
            .setTitle("Who's watching?")
            .setItems(labels.toTypedArray()) { _, which -> switchTo(activity, profiles[which], onChanged, onReady) }
            .setCancelable(false)
            .show()
    }

    private fun switchTo(activity: Activity, target: ProfileStore.Profile, onChanged: () -> Unit, onReady: () -> Unit) {
        if (target.id == ProfileStore.activeId(activity)) { onReady(); return }
        val apply = {
            ProfileStore.setActive(activity, target.id)
            Toast.makeText(activity, "Watching as ${target.name}", Toast.LENGTH_SHORT).show()
            onChanged()
            onReady()
        }
        // A child restarting the app must not land in an adult profile without the PIN.
        // Cancelling the PIN keeps the Kids profile.
        if (ProfileStore.isKids(activity) && !target.kids && ParentalControls.configured(activity))
            ParentalControls.askPin(activity, "Leave Kids profile") { apply() }
        else apply()
    }

    /** Settings › Profiles › "When the app starts". */
    fun chooseStartMode(activity: Activity, onDone: () -> Unit) {
        val profiles = ProfileStore.list(activity)
        val options = listOf("Ask who's watching", "Open the last used profile") + profiles.map { "Always open ${it.name}" }
        val current = when (ProfileStore.startMode(activity)) {
            ProfileStore.START_ASK -> 0
            ProfileStore.START_FIXED -> 2 + profiles.indexOfFirst { it.id == ProfileStore.startProfileId(activity) }.coerceAtLeast(0)
            else -> 1
        }
        AlertDialog.Builder(activity)
            .setTitle("When the app starts")
            .setSingleChoiceItems(options.toTypedArray(), current) { dialog, which ->
                val apply = {
                    when (which) {
                        0 -> ProfileStore.setStartMode(activity, ProfileStore.START_ASK)
                        1 -> ProfileStore.setStartMode(activity, ProfileStore.START_LAST)
                        else -> ProfileStore.setStartMode(activity, ProfileStore.START_FIXED, profiles[which - 2].id)
                    }
                    onDone()
                }
                dialog.dismiss()
                // Changing what opens at start is a parental decision when a Kids profile is in use.
                if (ProfileStore.isKids(activity) && ParentalControls.configured(activity))
                    ParentalControls.askPin(activity, "Change start profile") { apply() }
                else apply()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
