package com.techgorb.iptv.nativeapp.ui

import android.content.Context

/**
 * Remembers which episodes/movies were finished (≥ 90 %), separately from the
 * short resume history, so long series keep their ✓ marks. Stores only
 * "sourceId:itemUid" keys — no titles, URLs or credentials.
 */
object WatchedMarks {
    private const val STORE = "aurea_watched_marks"
    private const val MAX = 6000

    private fun prefs(context: Context) = context.getSharedPreferences(
        STORE + "_" + com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context), Context.MODE_PRIVATE)

    private fun key(sourceId: Long, uid: String) = "$sourceId:$uid"

    @Synchronized fun all(context: Context): Set<String> =
        prefs(context).getString("keys", "").orEmpty().split('\n').filter { it.isNotBlank() }.toSet()

    fun isWatched(context: Context, sourceId: Long, uid: String) = key(sourceId, uid) in all(context)

    @Synchronized fun set(context: Context, sourceId: Long, uid: String, watched: Boolean) {
        if (uid.isBlank()) return
        val k = key(sourceId, uid)
        val list = prefs(context).getString("keys", "").orEmpty().split('\n').filter { it.isNotBlank() && it != k }.toMutableList()
        if (watched) list.add(k)
        prefs(context).edit().putString("keys", list.takeLast(MAX).joinToString("\n")).apply()
    }

    /** Many at once (a whole series) in one write. */
    @Synchronized fun setAll(context: Context, sourceId: Long, uids: Collection<String>, watched: Boolean) {
        val keys = uids.filter { it.isNotBlank() }.map { key(sourceId, it) }.toSet()
        if (keys.isEmpty()) return
        val list = prefs(context).getString("keys", "").orEmpty().split('\n').filter { it.isNotBlank() && it !in keys }.toMutableList()
        if (watched) list.addAll(keys)
        prefs(context).edit().putString("keys", list.takeLast(MAX).joinToString("\n")).apply()
    }

    /** Called from history saves: ≥ 90 % (or < 2 min left) counts as watched. */
    fun noteProgress(context: Context, sourceId: Long, uid: String, position: Long, duration: Long) {
        if (duration <= 60_000L || position <= 0L) return
        if (position >= duration * 9 / 10 || duration - position < 120_000L) set(context, sourceId, uid, true)
    }

    fun clear(context: Context) { prefs(context).edit().clear().apply() }
}
