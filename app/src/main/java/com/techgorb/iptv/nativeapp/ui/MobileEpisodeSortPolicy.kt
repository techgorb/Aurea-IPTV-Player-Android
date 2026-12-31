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
        // Season first, then episode: "All episodes" listed every season's E10 together
        // (S04E10, S05E10, S06E10…). A row without a season counts as season 0.
        fun season(it: MediaEntry) = SeasonEpisodeOrder.episodeSeasonNumber(it.name, it.subtitle, it.stalkerMeta, it.categoryId)
            .takeIf { s -> s != Int.MAX_VALUE } ?: 0
        fun episode(it: MediaEntry) = SeasonEpisodeOrder.episodeNumber(it.name, it.subtitle, it.stalkerMeta, it.id)
        val comparator = if (newestFirst) {
            compareByDescending<MediaEntry> { season(it) }.thenByDescending { episode(it) }
                .thenBy { it.name.lowercase() }.thenBy { it.uid }
        } else {
            compareBy<MediaEntry> { season(it) }.thenBy { episode(it) }
                .thenBy { it.name.lowercase() }.thenBy { it.uid }
        }
        return numbered.sortedWith(comparator) + unnumbered.sortedWith(compareBy<MediaEntry> { it.name.lowercase() }.thenBy { it.uid })
    }
}
