package com.techgorb.iptv.nativeapp.ui

import android.net.Uri
import androidx.media3.common.MediaMetadata
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source

/** Metadata shared by the player, system media controls, Bluetooth and Android Auto. */
object CarMediaMetadata {
    fun forEntry(source: Source, item: MediaEntry, browsable: Boolean = false, playable: Boolean = true): MediaMetadata = MediaMetadata.Builder()
        .setTitle(item.name)
        .setArtist(source.name)
        .setAlbumTitle(item.categoryName.ifBlank { if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.LIVE) "Live TV" else "Aurea IPTV Player" })
        .setDisplayTitle(item.name)
        .setSubtitle(item.subtitle)
        .setIsBrowsable(browsable)
        .setIsPlayable(playable)
        .apply {
            item.artwork.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
                ?.let { setArtworkUri(Uri.parse(it)) }
        }
        .build()
}
