package com.techgorb.iptv.desktop.player

import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import java.io.IOException

/** Where a title plays from: Android's SourceMediaResolver rules for M3U and Xtream. */
class PlayLinks(private val settings: KeyValueStore) {
    data class Link(val url: String, val headers: Map<String, String>)

    /** The Xtream login behind a source, if there is one. */
    fun provider(source: Source): Source? = when (source.type) {
        SourceType.XTREAM -> source
        SourceType.M3U -> if (settings.getBoolean("source.${source.id}.linked_api")) XtreamM3uCompanion.asXtreamSource(source) else null
        SourceType.STALKER -> null
    }

    /** The addresses to try, best first. [refresh] asks the provider again instead of using what is known. */
    suspend fun find(source: Source, item: MediaEntry, refresh: Boolean = false): List<Link> {
        // A playlist's own address is always right; only entries without one come from the linked account.
        val own = item.url.takeIf { source.type == SourceType.M3U && it.isNotBlank() }
        val url = own ?: XtreamProvider(provider(source) ?: throw IOException("No playable link for this title")).resolvePlaybackUrl(item, refresh)
        val type = if (own == null) SourceType.XTREAM else SourceType.M3U
        return LiveStreamPolicy.candidates(type, item, url).map { address ->
            val request = PlaylistUrls.parse(address)
            val agent = request.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: CorePlatform.current.userAgent
            Link(request.url, request.headers.filterKeys { !it.equals("User-Agent", true) } + ("User-Agent" to agent))
        }
    }
}
