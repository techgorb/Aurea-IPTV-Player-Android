package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.data.EpgProgram
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.M3uCatchup
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One programme of a channel. [archive]: the provider still has it to watch again. */
data class Programme(val title: String, val description: String, val start: Long, val end: Long, val startLocal: String = "", val archive: Boolean = false)

/** What is on, by the rules of Android's EpgRepository, guide grid and ProgrammeActions. */
class Guide(private val library: Library, private val links: PlayLinks, private val log: AppLog) {
    private val asking = Semaphore(3)

    /** What is saved: an imported guide goes by the channel's guide name, a provider's by its id. */
    fun saved(channel: MediaEntry, from: Long, to: Long): List<EpgProgram> =
        listOf(channel.epgId, channel.id).filter { it.isNotBlank() }.distinct().firstNotNullOfOrNull { id -> library.programmes(channel.sourceId, id, from, to).ifEmpty { null } }.orEmpty()

    /** The same, asking the provider when nothing is known about now. Only for channels on screen: it is a request for each. */
    suspend fun between(source: Source, channel: MediaEntry, from: Long, to: Long): List<EpgProgram> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val known = saved(channel, from, to)
        if (known.any { it.startMs <= now && it.endMs > now }) return@withContext known
        val portal = source.type == SourceType.STALKER
        val login = if (portal || channel.url.isNotBlank()) null else links.provider(source)
        if (!portal && login == null || library.guideFresh(source.id, channel.id)) return@withContext known
        asking.withPermit {
            val found = try { if (login == null) StalkerProvider.shared(source).shortEpg(channel.id) else XtreamProvider(login).shortEpg(channel.id) }
                catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
            library.putGuide(source.id, channel.id, found)
        }
        saved(channel, from, to)
    }

    /** The last week as far as the provider kept it, now, and what comes. Oldest first. */
    suspend fun around(source: Source, channel: MediaEntry): List<Programme> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val from = now - 7 * 24 * 3_600_000L
        val login = if (channel.url.isBlank()) links.provider(source) else null
        if (login != null) {
            val archive = try { XtreamProvider(login).catchupPrograms(channel.id) }
                catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { log.recordError("GUIDE", "ARCHIVE_FAILED", error); emptyList() }
            if (archive.isNotEmpty()) return@withContext archive.map { Programme(it.title, it.description, it.startMs, it.endMs, it.startLocal, it.hasArchive && it.startLocal.isNotBlank() && it.startMs <= now) }
                .filter { it.end > from || it.archive }.sortedBy { it.start }
        }
        between(source, channel, now, now + 48 * 3_600_000L)
        saved(channel, from, Long.MAX_VALUE).sortedBy { it.startMs }.distinctBy { it.startMs }.map {
            Programme(it.title, it.description, it.startMs, it.endMs, archive = source.type == SourceType.M3U && it.startMs <= now && M3uCatchup.available(channel, it.startMs, now))
        }
    }

    /** A programme that has begun, from its start: plays like a film. */
    fun again(source: Source, channel: MediaEntry, programme: Programme): MediaEntry {
        val until = maxOf(programme.end, 0)
        val login = if (channel.url.isBlank()) links.provider(source) else null
        val url = if (login != null) XtreamProvider(login).catchupUrl(channel.id, programme.startLocal, ((until - programme.start + 59_999) / 60_000).toInt())
            else M3uCatchup.url(channel, programme.start, until) ?: error("This channel has no catch-up")
        return MediaEntry(channel.sourceId, "${PlayLinks.CATCH_UP}${channel.id}:${programme.start}", Kind.MOVIE, channel.categoryId, channel.categoryName, "${channel.name} · ${programme.title}",
            url, channel.artwork, uid = "${PlayLinks.CATCH_UP}${channel.uid}:${programme.start}")
    }
}

data class Reminder(val sourceId: Long, val uid: String, val channel: String, val title: String, val start: Long)

/** Programmes to be told about two minutes before they start, while Aurea is open. */
class Reminders(private val store: KeyValueStore) {
    @Volatile var list: List<Reminder> = runCatching {
        JSONArray(store.getString("reminders", "[]")).let { a -> (0 until a.length()).map(a::getJSONObject) }
            .map { Reminder(it.getLong("source"), it.getString("uid"), it.getString("channel"), it.getString("title"), it.getLong("start")) }
    }.getOrDefault(emptyList()); private set

    fun has(channel: MediaEntry, start: Long) = list.any { it.sourceId == channel.sourceId && it.uid == channel.uid && it.start == start }

    @Synchronized fun toggle(channel: MediaEntry, programme: Programme) =
        save(if (has(channel, programme.start)) list.filterNot { it.sourceId == channel.sourceId && it.uid == channel.uid && it.start == programme.start }
            else list + Reminder(channel.sourceId, channel.uid, channel.name, programme.title, programme.start))

    /** Takes out what starts now. What was missed while Aurea was closed is dropped after ten minutes. */
    @Synchronized fun due(now: Long = System.currentTimeMillis()): List<Reminder> {
        val (due, later) = list.partition { it.start - 120_000 <= now }
        if (due.isNotEmpty()) save(later)
        return due.filter { now - it.start < 600_000 }
    }

    @Synchronized fun removeSource(id: Long) { if (list.any { it.sourceId == id }) save(list.filterNot { it.sourceId == id }) }

    private fun save(now: List<Reminder>) {
        list = now
        store.put("reminders", JSONArray(now.map { JSONObject().put("source", it.sourceId).put("uid", it.uid).put("channel", it.channel).put("title", it.title).put("start", it.start) }).toString())
    }
}
