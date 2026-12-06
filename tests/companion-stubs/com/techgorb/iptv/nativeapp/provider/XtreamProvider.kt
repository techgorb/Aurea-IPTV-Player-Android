package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source

class XtreamProvider(private val source: Source) {
    fun playbackUrl(item: MediaEntry): String = "${source.server}/movie/${source.username}/${source.password}/${item.id}.${item.extension}"
    suspend fun resolvePlaybackUrl(item: MediaEntry): String = playbackUrl(item)
    suspend fun refreshMediaExtension(item: MediaEntry): MediaEntry? = item
    @Suppress("UNUSED_PARAMETER")
    suspend fun episodes(item: MediaEntry): List<MediaEntry> = emptyList()
}
