package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import org.json.JSONArray
import org.json.JSONObject

/** A title or a category that isn't shown. The same fields as Android's HiddenContentStore, for a backup that moves between them. */
data class HiddenEntry(val sourceId: Long, val kind: Kind, val id: String, val title: String, val isCategory: Boolean, val hiddenAt: Long = System.currentTimeMillis()) {
    fun same(other: HiddenEntry) = sourceId == other.sourceId && kind == other.kind && id == other.id && isCategory == other.isCategory
}

class HiddenContent(private val store: KeyValueStore) {
    @Volatile var list: List<HiddenEntry> = runCatching {
        val saved = JSONArray(store.getString(KEY, "[]"))
        (0 until saved.length()).map(saved::getJSONObject).map { HiddenEntry(it.getLong("sourceId"), Kind.valueOf(it.getString("kind")), it.getString("id"), it.optString("title"), it.optBoolean("isCategory"), it.optLong("hiddenAt")) }
    }.getOrDefault(emptyList()); private set

    fun hide(entry: HiddenEntry) { if (entry.id.isNotBlank()) save(list.filterNot(entry::same) + entry) }
    fun show(entry: HiddenEntry) = save(list.filterNot(entry::same))
    fun showEverything() = save(emptyList())
    fun removeSource(id: Long) = save(list.filterNot { it.sourceId == id })

    @Synchronized private fun save(entries: List<HiddenEntry>) {
        if (entries == list) return
        list = entries
        store.put(KEY, JSONArray().apply { entries.forEach { put(JSONObject().put("sourceId", it.sourceId).put("kind", it.kind.name).put("id", it.id).put("title", it.title).put("isCategory", it.isCategory).put("hiddenAt", it.hiddenAt)) } }.toString())
    }
    private companion object { const val KEY = "hidden.entries" }
}

/** Whether a title may be shown. [members]: titles whose main category is another one, but that are in a hidden one too. */
class Visible(hidden: List<HiddenEntry>, private val members: Set<String> = emptySet()) : (MediaEntry) -> Boolean {
    private val titles = hidden.filterNot { it.isCategory }.mapTo(HashSet()) { Library.favouriteKey(it.sourceId, it.kind, it.id) }
    private val categories = hidden.filter { it.isCategory }.mapTo(HashSet()) { Library.favouriteKey(it.sourceId, it.kind, it.id) }
    val everything = titles.isEmpty() && categories.isEmpty()

    fun category(sourceId: Long, kind: Kind, id: String) = categories.isEmpty() || Library.favouriteKey(sourceId, kind, id) !in categories
    override fun invoke(item: MediaEntry): Boolean {
        if (everything) return true
        val key = Library.favouriteKey(item.sourceId, item.kind, item.uid)
        return key !in titles && key !in members && category(item.sourceId, item.kind, item.categoryId)
    }
    fun of(list: List<MediaEntry>) = if (everything) list else list.filter(this)
}
