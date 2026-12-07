package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.FollowedSeries
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.ProfileStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Movies and series the viewer marked as watched (per profile). They count as watched
 * everywhere (✓, never recommended again) and they teach "Because you watched" /
 * "Top picks" what the viewer likes, just like playback history. A series marked as
 * watched is followed quietly, so a new season or episode shows on Home.
 * Stores ids only: no titles, URLs or credentials.
 */
object WatchedTitles {
    data class Entry(val sourceId: Long, val kind: Kind, val id: String, val uid: String, val markedAt: Long)

    private const val MAX = 2000

    private fun prefs(context: Context) = context.getSharedPreferences(
        "aurea_watched_titles_" + ProfileStore.historyStore(context), Context.MODE_PRIVATE)

    @Synchronized fun list(context: Context): List<Entry> = runCatching {
        val arr = JSONArray(prefs(context).getString("items", "[]"))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val kind = runCatching { Kind.valueOf(o.getString("k")) }.getOrNull() ?: return@mapNotNull null
            Entry(o.getLong("s"), kind, o.getString("i"), o.optString("u", o.getString("i")), o.optLong("t"))
        }
    }.getOrDefault(emptyList())

    @Synchronized private fun write(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.takeLast(MAX).forEach { arr.put(JSONObject().put("s", it.sourceId).put("k", it.kind.name).put("i", it.id).put("u", it.uid).put("t", it.markedAt)) }
        prefs(context).edit().putString("items", arr.toString()).apply()
    }

    fun isWatched(context: Context, item: MediaEntry): Boolean =
        list(context).any { it.sourceId == item.sourceId && it.uid == item.uid } ||
            WatchedMarks.isWatched(context, item.sourceId, item.uid)

    /**
     * Mark or unmark a movie or series. [episodeUids]: a series' episodes when the caller
     * already has them (they get their ✓). [episodeListComplete]: they are ALL the episodes,
     * so they can be the baseline for spotting new ones (otherwise the next check sets it).
     */
    fun set(context: Context, item: MediaEntry, watched: Boolean, episodeUids: Collection<String> = emptyList(),
            episodeListComplete: Boolean = false) {
        if (item.kind == Kind.LIVE || item.uid.isBlank()) return
        val rest = list(context).filterNot { it.sourceId == item.sourceId && it.uid == item.uid }
        write(context, if (watched) rest + Entry(item.sourceId, item.kind, item.id, item.uid, System.currentTimeMillis()) else rest)
        WatchedMarks.set(context, item.sourceId, item.uid, watched)
        WatchedMarks.setAll(context, item.sourceId, episodeUids, watched)
        if (item.kind == Kind.MOVIE && watched) {
            // Finished: no longer "Continue watching".
            WatchHistory.remove(context, item.sourceId, item.kind.name, item.uid)
            if (item.id != item.uid) WatchHistory.remove(context, item.sourceId, item.kind.name, item.id)
        }
        if (item.kind == Kind.SERIES) {
            if (watched) FollowedSeries.followWatched(context, item, if (episodeListComplete) episodeUids else emptyList())
            else FollowedSeries.unfollowWatched(context, item.sourceId, item.uid)
        }
        YouMayLike.invalidate()
    }

    fun clear(context: Context) { prefs(context).edit().clear().apply() }
}
