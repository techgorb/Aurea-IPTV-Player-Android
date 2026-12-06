package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.util.Base64

/**
 * Background playback policy.
 *
 * The original per-kind switches remain defaults for backward compatibility.
 * A category override, keyed by source + kind + category, takes precedence.
 * This means disabling one category never silently disables another category.
 */
object BackgroundPlaybackPreferences {
    private const val PREFS = "native_tv_background_playback"

    private fun preferences(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * On by default (Spotify-style: playback continues in the mini player while you
     * browse). Users can still switch it off per Live TV / Movies / Series.
     */
    fun enabled(context: Context, kind: Kind): Boolean {
        // Android TV: no background play. Leaving the player stops it, as on any TV app.
        if (AutoStart.isTv(context)) return false
        val prefs = preferences(context)
        val key = "enabled_${kind.name.lowercase()}"
        return if (prefs.contains(key)) prefs.getBoolean(key, true) else true
    }

    /** Effective policy for an exact provider category. */
    @Suppress("UNUSED_PARAMETER")
    fun enabled(context: Context, sourceId: Long, kind: Kind, categoryId: String?): Boolean =
        // Per-category switches were removed from Settings (0.10.90); only the
        // Live TV / Movies / Series switches apply, so old hidden overrides can't
        // silently change behaviour.
        enabled(context, kind)

    /** Android Auto puts the phone in car UI mode while projecting. */
    fun inCarMode(context: Context): Boolean = runCatching {
        context.getSystemService(android.app.UiModeManager::class.java)?.currentModeType ==
            android.content.res.Configuration.UI_MODE_TYPE_CAR
    }.getOrDefault(false)

    /** null means this category inherits the kind default. */
    fun categoryOverride(context: Context, sourceId: Long, kind: Kind, categoryId: String?): Boolean? {
        val category = categoryId?.trim().orEmpty()
        if (sourceId <= 0L || category.isBlank()) return null
        val prefs = preferences(context)
        val key = categoryKey(sourceId, kind, category)
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    fun setEnabled(context: Context, kind: Kind, enabled: Boolean) {
        preferences(context).edit().putBoolean("enabled_${kind.name.lowercase()}", enabled).apply()
    }

    /** Defaults are kept separately from category overrides and are portable in preference backups. */
    fun kindDefaults(context: Context): Map<String, Boolean> = Kind.values().associate { kind ->
        kind.name.lowercase() to enabled(context, kind)
    }

    fun replaceKindDefaults(context: Context, defaults: Map<String, Boolean>): Boolean {
        val expected = Kind.values().map { it.name.lowercase() }.toSet()
        if (defaults.keys != expected) return false
        val editor = preferences(context).edit()
        defaults.forEach { (kindName, value) -> editor.putBoolean("enabled_$kindName", value) }
        editor.apply()
        return true
    }


    fun setCategoryOverride(context: Context, sourceId: Long, kind: Kind, categoryId: String, enabled: Boolean) {
        if (sourceId <= 0L || categoryId.isBlank()) return
        preferences(context).edit().putBoolean(categoryKey(sourceId, kind, categoryId), enabled).apply()
    }

    fun clearCategoryOverride(context: Context, sourceId: Long, kind: Kind, categoryId: String) {
        if (sourceId <= 0L || categoryId.isBlank()) return
        preferences(context).edit().remove(categoryKey(sourceId, kind, categoryId)).apply()
    }


    /** All explicit category overrides for inclusion in the user's preferences backup. */
    fun categoryOverrides(context: Context): Map<String, Boolean> = preferences(context).all.entries
        .asSequence()
        .filter { it.key.startsWith("category_") && it.value is Boolean && validCategoryKey(it.key) }
        .associate { it.key to (it.value as Boolean) }

    /** Replace only validated category override keys; never mutate content defaults here. */
    fun replaceCategoryOverrides(context: Context, overrides: Map<String, Boolean>): Boolean {
        if (overrides.size > 20_000 || overrides.any { (key, _) -> !validCategoryKey(key) }) return false
        val editor = preferences(context).edit()
        preferences(context).all.keys.filter { it.startsWith("category_") }.forEach(editor::remove)
        overrides.forEach { (key, enabled) -> editor.putBoolean(key, enabled) }
        editor.apply()
        return true
    }

    private fun validCategoryKey(key: String): Boolean {
        val match = Regex("^category_([1-9][0-9]*)_(live|movie|series)_([A-Za-z0-9_-]+)$").matchEntire(key)
            ?: return false
        val sourceId = match.groupValues[1].toLongOrNull() ?: return false
        if (sourceId <= 0L) return false
        val categoryId = runCatching {
            String(Base64.decode(match.groupValues[3], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)
        }.getOrNull()
        return !categoryId.isNullOrBlank() && categoryId.length <= 2048
    }

    private fun categoryKey(sourceId: Long, kind: Kind, categoryId: String): String {
        val encoded = Base64.encodeToString(categoryId.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "category_${sourceId}_${kind.name.lowercase()}_$encoded"
    }
}
