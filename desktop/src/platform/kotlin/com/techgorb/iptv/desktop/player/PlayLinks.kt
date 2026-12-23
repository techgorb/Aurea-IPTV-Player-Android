package com.techgorb.iptv.desktop.player

import com.techgorb.iptv.desktop.data.SavedMedia
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import com.techgorb.iptv.nativeapp.provider.LiveStreamPolicy
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import java.io.IOException

/** Where a title plays from, by the rules of Android's SourceMediaResolver. */
class PlayLinks(private val settings: KeyValueStore) {
    /** [saved] is a downloaded title, which needs no address. */
    data class Link(val url: String, val headers: Map<String, String>, val saved: SavedMedia? = null)

    /** The Xtream login behind a source, if there is one. */
    fun provider(source: Source): Source? = when (source.type) {
        SourceType.XTREAM -> source
        SourceType.M3U -> if (settings.getBoolean("source.${source.id}.linked_api")) XtreamM3uCompanion.asXtreamSource(source) else null
        SourceType.STALKER -> null
    }

    /** The addresses to try, best first. [refresh] asks the provider again instead of using what is known. */
    suspend fun find(source: Source, item: MediaEntry, refresh: Boolean = false): List<Link> {
        // Catch-up brings its own address.
        val again = item.uid.startsWith(CATCH_UP)
        // A playlist's own address is always right; only entries without one come from the linked account.
        val own = item.url.takeIf { (again || source.type == SourceType.M3U) && it.isNotBlank() }
        val url = own ?: if (source.type == SourceType.STALKER) portalLink(source, item, refresh)
            else XtreamProvider(provider(source) ?: throw IOException("No playable link for this title")).resolvePlaybackUrl(item, refresh)
        val type = if (source.type == SourceType.STALKER) source.type else if (own == null) SourceType.XTREAM else SourceType.M3U
        return LiveStreamPolicy.candidates(type, item, url).map { address ->
            val request = PlaylistUrls.parse(address)
            val agent = request.headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: CorePlatform.current.userAgent
            Link(request.url, request.headers.filterKeys { !it.equals("User-Agent", true) } + ("User-Agent" to agent))
        }
    }

    companion object { const val CATCH_UP = "catchup:" }

    /** A portal makes a new link for every start, often one that works only once. */
    private suspend fun portalLink(source: Source, item: MediaEntry, refresh: Boolean): String {
        if (refresh) StalkerProvider.forget(source.id)
        val portal = StalkerProvider.shared(source)
        val link = if (item.kind == Kind.LIVE) portal.playUrl(item) else portal.vodPlayUrl(item)
        if (!link.startsWith("http://", true) && !link.startsWith("https://", true)) throw IOException("The portal gave no playable link")
        return link
    }
}
