package com.techgorb.iptv.desktop.data

import kotlinx.coroutines.delay
import com.techgorb.iptv.nativeapp.provider.XmltvImporter
import com.techgorb.iptv.nativeapp.provider.M3uProvider
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.nativeapp.data.CatalogImporter
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.text.NumberFormat
import java.util.concurrent.ConcurrentHashMap

/** One saved source as the screens show it. */
data class SourceState(
    val source: Source,
    val enabled: Boolean = true,
    val live: Int = 0,
    val movies: Int = 0,
    val series: Int = 0,
    /** When it was last loaded without a problem; 0 = never. */
    val refreshedAt: Long = 0,
    /** What it is doing right now, or null. */
    val progress: String? = null,
    val error: String? = null,
    /** What a portal has categories of, also when nothing in them has been looked at yet. */
    val offers: Set<Kind> = emptySet(),
    /** About its TV guide, if there is something to say. */
    val guide: String? = null,
    /** Added up from the categories of a portal that gives no total. */
    val estimated: Set<Kind> = emptySet(),
) {
    fun has(kind: Kind) = count(kind) > 0 || kind in offers
    val isEmpty get() = live + movies + series == 0
    /** The number as it is shown: "~" for an estimate, "counting…" instead of a number that is far too low, as on Android. */
    fun words(kind: Kind): String = when {
        kind in estimated && count(kind) == 0 -> "counting…"
        else -> (if (kind in estimated) "~" else "") + NumberFormat.getIntegerInstance().format(count(kind))
    }
    fun count(kind: Kind) = when (kind) { Kind.LIVE -> live; Kind.MOVIE -> movies; Kind.SERIES -> series }
}

/** Adds, loads and removes sources. One source loads at a time, and a failed load keeps what was saved. */
class SourceManager(
    private val library: Library, private val settings: KeyValueStore,
    private val log: AppLog, private val folder: DataFolder, private val scope: CoroutineScope,
    private val warmUp: Boolean = true,
) {
    /** null until the saved sources have been read. */
    val sources: StateFlow<List<SourceState>?> get() = states.asStateFlow()
    private val states = MutableStateFlow<List<SourceState>?>(null)
    private val queue = Mutex()
    val portal = Portal(library, log)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val warming = ConcurrentHashMap<Long, Job>()
    /** What a source was before it was edited, until the new details have worked once. */
    private val replaced = ConcurrentHashMap<Long, Source>()

    /** Goes up when a guide was imported. */
    val guideVersion = MutableStateFlow(0)
    private val guides = Mutex()

    /** The guide's address that the user typed, or else the one named by the playlist. */
    fun guideLink(id: Long): String = typedGuide(id).ifEmpty { library.unseal(settings.getString("source.$id.guide_found")) }
    fun typedGuide(id: Long): String = library.unseal(settings.getString("source.$id.guide"))

    /** Reads the whole guide file of a source again. A failure keeps the one from before. */
    suspend fun importGuide(source: Source) = withContext(Dispatchers.IO) { guides.withLock {
        val typed = typedGuide(source.id)
        val link = guideLink(source.id)
        // As on Android: an unencrypted address only when the user chose one.
        if (link.isEmpty() || typed.isEmpty() && link.startsWith("http://", true) && !source.allowInsecureHttp) return@withLock
        change(source.id) { it.copy(guide = "Loading the TV guide…") }
        try {
            val count = XmltvImporter.import(source.copy(allowInsecureHttp = true), library, link)
            settings.put("source.${source.id}.guide_at", System.currentTimeMillis())
            log.record("GUIDE", "GUIDE_IMPORTED", "entries=$count")
            change(source.id) { it.copy(guide = if (count > 0) "TV guide loaded" else "The TV guide has nothing for these channels") }
            guideVersion.update { it + 1 }
        } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) {
            log.recordError("GUIDE", "GUIDE_IMPORT_FAILED", error)
            change(source.id) { it.copy(guide = "The TV guide couldn't be loaded") }
        }
    } }

    /** A guide file covers about two days: it is read again twice a day while Aurea is open. */
    private suspend fun keepGuides() { while (true) {
        delay(60_000)
        states.value.orEmpty().filter { it.enabled && it.progress == null && System.currentTimeMillis() - settings.getLong("source.${it.source.id}.guide_at") > 12 * 3_600_000L }.forEach { importGuide(it.source) }
        delay(3_600_000)
    } }

    suspend fun open() = withContext(Dispatchers.IO) {
        val saved = library.sources()
        states.value = saved.map(::counted)
        // An address that can't be read on this PC may be one of the files.
        if (saved.none { it.credentialRecoveryNeeded }) folder.removeUnusedPlaylists(saved.map { it.server })
        if (warmUp) scope.launch(Dispatchers.IO) { keepGuides() }
        // Aurea may have been closed before everything was counted.
        if (warmUp) saved.filter { it.type == SourceType.STALKER && !it.credentialRecoveryNeeded && settings.getLong("source.${it.id}.refreshed_at") > 0 && settings.getBoolean("source.${it.id}.enabled", true) }.forEach(::countCategories)
        Unit
    }

    private fun counted(source: Source): SourceState {
        val portal = source.type == SourceType.STALKER
        val offers = if (portal) setOf(Kind.MOVIE, Kind.SERIES).filter { library.portalCategories(source.id, it).isNotEmpty() }.toSet() else emptySet()
        val totals = offers.associateWith { library.portalTotal(source.id, it, Portal.ALL) }
        fun count(kind: Kind): Int {
            val saved = library.countTitles(source.id, kind)
            val total = totals[kind] ?: return saved
            // The few titles that were looked at so far say nothing about how many there are.
            return if (total > 0) maxOf(saved, total) else library.portalEstimate(source.id, kind).let { if (it > 0) maxOf(saved, it) else 0 }
        }
        return SourceState(
            source, settings.getBoolean("source.${source.id}.enabled", true), count(Kind.LIVE), count(Kind.MOVIE), count(Kind.SERIES),
            settings.getLong("source.${source.id}.refreshed_at"),
            offers = offers, estimated = totals.filterValues { it <= 0 }.keys,
        )
    }

    private fun change(id: Long, edit: (SourceState) -> SourceState) =
        states.update { list -> list?.map { if (it.source.id == id) edit(it) else it } }

    /** Saves the source (new or edited) and starts loading it. */
    /** [guide] is the typed address of a guide file; null leaves it as it is. */
    suspend fun save(source: Source, guide: String? = null): Long = withContext(Dispatchers.IO) {
        val before = library.sources().firstOrNull { it.id == source.id }
        jobs.remove(source.id)?.cancelAndJoin()
        change(source.id) { it.copy(progress = null) }
        val saved = library.save(source)
        if (guide != null) { if (guide.isBlank()) settings.remove("source.${saved.id}.guide") else settings.put("source.${saved.id}.guide", library.seal(guide.trim())) }
        log.record("SOURCE", if (before == null) "SOURCE_ADDED" else "SOURCE_EDITED", "type=${saved.type.name}")
        states.update { list ->
            if (before == null) list.orEmpty() + SourceState(saved)
            else list?.map { if (it.source.id == saved.id) it.copy(source = saved, error = null) else it }
        }
        if (before != null) replaced.putIfAbsent(saved.id, before)
        refresh(saved.id)
        saved.id
    }

    fun refresh(id: Long) {
        // Not whether the last job is still active: it may be writing its last log line.
        if (states.value.orEmpty().any { it.source.id == id && it.progress != null }) return
        change(id) { it.copy(progress = if (queue.isLocked) "Waiting for another source…" else "Starting…", error = null) }
        jobs[id] = scope.launch(Dispatchers.IO) { queue.withLock { load(id) } }
    }

    private suspend fun load(id: Long) {
        val source = library.sources().firstOrNull { it.id == id } ?: return
        warming.remove(id)?.cancel()
        val session = UUID.randomUUID().toString()
        val started = System.currentTimeMillis()
        log.record("SOURCE", "REFRESH_STARTED", "source=\"${source.name.take(40)}\" type=${source.type.name}")
        try {
            if (source.type == SourceType.STALKER) {
                val count = portal.load(session, source, { message -> change(id) { it.copy(progress = message) } }) {
                    change(id) { now -> counted(source).copy(progress = now.progress) }
                }
                return finished(source, count, started)
            }
            val loaded = CatalogImporter(library) { address -> folder.playlist(address)?.takeIf { it.isFile }?.inputStream() }
                .load(session, source) { message -> change(id) { it.copy(progress = PlainWords.progress(message)) } }
            change(id) { it.copy(progress = "Saving…") }
            library.commitScan(session, id, loaded.kinds)
            loaded.completeVod.forEach { library.putVodPageProgress(id, it, "*", 1, true) }
            if (source.type == SourceType.M3U) settings.put("source.$id.linked_api", loaded.usedLinkedApi)
            finished(source, loaded.count, started)
        } catch (cancel: CancellationException) {
            library.abortScan(session)
            throw cancel
        } catch (error: Exception) {
            log.recordError("SOURCE", "REFRESH_FAILED", error, "source=\"${source.name.take(40)}\" type=${source.type.name}")
            library.abortScan(session)
            val old = replaced.remove(id)
            // As on Android: details that don't work don't replace ones that did.
            if (old != null && old != source && settings.getLong("source.$id.refreshed_at") > 0) {
                library.save(old)
                if (old.server != source.server) deleteFile(source)
                StalkerProvider.forget(id)
                log.record("SOURCE", "SOURCE_RESTORED")
                change(id) { it.copy(source = old, progress = null, error = PlainWords.error(error) + " Your earlier details were put back.") }
            } else change(id) { it.copy(progress = null, error = PlainWords.error(error)) }
        }
    }

    /** Goes through a portal's categories in the background; a portal that doesn't answer is asked again later. */
    private fun countCategories(source: Source) {
        fun show() { val now = counted(source); change(source.id) { it.copy(movies = now.movies, series = now.series, estimated = now.estimated) } }
        warming.put(source.id, scope.launch(Dispatchers.IO) {
            try {
                for (wait in listOf(0L, 30_000L, 180_000L, 900_000L)) { delay(wait); val all = portal.warmUp(source, ::show); show(); if (all) break }
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { log.recordError("SOURCE", "WARM_UP_FAILED", error) }
        })?.cancel()
    }

    private fun finished(source: Source, count: Int, started: Long) {
        settings.put("source.${source.id}.refreshed_at", System.currentTimeMillis())
        replaced.remove(source.id)?.let { if (it.server != source.server) deleteFile(it) }
        if (source.type == SourceType.STALKER && warmUp) countCategories(source)
        change(source.id) { counted(source) }
        if (source.type == SourceType.M3U) M3uProvider.headerGuides.remove(source.id)?.let { settings.put("source.${source.id}.guide_found", library.seal(it)) }
        if (guideLink(source.id).isNotEmpty()) scope.launch(Dispatchers.IO) { importGuide(source) }
        log.record("SOURCE", "REFRESH_FINISHED", "source=\"${source.name.take(40)}\" items=$count tookSec=${(System.currentTimeMillis() - started) / 1000}")
    }

    /** Stops loading; what was saved before stays. */
    fun cancel(id: Long) { jobs.remove(id)?.cancel(); change(id) { it.copy(progress = null) } }

    /** Switching a source off only hides it. */
    fun setEnabled(id: Long, on: Boolean) {
        settings.put("source.$id.enabled", on)
        change(id) { it.copy(enabled = on) }
    }

    suspend fun remove(id: Long) = withContext(Dispatchers.IO) {
        jobs.remove(id)?.cancelAndJoin()
        warming.remove(id)?.cancelAndJoin()
        replaced.remove(id)?.let(::deleteFile)
        library.sources().firstOrNull { it.id == id }?.let(::deleteFile)
        library.remove(id)
        StalkerProvider.forget(id)
        listOf("enabled", "refreshed_at", "linked_api", "guide", "guide_found", "guide_at").forEach { settings.remove("source.$id.$it") }
        states.update { list -> list?.filter { it.source.id != id } }
        log.record("SOURCE", "SOURCE_REMOVED")
    }

    private fun deleteFile(source: Source) { folder.playlist(source.server)?.delete() }
}
