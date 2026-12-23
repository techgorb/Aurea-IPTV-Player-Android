package com.techgorb.iptv.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.techgorb.iptv.desktop.data.Download
import com.techgorb.iptv.desktop.data.Downloads
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.SavedMedia
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.desktop.player.StreamRelay
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

/** Films and episodes kept on this PC, with a made-up provider that breaks off, forgets and refuses as real ones do. */
class DownloadsTest {
    @get:Rule val temp = TemporaryFolder()
    private val secrets = object : SecretStore { override fun encrypt(plain: String) = plain.reversed(); override fun decrypt(stored: String) = stored.reversed() }
    private val seen = CopyOnWriteArrayList<Pair<String, String?>>()
    private val open = AtomicInteger(); private val most = AtomicInteger()
    private var answer: (HttpExchange) -> Unit = {}
    private lateinit var server: HttpServer
    private lateinit var place: DataFolder
    private lateinit var settings: FileSettings
    private lateinit var library: Library
    private lateinit var source: Source
    private lateinit var log: AppLog
    private var scope = CoroutineScope(SupervisorJob())
    private var downloads: Downloads? = null
    private val at get() = "http://127.0.0.1:${server.address.port}"
    private val film = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + Random(1).nextBytes(3_000_000)

    @Before fun start() {
        CorePlatform.install(DesktopCorePlatform)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
            createContext("/") { e ->
                seen += e.requestURI.toString() to e.requestHeaders.getFirst("Range")
                most.accumulateAndGet(open.incrementAndGet(), ::maxOf)
                try { answer(e) } catch (_: java.io.IOException) { } finally { open.decrementAndGet(); runCatching { e.close() } }
            }
            start()
        }
        place = DataFolder(temp.newFolder(), true); settings = FileSettings(place.settings); log = AppLog(place.logs, settings)
        library = Library(place.database, secrets, settings)
        source = library.save(Source(0, "Home", SourceType.M3U, "$at/list.m3u", "", "", ""))
        begin()
    }
    private fun begin() { scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); downloads = Downloads(library, PlayLinks(settings), settings, place, place.downloads, log, scope, resumeAfter = 300) }
    private fun end() { downloads!!.close(); scope.cancel() }
    @After fun stop() { end(); library.close(); settings.close(); server.stop(0) }

    private fun title(id: String, name: String = "Film $id", kind: Kind = Kind.MOVIE, parent: String = "") = MediaEntry(source.id, id, kind, "1", "Films", name, url = "$at/$id", parentId = parent)
    private fun HttpExchange.whole(data: ByteArray) { sendResponseHeaders(200, data.size.toLong()); responseBody.write(data) }
    private fun HttpExchange.from() = requestHeaders.getFirst("Range")?.substringAfter('=')?.substringBefore('-')?.toInt() ?: 0
    /** Honest about the size, but the connection breaks after [stopAt] bytes. */
    private fun HttpExchange.ranged(data: ByteArray, stopAt: Int = Int.MAX_VALUE, etag: String? = null) {
        val from = from(); if (etag != null) responseHeaders.add("ETag", etag)
        if (requestHeaders.containsKey("Range")) responseHeaders.add("Content-Range", "bytes $from-${data.size - 1}/${data.size}")
        sendResponseHeaders(if (requestHeaders.containsKey("Range")) 206 else 200, (data.size - from).toLong())
        responseBody.write(data, from, minOf(stopAt, data.size - from))
    }
    private fun until(what: String, seconds: Int = 15, check: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (!check()) { if (System.currentTimeMillis() > end) fail("$what: ${downloads!!.list.value.map { "${it.item.id} ${it.state} ${it.bytes} ${it.problem}" }} ${log.run { flush(); read().takeLast(1500) }}"); Thread.sleep(10) }
    }
    private fun state(item: MediaEntry) = downloads!!.of(item)?.state
    private fun ready(item: MediaEntry) { until("$item is ready") { state(item) == Download.State.DONE } }
    private fun bytes(item: MediaEntry, from: Long = 0) = downloads!!.saved(item)!!.read(from).use { it.readBytes() }

    @Test fun keepsAFilmEncryptedAndReadsItFromAnyPlace() {
        answer = { it.ranged(film) }
        val item = title("a"); assertEquals(1, downloads!!.add(listOf(item))); assertEquals("only once", 0, downloads!!.add(listOf(item)))
        ready(item)
        assertArrayEquals(film, bytes(item))
        for (from in listOf(1L, 15, 16, 17, 70_001, film.size - 1L)) assertArrayEquals("$from", film.copyOfRange(from.toInt(), film.size), bytes(item, from))
        val file = downloads!!.fileOf(downloads!!.of(item)!!)
        assertEquals(film.size + SavedMedia.HEAD.toLong(), file.length()); assertTrue(file.name.endsWith(".aurea"))
        assertFalse("nothing of it can be read", String(file.readBytes(), Charsets.ISO_8859_1).contains(String(film.copyOfRange(5000, 5032), Charsets.ISO_8859_1)))
        StreamRelay().use { relay ->
            val stream = relay.open("", emptyMap(), downloads!!.saved(item)); assertTrue(stream.address.endsWith(".mkv"))
            fun get(range: String?) = (URI(stream.address).toURL().openConnection() as HttpURLConnection).run { if (range != null) setRequestProperty("Range", range); Triple(responseCode, inputStream.readBytes(), getHeaderField("Content-Range")) }
            assertArrayEquals(film, get(null).second)
            val (code, part, told) = get("bytes=1000001-1000500")
            assertEquals(206, code); assertEquals("bytes 1000001-1000500/${film.size}", told); assertArrayEquals(film.copyOfRange(1_000_001, 1_000_501), part)
            assertArrayEquals(film.takeLast(9).toByteArray(), get("bytes=-9").second)
        }
        end(); begin()
        assertArrayEquals("also after opening Aurea again", film, bytes(item))
        assertTrue(runBlocking { downloads!!.remove(Download.keyOf(item)) }); assertFalse(file.exists()); assertNull(downloads!!.saved(item))
        assertFalse(at in place.offline.resolve("list.json").readText())
    }

    @Test fun goesOnWhereItBrokeOff() {
        var number = 0
        answer = { it.ranged(film, if (number++ < 3) 700_000 else Int.MAX_VALUE, "\"one\"") }
        val item = title("a"); downloads!!.add(listOf(item)); ready(item)
        assertArrayEquals(film, bytes(item)); assertEquals(4, seen.size)
        assertEquals("a little of it again, to compare", listOf(true, true, true), seen.drop(1).map { it.second!!.substringAfter('=').removeSuffix("-").toInt() > 0 })
    }

    @Test fun aServerThatOnlyStartsFromTheBeginning() {
        var number = 0
        answer = { e -> if (number++ == 0) { e.sendResponseHeaders(200, film.size.toLong()); e.responseBody.write(film, 0, 1_500_000) } else e.whole(film) }
        val item = title("a"); downloads!!.add(listOf(item)); ready(item)
        assertArrayEquals(film, bytes(item)); assertEquals(2, seen.size)
    }

    @Test fun anotherFileUnderTheSameAddressIsNeverMixedIn() {
        val other = film.copyOf().also { it[600_000] = (it[600_000] + 1).toByte(); Random(2).nextBytes(it, 1_000_000) }
        for ((id, ranges) in listOf("a" to true, "b" to false)) {
            var number = 0
            answer = { e -> if (number++ == 0) e.ranged(film, 1_500_000) else if (ranges) e.ranged(other) else e.whole(other) }
            val item = title(id); downloads!!.add(listOf(item)); ready(item)
            assertArrayEquals("ranges=$ranges", other, bytes(item))
        }
    }

    @Test fun tellsWhatCanNotBeSaved() {
        answer = { e -> when (e.requestURI.path) {
            "/web" -> e.whole("<html><body>Please log in to go on with this.</body></html>".toByteArray())
            "/live" -> e.whole("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\n1.ts\n".toByteArray())
            "/drm" -> e.whole("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://1\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n#EXTINF:6,\n1.ts\n#EXT-X-ENDLIST\n".toByteArray())
            "/gone" -> { e.sendResponseHeaders(404, -1) }
            else -> e.ranged(film)
        } }
        val all = listOf("web", "live", "drm", "good").map(::title); downloads!!.add(all)
        ready(all[3])
        assertEquals(listOf("web page", "live stream", "DRM"), all.take(3).mapIndexed { i, it -> assertEquals(Download.State.FAILED, state(it)); listOf("web page", "live stream", "DRM")[i].takeIf { words -> words in downloads!!.of(it)!!.problem } })
        downloads!!.add(listOf(title("gone"))); until("gone") { state(title("gone")) == Download.State.FAILED }
        assertTrue(downloads!!.of(title("gone"))!!.problem.contains("doesn't have this title"))
        assertFalse("127.0.0.1" in log.run { flush(); read() })
    }

    @Test fun aBusyAccountIsAskedAgainLaterAndTheNextOneGoesOn() {
        answer = { e -> if (e.requestURI.path == "/busy") e.sendResponseHeaders(458, -1) else e.ranged(film) }
        val busy = title("busy"); val next = title("next"); downloads!!.add(listOf(busy, next)); ready(next)
        downloads!!.of(busy)!!.run { assertEquals(Download.State.WAITING, state); assertTrue(problem, "another device" in problem); assertTrue(retryAt > System.currentTimeMillis()) }
        answer = { it.ranged(film) }
        downloads!!.resume(Download.keyOf(busy)); ready(busy)
    }

    /** A slow film: 3 MB in small pieces. */
    private fun slowly(e: HttpExchange) {
        val from = e.from(); if (from > 0) e.responseHeaders.add("Content-Range", "bytes $from-${film.size - 1}/${film.size}")
        e.sendResponseHeaders(if (from > 0) 206 else 200, (film.size - from).toLong())
        for (i in from until film.size step 30_000) { e.responseBody.write(film, i, minOf(30_000, film.size - i)); e.responseBody.flush(); Thread.sleep(10) }
    }

    @Test fun oneAtATimeAndNoneWhileWatching() {
        answer = ::slowly
        val (one, two) = listOf(title("1"), title("2")); downloads!!.add(listOf(one, two))
        until("it runs") { downloads!!.of(one)!!.bytes > 0 }
        downloads!!.watching(true)
        until("the connection is free", 2) { open.get() == 0 }
        Thread.sleep(500); assertEquals(0, open.get()); assertEquals(Download.State.WAITING, state(one)); until("it says why") { downloads!!.waitingFor.value == "Starts when you stop watching" }
        downloads!!.watching(false)
        until("it goes on") { open.get() == 1 }
        assertTrue("from where it was", seen.last().second != null)
        downloads!!.pause(Download.keyOf(one)); until("the next one") { state(two) == Download.State.RUNNING }
        downloads!!.watching(true); downloads!!.watching(false)
        ready(two)
        Thread.sleep(400); assertEquals("paused by the user stays paused", Download.State.PAUSED, state(one))
        end(); begin(); assertEquals(Download.State.PAUSED, state(one))
        downloads!!.resume(Download.keyOf(one)); ready(one)
        assertArrayEquals(film, bytes(one)); assertEquals("one connection", 1, most.get())
    }

    @Test fun cancellingLeavesNothing() {
        answer = ::slowly
        val item = title("1"); downloads!!.add(listOf(item)); until("it runs") { downloads!!.of(item)!!.bytes > 0 }
        runBlocking { downloads!!.remove(Download.keyOf(item)) }
        until("files are gone") { place.downloads.listFiles()!!.isEmpty() && place.offline.listFiles().orEmpty().none { it.name.startsWith("aurea") } }
        downloads!!.add(listOf(item)); until("again") { downloads!!.of(item)!!.bytes > 0 }
        end(); begin()
        ready(item); assertArrayEquals("goes on after closing Aurea", film, bytes(item))
    }

    @Test fun cancellingInTheVeryLastMomentLeavesNothing() {
        val gate = java.util.concurrent.CountDownLatch(1)
        answer = { gate.await(); it.whole(film.copyOf(200_000)) }
        val item = title("1"); downloads!!.add(listOf(item)); until("it runs") { state(item) == Download.State.RUNNING }
        // It finishes between the moment the user cancels and the moment that is dealt with.
        downloads!!.beforeRemoving = { gate.countDown(); until("it is ready") { state(item) == Download.State.DONE } }
        runBlocking { downloads!!.remove(Download.keyOf(item)) }
        until("files are gone", 4) { place.downloads.listFiles()!!.isEmpty() }
        assertEquals(emptyList<Download>(), downloads!!.list.value)
    }

    @Test fun ordinaryFilesHaveOrdinaryNames() {
        answer = { it.ranged(film) }
        downloads!!.encrypt = false
        val show = title("show", "A/B: the \"Show\"?", Kind.SERIES)
        val one = title("e1", "S01E01", Kind.SERIES, "show"); val twin = title("e2", "S01E01", Kind.SERIES, "show"); val movie = title("m", "CON")
        downloads!!.add(listOf(one, twin), show); downloads!!.add(listOf(movie)); ready(movie)
        val names = place.downloads.walk().filter { it.isFile }.map { it.relativeTo(place.downloads).invariantSeparatorsPath }.toSet()
        assertEquals(setOf("A B the Show/S01E01.mkv", "A B the Show/S01E01 (2).mkv", "Title CON.mkv"), names)
        assertArrayEquals(film, File(place.downloads, "A B the Show/S01E01.mkv").readBytes()); assertArrayEquals(film, bytes(twin))
        runBlocking { listOf(one, twin).forEach { downloads!!.remove(Download.keyOf(it)) } }
        assertEquals(listOf("Title CON.mkv"), place.downloads.list()!!.toList())
        File(place.downloads, "Title CON.mkv").delete(); downloads!!.look()
        assertEquals(setOf(Download.keyOf(movie)), downloads!!.missing.value); assertNull(downloads!!.saved(movie))
    }

    @Test fun aTitleInPartsWithSoundApartKeysAndPiecesOfOneFile() {
        val key = Random(3).nextBytes(16)
        fun sealed(data: ByteArray, number: Int) = Cipher.getInstance("AES/CBC/PKCS5Padding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16).also { it[15] = number.toByte() })); doFinal(data) }
        val video = (0..3).map { Random(10 + it).nextBytes(200_000 + it) }; val sound = Random(20).nextBytes(90_000)
        var refuse = true; var token = 1
        answer = { e -> val path = e.requestURI.path; when {
            path == "/film" -> { token++; e.responseHeaders.add("Location", "/v/$token/master.m3u8"); e.sendResponseHeaders(302, -1) }
            !path.startsWith("/v/$token/") -> e.sendResponseHeaders(403, -1)
            path.endsWith("master.m3u8") -> e.whole("""#EXTM3U
                |#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="Hindi",LANGUAGE="hi",URI="sound.m3u8"
                |#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="other",NAME="No",URI="no.m3u8"
                |#EXT-X-STREAM-INF:BANDWIDTH=100,AUDIO="a"
                |small.m3u8
                |#EXT-X-STREAM-INF:BANDWIDTH=900,CODECS="avc1,mp4a",AUDIO="a"
                |big.m3u8
                |""".trimMargin().toByteArray())
            path.endsWith("big.m3u8") -> e.whole(("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-KEY:METHOD=AES-128,URI=\"the.key\"\n" + (0..3).joinToString("") { "#EXTINF:6.0,\n$it.ts\n" } + "#EXT-X-ENDLIST\n").toByteArray())
            path.endsWith("sound.m3u8") -> e.whole("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\n#EXT-X-BYTERANGE:40000@0\nall.aac\n#EXTINF:6,\n#EXT-X-BYTERANGE:50000\nall.aac\n#EXT-X-ENDLIST\n".toByteArray())
            path.endsWith("the.key") -> e.whole(key)
            path.endsWith("all.aac") -> { val (a, b) = e.requestHeaders.getFirst("Range").substringAfter('=').split('-').map { it.toInt() }; e.responseHeaders.add("Content-Range", "bytes $a-$b/90000"); e.sendResponseHeaders(206, b - a + 1L); e.responseBody.write(sound, a, b - a + 1) }
            // In the middle the link runs out: everything goes on with a new one.
            path.endsWith("2.ts") && refuse -> { refuse = false; token++; e.sendResponseHeaders(403, -1) }
            else -> path.substringAfterLast('/').substringBefore('.').toInt().let { e.whole(sealed(video[it], 7 + it)) }
        } }
        val item = title("film"); downloads!!.add(listOf(item)); ready(item)
        assertEquals("no part twice", 1, seen.count { it.first.endsWith("/0.ts") })
        server.stop(0)
        StreamRelay().use { relay ->
            val stream = relay.open("", emptyMap(), downloads!!.saved(item)); val home = stream.address.substringBefore("/s/")
            fun get(url: String) = URI(url).toURL().readBytes()
            val master = String(get(stream.address)); assertFalse(master, "no.m3u8" in master || "small" in master); assertTrue("NAME=\"Hindi\"" in master)
            val list = String(get(home + master.lines().last { it.startsWith("/c/") }))
            assertFalse(list, "KEY" in list)
            val got = list.lines().filter { it.startsWith("/c/") }.map { get(home + it) }
            video.forEachIndexed { i, it -> assertArrayEquals("part $i", it, got[i]) }
            val voice = String(get(home + Regex("URI=\"([^\"]+)\"").find(master)!!.groupValues[1])).lines().filter { it.startsWith("/c/") }.map { get(home + it) }
            assertArrayEquals(sound, voice[0] + voice[1])
        }
    }

    @Test fun deletesWhatWasWatchedLongAgoIfWanted() {
        answer = { it.ranged(film) }
        val items = listOf("old", "new", "playing").map(::title); downloads!!.add(items); items.forEach(::ready)
        val memory = WatchMemory(FileSettings(File(temp.root, "h.json")))
        items.forEach { memory.save(it, 99_000, 100_000, System.currentTimeMillis() - if (it.id == "new") 1000 else 13 * 3_600_000L); assertTrue(memory.isWatched(it)) }
        runBlocking { downloads!!.sweep(memory, null) }; assertEquals("off at first", 3, downloads!!.list.value.size)
        downloads!!.deleteWatched = true
        runBlocking { downloads!!.sweep(memory, items[2]) }
        assertEquals(listOf("new", "playing"), downloads!!.list.value.map { it.item.id })
    }

    @Test fun theHoursForDownloading() {
        fun wait(hour: Int, minute: Int, start: Int, end: Int) = Downloads.untilSlot(LocalDateTime.of(2026, 1, 2, hour, minute), start, end) / 60_000
        assertEquals(0, wait(3, 0, 1, 7)); assertEquals(90, wait(23, 30, 1, 7)); assertEquals(18 * 60, wait(7, 0, 1, 7))
        assertEquals(0, wait(23, 0, 22, 6)); assertEquals(0, wait(5, 59, 22, 6)); assertEquals(16 * 60, wait(6, 0, 22, 6)); assertEquals(0, wait(12, 0, 5, 5))
    }

    @Test fun aNewFolderStillFindsTheFilmsOfTheOldOne() {
        answer = { it.ranged(film) }
        val item = title("a"); downloads!!.add(listOf(item)); ready(item); end(); library.close(); settings.close()
        val old = File(temp.newFolder(), "data"); place.root.copyRecursively(old)
        val exe = File(temp.newFolder(), "Aurea.exe"); val local = temp.newFolder()
        File(local, "Aurea").mkdirs(); File(local, "Aurea/last-folder.txt").writeText(old.path)
        place = DataFolder.choose(exe, local.path, temp.root.path)
        settings = FileSettings(place.settings); library = Library(place.database, secrets, settings); begin()
        assertArrayEquals(film, bytes(item)); assertEquals(File(old, "downloads"), downloads!!.fileOf(downloads!!.of(item)!!).parentFile)
    }
}
