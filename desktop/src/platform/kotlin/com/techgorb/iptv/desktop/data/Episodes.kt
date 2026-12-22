package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.data.StalkerSeason
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.TreeMap
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import java.util.concurrent.atomic.AtomicLong

/** An episode and its place in the show; [season] or [number] is 0 when the provider doesn't say. */
data class Episode(val entry: MediaEntry, val season: Int, val number: Int)

/** A place in a long season that is still loading: [episode] is null until its [page] has arrived. */
data class EpisodeSlot(val page: Int, val number: Int, val episode: Episode?)

/**
 * A show's episodes in order. [complete] means the provider gave the whole list; only then may the
 * next episode be one that isn't simply the following number, as on Android.
 */
data class EpisodeList(val episodes: List<Episode>, val complete: Boolean, val slots: Map<Int, List<EpisodeSlot>> = emptyMap()) {
    val seasons: List<Int> = episodes.map { it.season }.distinct()

    /** A season's episodes as they are listed. Ones without a number stay last, as on Android. */
    fun of(season: Int?, newestFirst: Boolean): List<Episode> {
        val (numbered, others) = episodes.filter { it.season == season }.partition { it.number > 0 }
        return (if (newestFirst) numbered.sortedByDescending { it.number } else numbered) + others
    }

    fun next(uid: String): Episode? {
        val index = episodes.indexOfFirst { it.entry.uid == uid }
        val here = episodes.getOrNull(index)?.takeIf { it.number > 0 } ?: return null
        val next = episodes.drop(index + 1).firstOrNull { it.season > here.season || it.number > here.number } ?: return null
        return next.takeIf { complete || it.season == here.season && it.number == here.number + 1 }
    }

    fun previous(uid: String): Episode? {
        val index = episodes.indexOfFirst { it.entry.uid == uid }
        val here = episodes.getOrNull(index)?.takeIf { it.number > 0 } ?: return null
        return episodes.take(index).lastOrNull { it.season < here.season || it.number < here.number }
    }
}

/** Saved episodes at once, the provider's list right behind them. */
class Episodes(private val library: Library, private val links: PlayLinks) {
    suspend fun saved(source: Source, show: MediaEntry): EpisodeList = withContext(Dispatchers.IO) {
        // A portal's episodes are saved only when all of them were loaded.
        if (source.type == SourceType.STALKER) order(library.episodes(source.id, show.id), complete = true)
        else if (links.provider(source) == null) order(library.episodes(source.id, show.name, show.categoryId), complete = false)
        else order(library.episodes(source.id, show.id), complete = false)
    }

    /**
     * Asks the provider. Null when there is nothing to ask, or it gave no list: what is saved stays.
     * A portal sends a long show in many small pages; [onPart] gets what has
     * arrived so far, and the pages in [wanted] (see [EpisodeSlot.page]) are fetched first.
     */
    suspend fun refresh(source: Source, show: MediaEntry, wanted: () -> List<Int> = { emptyList() }, onPart: (EpisodeList) -> Unit = {}): EpisodeList? = withContext(Dispatchers.IO) {
        if (source.type == SourceType.STALKER) return@withContext fromPortal(source, show, wanted, onPart)
        val provider = links.provider(source) ?: return@withContext null
        val fetched = XtreamProvider(provider).episodes(show).distinctBy { it.uid }
        if (fetched.isEmpty()) return@withContext null
        library.putEpisodes(source.id, show.id, fetched)
        order(fetched, complete = true)
    }

    /** The list for the player: the provider's if it answers, otherwise the saved one. */
    suspend fun around(source: Source, episode: MediaEntry): EpisodeList = withContext(Dispatchers.IO) {
        if (source.type == SourceType.STALKER) {
            // The series page may be loading them right now: then this waits for it.
            fun saved() = order(library.episodes(source.id, episode.parentId), complete = true)
            val show = library.show(source.id, episode.parentId)
            return@withContext saved().takeIf { it.episodes.isNotEmpty() } ?: show?.let { fromPortal(source, it, { emptyList() }) {} } ?: saved()
        }
        val show = episode.copy(id = episode.parentId, uid = episode.parentId, name = episode.parentId, parentId = "")
        try { refresh(source, show) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null } ?: saved(source, show)
    }

    private val loads = ConcurrentHashMap<Pair<Long, String>, Mutex>()
    private suspend fun fromPortal(source: Source, show: MediaEntry, wanted: () -> List<Int>, onPart: (EpisodeList) -> Unit): EpisodeList? =
        loads.getOrPut(source.id to show.id) { Mutex() }.withLock { loadPortal(source, show, wanted, onPart) }

    private suspend fun loadPortal(source: Source, show: MediaEntry, wanted: () -> List<Int>, onPart: (EpisodeList) -> Unit): EpisodeList? = coroutineScope {
        val portal = StalkerProvider.shared(source)
        val seasons = portal.seasons(show)
        if (seasons.isEmpty()) throw IOException("The portal gave no seasons")
        val known = library.episodes(source.id, show.id)
        val parts = ConcurrentSkipListMap<Int, List<MediaEntry>>() // by season and page, so the order never depends on what arrives first
        suspend fun page(index: Int, number: Int, module: String = ""): StalkerProvider.EpisodePageBatch? {
            val batch = portal.episodePage(show, seasons[index], number, module) ?: return null
            parts[index * SEASON + number] = batch.entries.map { withSeason(it, seasons[index]) }
            return batch
        }
        val few = Semaphore(AT_ONCE)
        val first = seasons.indices.map { index -> async { few.withPermit { page(index, 1) } } }.awaitAll()
        // Opened before and nothing new: one page of each season is enough to see that.
        val savedIds = known.mapTo(HashSet()) { it.uid }
        if (known.isNotEmpty() && first.all { it != null } && first.sumOf { it!!.totalItems } == known.size && parts.values.all { list -> list.all { it.uid in savedIds } }) return@coroutineScope null

        fun size(index: Int) = first[index]?.pageSize?.coerceAtLeast(1) ?: 1
        val pages = seasons.indices.map { index -> ((first[index]?.totalItems ?: 0) + size(index) - 1) / size(index) }.map { it.coerceIn(1, SEASON - 1) }
        val shownAt = AtomicLong()
        fun show(always: Boolean = false) {
            val now = System.currentTimeMillis(); val last = shownAt.get()
            if (known.isEmpty() && (always || now - last > 250) && shownAt.compareAndSet(last, now)) onPart(partial(TreeMap(parts), first, pages))
        }
        show(always = true)
        val waiting = TreeSet<Int>()
        seasons.indices.forEach { index -> (2..pages[index]).forEach { waiting += index * SEASON + it } }
        val failures = IntArray(seasons.size)
        (first.indices).forEach { if (first[it] == null) failures[it] = 1 }
        List(AT_ONCE) { launch {
            while (true) {
                // What is on the screen first, then the rest in order.
                val key = synchronized(waiting) { (wanted().firstOrNull { it in waiting } ?: waiting.firstOrNull())?.also { waiting.remove(it) } } ?: break
                val index = key / SEASON
                val module = first[index]?.module.orEmpty()
                if (page(index, key % SEASON, module) == null && page(index, key % SEASON, module) == null) synchronized(waiting) {
                    // A count that is far too high, or a portal in trouble: stop asking.
                    if (++failures[index] >= 3) waiting.removeAll { it / SEASON == index }
                }
                show()
            }
        } }.joinAll()
        // The number of episodes a portal gives can be too low: go on while the pages are full and bring something new.
        for (index in seasons.indices) {
            var number = pages[index]
            while (number < SEASON - 1 && size(index) > 1 && (parts[index * SEASON + number]?.size ?: 0) >= size(index)) {
                val before = parts.values.flatten().mapTo(HashSet()) { it.uid }
                val next = page(index, ++number, first[index]!!.module) ?: break
                if (next.entries.all { it.uid in before }) break
                show()
            }
        }
        val all = parts.values.flatten().distinctBy { it.uid }
        if (all.isEmpty()) throw IOException("The portal gave no episodes")
        if (failures.any { it > 0 }) return@coroutineScope if (known.size >= all.size) null else order(all, complete = false)
        library.putEpisodes(source.id, show.id, all)
        order(all, complete = true)
    }

    /** What is there so far, with a place for every episode that is still to come. */
    private fun partial(parts: Map<Int, List<MediaEntry>>, first: List<StalkerProvider.EpisodePageBatch?>, pages: List<Int>): EpisodeList {
        val list = order(parts.values.flatten().distinctBy { it.uid }, complete = false)
        val byId = list.episodes.associateBy { it.entry.uid }
        val slots = first.indices.mapNotNull { index ->
            val start = parts[index * SEASON + 1]?.mapNotNull { byId[it.uid] }?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val size = first[index]!!.pageSize.coerceAtLeast(1)
            // Where the numbers simply count up (or down, newest first), the missing ones are known too.
            val step = if (start.size > 1 && start[1].number < start[0].number) -1 else 1
            val counts = start.withIndex().all { (i, e) -> e.number > 0 && e.number == start[0].number + i * step }
            val rows = (1..pages[index]).flatMap { page ->
                val key = index * SEASON + page
                parts[key]?.mapNotNull { byId[it.uid] }?.mapIndexed { i, e -> EpisodeSlot(key, e.number, e) }
                    ?: List(minOf(size, first[index]!!.totalItems - (page - 1) * size)) { i -> EpisodeSlot(key, if (counts) (start[0].number + ((page - 1) * size + i) * step).coerceAtLeast(0) else 0, null) }
            }
            start[0].season to if (step < 0) rows.reversed() else rows
        }
        return EpisodeList(list.episodes, false, slots.groupBy({ it.first }, { it.second }).mapValues { it.value.flatten() })
    }

    /** Portals name the season next to the episodes, not in them. */
    private fun withSeason(episode: MediaEntry, season: StalkerSeason): MediaEntry {
        if (season.id == "__flat") return episode
        val number = SeasonEpisodeOrder.seasonNumber(season.title, season.id, season.number)
        val meta = runCatching { JSONObject(episode.stalkerMeta) }.getOrDefault(JSONObject())
        return if (number == Int.MAX_VALUE || meta.has("season_number")) episode else episode.copy(stalkerMeta = meta.put("season_number", number).toString())
    }

    companion object {
        private const val SEASON = 10_000
        private const val AT_ONCE = 4
        fun order(entries: List<MediaEntry>, complete: Boolean): EpisodeList {
            val episodes = entries.map { e ->
                Episode(e, SeasonEpisodeOrder.episodeSeasonNumber(e.name, e.subtitle, e.stalkerMeta, e.categoryId).known(),
                    SeasonEpisodeOrder.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).known())
            }
            // Stable: episodes without a number keep the provider's order, after the numbered ones.
            return EpisodeList(episodes.sortedWith(compareBy({ it.season.orLast() }, { it.number.orLast() })), complete && episodes.all { it.number > 0 })
        }
        private fun Int.known() = if (this == Int.MAX_VALUE) 0 else this
        private fun Int.orLast() = if (this == 0) Int.MAX_VALUE else this
    }
}
