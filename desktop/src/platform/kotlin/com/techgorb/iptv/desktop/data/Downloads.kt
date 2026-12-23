package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.data.DownloadRateEstimator
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One film or episode in Downloads. [folder] is empty for the standard folder, so a moved Aurea folder still finds it. */
data class Download(
    val item: MediaEntry, val show: MediaEntry?, val addedAt: Long, val state: State = State.WAITING, val bytes: Long = 0, val total: Long = 0,
    /** Bytes in a second, and seconds that are left (-1: not known). */
    val speed: Long = 0, val left: Long = -1,
    val problem: String = "", val tries: Int = 0, val retryAt: Long = 0, val finishedAt: Long = 0,
    val folder: String = "", val file: String = "", val encrypted: Boolean = true, val etag: String = "", val type: String = "", val inParts: Boolean = false,
) {
    enum class State { WAITING, RUNNING, PAUSED, FAILED, DONE }
    val id get() = keyOf(item)
    /** The name of its files while it is on its way. */
    internal val base get() = "aurea-" + MessageDigest.getInstance("SHA-256").digest("$id:$addedAt".toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    companion object { fun keyOf(item: MediaEntry) = "${item.sourceId}:${item.kind}:${item.uid}" }
}

/**
 * Films and episodes for watching without internet, by Android's rules: one at a time, because most accounts allow one
 * connection; none while something plays from the provider; and what was fetched is kept, whatever happens.
 */
class Downloads(
    private val library: Library, private val links: PlayLinks, private val settings: KeyValueStore, private val folder: DataFolder,
    /** Where downloads go when the user chose no folder. */
    val standard: File, private val log: AppLog, private val scope: CoroutineScope, private val keepAwake: () -> Unit = {}, private val resumeAfter: Long = 6_000,
) : AutoCloseable {
    private val index = File(folder.offline, "list.json")
    private val all = MutableStateFlow(read())
    val list: StateFlow<List<Download>> = all
    private val states0 = MutableStateFlow(statesOf(all.value))
    /** Only what lists of titles need: it changes seldom, [list] twice a second. */
    val states: StateFlow<Map<String, Download.State>> = states0
    fun busy(sourceId: Long) = all.value.any { it.item.sourceId == sourceId && it.state == Download.State.RUNNING }
    private val gone = MutableStateFlow<Set<String>>(emptySet())
    /** Finished ones whose file isn't there, such as on a drive that isn't connected. */
    val missing: StateFlow<Set<String>> = gone
    private val waits = MutableStateFlow("")
    /** Why nothing is being downloaded although something waits, or empty. */
    val waitingFor: StateFlow<String> = waits
    private val done = MutableSharedFlow<Download>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val finished: SharedFlow<Download> = done

    private val writer = Executors.newSingleThreadScheduledExecutor { Thread(it, "aurea-downloads").apply { isDaemon = true } }
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private class Running(val id: String, val addedAt: Long) { @Volatile var transfer: MediaDownload? = null; @Volatile var stopped = false; fun stop() { stopped = true; transfer?.stop() } }
    private var running: Running? = null
    private var watching = false
    private var watchedUntil = 0L
    @Volatile private var closed = false

    // ---- Settings ----

    var encrypt: Boolean get() = settings.getBoolean("downloads.encrypt", true); set(on) = settings.put("downloads.encrypt", on)
    var pauseWhileWatching: Boolean get() = settings.getBoolean("downloads.pause_watching", true); set(on) { settings.put("downloads.pause_watching", on); if (on && watching) stopRunning(); wake() }
    var onlyInSlot: Boolean get() = settings.getBoolean("downloads.slot"); set(on) { settings.put("downloads.slot", on); wake() }
    var slotStart: Int get() = settings.getLong("downloads.slot_start", 1).toInt(); set(hour) { settings.put("downloads.slot_start", hour.toLong()); wake() }
    var slotEnd: Int get() = settings.getLong("downloads.slot_end", 7).toInt(); set(hour) { settings.put("downloads.slot_end", hour.toLong()); wake() }
    var deleteWatched: Boolean get() = settings.getBoolean("downloads.delete_watched"); set(on) = settings.put("downloads.delete_watched", on)
    /** The most space for all downloads, in GB; 0 is no limit. */
    var limit: Int get() = settings.getLong("downloads.limit").toInt(); set(gb) { settings.put("downloads.limit", gb.toLong()); wake() }
    /** Where new downloads go. */
    var target: File
        get() = settings.getString("downloads.folder").takeIf { it.isNotBlank() }?.let(::File) ?: standard
        set(place) { settings.put("downloads.folder", if (place.absoluteFile == standard.absoluteFile) "" else place.absolutePath) }

    init {
        scope.launch(Dispatchers.IO) { look(); tidy(); work() }
    }

    // ---- What the user does ----

    fun of(item: MediaEntry): Download? = Download.keyOf(item).let { id -> all.value.firstOrNull { it.id == id } }

    /** Puts films or episodes at the end of the queue. Returns how many are new there. */
    fun add(items: List<MediaEntry>, show: MediaEntry? = null): Int {
        var new = 0
        edit { list ->
            // Always behind what is there, also when two are added at the same moment.
            val now = maxOf(System.currentTimeMillis(), (list.maxOfOrNull { it.addedAt } ?: 0) + 1)
            val known = list.associateBy { it.id }.toMutableMap()
            val fresh = items.filter { it.kind != Kind.LIVE && Download.keyOf(it) !in known }.distinctBy { it.uid }.mapIndexed { i, item -> Download(item, show, now + i, encrypted = encrypt) }
            new = fresh.size
            list + fresh
        }
        if (new > 0) log.record("DOWNLOAD", "QUEUED", "count=$new kind=${items.first().kind}")
        wake()
        return new
    }

    fun pause(id: String) { change(id) { if (it.state == Download.State.WAITING || it.state == Download.State.RUNNING) it.copy(state = Download.State.PAUSED, speed = 0, left = -1) else it }; stopRunning(id); log.record("DOWNLOAD", "PAUSED_BY_USER") }
    fun resume(id: String) { change(id) { if (it.state == Download.State.PAUSED || it.state == Download.State.FAILED || it.retryAt > 0) it.copy(state = Download.State.WAITING, problem = "", tries = 0, retryAt = 0) else it }; wake(); log.record("DOWNLOAD", "RESUMED_BY_USER") }
    fun pauseAll() = all.value.filter { it.state == Download.State.WAITING || it.state == Download.State.RUNNING }.map { it.id }.asReversed().forEach(::pause)
    fun resumeAll() = all.value.filter { it.state == Download.State.PAUSED || it.state == Download.State.FAILED }.forEach { resume(it.id) }

    /** For tests: runs between looking at a download and taking it off the list. */
    internal var beforeRemoving: () -> Unit = {}

    /** Cancels a download, or deletes a finished one. False when Windows doesn't let the file go. */
    suspend fun remove(id: String): Boolean = withContext(Dispatchers.IO) {
        val it = all.value.firstOrNull { it.id == id } ?: return@withContext true
        if (it.state == Download.State.DONE) {
            val file = fileOf(it)
            runCatching { Files.deleteIfExists(file.toPath()) }
            if (file.exists()) { log.record("DOWNLOAD", "DELETE_FAILED"); return@withContext false }
            // The folder of a series goes with its last episode.
            file.parentFile?.takeIf { dir -> dir != folderOf(it) }?.delete()
            partsOf(it).delete()
        }
        beforeRemoving()
        var last = it
        edit { list -> last = list.firstOrNull { it.id == id } ?: last; list.filterNot { it.id == id } }
        val busy = stopRunning(id)
        // It finished while it was being cancelled: then it has a finished file.
        if (it.state != Download.State.DONE && last.state == Download.State.DONE) { runCatching { Files.deleteIfExists(fileOf(last).toPath()) }; partsOf(last).delete() }
        // A running one cleans up when it has let go of its files.
        if (it.state != Download.State.DONE && !busy) clean(it)
        log.record("DOWNLOAD", if (it.state == Download.State.DONE) "DELETED" else "CANCELLED")
        look()
        true
    }

    /** What isn't finished can't be fetched any more. Finished titles stay, as on Android. */
    fun sourceRemoved(sourceId: Long) { scope.launch { all.value.filter { it.item.sourceId == sourceId && it.state != Download.State.DONE }.forEach { remove(it.id) } } }

    /** Something plays from the provider, or not any more: then downloads go on a few seconds later. */
    fun watching(on: Boolean) {
        synchronized(this) {
            if (on == watching) return
            watching = on
            if (!on) watchedUntil = System.currentTimeMillis() + resumeAfter
        }
        if (on && pauseWhileWatching) stopRunning()
        wake()
    }

    /** The saved copy, ready to play, or null. Reads the disk. */
    fun saved(item: MediaEntry): SavedMedia? = of(item)?.takeIf { it.state == Download.State.DONE }?.let(::media)?.takeIf { it.isReadable }
    private fun media(it: Download): SavedMedia? = runCatching {
        SavedMedia(fileOf(it), if (it.encrypted) key() else null, it.type, if (it.inParts) SavedMedia.Parts.read(partsOf(it)) else null)
    }.getOrNull()

    /** Deletes what was watched to its end more than 12 hours ago, if the user wants that. */
    suspend fun sweep(memory: WatchMemory, playing: MediaEntry?) {
        if (!deleteWatched) return
        val before = System.currentTimeMillis() - 12 * 3_600_000L
        all.value.filter { it.state == Download.State.DONE && memory.isWatched(it.item) && (memory.entry(it.item)?.watchedAt ?: 0) < before && playing?.let(Download::keyOf) != it.id }
            .forEach { if (remove(it.id)) log.record("DOWNLOAD", "DELETED_AFTER_WATCHING") }
    }

    /** Bytes that downloads use, and that are free where new ones go. */
    fun space(): Pair<Long, Long> = all.value.sumOf { if (it.state == Download.State.DONE) fileOf(it).length() else partOf(it).length() } to (generateSequence(target.absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0)

    fun fileOf(it: Download) = File(folderOf(it), it.file.ifEmpty { it.base + ".part" })

    /** Looks which files are really there. */
    fun look() { gone.value = all.value.filter { it.state == Download.State.DONE && media(it)?.isReadable != true }.mapTo(HashSet()) { it.id } }

    override fun close() {
        closed = true
        stopRunning()
        val wait = System.currentTimeMillis() + 1_500
        while (System.currentTimeMillis() < wait && synchronized(this) { running != null }) Thread.sleep(20)
        writer.shutdownNow()
        write()
    }

    // ---- The queue ----

    private suspend fun work() {
        while (!closed) {
            val now = System.currentTimeMillis()
            val waiting = all.value.filter { it.state == Download.State.WAITING }.sortedBy { it.addedAt }
            val (reason, wait) = synchronized(this) { when {
                waiting.isEmpty() -> "" to 3_600_000L
                watching && pauseWhileWatching -> "Starts when you stop watching" to 3_600_000L
                now < watchedUntil && pauseWhileWatching -> "" to watchedUntil - now
                onlyInSlot && untilSlot(LocalDateTime.now(), slotStart, slotEnd) > 0 -> "Starts at ${"%02d".format(slotStart)}:00" to untilSlot(LocalDateTime.now(), slotStart, slotEnd)
                waiting.none { it.retryAt <= now } -> "" to waiting.minOf { it.retryAt } - now
                else -> "" to 0L
            } }
            waits.value = reason
            if (wait > 0) { withTimeoutOrNull(wait.coerceIn(200, 60_000)) { wake.receive() }; continue }
            // The folder is decided now, not when it was put in the queue; then it stays.
            val next = waiting.first { it.retryAt <= now }.let { if (it.folder.isNotEmpty() || partOf(it).isFile) it else it.copy(folder = nameOf(target)) }
            val run = Running(next.id, next.addedAt)
            synchronized(this) { running = run }
            change(next.id) { if (it.state == Download.State.WAITING) it.copy(state = Download.State.RUNNING, folder = next.folder, retryAt = 0, problem = "") else { run.stop(); it } }
            // Something started to play at this very moment.
            if (synchronized(this) { watching } && pauseWhileWatching) run.stop()
            try { fetch(next, run) }
            catch (cancel: CancellationException) { throw cancel }
            catch (error: Throwable) { log.recordError("DOWNLOAD", "UNEXPECTED", error); change(next.id) { it.copy(state = Download.State.FAILED, problem = "Something unexpected went wrong. The app log has the details.", speed = 0, left = -1) } }
            synchronized(this) { running = null }
            // The provider needs a moment to see that the connection is free.
            if (run.stopped && !closed) delay(1_000)
            if (all.value.none { it.id == next.id && it.addedAt == next.addedAt }) clean(next)
        }
    }

    private suspend fun fetch(job: Download, run: Running) {
        val part = partOf(job); val rate = DownloadRateEstimator()
        var toldAt = 0L; var awakeAt = 0L
        val startedWith = part.length()
        fun fail(words: String) = change(job.id) { if (it.state == Download.State.RUNNING) it.copy(state = Download.State.FAILED, problem = words, speed = 0, left = -1) else it }
        fun rest() = change(job.id) { it.copy(state = if (it.state == Download.State.RUNNING) Download.State.WAITING else it.state, bytes = had(job), speed = 0, left = -1) }
        try {
            val source = library.sources().firstOrNull { it.id == job.item.sourceId } ?: throw NotSavable("The source of this title was removed.")
            // The library may know it better by now, for instance with a new address.
            val item = library.title(job.item.sourceId, job.item.kind, job.item.uid) ?: job.item
            val dir = folderOf(job)
            if (!(dir.isDirectory || dir.mkdirs())) throw NotSavable("Aurea can't save files in the download folder. Is its drive connected?")
            var known = MediaDownload.Known(job.total, job.etag, job.type)
            val transfer = MediaDownload({ refresh -> links.find(source, item, refresh).first() }, part, if (job.encrypted) key() else null, journalOf(job), known, item.extension,
                room = { more -> checkRoom(dir, more) },
                onProgress = { bytes, total ->
                    val now = System.currentTimeMillis()
                    if (now - toldAt >= 500) {
                        toldAt = now
                        if (now - awakeAt > 30_000) { awakeAt = now; keepAwake() }
                        val sample = rate.sample(bytes, total, now)
                        run.transfer?.now?.let { known = it }
                        change(job.id, keep = false) { if (it.state == Download.State.RUNNING) it.copy(bytes = bytes, total = total, etag = known.etag, type = known.type, speed = sample.bytesPerSecond, left = sample.etaSeconds, tries = if (bytes > startedWith + 1_000_000) 0 else it.tries) else it }
                    }
                }, note = { event, details -> log.record("DOWNLOAD", event, details) })
            run.transfer = transfer
            if (run.stopped) throw MediaDownload.Stopped()
            log.record("DOWNLOAD", "STARTED", "source=${source.type} kind=${item.kind} title=\"${item.name.take(60)}\" savedBytes=$startedWith try=${job.tries + 1}")
            val started = System.currentTimeMillis()
            val result = transfer.run()
            finish(job, part, result)
            log.record("DOWNLOAD", "FINISHED", "bytes=${result.bytes} type=${result.type} parts=${result.parts?.lengths?.size ?: 0} tookMs=${System.currentTimeMillis() - started}")
        } catch (_: MediaDownload.Stopped) {
            rest(); log.record("DOWNLOAD", "STOPPED", "savedBytes=${part.length()}")
        } catch (error: NotSavable) { log.recordError("DOWNLOAD", "NOT_POSSIBLE", error); fail(error.message.orEmpty())
        } catch (error: MediaDownload.NoRoom) { log.recordError("DOWNLOAD", "NO_ROOM", error); fail(error.message.orEmpty())
        } catch (cancel: CancellationException) { throw cancel
        } catch (error: Exception) {
            if (run.stopped) return rest()
            val code = (error as? MediaDownload.Refused)?.code ?: 0
            log.recordError("DOWNLOAD", "FAILED", error, "answer=$code savedBytes=${part.length()} try=${job.tries + 1}")
            val now = all.value.firstOrNull { it.id == job.id } ?: return
            when {
                error is java.nio.file.FileSystemException || error.message.orEmpty().contains("space", true) -> fail("Windows can't write to the download folder. Check that its drive is connected and has room.")
                code == 404 || code == 410 -> fail("The provider doesn't have this title any more. Refreshing the source may help.")
                code == 401 -> fail("The provider didn't accept the login.")
                now.tries >= MOST_TRIES -> fail(if (code > 0) "The provider refused this too often (answer $code)." else PlainWords.error(error))
                else -> change(job.id) { it.copy(state = if (it.state == Download.State.RUNNING) Download.State.WAITING else it.state, bytes = had(job), speed = 0, left = -1, tries = it.tries + 1,
                    retryAt = System.currentTimeMillis() + (30_000L shl it.tries.coerceAtMost(6)).coerceAtMost(1_800_000),
                    problem = if (code in listOf(403, 429, 458, 509)) "The provider refuses it right now; your account may be playing on another device." else if (code > 0) "The provider has a problem right now." else PlainWords.error(error)) }
            }
        }
    }

    private fun had(job: Download) = (partOf(job).length() - if (job.encrypted) SavedMedia.HEAD else 0).coerceAtLeast(0)

    private fun finish(job: Download, part: File, result: MediaDownload.Result) {
        result.parts?.save(partsOf(job))
        // An encrypted file can only be opened in Aurea, so its name says nothing. The other ones are for people.
        val dir = folderOf(job)
        var name = if (job.encrypted) "${job.base}.aurea" else (job.show?.let { clean(it.name) + File.separator } ?: "") + clean(job.item.name) + "." + result.type
        var number = 2
        while (!job.encrypted && File(dir, name).exists()) name = name.substringBeforeLast('.').removeSuffix(" (${number - 1})") + " (${number++})." + result.type
        val file = File(dir, name)
        file.parentFile.mkdirs()
        // Right after writing, a virus scanner can hold the file for a moment.
        var tries = 0
        while (true) try { Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING); break } catch (error: IOException) { if (++tries > 20) throw error; Thread.sleep(250) }
        journalOf(job).delete()
        var ready: Download? = null
        change(job.id) { it.copy(state = Download.State.DONE, bytes = result.bytes, total = result.bytes, file = name, type = result.type, inParts = result.parts != null, finishedAt = System.currentTimeMillis(), speed = 0, left = -1, problem = "", tries = 0).also { d -> ready = d } }
        // Cancelled in its last moment.
        ready?.let(done::tryEmit) ?: run { file.delete(); partsOf(job).delete() }
    }

    private fun checkRoom(dir: File, more: Long) {
        val add = more.coerceAtLeast(0)
        if (dir.usableSpace - add < FREE) throw MediaDownload.NoRoom("There isn't enough free space on the drive: ${if (add > 0) "this title needs ${size(add)}, and " else ""}Aurea leaves 1 GB free. Delete something, then select Try again.")
        if (limit > 0 && space().first + add > limit * GB) throw MediaDownload.NoRoom("This would go over your limit of $limit GB for downloads. Delete a download or change the limit in Settings › Downloads.")
        if (add > 4 * GB - 1 && runCatching { Files.getFileStore(dir.toPath()).type() }.getOrDefault("").equals("FAT32", true))
            throw NotSavable("The drive of the download folder can't hold files over 4 GB (it is formatted as FAT32). Choose another folder in Settings › Downloads.")
    }

    private fun stopRunning(id: String? = null): Boolean = synchronized(this) { running?.takeIf { id == null || it.id == id } }?.let { it.stop(); true } ?: false
    private fun wake() { wake.trySend(Unit) }

    // ---- Files ----

    /** Empty only where it moves with Aurea. */
    private fun nameOf(dir: File) = if (folder.portable && dir.absoluteFile == standard.absoluteFile) "" else dir.absolutePath
    private fun folderOf(it: Download) = if (it.folder.isEmpty()) standard else File(it.folder)
    private fun partOf(it: Download) = File(folderOf(it), it.base + ".part")
    private fun journalOf(it: Download) = File(folder.offline, it.base + ".parts")
    private fun partsOf(it: Download) = File(folder.offline, it.base + ".json")
    private fun clean(it: Download) { partOf(it).delete(); journalOf(it).delete(); partsOf(it).delete() }
    /** A name that Windows accepts. */
    private fun clean(name: String) = name.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]+"), " ").replace(Regex("\\s+"), " ").trim().take(120).trimEnd('.', ' ')
        .let { if (it.isEmpty() || it.uppercase().substringBefore('.') in RESERVED) "Title $it".trim() else it }

    /** Leftovers of downloads that were cancelled while Windows held their files. Only files with Aurea's own kind of name. */
    private fun tidy() {
        val used = all.value.mapTo(HashSet()) { it.base }
        (listOf(standard, target) + folder.offline).distinct().forEach { dir ->
            dir.listFiles { file -> LEFT.matches(file.name) }?.filter { it.name.substringBefore('.') !in used && it.lastModified() < System.currentTimeMillis() - 7 * 86_400_000L }?.forEach { it.delete() }
        }
    }

    private val lazyKey by lazy {
        runCatching { Base64.getDecoder().decode(library.unseal(settings.getString(KEY))) }.getOrNull()?.takeIf { it.size == 32 }
            ?: SavedMedia.newKey().also { settings.put(KEY, library.seal(Base64.getEncoder().encodeToString(it))) }
    }
    private fun key() = lazyKey

    // ---- The list ----

    @Synchronized private fun edit(save: Boolean = true, how: (List<Download>) -> List<Download>) {
        val new = how(all.value)
        if (new == all.value) return
        all.value = new; states0.value = statesOf(new)
        // Progress alone is noted now and then: after a crash the file itself tells how far it was.
        if (save && !closed) runCatching { writer.schedule(::write, 100, TimeUnit.MILLISECONDS) }
    }
    private fun change(id: String, keep: Boolean = true, how: (Download) -> Download) = edit(keep) { list -> list.map { if (it.id == id) how(it) else it } }
    private fun statesOf(list: List<Download>) = list.associate { it.id to it.state }

    @Synchronized private fun write() { runCatching {
        folder.offline.mkdirs()
        val next = File(index.path + ".new")
        next.writeText(JSONArray().apply { all.value.forEach { put(json(it)) } }.toString())
        Files.move(next.toPath(), index.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }.onFailure { log.recordError("DOWNLOAD", "LIST_NOT_SAVED", it) } }

    private fun read(): List<Download> {
        val saved = if (index.isFile) runCatching { JSONArray(index.readText()) }.onFailure { log.recordError("DOWNLOAD", "LIST_UNREADABLE", it); index.renameTo(File(index.path + ".unreadable")) }.getOrNull() else null
        return if (saved == null) emptyList() else (0 until saved.length()).mapNotNull { i -> runCatching { of(saved.getJSONObject(i)) }.getOrNull() }
    }

    private fun json(it: Download): JSONObject = JSONObject().put("item", json(it.item)).apply { it.show?.let { show -> put("show", json(show)) } }
        .put("addedAt", it.addedAt).put("state", it.state.name).put("bytes", it.bytes).put("total", it.total).put("problem", it.problem).put("finishedAt", it.finishedAt)
        .put("folder", it.folder).put("file", it.file).put("encrypted", it.encrypted).put("etag", it.etag).put("type", it.type).put("inParts", it.inParts)

    private fun of(o: JSONObject) = Download(entry(o.getJSONObject("item")), o.optJSONObject("show")?.let(::entry), o.getLong("addedAt"),
        Download.State.valueOf(o.getString("state")).let { if (it == Download.State.RUNNING) Download.State.WAITING else it }, o.optLong("bytes"), o.optLong("total"),
        problem = o.optString("problem"), finishedAt = o.optLong("finishedAt"), folder = o.optString("folder"), file = o.optString("file"), encrypted = o.optBoolean("encrypted", true),
        etag = o.optString("etag"), type = o.optString("type"), inParts = o.optBoolean("inParts"))

    /** An address can have the login in it, so it is kept encrypted, as in the library. */
    private fun json(it: MediaEntry): JSONObject = JSONObject().put("sourceId", it.sourceId).put("id", it.id).put("kind", it.kind.name).put("categoryId", it.categoryId).put("categoryName", it.categoryName)
        .put("name", it.name).put("url", library.seal(it.url)).put("artwork", it.artwork).put("extension", it.extension).put("parentId", it.parentId).put("subtitle", it.subtitle).put("meta", it.stalkerMeta).put("uid", it.uid)
    private fun entry(o: JSONObject) = MediaEntry(o.getLong("sourceId"), o.getString("id"), Kind.valueOf(o.getString("kind")), o.optString("categoryId"), o.optString("categoryName"), o.optString("name"),
        library.unseal(o.optString("url")), o.optString("artwork"), o.optString("extension"), o.optString("parentId"), o.optString("subtitle"), o.optString("meta"), uid = o.getString("uid"))

    companion object {
        const val KEY = "downloads.key"
        const val GB = 1024L * 1024 * 1024
        private const val FREE = GB
        private const val MOST_TRIES = 25
        private val LEFT = Regex("aurea-[0-9a-f]{24}\\.(part|parts)")
        private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }

        fun size(bytes: Long) = if (bytes >= GB) "%.1f GB".format(bytes.toDouble() / GB) else "${(bytes / 1048576.0).let { if (it in 0.1..9.9) "%.1f".format(it) else "%.0f".format(it) }} MB"

        /** Milliseconds until the hours for downloading begin; 0 inside them. They can go past midnight. */
        fun untilSlot(now: LocalDateTime, start: Int, end: Int): Long {
            val hour = now.hour
            if (start == end || if (start < end) hour in start until end else hour >= start || hour < end) return 0
            val opens = now.toLocalDate().atTime(start, 0).let { if (it > now) it else it.plusDays(1) }
            return java.time.Duration.between(now, opens).toMillis().coerceAtLeast(1)
        }
    }
}
