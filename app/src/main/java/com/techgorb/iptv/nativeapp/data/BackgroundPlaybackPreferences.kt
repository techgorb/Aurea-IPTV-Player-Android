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

    fun setEnabled(context: Context, kind: Kind, enabled: Boolean) {
        preferences(context).edit().putBoolean("enabled_${kind.name.lowercase()}", enabled).apply()
    }

    private fun categoryKey(sourceId: Long, kind: Kind, categoryId: String): String {
        val encoded = Base64.encodeToString(categoryId.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "category_${sourceId}_${kind.name.lowercase()}_$encoded"
    }
}
