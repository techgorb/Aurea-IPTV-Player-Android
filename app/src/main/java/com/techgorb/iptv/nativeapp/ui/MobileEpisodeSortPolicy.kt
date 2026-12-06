package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.data.MediaEntry

/** Global, deterministic episode ordering. Apply only after all provider pages have been indexed. */
object MobileEpisodeSortPolicy {
    fun sort(entries: List<MediaEntry>, newestFirst: Boolean): List<MediaEntry> {
        val unique = LinkedHashMap<String, MediaEntry>()
        entries.forEach { entry -> if (entry.uid.isNotBlank()) unique.putIfAbsent(entry.uid, entry) }
        val numbered = ArrayList<MediaEntry>()
        val unnumbered = ArrayList<MediaEntry>()
        unique.values.forEach { entry ->
            if (SeasonEpisodeOrder.episodeNumber(entry.name, entry.subtitle, entry.stalkerMeta, entry.id) == Int.MAX_VALUE)
                unnumbered.add(entry) else numbered.add(entry)
        }
        val comparator = if (newestFirst) {
            compareByDescending<MediaEntry> { SeasonEpisodeOrder.episodeNumber(it.name, it.subtitle, it.stalkerMeta, it.id) }
                .thenBy { it.name.lowercase() }.thenBy { it.uid }
        } else {
            compareBy<MediaEntry> { SeasonEpisodeOrder.episodeNumber(it.name, it.subtitle, it.stalkerMeta, it.id) }
                .thenBy { it.name.lowercase() }.thenBy { it.uid }
        }
        return numbered.sortedWith(comparator) + unnumbered.sortedWith(compareBy<MediaEntry> { it.name.lowercase() }.thenBy { it.uid })
    }
}
