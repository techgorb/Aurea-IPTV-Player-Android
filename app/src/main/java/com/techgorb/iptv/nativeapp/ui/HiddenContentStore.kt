package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import org.json.JSONArray
import org.json.JSONObject

/** Device-local hide rules. Media identity includes its provider so duplicate titles stay independent. */
object HiddenContentStore {
    data class Entry(
        val sourceId: Long,
        val kind: String,
        val id: String,
        val title: String,
        val categoryId: String = "",
        val categoryName: String = "",
        val isCategory: Boolean = false,
        val hiddenAt: Long = 0L
    )

    private const val PREFS = "native_tv_hidden_content"
    private const val KEY = "entries"

    @Synchronized
    fun entries(context: Context): List<Entry> = runCatching {
        val json = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until json.length()).map { index ->
            val row = json.getJSONObject(index)
            Entry(
                sourceId = row.getLong("sourceId"),
                kind = row.getString("kind"),
                id = row.getString("id"),
                title = row.optString("title", "Hidden content"),
                categoryId = row.optString("categoryId", ""),
                categoryName = row.optString("categoryName", ""),
                isCategory = row.optBoolean("isCategory", false),
                hiddenAt = row.optLong("hiddenAt", 0L)
            )
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun hideMedia(context: Context, item: MediaEntry) {
        if (item.uid.isBlank()) return
        update(context) { current ->
            current.filterNot { !it.isCategory && it.sourceId == item.sourceId && it.kind == item.kind.name && it.id == item.uid } +
                Entry(item.sourceId, item.kind.name, item.uid, item.name, item.categoryId, item.categoryName, false, System.currentTimeMillis())
        }
    }

    @Synchronized
    fun hideCategory(context: Context, sourceId: Long, kind: Kind, categoryId: String, categoryName: String) {
        if (categoryId.isBlank()) return
        update(context) { current ->
            current.filterNot { it.isCategory && it.sourceId == sourceId && it.kind == kind.name && it.id == categoryId } +
                Entry(sourceId, kind.name, categoryId, categoryName, categoryId, categoryName, true, System.currentTimeMillis())
        }
    }

    fun isHidden(context: Context, item: MediaEntry): Boolean = entries(context).any { hidden ->
        hidden.sourceId == item.sourceId && hidden.kind == item.kind.name &&
            ((!hidden.isCategory && hidden.id == item.uid) ||
                (hidden.isCategory && item.categoryId.isNotBlank() && hidden.id == item.categoryId))
    }

    fun isCategoryHidden(context: Context, sourceId: Long, kind: Kind, categoryId: String): Boolean {
        if (categoryId.isBlank()) return false
        return entries(context).any { it.isCategory && it.sourceId == sourceId && it.kind == kind.name && it.id == categoryId }
    }

    fun visible(context: Context, items: List<MediaEntry>): List<MediaEntry> {
        val rows = entries(context)
        val hiddenMediaKeys = rows.asSequence().filterNot { it.isCategory }
            .map { "${it.sourceId}:${it.kind}:${it.id}" }.toHashSet()
        val hiddenCategoryKeys = rows.asSequence().filter { it.isCategory }
            .map { "${it.sourceId}:${it.kind}:${it.id}" }.toHashSet()
        return items.filterNot { item ->
            "${item.sourceId}:${item.kind.name}:${item.uid}" in hiddenMediaKeys ||
                (item.categoryId.isNotBlank() && "${item.sourceId}:${item.kind.name}:${item.categoryId}" in hiddenCategoryKeys)
        }
    }

    @Synchronized
    fun unhide(context: Context, entry: Entry) {
        update(context) { it.filterNot { existing ->
            existing.sourceId == entry.sourceId && existing.kind == entry.kind && existing.id == entry.id && existing.isCategory == entry.isCategory
        } }
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun update(context: Context, transform: (List<Entry>) -> List<Entry>) {
        val rows = transform(entries(context)).distinctBy { "${it.sourceId}:${it.kind}:${it.isCategory}:${it.id}" }
        val json = JSONArray()
        rows.forEach { row ->
            json.put(JSONObject()
                .put("sourceId", row.sourceId)
                .put("kind", row.kind)
                .put("id", row.id)
                .put("title", row.title)
                .put("categoryId", row.categoryId)
                .put("categoryName", row.categoryName)
                .put("isCategory", row.isCategory)
                .put("hiddenAt", row.hiddenAt))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json.toString()).apply()
    }
}
