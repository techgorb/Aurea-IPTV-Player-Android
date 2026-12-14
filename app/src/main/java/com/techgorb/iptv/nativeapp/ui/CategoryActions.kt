package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.techgorb.iptv.nativeapp.data.Kind

/**
 * Long-press on a category (Movies, Series, Live TV): hide it, or lock it behind the
 * parental PIN. Hidden categories disappear everywhere (lists, search, Home, TMDB
 * suggestions) and come back from Settings › Security & privacy › Hidden content.
 * Locked categories stay in the list with a 🔒 and their titles stay out of search,
 * Home and suggestions until the PIN is entered (unlocked for 15 minutes).
 */
object CategoryActions {
    const val LOCK = "Locked · "

    fun label(activity: Activity, sourceId: Long, kind: Kind, categoryId: String, name: String): String =
        if (ParentalControls.locked(activity, sourceId, kind, categoryId)) LOCK + name else name

    /** Opens the category, asking for the PIN first when it's locked. */
    fun open(activity: Activity, sourceId: Long, kind: Kind, categoryId: String, onOpen: () -> Unit) =
        ParentalControls.requireUnlock(activity, sourceId, kind, categoryId, onOpen)

    fun show(activity: Activity, sourceId: Long, kind: Kind, categoryId: String, name: String, onChanged: () -> Unit) {
        if (categoryId.isBlank() || categoryId == "*" || categoryId.startsWith("__")) return
        val locked = ParentalControls.locked(activity, sourceId, kind, categoryId)
        val top = com.techgorb.iptv.nativeapp.data.ChannelCustomizations.isTop(activity, sourceId, categoryId)
        val choices = listOfNotNull(
            "Hide this category",
            if (locked) "Remove parental lock" else "Lock with parental PIN",
            if (kind == Kind.LIVE) (if (top) "Remove from the top of the list" else "Move to the top of the list") else null
        )
        AlertDialog.Builder(activity)
            .setTitle(name)
            .setItems(choices.toTypedArray()) { _, which ->
                when (which) {
                    0 -> confirmHide(activity, sourceId, kind, categoryId, name, onChanged)
                    1 -> if (locked) {
                        ParentalControls.askPin(activity, "Remove lock from $name") {
                            ParentalControls.setLocked(activity, sourceId, kind, categoryId, false)
                            Toast.makeText(activity, "$name unlocked", Toast.LENGTH_SHORT).show()
                            onChanged()
                        }
                    } else lock(activity, sourceId, kind, categoryId, name, onChanged)
                    2 -> {
                        com.techgorb.iptv.nativeapp.data.ChannelCustomizations.setTop(activity, sourceId, categoryId, !top)
                        onChanged()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmHide(activity: Activity, sourceId: Long, kind: Kind, categoryId: String, name: String, onChanged: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("Hide $name?")
            .setMessage("Its titles won't appear in lists, search, Home or suggestions. " +
                "You can show it again in Settings › Security & privacy › Hidden content.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Hide") { _, _ ->
                HiddenContentStore.hideCategory(activity, sourceId, kind, categoryId, name)
                Toast.makeText(activity, "$name hidden", Toast.LENGTH_SHORT).show()
                onChanged()
            }
            .show()
    }

    private fun lock(activity: Activity, sourceId: Long, kind: Kind, categoryId: String, name: String, onChanged: () -> Unit) {
        val apply = {
            ParentalControls.setLocked(activity, sourceId, kind, categoryId, true)
            Toast.makeText(activity, "$name locked. The PIN is needed to open it.", Toast.LENGTH_LONG).show()
            onChanged()
        }
        if (ParentalControls.configured(activity)) apply()
        else ParentalControls.askNewPin(activity, "Set a parental PIN") { apply() }
    }
}
