package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Watch later": a personal queue of movies and series, separate from favourites
 * (favourites = things you love; watch later = things you mean to watch).
 * Per profile. A movie leaves the list by itself once you've finished it.
 */
object WatchLater {
    private const val MAX = 300
    private fun prefs(c: Context) = c.getSharedPreferences(
        "aurea_watch_later_" + com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(c), Context.MODE_PRIVATE)

    private data class Ref(val sourceId: Long, val kind: String, val uid: String, val addedAt: Long)

    @Synchronized private fun refs(c: Context): MutableList<Ref> = runCatching {
        val arr = JSONArray(prefs(c).getString("items", "[]"))
        (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Ref(it.getLong("s"), it.getString("k"), it.getString("u"), it.optLong("t")) } }.toMutableList()
    }.getOrDefault(mutableListOf())

    @Synchronized private fun save(c: Context, list: List<Ref>) {
        val arr = JSONArray()
        list.takeLast(MAX).forEach { arr.put(JSONObject().put("s", it.sourceId).put("k", it.kind).put("u", it.uid).put("t", it.addedAt)) }
        prefs(c).edit().putString("items", arr.toString()).apply()
    }

    fun contains(c: Context, item: MediaEntry) = refs(c).any { it.sourceId == item.sourceId && it.uid == item.uid }

    /** Adds or removes; returns true when the title is now on the list. */
    fun toggle(c: Context, item: MediaEntry): Boolean {
        val list = refs(c)
        val existing = list.indexOfFirst { it.sourceId == item.sourceId && it.uid == item.uid }
        return if (existing >= 0) { list.removeAt(existing); save(c, list); false }
        else { list.add(Ref(item.sourceId, item.kind.name, item.uid, System.currentTimeMillis())); save(c, list); true }
    }

    fun remove(c: Context, sourceId: Long, uid: String) {
        val list = refs(c); if (list.removeAll { it.sourceId == sourceId && it.uid == uid }) save(c, list)
    }

    /** Newest additions first; titles from disabled sources are skipped, finished movies removed. */
    fun entries(c: Context, db: CatalogDatabase, enabledSourceIds: Collection<Long>): List<MediaEntry> {
        val list = refs(c)
        val watched = WatchedMarks.all(c)
        val finished = list.filter { it.kind == Kind.MOVIE.name && "${it.sourceId}:${it.uid}" in watched }
        if (finished.isNotEmpty()) { list.removeAll(finished); save(c, list) }
        return list.asReversed().filter { it.sourceId in enabledSourceIds }.mapNotNull { r ->
            val kind = runCatching { Kind.valueOf(r.kind) }.getOrNull() ?: return@mapNotNull null
            db.mediaById(r.sourceId, kind, r.uid)
        }
    }

    fun clearSource(c: Context, sourceId: Long) {
        val list = refs(c); if (list.removeAll { it.sourceId == sourceId }) save(c, list)
    }
}
