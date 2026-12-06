package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.util.Base64

/**
 * Live-screen visibility filters. These preferences are intentionally independent
 * from SourceSelection's enabled_source_* settings: hiding a provider or category
 * in the Live browser must never disable its source, credentials, refreshes or
 * availability to other parts of the app.
 */
object LiveBrowsePreferences {
    private const val PREFS = "native_tv_live_browse"
    private const val SOURCES = "visible_source_ids"
    private const val HIDDEN_SOURCES = "hidden_source_ids"
    private const val CATEGORY_PREFIX = "selected_categories_"

    /** Missing value means all currently-enabled sources; a stored empty set means none. */
    /**
     * Sources are visible unless the user switched them off. (Older builds stored
     * the *visible* list, so a newly added source - e.g. a re-added Stalker portal -
     * was silently hidden from Live TV. That list is dropped once.)
     */
    fun visibleSourceIds(context: Context, enabledSourceIds: Set<Long>): Set<Long> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(SOURCES)) prefs.edit().remove(SOURCES).apply()
        val hidden = prefs.getString(HIDDEN_SOURCES, "").orEmpty()
            .split(',').mapNotNull { it.toLongOrNull() }.toSet()
        return enabledSourceIds.filterNot { it in hidden }.toSet()
    }

    fun setVisibleSourceIds(context: Context, enabledSourceIds: Set<Long>, visibleIds: Set<Long>) {
        val hidden = enabledSourceIds.filter { it > 0L && it !in visibleIds }.toSortedSet()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(HIDDEN_SOURCES, hidden.joinToString(",")).apply()
    }

    /** null means all categories for the provider; an empty set means no categories. */
    fun selectedCategoryIds(context: Context, sourceId: Long): Set<String>? {
        if (sourceId <= 0L) return emptySet()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "$CATEGORY_PREFIX$sourceId"
        if (!prefs.contains(key)) return null
        return prefs.getString(key, "").orEmpty().split(',').mapNotNull { encoded ->
            if (encoded.isBlank()) null else runCatching {
                String(Base64.decode(encoded, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 2048 }
        }.toSet()
    }

    fun setSelectedCategoryIds(context: Context, sourceId: Long, selectedIds: Set<String>) {
        if (sourceId <= 0L || selectedIds.size > 10_000 || selectedIds.any { it.isBlank() || it.length > 2048 }) return
        val encoded = selectedIds.sorted().map { id ->
            Base64.encodeToString(id.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        }.joinToString(",")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("$CATEGORY_PREFIX$sourceId", encoded).apply()
    }

    /** Removes the per-provider category restriction, restoring all categories. */
    fun showAllCategories(context: Context, sourceId: Long) {
        if (sourceId <= 0L) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("$CATEGORY_PREFIX$sourceId").apply()
    }

    fun showAllCategories(context: Context, sourceIds: Collection<Long>) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        sourceIds.filter { it > 0L }.forEach { editor.remove("$CATEGORY_PREFIX$it") }
        editor.apply()
    }
}
