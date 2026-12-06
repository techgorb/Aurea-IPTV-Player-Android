package com.techgorb.iptv.nativeapp.provider

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import java.io.IOException
import kotlinx.coroutines.CancellationException

/**
 * Single source-aware entry point for online media URL resolution.
 *
 * M3U playlist URLs are authoritative and retain their signed query strings and
 * header suffixes. Xtream API rows resolve provider media-server details before
 * playback, while Stalker obtains a fresh portal link through its shared session.
 */
object SourceMediaResolver {
    suspend fun resolve(
        context: Context,
        source: Source,
        item: MediaEntry,
        forceProviderRefresh: Boolean = false
    ): String {
        val started = System.currentTimeMillis()
        return try {
            resolveInner(context, source, item, forceProviderRefresh).also { url ->
                com.techgorb.iptv.nativeapp.data.AppLog.record(context, "LINK", "MEDIA_LINK_READY",
                    "source=${source.type.name} kind=${item.kind.name} title=\"${item.name.take(60)}\" retry=$forceProviderRefresh " +
                        "server=$url tookMs=${System.currentTimeMillis() - started}")
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            com.techgorb.iptv.nativeapp.data.AppLog.recordError(context, "LINK", "MEDIA_LINK_FAILED", error,
                "source=${source.type.name} kind=${item.kind.name} title=\"${item.name.take(60)}\"")
            throw error
        }
    }

    private suspend fun resolveInner(
        context: Context,
        source: Source,
        item: MediaEntry,
        forceProviderRefresh: Boolean
    ): String {
        return when (source.type) {
            SourceType.M3U -> {
                // Never reconstruct a working M3U URL from an optional companion
                // API. Only API-backed catalogue rows with no URL need that route.
                if (item.url.isNotBlank()) item.url
                else XtreamM3uApiCapability.resolvePlaybackUrl(context, source, item)
                    ?: throw IOException("The M3U entry has no playable media URL")
            }
            SourceType.XTREAM -> XtreamProvider(source).resolvePlaybackUrl(item, forceProviderRefresh)
            SourceType.STALKER -> {
                if (forceProviderRefresh) StalkerProvider.forget(source.id)
                val provider = StalkerProvider.shared(source)
                if (item.kind == Kind.LIVE) provider.playUrl(item) else provider.vodPlayUrl(item)
            }
        }
    }
}
