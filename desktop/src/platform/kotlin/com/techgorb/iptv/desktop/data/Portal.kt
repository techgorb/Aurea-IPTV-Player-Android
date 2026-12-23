package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.VodPageTracker
import com.techgorb.iptv.nativeapp.provider.ProviderFailurePolicy
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.StalkerVodRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stalker (MAG) portals. They hand out movies and series a few titles at a time, so only the channels
 * and the categories are loaded in advance; titles follow page by page when a category is looked at,
 * as on Android.
 */
class Portal(private val library: Library, private val log: AppLog) {
    private val trackers = ConcurrentHashMap<Triple<Long, Kind, String>, VodPageTracker>()
    private val locks = ConcurrentHashMap<Triple<Long, Kind, String>, Mutex>()

    /** Loads the channels, then the categories. [channelsReady] is called once Live TV can be used. Returns how many titles it knows of. */
    suspend fun load(session: String, source: Source, report: (String) -> Unit, channelsReady: () -> Unit): Int {
        StalkerProvider.forget(source.id)
        val portal = StalkerProvider.shared(source)
        report("Signing in…")
        try { portal.authenticate() } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            if (!ProviderFailurePolicy.isPermanent(error)) throw error
            report("The portal said no. Finding out why…")
            val why = PortalCheck.of(source)
            log.record("SOURCE", "PORTAL_REFUSED", why.details)
            throw PortalRefused(why.words, error)
        }
        report("Loading channels…")
        var problem: Exception? = null
        val channels = try {
            val categories = try { portal.liveCategories() } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
            portal.channels(categories).also { found ->
                if (found.isEmpty()) return@also
                found.chunked(1000).forEach { library.putScanMedia(session, it) }
                library.putLiveCategories(source.id, categories)
                library.commitScan(session, source.id, setOf(Kind.LIVE))
                channelsReady()
            }
        } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            log.recordError("SOURCE", "PORTAL_CHANNELS_FAILED", error)
            problem = error; emptyList()
        }
        report("Loading the movie and series categories…")
        val titles = loadCategories(source, portal, report)
        if (channels.isEmpty() && titles < 0) throw problem ?: IOException("The portal has no playable channels, movies or series")
        // As on Android: a portal with only movies and series is fine, and channels from before stay.
        return channels.size + titles.coerceAtLeast(0)
    }

    /** The categories of movies and series and how much is in them. -1 when the portal has neither. */
    private suspend fun loadCategories(source: Source, portal: StalkerProvider, report: (String) -> Unit): Int = coroutineScope {
        val groups = portal.catalogCategorySources()
        val asked = MODULES.map { module -> async(Dispatchers.IO) {
            module to try { total(portal, module, groups.firstOrNull { it.module == module }?.categories?.size ?: 0) }
                catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { Total(0) }
        } }.awaitAll().toMap()
        val totals = asked.mapValues { it.value.titles }
        val all = groups.flatMap { it.categories }.distinctBy { it.id }
        log.record("SOURCE", "PORTAL_CATEGORIES", MODULES.joinToString(" ") { m -> "$m=${groups.firstOrNull { it.module == m }?.categories?.size ?: 0}/${totals[m]}${asked[m]?.note.orEmpty()}" })
        if (all.isEmpty() && totals.values.all { it <= 0 }) return@coroutineScope -1
        trackers.keys.removeAll { it.first == source.id }
        library.clearPortalProgress(source.id)
        asked.values.maxOf { it.pageSize }.let { size -> for (kind in listOf(Kind.MOVIE, Kind.SERIES)) library.putPortalTotal(source.id, kind, PAGE_SIZE, size) }
        // With a series part of its own, everything else is movies. Without one, movies and series share their
        // categories, and only a look at each category's first page tells which is which.
        val apart = groups.any { it.module == "series" && it.categories.isNotEmpty() } || (totals["series"] ?: 0) > 0 && totals["series"] != totals["vod"]
        val sorted = if (apart) all.map { it to setOf(it.kind) } else sortCategories(source, portal, all, report)
        for (kind in listOf(Kind.MOVIE, Kind.SERIES))
            library.putPortalCategories(source.id, kind, sorted.filter { kind in it.second }.map { it.first.copy(kind = kind) })
        if (apart) {
            // Some portals answer for "movie" with the same list as for "vod".
            val (vod, movie) = (totals["vod"] ?: 0) to (totals["movie"] ?: 0)
            // Only a part with categories of its own holds other titles; the rest is the same list again.
            library.putPortalTotal(source.id, Kind.MOVIE, ALL, if (vod != movie && groups.any { it.module == "movie" } && groups.any { it.module == "vod" }) vod + movie else maxOf(vod, movie))
            library.putPortalTotal(source.id, Kind.SERIES, ALL, totals["series"] ?: 0)
        }
        totals.values.sum()
    }

    /** How many titles a part of the portal has. [pageSize] is set when the portal counts pages instead of titles. */
    private class Total(val titles: Int, val pageSize: Int = 0, val note: String = "")

    /**
     * Some portals give the number of pages instead of titles. Android sees it when the number is smaller than a page or
     * than the number of categories; larger ones look like titles. So this looks whether the list goes on where it should have ended.
     */
    private suspend fun total(portal: StalkerProvider, module: String, categories: Int): Total {
        val header = portal.catalogHeader(module)
        val (said, size, rows) = header
        if (said <= 0 || size <= 0) return Total(said)
        if (rows < size) return Total(maxOf(said, rows), if (rows > said) size else 0)
        val guess = if (said < size || said < categories) Total(said * size, size, "pages") else Total(said)
        return try {
            // The same list that the number belongs to.
            var list = ALL
            var first = portal.catalogSample(module, list, 1)
            if (first.totalReported != said) { list = "0"; first = portal.catalogSample(module, list, 1) }
            if (first.totalReported != said || first.entries.isEmpty()) return guess
            suspend fun page(number: Int) = portal.catalogSample(module, list, number)
            val end = (said + size - 1) / size
            // A portal that doesn't know a page may send its first or last one again.
            fun StalkerProvider.CatalogSample.isNew(vararg other: StalkerProvider.CatalogSample) = entries.isNotEmpty() && other.none { it.signature == signature }
            val beyond = page(end + 1)
            if (!beyond.isNew(first)) return Total(said)
            if (end > 1 && !beyond.isNew(page(end))) return Total(said)
            val last = page(said)
            if (last.isNew(first, beyond) || said == end + 1) Total((said - 1) * size + last.entries.size, size, "pages") else guess
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { guess }
    }

    /** The portal's number for a category, as titles. */
    private fun putTotal(source: Source, category: String, first: List<MediaEntry>, said: Int, more: Boolean) {
        // Movies and series can share a category: it counts for the one there is most of, as on Android.
        val kind = first.groupingBy { it.kind }.eachCount().maxByOrNull { it.value }?.key ?: return
        val size = library.portalTotal(source.id, kind, PAGE_SIZE)
        library.putPortalTotal(source.id, kind, category, if (!more) maxOf(first.size, if (size > 0) 0 else said) else if (size > 0) said * size else said)
    }

    private suspend fun sortCategories(source: Source, portal: StalkerProvider, all: List<Category>, report: (String) -> Unit): List<Pair<Category, Set<Kind>>> = coroutineScope {
        val names = all.associate { it.id to it.name }
        val few = Semaphore(3)
        val done = AtomicInteger()
        all.map { category -> async(Dispatchers.IO) { few.withPermit {
            val (module, id) = StalkerVodRoute.decode(category.id)
            val kinds = try {
                val sample = portal.catalogSample(module ?: "vod", id, 1, names)
                library.putPortalTitles(sample.entries)
                val found = sample.entries.map { it.kind }.toSet()
                found.forEach { library.putVodPageProgress(source.id, it, category.id, 1, !sample.hasMore) }
                putTotal(source, category.id, sample.entries, sample.totalReported, sample.hasMore)
                found.ifEmpty { setOf(category.kind) }
            } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { setOf(category.kind) }
            report("Looking through the categories… ${done.incrementAndGet()} of ${all.size}")
            category to kinds
        } } }.awaitAll()
    }

    /**
     * Gets the next titles of a category ([ALL] for all of them) from the portal and saves them.
     * Returns whether there can be more. Asks for a few pages when one brings nothing new.
     */
    suspend fun more(source: Source, kind: Kind, category: String): Boolean = withContext(Dispatchers.IO) {
        val key = Triple(source.id, kind, category)
        locks.getOrPut(key) { Mutex() }.withLock {
            val names = library.categoryNames(source.id)
            repeat(5) {
                val (last, finished) = library.pageProgress(source.id, kind, category)
                if (finished) return@withLock false
                val page = StalkerProvider.shared(source).vodPage(kind, category, last + 1, names)
                if (page.observed.isEmpty() && page.providerTotal > 0 && last == 0) throw IOException("The portal answered with an empty page")
                val fresh = library.putPortalTitles(page.observed)
                if (category != ALL && last == 0) putTotal(source, category, page.observed, page.providerTotal, page.hasMore)
                val done = page.observed.isEmpty() || trackers.getOrPut(key) { VodPageTracker() }.exhausted(last + 1, page.serverPageSignature, page.hasMore)
                library.putVodPageProgress(source.id, kind, category, last + 1, done)
                if (done) return@withLock false
                if (fresh.any { it == kind }) return@withLock true
            }
            true
        }
    }

    /** Asks the portal's own search, as on Android: titles that weren't looked at yet are found too, and saved. */
    suspend fun search(source: Source, kind: Kind, term: String): List<MediaEntry> = search(source, term).filter { it.kind == kind }

    /** Movies and series together. */
    suspend fun search(source: Source, term: String): List<MediaEntry> = withContext(Dispatchers.IO) {
        val portal = StalkerProvider.shared(source)
        val modules = if (library.portalCategories(source.id, Kind.SERIES).any { StalkerVodRoute.decode(it.first.id).first == "series" }) listOf("vod", "series") else listOf("vod")
        val found = coroutineScope { modules.map { module -> async {
            val rows = mutableListOf<MediaEntry>()
            var before = ""; var unmatched = 0
            for (page in 1..(if (term.length < 4) 6 else 250)) {
                val batch = try { portal.searchVodPage(module, term, page) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { if (module == "vod" && page == 1) throw error else break }
                if (batch.signature.isBlank() || batch.signature == before) break
                before = batch.signature
                rows += batch.entries
                // Some portals ignore the search and send their ordinary list: that must not become a full download.
                unmatched = if (batch.rawCount > 0 && batch.entries.isEmpty()) unmatched + 1 else 0
                if (unmatched >= 2 || !batch.hasMore) break
            }
            rows
        } }.awaitAll().flatten().distinctBy { it.kind to it.uid } }.let(library::withCategoryNames)
        library.putPortalTitles(found)
        log.record("SEARCH", "PROVIDER_SEARCH", "source=STALKER results=${found.size}")
        found
    }

    /**
     * Page 1 of every category, a few at a time behind everything else: gives each its number of titles, as on Android.
     * What is known already is skipped. Returns whether every category answered; [progress] is called now and then.
     */
    suspend fun warmUp(source: Source, progress: () -> Unit = {}): Boolean {
        val failures = AtomicInteger()
        val done = AtomicInteger()
        coroutineScope {
        val few = Semaphore(2)
        for (kind in listOf(Kind.MOVIE, Kind.SERIES)) for ((category, count) in library.portalCategories(source.id, kind)) launch { few.withPermit {
            if (count > 0 || failures.get() >= 3 || library.pageProgress(source.id, kind, category.id).first > 0) return@withPermit
            try { more(source, kind, category.id); if (done.incrementAndGet() % 10 == 0) progress() } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { failures.incrementAndGet() }
        } }
        }
        return failures.get() == 0
    }

    companion object {
        /** The portal's own "everything" list. */
        const val ALL = "*"
        /** Where the size of a page is kept for a portal that counts pages. */
        const val PAGE_SIZE = "page-size"
        private val MODULES = listOf("vod", "movie", "series")
    }
}
