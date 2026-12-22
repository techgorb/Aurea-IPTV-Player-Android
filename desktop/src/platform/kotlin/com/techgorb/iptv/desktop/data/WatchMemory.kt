package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import org.json.JSONArray
import org.json.JSONObject

/** One played title. The same fields as Android's WatchHistory, so a backup can move between them later. */
data class Watched(
    val sourceId: Long, val id: String, val kind: Kind, val title: String, val position: Long, val duration: Long, val watchedAt: Long,
    val categoryId: String = "", val parentId: String = "",
)

/** A title kept for later. */
data class Later(val sourceId: Long, val kind: Kind, val id: String, val addedAt: Long)

/** The sound and subtitles chosen for a show or a film. */
data class TrackChoice(val audio: String = "", val subtitle: String = "", val subtitlesOff: Boolean = false)

/** Where you stopped, what you finished and which language you chose. Never holds an address or a login. */
class WatchMemory(private val store: KeyValueStore) {
    private var history: List<Watched> = read()
    private var finished: LinkedHashSet<String> = store.getString("watched").split('\n').filterTo(LinkedHashSet()) { it.isNotBlank() }

    @Synchronized fun history(): List<Watched> = history

    @Synchronized fun save(item: MediaEntry, position: Long, duration: Long, now: Long = System.currentTimeMillis()) {
        if (item.uid.isBlank() || item.kind != Kind.LIVE && position < 5_000) return
        if (item.kind != Kind.LIVE && duration > 60_000 && (position >= duration * 9 / 10 || duration - position < 120_000)) setWatched(item, true)
        history = (listOf(Watched(item.sourceId, item.uid, item.kind, item.name, position, duration, now, item.categoryId, item.parentId)) +
            history.filterNot { it.sourceId == item.sourceId && it.kind == item.kind && it.id == item.uid }).take(MAX_HISTORY)
        write()
    }

    /** Where to go on, or 0: from the start (never played, or as good as finished). */
    @Synchronized fun resume(item: MediaEntry): Long =
        entry(item)?.takeIf { it.kind != Kind.LIVE && (it.duration <= 0 || it.position < it.duration * 95 / 100) }?.position ?: 0

    @Synchronized fun entry(item: MediaEntry): Watched? = history.firstOrNull { it.sourceId == item.sourceId && it.kind == item.kind && it.id == item.uid }

    /** The episode of a show that was played last. */
    @Synchronized fun lastEpisode(sourceId: Long, parent: String): Watched? =
        history.firstOrNull { it.sourceId == sourceId && it.kind == Kind.SERIES && it.parentId == parent }

    @Synchronized fun isWatched(item: MediaEntry) = "${item.sourceId}:${item.uid}" in finished

    @Synchronized fun setWatched(item: MediaEntry, on: Boolean) {
        val key = "${item.sourceId}:${item.uid}"
        if (on == key in finished) return
        if (on) finished += key else finished -= key
        while (finished.size > MAX_WATCHED) finished.remove(finished.first())
        store.put("watched", finished.joinToString("\n"))
    }

    @Synchronized fun setWatched(items: List<MediaEntry>, on: Boolean) {
        val keys = items.map { "${it.sourceId}:${it.uid}" }
        if (on) finished += keys else finished -= keys.toSet()
        while (finished.size > MAX_WATCHED) finished.remove(finished.first())
        store.put("watched", finished.joinToString("\n"))
        // Finished: nothing to go on with.
        if (on) forget { entry -> items.any { it.kind == Kind.MOVIE && it.sourceId == entry.sourceId && it.kind == entry.kind && it.uid == entry.id } }
    }

    /** One row for each title: a series counts once, with the episode that was played last. */
    @Synchronized fun latestTitles(): List<Watched> = history.sortedByDescending { it.watchedAt }.distinctBy { Triple(it.sourceId, it.kind, it.parentId.ifBlank { it.id }) }
    /** Takes a title out of the history; for a series all its episodes. */
    fun removeTitle(sourceId: Long, kind: Kind, id: String) = forget { it.sourceId == sourceId && it.kind == kind && (it.id == id || it.parentId == id) }
    fun clearHistory() = forget { true }
    @Synchronized private fun forget(which: (Watched) -> Boolean) { val left = history.filterNot(which); if (left.size != history.size) { history = left; write() } }

    // ---- Watch later ----

    /** Titles to watch one day, the newest first. */
    @Synchronized fun later(): List<Later> = runCatching {
        val saved = JSONArray(store.getString("later", "[]"))
        (0 until saved.length()).map(saved::getJSONObject).map { Later(it.getLong("s"), Kind.valueOf(it.getString("k")), it.getString("u"), it.optLong("t")) }
    }.getOrDefault(emptyList())
    @Synchronized fun setLater(item: MediaEntry, on: Boolean) {
        val rest = later().filterNot { it.sourceId == item.sourceId && it.kind == item.kind && it.id == item.uid }
        keepLater(if (on) listOf(Later(item.sourceId, item.kind, item.uid, System.currentTimeMillis())) + rest else rest)
    }
    /** A film leaves the list by itself once it was watched. */
    @Synchronized fun tidyLater(): List<Later> {
        val all = later(); val left = all.filterNot { it.kind == Kind.MOVIE && "${it.sourceId}:${it.id}" in finished }
        if (left.size != all.size) keepLater(left)
        return left
    }
    private fun keepLater(list: List<Later>) = store.put("later", JSONArray().apply { list.take(300).forEach { put(JSONObject().put("s", it.sourceId).put("k", it.kind.name).put("u", it.id).put("t", it.addedAt)) } }.toString())

    fun tracks(item: MediaEntry): TrackChoice? = store.getString(trackKey(item)).takeIf { it.isNotBlank() }?.let {
        runCatching { JSONObject(it).run { TrackChoice(optString("audio"), optString("subtitle"), optBoolean("off")) } }.getOrNull()
    }
    fun setTracks(item: MediaEntry, choice: TrackChoice) =
        store.put(trackKey(item), JSONObject().put("audio", choice.audio).put("subtitle", choice.subtitle).put("off", choice.subtitlesOff).toString())
    /** Every episode of a show opens with the same choice. */
    private fun trackKey(item: MediaEntry) = "tracks.${item.sourceId}.${item.kind}.${item.parentId.ifBlank { item.uid }}"

    @Synchronized fun removeSource(sourceId: Long) {
        history = history.filterNot { it.sourceId == sourceId }
        write()
        keepLater(later().filterNot { it.sourceId == sourceId })
        finished.removeIf { it.startsWith("$sourceId:") }
        store.put("watched", finished.joinToString("\n"))
    }

    private fun write() = store.put("entries", JSONArray().apply {
        history.forEach { put(JSONObject().put("sourceId", it.sourceId).put("id", it.id).put("kind", it.kind.name).put("title", it.title)
            .put("position", it.position).put("duration", it.duration).put("watchedAt", it.watchedAt).put("categoryId", it.categoryId).put("parentId", it.parentId)) }
    }.toString())

    private fun read(): List<Watched> = runCatching {
        val saved = JSONArray(store.getString("entries", "[]"))
        (0 until saved.length()).map(saved::getJSONObject).map { o ->
            Watched(o.getLong("sourceId"), o.getString("id"), Kind.valueOf(o.getString("kind")), o.getString("title"), o.getLong("position"),
                o.getLong("duration"), o.getLong("watchedAt"), o.optString("categoryId"), o.optString("parentId"))
        }
    }.getOrDefault(emptyList())

    private companion object { const val MAX_HISTORY = 200; const val MAX_WATCHED = 6000 }
}
