package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.CatalogDatabase

/** Shared long-press actions for Home and catalogue lists. */
object ContentActions {
    fun show(context: Context, item: MediaEntry, includeRecentRemoval: Boolean = false, onChanged: () -> Unit) {
        val actions = mutableListOf("Hide this title")
        val favouriteLabel = if (runCatching { CatalogDatabase(context).favorite(item) }.getOrDefault(false))
            "Remove from favourites" else "Add to favourites"
        actions.add(0, favouriteLabel)
        if (item.kind != com.techgorb.iptv.nativeapp.data.Kind.LIVE && item.parentId.isBlank())
            actions.add(1, if (WatchLater.contains(context, item)) "Remove from Watch later" else "Add to Watch later")
        if (item.categoryId.isNotBlank()) actions += "Hide category · ${item.categoryName.ifBlank { "Current category" }}"
        // Movies and series: watched/unwatched (teaches recommendations; a watched series is
        // followed for new seasons). Episodes in Recently played keep the simple mark.
        val title = item.kind != Kind.LIVE && item.parentId.isBlank()
        if (title) actions += if (WatchedTitles.isWatched(context, item)) "Mark as not watched" else "Mark as watched"
        if (includeRecentRemoval) { if (!title) actions += "Mark as watched"; actions += "Remove from Recently Played" }
        val custom = com.techgorb.iptv.nativeapp.data.ChannelCustomizations
        if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.LIVE) {
            actions += "Rename channel"
            val number = custom.number(context, item)
            actions += if (number == null) "Set channel number" else "Change channel number ($number)"
        }
        AlertDialog.Builder(context)
            .setTitle(item.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "Add to favourites", "Remove from favourites" -> {
                        val saved = runCatching { CatalogDatabase(context).toggleFavorite(item) }.getOrDefault(false)
                        Toast.makeText(context, if (saved) "Added to favourites" else "Removed from favourites", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    "Add to Watch later", "Remove from Watch later" -> {
                        val added = WatchLater.toggle(context, item)
                        Toast.makeText(context, if (added) "Added to Watch later" else "Removed from Watch later", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    "Hide this title" -> {
                        HiddenContentStore.hideMedia(context, item)
                        Toast.makeText(context, "Hidden from your library", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    "Mark as watched" -> {
                        if (title) WatchedTitles.set(context, item, true)
                        else {
                            WatchedMarks.set(context, item.sourceId, item.uid, true)
                            WatchHistory.remove(context, item.sourceId, item.kind.name, item.uid)
                        }
                        Toast.makeText(context, if (item.kind == Kind.SERIES && title)
                            "Marked as watched · new seasons will show on Home" else "Marked as watched", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    "Mark as not watched" -> {
                        WatchedTitles.set(context, item, false)
                        Toast.makeText(context, "Marked as not watched", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    "Rename channel" -> ChannelEdit.rename(context, item, onChanged)
                    "Set channel number" -> ChannelEdit.number(context, item, onChanged)
                    "Remove from Recently Played" -> {
                        WatchHistory.removeTitle(context, item.sourceId, item.kind.name, item.uid)
                        if (item.id != item.uid) WatchHistory.removeTitle(context, item.sourceId, item.kind.name, item.id)
                        Toast.makeText(context, "Removed from Recently Played", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    else -> if (actions[which].startsWith("Change channel number")) ChannelEdit.number(context, item, onChanged) else {
                        HiddenContentStore.hideCategory(context, item.sourceId, item.kind, item.categoryId, item.categoryName)
                        Toast.makeText(context, "Category hidden for this source", Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun clearRecentHistory(context: Context, onChanged: () -> Unit) {
        AlertDialog.Builder(context)
            .setTitle("Clear Recently Played?")
            .setMessage("This removes playback history and resume positions. It does not delete downloads, favourites or provider content.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear all") { _, _ ->
                WatchHistory.clear(context)
                onChanged()
            }
            .show()
    }
}
