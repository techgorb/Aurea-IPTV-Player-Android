package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.player.MediaHttp
import com.techgorb.iptv.desktop.player.PlayLinks
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.InputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Fetches one title into [part], over one connection, by the rules of Android's downloader: what is saved is kept and
 * only goes on when the provider's file is still the same one, and a link that ran out is replaced. [journal] notes
 * the finished parts of a title that comes in parts.
 */
class MediaDownload(
    private val link: suspend (refresh: Boolean) -> PlayLinks.Link, private val part: File, private val key: ByteArray?, private val journal: File,
    private val known: Known, private val hint: String, private val room: (more: Long) -> Unit, private val onProgress: (bytes: Long, total: Long) -> Unit, private val note: (String, String) -> Unit = { _, _ -> },
) {
    /** What is known about the provider's file, to recognise it when going on. */
    data class Known(val total: Long = 0, val etag: String = "", val type: String = "")
    class Result(val bytes: Long, val type: String, val parts: SavedMedia.Parts?)
    class Refused(val code: Int) : IOException("HTTP $code")
    class NoRoom(message: String) : IOException(message)
    class Stopped : Exception()

    var now = known; private set
    private val stopped = CompletableDeferred<Unit>()
    @Volatile private var call: Call? = null
    private val saved = SavedMedia(part, key, "")
    private var checkedAt = 0L

    /** Gives the connection back at once. What was fetched stays. Can be called from any thread. */
    fun stop() { stopped.complete(Unit); call?.cancel() }

    suspend fun run(): Result {
        if (part.isFile && !saved.isReadable) part.delete()
        var drops = 0; var renewed = 0; var fresh = false
        while (true) {
            val before = saved.length
            try { return once(orStop { link(fresh) }) }
            catch (error: IOException) {
                if (stopped.isCompleted) throw Stopped()
                if (error is NotSavable || error is NoRoom) throw error
                if (saved.length > before) { drops = 0; renewed = 0 }
                if (error is Refused) {
                    if (++renewed > 3) throw error
                    // The first time only a new link; after that also a new login at the provider.
                    fresh = renewed > 1
                    note("LINK_RENEWED", "answer=${error.code} attempt=$renewed savedBytes=${saved.length}")
                    pause(1_500L * renewed)
                } else {
                    // Without anything coming, the queue tries again later.
                    if (++drops > 12) throw error
                    note("CONNECTION_LOST", "attempt=$drops savedBytes=${saved.length} cause=${error.javaClass.simpleName}")
                    pause(minOf(1_000L * drops * drops, 15_000L))
                }
            }
        }
    }

    private suspend fun pause(ms: Long) { withTimeoutOrNull(ms) { stopped.await() }; if (stopped.isCompleted) throw Stopped() }
    private suspend fun <T> orStop(work: suspend () -> T): T = coroutineScope {
        val answer = async { work() }
        select { stopped.onAwait { answer.cancel(); throw Stopped() }; answer.onAwait { it } }
    }

    private fun get(url: String, link: PlayLinks.Link, range: String? = null): Response {
        val next = MediaHttp.client.newCall(MediaHttp.request(url, link.url, link.headers, range).build())
        call = next
        if (stopped.isCompleted) next.cancel()
        return next.execute()
    }

    private suspend fun once(link: PlayLinks.Link): Result {
        if (journal.isFile) return inParts(link)
        val have = saved.length
        if (have > 0 && have == now.total) return Result(have, now.type, null)
        if (have > 0) {
            // A little of what is already here comes again and has to be the same.
            val overlap = minOf(have, 64L * 1024).toInt(); val from = have - overlap
            get(link.url, link, "bytes=$from-").use { response ->
                if (response.code == 200) return whole(response, link)
                if (response.code == 206) {
                    val told = Regex("(?i)bytes\\s+(\\d+)-\\d+/(\\d+|\\*)").find(response.header("Content-Range").orEmpty())?.groupValues
                    val total = told?.get(2)?.toLongOrNull() ?: 0
                    val input = response.body!!.byteStream()
                    if (told?.get(1)?.toLong() == from && (now.total <= 0 || total <= 0 || total == now.total) && !changed(response) && input.readNBytes(overlap).contentEquals(saved.read(from).use { it.readNBytes(overlap) })) {
                        now = now.copy(total = maxOf(total, now.total), etag = etag(response).ifEmpty { now.etag })
                        note("GOES_ON", "savedBytes=$have total=${now.total}")
                        room(now.total - have)
                        SavedMedia.Writer(part, key, have).use { out -> copy(input, out) }
                        return finished()
                    }
                } else if (response.code != 416) throw Refused(response.code)
            }
            note("GOING_ON_REFUSED", "savedBytes=$have")
        }
        get(link.url, link).use { response ->
            if (!response.isSuccessful) throw Refused(response.code)
            return whole(response, link)
        }
    }

    private fun etag(response: Response) = response.header("ETag").orEmpty().takeUnless { it.startsWith("W/") }.orEmpty()
    private fun changed(response: Response) = etag(response).let { it.isNotEmpty() && now.etag.isNotEmpty() && it != now.etag }

    private fun finished(): Result {
        val bytes = saved.length
        if (now.total in (bytes + 1)..Long.MAX_VALUE) throw IOException("The download ended early")
        if (bytes == 0L) throw NotSavable("The provider sent an empty file.")
        return Result(bytes, now.type, null)
    }

    /** The file from its beginning. What is already here isn't written again, only compared. */
    private suspend fun whole(response: Response, link: PlayLinks.Link): Result {
        val input = response.body!!.byteStream()
        val start = input.readNBytes(8 * 1024)
        val address = response.request.url.toString()
        val text = String(start, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (text.startsWith("#EXTM3U")) {
            if ("#EXT-X-" !in text) throw NotSavable("The provider sent a channel list instead of the film. Refreshing the source may help.")
            val list = String(start + input.readNBytes(8 * 1024 * 1024), Charsets.UTF_8)
            response.close()
            return inParts(link, list to address)
        }
        if (text.contains("<MPD", true) || text.contains("<SmoothStreamingMedia", true)) throw NotSavable("This title comes in a streaming format that can't be downloaded yet (DASH).")
        if (start.isNotEmpty() && start.count { it in 0x20..0x7e || it.toInt() in 9..13 } > start.size * 85 / 100) throw NotSavable("The provider sent a web page or a message instead of the film.")
        val total = response.body!!.contentLength().coerceAtLeast(0)
        val have = saved.length
        now = Known(total, etag(response), typeOf(start, address))
        room(total - have)
        SavedMedia.Writer(part, key, have).use { out ->
            val pieces = java.io.SequenceInputStream(start.inputStream(), input)
            if (have > 0) saved.read().use { old ->
                val buffer = ByteArray(64 * 1024)
                var at = 0L
                while (at < have) {
                    alive()
                    val read = pieces.read(buffer, 0, minOf(buffer.size.toLong(), have - at).toInt())
                    // It ended before what is here: only right when the file is really shorter now.
                    if (read < 0) { if (total == at) out.place(at) else throw IOException("The download ended early"); break }
                    val before = old.readNBytes(read)
                    val same = (0 until read).firstOrNull { it >= before.size || before[it] != buffer[it] } ?: read
                    at += same
                    if (same < read) { note("FILE_CHANGED", "at=$at"); out.place(at); out.write(buffer, same, read - same); break }
                }
            }
            copy(pieces, out)
        }
        return finished()
    }

    private fun alive() { if (stopped.isCompleted) throw Stopped() }

    private fun copy(input: InputStream, out: SavedMedia.Writer) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            alive()
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            tell(out.position, now.total)
        }
    }

    private fun tell(bytes: Long, total: Long) {
        onProgress(bytes, total)
        val time = System.currentTimeMillis()
        if (time - checkedAt > 3_000) { checkedAt = time; room(0) }
    }

    // ---- A title in parts ----

    private suspend fun inParts(link: PlayLinks.Link, first: Pair<String, String>? = null): Result {
        fun playlist(url: String) = get(url, link).use { response ->
            if (!response.isSuccessful) throw Refused(response.code)
            String(response.body!!.byteStream().readNBytes(8 * 1024 * 1024), Charsets.UTF_8) to response.request.url.toString()
        }
        val (text, address) = first ?: playlist(link.url)
        val plan = HlsPlan.of(text, address) { playlist(it) }
        now = Known(type = plan.playlists.last().let { if ("part:0.mp4" in it || "part:0.m4s" in it || "#EXT-X-MAP" in it) "mp4" else "ts" })
        val noted = if (journal.isFile) journal.readLines() else emptyList()
        // The numbers of a journal belong to one playlist; a half line at its end doesn't count.
        val lengths = if (noted.firstOrNull() == plan.mark) noted.drop(1).takeWhile { it.endsWith(";") }.mapNotNull { it.dropLast(1).toLongOrNull() }.toMutableList() else mutableListOf()
        while (lengths.isNotEmpty() && lengths.sum() > saved.length || lengths.size > plan.parts.size) lengths.removeLast()
        journal.parentFile.mkdirs()
        journal.writeText((listOf(plan.mark) + lengths.map { "$it;" }).joinToString("\n", postfix = "\n"))
        note(if (lengths.isEmpty()) "IN_PARTS" else "GOES_ON", "parts=${plan.parts.size} done=${lengths.size}")
        val keys = HashMap<String, ByteArray>()
        val whole = plan.parts.sumOf { it.seconds }
        var seconds = plan.parts.take(lengths.size).sumOf { it.seconds }
        SavedMedia.Writer(part, key, lengths.sum()).use { out ->
            for (next in plan.parts.drop(lengths.size)) {
                val start = out.position
                val cipher = next.key?.let { k ->
                    val secret = keys.getOrPut(k.url) { get(k.url, link).use { if (!it.isSuccessful) throw Refused(it.code); it.body!!.byteStream().readNBytes(17) } }
                    if (secret.size != 16) throw NotSavable("The provider protects this title, so it can't be downloaded.")
                    Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(secret, "AES"), IvParameterSpec(k.iv)) }
                }
                get(next.url, link, next.range).use { response ->
                    if (!response.isSuccessful) throw Refused(response.code)
                    val input = response.body!!.byteStream()
                    if (next.range != null && response.code == 200) input.skipNBytes(next.range.substringAfter('=').substringBefore('-').toLong())
                    var left = if (next.range != null) next.range.substringAfter('=').split('-').let { (a, b) -> b.toLong() - a.toLong() + 1 } else Long.MAX_VALUE
                    val buffer = ByteArray(64 * 1024)
                    while (left > 0) {
                        alive()
                        val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (read < 0) break
                        left -= read
                        val plain = if (cipher == null) null else cipher.update(buffer, 0, read) ?: continue
                        if (plain == null) out.write(buffer, 0, read) else out.write(plain, 0, plain.size)
                        // How large it gets is only known by comparing: so many minutes took so much.
                        tell(out.position, if (seconds > 60 && whole > 0) (start / seconds * whole).toLong().coerceAtLeast(out.position) else 0)
                    }
                    if (next.range != null && left > 0) throw IOException("The download ended early")
                    try { cipher?.doFinal()?.let { out.write(it, 0, it.size) } } catch (error: java.security.GeneralSecurityException) { throw IOException("A part arrived damaged", error) }
                }
                lengths += out.position - start; seconds += next.seconds
                journal.appendText("${lengths.last()};\n")
            }
        }
        return Result(lengths.sum(), now.type, SavedMedia.Parts(plan.playlists, lengths))
    }

    /** By its first bytes, which don't lie; only then by its name. */
    private fun typeOf(start: ByteArray, address: String): String {
        fun at(index: Int, vararg bytes: Int) = bytes.indices.all { start.getOrNull(index + it)?.toInt()?.and(0xFF) == bytes[it] }
        return when {
            at(0, 0x1A, 0x45, 0xDF, 0xA3) -> "mkv"
            at(4, 'f'.code, 't'.code, 'y'.code, 'p'.code) -> "mp4"
            at(0, 0x47) && (start.size <= 188 || at(188, 0x47)) -> "ts"
            at(0, 'R'.code, 'I'.code, 'F'.code, 'F'.code) -> "avi"
            else -> listOf(address.substringBefore('?').substringAfterLast('/').substringAfterLast('.', ""), hint).map { it.lowercase() }.firstOrNull { it in TYPES } ?: "mkv"
        }
    }
    private companion object { val TYPES = setOf("mp4", "m4v", "mkv", "webm", "avi", "mpg", "mpeg", "ts", "mov", "flv", "3gp", "ogv", "wmv", "mp3", "m4a", "aac") }
}
