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

    fun isHidden(context: Context, item: MediaEntry): Boolean = !visibleFilter(context)(item)

    /** [categoryName], when known, also hides adult categories in a Kids profile. */
    fun isCategoryHidden(context: Context, sourceId: Long, kind: Kind, categoryId: String, categoryName: String = ""): Boolean {
        if (categoryId.isBlank()) return false
        if (categoryName.isNotBlank() && com.techgorb.iptv.nativeapp.data.ProfileStore.hiddenForKids(context, categoryName, "")) return true
        return entries(context).any { it.isCategory && it.sourceId == sourceId && it.kind == kind.name && it.id == categoryId }
    }

    fun visible(context: Context, items: List<MediaEntry>): List<MediaEntry> {
        val keep = visibleFilter(context)
        return items.filter(keep)
    }

    /**
     * Reads the hidden list once and answers "may this title be shown?". A title in
     * several categories is hidden when any of them is hidden (it used to check only the
     * main one, so a title could slip through from a second, hidden genre).
     */
    fun visibleFilter(context: Context): (MediaEntry) -> Boolean {
        val rows = entries(context)
        // Parental-locked categories: their titles stay out of lists, search, Home and
        // suggestions until the PIN is entered.
        val parental = ParentalControls.configured(context)
        // Kids profile: adult categories and titles never show, PIN or not.
        val kids = com.techgorb.iptv.nativeapp.data.ProfileStore.isKids(context)
        val kidsOk: (MediaEntry) -> Boolean = if (!kids) { _ -> true } else { item ->
            !com.techgorb.iptv.nativeapp.data.ProfileStore.hiddenForKids(context, item.categoryName, item.name, item.stalkerMeta)
        }
        if (rows.isEmpty()) {
            if (!parental && !kids) return { true }
            return { item: MediaEntry -> kidsOk(item) && !(parental && ParentalControls.lockedNow(context, item)) }
        }
        val hiddenMediaKeys = rows.asSequence().filterNot { it.isCategory }
            .map { "${it.sourceId}:${it.kind}:${it.id}" }.toHashSet()
        val hiddenCategoryKeys = rows.asSequence().filter { it.isCategory }
            .map { "${it.sourceId}:${it.kind}:${it.id}" }.toHashSet()
        return { item ->
            val prefix = "${item.sourceId}:${item.kind.name}:"
            "$prefix${item.uid}" !in hiddenMediaKeys &&
                (listOf(item.categoryId) + item.extraCategoryIds).none { it.isNotBlank() && "$prefix$it" in hiddenCategoryKeys } &&
                !(parental && ParentalControls.lockedNow(context, item)) && kidsOk(item)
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
