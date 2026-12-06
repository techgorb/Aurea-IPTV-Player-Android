package com.techgorb.iptv.nativeapp.provider

import android.content.Context
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType

/**
 * Persists the result of a successful Xtream API catalogue scan for a saved
 * get.php M3U source. A password-bearing playlist alone is not sufficient to
 * switch playback: the provider must authenticate and its catalogue scan must
 * commit successfully. Source edits/removal clear the capability.
 */
object XtreamM3uApiCapability {
    private const val PREFS = "native_tv_xtream_m3u_capabilities"
    private fun key(sourceId: Long) = "api_enabled_$sourceId"

    fun setApiEnabled(context: Context, source: Source, enabled: Boolean) {
        if (source.type != SourceType.M3U || source.id <= 0L) return
        val valid = enabled && XtreamM3uCompanion.asXtreamSource(source) != null
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(key(source.id), valid).apply()
    }

    fun clearCapability(context: Context, sourceId: Long) {
        if (sourceId <= 0L) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(key(sourceId)).apply()
    }

    fun isApiEnabled(context: Context, source: Source): Boolean = when (source.type) {
        SourceType.XTREAM -> true
        SourceType.M3U -> source.id > 0L && XtreamM3uCompanion.asXtreamSource(source) != null &&
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(key(source.id), false)
        SourceType.STALKER -> false
    }

    fun providerSource(context: Context, source: Source): Source? = when (source.type) {
        SourceType.XTREAM -> source
        SourceType.M3U -> if (isApiEnabled(context, source)) XtreamM3uCompanion.asXtreamSource(source) else null
        SourceType.STALKER -> null
    }

    fun effectiveType(context: Context, source: Source, item: MediaEntry? = null): SourceType {
        // A verified get.php companion enables an API catalogue, not a blanket
        // rewrite of real M3U entries. Keep direct playlist items on M3U policies.
        if (source.type == SourceType.M3U && item?.url?.isNotBlank() == true) return SourceType.M3U
        return if (providerSource(context, source) != null) SourceType.XTREAM else source.type
    }

    /**
     * M3U entries already contain the provider's authoritative media URL. Never
     * replace that URL with a guessed Xtream /movie or /series route merely
     * because the get.php account also exposes an API. Signed CDN URLs, unusual
     * path layouts and per-entry headers are lost when rebuilt from stream IDs.
     * Xtream API playback is used only for companion-catalogue rows whose URL is
     * intentionally blank and is resolved on demand.
     */
    fun playbackUrl(context: Context, source: Source, item: MediaEntry): String? {
        if (item.url.isNotBlank()) return item.url
        return providerSource(context, source)?.let { XtreamProvider(it).playbackUrl(item) }
    }

    /** Full best-effort VOD/live resolution for a verified companion row. */
    suspend fun resolvePlaybackUrl(context: Context, source: Source, item: MediaEntry): String? {
        if (item.url.isNotBlank()) return item.url
        return providerSource(context, source)?.let { XtreamProvider(it).resolvePlaybackUrl(item) }
    }

    suspend fun refreshMediaExtension(context: Context, source: Source, item: MediaEntry): MediaEntry? =
        providerSource(context, source)?.let { XtreamProvider(it).refreshMediaExtension(item) }

    suspend fun episodes(context: Context, source: Source, item: MediaEntry): List<MediaEntry>? =
        providerSource(context, source)?.let { XtreamProvider(it).episodes(item) }
}
