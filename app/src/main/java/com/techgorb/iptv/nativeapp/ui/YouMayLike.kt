package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TmdbClient
import com.techgorb.iptv.nativeapp.data.TmdbSettings
import com.techgorb.iptv.nativeapp.data.CatalogDatabase

/**
 * Recommendations from what you watched (playback history plus titles you marked as
 * watched): TMDB "people who liked this also liked", kept only when your own sources
 * have them, and never something you've already watched.
 *  - "Because you watched X" for your two most recent titles
 *  - "Top picks for you" mixing recommendations from up to eight recent titles
 * Computed off the main thread and cached for 6 hours (per profile and source set).
 */
object YouMayLike {
    data class Rail(val title: String, val entries: List<MediaEntry>)

    private const val TTL_MS = 6 * 60 * 60 * 1000L
    @Volatile private var cached: List<Rail> = emptyList()
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedFor = ""

    private fun key(context: Context, sourceIds: List<Long>) =
        com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context) + "|" + sourceIds.sorted().joinToString(",")

    /**
     * Picks for these sources. Also served when they were built for MORE sources
     * (a source was switched off): rows just drop the switched-off source's titles,
     * and come back unchanged when it's switched on again.
     */
    fun cachedFor(context: Context, sourceIds: List<Long>): List<Rail>? {
        if (System.currentTimeMillis() - cachedAt >= TTL_MS) return null
        val profile = com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context)
        val savedProfile = cachedFor.substringBefore("|")
        val savedIds = cachedFor.substringAfter("|", "").split(",").mapNotNull { it.toLongOrNull() }.toSet()
        if (savedProfile != profile || !savedIds.containsAll(sourceIds)) return null
        val allowed = sourceIds.toSet()
        return cached.mapNotNull { r -> Rail(r.title, r.entries.filter { it.sourceId in allowed }).takeIf { it.entries.size >= 3 } }
    }

    /** Network + DB work: call from Dispatchers.IO. */
    suspend fun compute(context: Context, db: CatalogDatabase, sourceIds: List<Long>): List<Rail> {
        val cacheKey = key(context, sourceIds)
        if (!TmdbSettings.enabled(context) || TmdbSettings.apiKey(context).isBlank()) return emptyList()
        val history = WatchHistory.list(context)
            .filter { it.sourceId in sourceIds && (it.kind == Kind.MOVIE.name || it.kind == Kind.SERIES.name) }
            .sortedByDescending { it.watchedAt }
        val watched = WatchedMarks.all(context)
        val marked = WatchedTitles.list(context).filter { it.sourceId in sourceIds }
        val seen = history.map { "${it.sourceId}:${it.id}" }.toMutableSet().apply {
            addAll(watched); marked.forEach { add("${it.sourceId}:${it.uid}"); add("${it.sourceId}:${it.id}") }
        }
        // What you played and what you marked as watched, most recent first.
        data class Seed(val sourceId: Long, val kind: String, val id: String, val at: Long)
        val recent = (history.map { Seed(it.sourceId, it.kind, it.id, it.watchedAt) } +
            marked.map { Seed(it.sourceId, it.kind.name, it.id, it.markedAt) }).sortedByDescending { it.at }
        // Episodes are saved in history; their series is the thing to recommend from.
        val seeds = recent.asSequence().mapNotNull { h ->
            val kind = runCatching { Kind.valueOf(h.kind) }.getOrNull() ?: return@mapNotNull null
            val item = db.mediaById(h.sourceId, kind, h.id) ?: return@mapNotNull null
            val owner = if (kind == Kind.SERIES && item.parentId.isNotBlank())
                db.mediaById(item.sourceId, Kind.SERIES, item.parentId) ?: return@mapNotNull null else item
            seen += "${owner.sourceId}:${owner.uid}"
            val match = TmdbClient.cachedMatch(context, owner) ?: return@mapNotNull null
            Triple(owner, kind, match)
        }.distinctBy { it.third.tmdbId }.take(8).toList()
        if (seeds.isEmpty()) { store(cacheKey, emptyList()); return emptyList() }

        val used = HashSet<String>()
        val sources = db.sources().filter { it.id in sourceIds }
        val budget = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.Budget(60, label = "recommendations")
        suspend fun picksFor(seedKind: Kind, match: TmdbClient.Metadata, limit: Int): List<MediaEntry> {
            val recs = TmdbClient.extras(context, match.tmdbId, match.mediaType)?.recommendationItems.orEmpty()
            val out = ArrayList<MediaEntry>()
            for (rec in recs) {
                if (out.size >= limit) break
                val hit = com.techgorb.iptv.nativeapp.data.ProviderTitleLookup.find(context, db, sources,
                    if (rec.mediaType == "tv") Kind.SERIES else Kind.MOVIE, rec.title, rec.year, budget) ?: continue
                if ("${hit.sourceId}:${hit.uid}" in seen || out.any { it.uid == hit.uid }) continue
                out += hit
            }
            return out
        }

        val rails = ArrayList<Rail>()
        seeds.take(2).forEach { (owner, kind, match) ->
            val picks = HiddenContentStore.visible(context, picksFor(kind, match, 14))
            if (picks.size >= 3) {
                rails += Rail("Because you watched ${match.title.ifBlank { owner.name }}", picks)
                picks.forEach { used += it.uid }
            }
        }
        val mixed = LinkedHashMap<String, MediaEntry>()
        seeds.drop(rails.size.coerceAtMost(2)).forEach { (_, kind, match) ->
            picksFor(kind, match, 6).forEach { if (it.uid !in used && mixed.size < 16) mixed.putIfAbsent(it.uid, it) }
        }
        val top = HiddenContentStore.visible(context, mixed.values.toList())
        if (top.size >= 3) rails += Rail("Top picks for you", top)
        budget.report(context)
        store(cacheKey, rails)
        if (budget.skipped.isNotBlank()) cachedAt = System.currentTimeMillis() - TTL_MS + 30 * 60 * 1000L
        return rails
    }

    private fun store(key: String, rails: List<Rail>) { cached = rails; cachedAt = System.currentTimeMillis(); cachedFor = key }

    /** Forget cached picks (e.g. after the watch history changes a lot). */
    fun invalidate() { cachedAt = 0L }
}
