package com.techgorb.iptv.nativeapp.ui

import android.net.Uri
import androidx.media3.common.MediaMetadata
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source

/** Title, source and artwork for the playback notification, lock screen and Bluetooth controls. */
object PlaybackMediaMetadata {
    fun forEntry(source: Source, item: MediaEntry): MediaMetadata = MediaMetadata.Builder()
        .setTitle(item.name)
        .setArtist(source.name)
        .setAlbumTitle(item.categoryName.ifBlank { if (item.kind == com.techgorb.iptv.nativeapp.data.Kind.LIVE) "Live TV" else "Aurea IPTV Player" })
        .setDisplayTitle(item.name)
        .setSubtitle(item.subtitle)
        .setIsBrowsable(false)
        .setIsPlayable(true)
        .apply {
            item.artwork.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
                ?.let { setArtworkUri(Uri.parse(it)) }
        }
        .build()
}
