import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*

fun <T> runSuspend(block: suspend () -> T): T {
    var outcome: Result<T>? = null
    block.startCoroutine(object : Continuation<T> {
        override val context: CoroutineContext = EmptyCoroutineContext
        override fun resumeWith(result: Result<T>) { outcome = result }
    })
    return outcome!!.getOrThrow()
}
fun main() {
    check(SourceType.STALKER.name == "STALKER")
    // A valid Xtream output=ts playlist must be accepted even when the portal
    // labels it with a media/login/JSON MIME type; real errors remain rejected.
    val m3uBody = "#EXTM3U\n#EXTINF:-1,Channel\nhttp://provider.test/live/1.ts\n"
    check(M3uResponsePolicy.looksLikePlaylistText(m3uBody))
    check(!M3uResponsePolicy.isSingleTransportStream("video/mp2t", m3uBody))
    check(!M3uResponsePolicy.isHtmlLoginResponse("text/html", m3uBody))
    check(!M3uResponsePolicy.isJsonErrorResponse("application/json", m3uBody))
    check(M3uResponsePolicy.isHtmlLoginResponse("text/html", "<html><form>Login</form></html>"))
    check(M3uResponsePolicy.isSingleTransportStream("video/mp2t", "\u0000\u0012\u0047"))
    check(M3uResponsePolicy.isJsonErrorResponse("application/json", "{\"error\":true}"))
    check(M3uProvider.classify("http://host/live/1.ts",emptyMap(),-1,"News","auto") == Kind.LIVE)
    check(M3uProvider.classify("http://host/movie/1/2/3.mp4",emptyMap(),-1,"Movie","auto") == Kind.MOVIE)
    check(M3uProvider.classify("http://host/series/1/2/3.mp4",emptyMap(),-1,"Show S01E01","auto") == Kind.SERIES)
    check(M3uProvider.classify("http://host/live/1.ts",emptyMap(),5,"News","auto") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/live/channel.mp4",emptyMap(),-1,"News HD","auto") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/live/channel.mkv",emptyMap(),-1,"News HD","auto") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/live/channel.mp4",emptyMap(),1800,"News HD","auto") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/movie/film.mp4",emptyMap(),-1,"A Film","auto") == Kind.MOVIE)
    check(M3uProvider.classify("https://cdn.example/series/show/episode.mkv",emptyMap(),-1,"Show S01E01","auto") == Kind.SERIES)
    check(M3uProvider.classify("https://cdn.example/path/title.mp4",mapOf("group-title" to "Movies"),-1,"A Film","auto") == Kind.MOVIE)
    check(M3uProvider.classify("https://cdn.example/path/title.mkv",emptyMap(),-1,"A Film","auto") == Kind.MOVIE)
    check(M3uProvider.classify("https://cdn.example/path/episode.mp4",mapOf("group-title" to "Drama Series"),-1,"Series name","auto") == Kind.SERIES)
    check(M3uProvider.classify("https://cdn.example/live/channel.m3u8",mapOf("group-title" to "News"),-1,"News HD","auto") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/v/film",mapOf("tvg-type" to "movie"),-1,"A Film","auto") == Kind.MOVIE)
    check(M3uProvider.classify("https://cdn.example/v/ep",mapOf("group-title" to "TV Shows"),-1,"Show 1x02","auto") == Kind.SERIES)
    check(M3uProvider.classify("https://cdn.example/live/news.ts", emptyMap(), -1, "News", "vod") == Kind.LIVE)
    check(M3uProvider.classify("https://cdn.example/unknown/film", emptyMap(), -1, "Film", "vod") == Kind.MOVIE)
    Network.mockPlaylist = """#EXTM3U
#EXTINF:-1 tvg-id="n1" group-title="News, Local" tvg-logo="https://example.com/n.png",News One
https://provider.test/live/news.ts
#EXTINF:0 media-type="movie" group-title="Films",Film
https://provider.test/movie/film.mp4
#EXTINF:0 media-type="series" group-title="Shows",Show S01E02
https://provider.test/series/episode.mp4
"""
    val batches=mutableListOf<MediaEntry>()
    val source=Source(7,"Test",SourceType.M3U,"https://provider.test/list.m3u")
    val n=runSuspend { M3uProvider.import(source) { batches.addAll(it) } }
    check(n == 3)
    check(batches.size==4)
    check(batches[0].categoryName=="News, Local")
    check(batches[0].kind==Kind.LIVE)
    check(batches[1].kind==Kind.MOVIE)
    check(batches[2].kind==Kind.SERIES && batches[2].parentId.isEmpty())
    check(batches[2].name=="Show")
    check(batches[3].kind==Kind.SERIES && batches[3].parentId=="Show")
    check(Network.lastFollowRedirects && !Network.lastAllowInsecureHttp)

    // Not all M3U providers use group-title. Preserve alternate category keys
    // instead of collapsing those channels into the generic General group.
    Network.mockPlaylist = """#EXTM3U
#EXTINF:-1 group="Spanish TV",Spanish One
https://provider.test/live/spanish.ts
#EXTINF:-1 category="Sports HD",Sports One
https://provider.test/live/sports.ts
"""
    val alternateGroups=mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source) { alternateGroups.addAll(it) } } == 2)
    check(alternateGroups.map { it.categoryName } == listOf("Spanish TV", "Sports HD"))

    // Moving a title between display groups must preserve its stable identity.
    Network.mockPlaylist = "#EXTM3U\n#EXTINF:-1 group-title=\"Sports\",Same Channel\nhttps://provider.test/live/same.ts\n"
    val firstGroup = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source) { firstGroup.addAll(it) } } == 1)
    Network.mockPlaylist = "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Same Channel\nhttps://provider.test/live/same.ts\n"
    val secondGroup = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source) { secondGroup.addAll(it) } } == 1)
    check(firstGroup.single().uid == secondGroup.single().uid)
    check(firstGroup.single().categoryName != secondGroup.single().categoryName)

    // When a source URL redirects to a different playlist directory, relative
    // stream URLs must resolve against the final response URL, not the old URL.
    Network.mockPlaylist = "#EXTM3U\n#EXTINF:-1,Redirected channel\nmedia/channel.m3u8\n"
    Network.responseUrl = "https://cdn.example/library/current/list.m3u"
    val redirected = mutableListOf<MediaEntry>()
    val redirectedSource = source.copy(server="https://origin.example/start.m3u", followRedirects=true, allowInsecureHttp=true)
    check(runSuspend { M3uProvider.import(redirectedSource) { redirected.addAll(it) } } == 1)
    check(redirected.single().url == "https://cdn.example/library/current/media/channel.m3u8")
    check(Network.lastFollowRedirects && Network.lastAllowInsecureHttp)

    // Xtream-compatible playlist export URLs commonly end in output=ts. The
    // uppercase TS variant must be normalized without losing credentials/query
    // parameters, and must still be parsed as an M3U playlist rather than a video.
    Network.mockPlaylist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"sports\" group-title=\"Sports\",Sports HD\nhttps://provider.test/live/user/pass/77.ts\n"
    val xtreamM3u = source.copy(server="https://provider.test/get.php?username=demo%40mail.test&password=p%2Bss&type=m3u_plus&output=TS")
    val tsEntries = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(xtreamM3u) { tsEntries.addAll(it) } } == 1)
    check(Network.lastUrl == "https://provider.test/get.php?username=demo%40mail.test&password=p%2Bss&type=m3u_plus&output=ts")
    check(Network.lastHeaders["Accept"] == "*/*")
    check(Network.lastHeaders.keys.none { it.equals("User-Agent", true) })
    check(tsEntries.single().kind == Kind.LIVE && tsEntries.single().url.endsWith("77.ts"))

    // Same provider credentials can be represented as either a complete get.php
    // M3U URL or an Xtream server root + separate credentials. Use synthetic data.
    Network.mockPlaylist = """#EXTM3U
#EXTINF:-1 group-title="VOD Movies",Sample Movie
http://provider.test/movie/demo-user/demo-pass/9001.ts
#EXTINF:-1 group-title="Series",Sample Show S01E01
http://provider.test/series/demo-user/demo-pass/9002.ts
#EXTINF:-1 group-title="News",Sample News
http://provider.test/live/demo-user/demo-pass/9003.ts
"""
    val pairedUrl = source.copy(server="http://provider.test/get.php?username=demo-user&password=demo-pass&type=m3u_plus&output=ts", allowInsecureHttp=true)
    val pairedEntries = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(pairedUrl) { pairedEntries.addAll(it) } } == 3)
    check(pairedEntries.map { it.kind } == listOf(Kind.MOVIE, Kind.SERIES, Kind.SERIES, Kind.LIVE))
    check(pairedEntries[1].parentId.isEmpty() && pairedEntries[2].parentId == "Sample Show")
    check(Network.lastUrl == pairedUrl.server)
    check(Network.lastHeaders.keys.none { it.equals("User-Agent", true) })
    val headerEndpoint = PlaylistUrls.normalizeM3uEndpoint("https://provider.test/get.php?type=m3u_plus&output=TS|User-Agent=IPTV%20Player")
    check(headerEndpoint == "https://provider.test/get.php?type=m3u_plus&output=ts|User-Agent=IPTV+Player")

    // M3U files may be UTF-8 or UTF-16 even when a BOM is omitted.
    check(PlaylistTextReader.detect(byteArrayOf(0x23, 0x00, 0x45, 0x00, 0x58, 0x00, 0x54, 0x00)) == java.nio.charset.StandardCharsets.UTF_16LE)
    check(PlaylistTextReader.detect(byteArrayOf(0x00, 0x23, 0x00, 0x45, 0x00, 0x58, 0x00, 0x54)) == java.nio.charset.StandardCharsets.UTF_16BE)
    check(PlaylistTextReader.detect(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 0x23, 0x45)) == java.nio.charset.StandardCharsets.UTF_8)
    val utf16Playlist = "#EXTM3U\n#EXTINF:-1,UTF16 Channel\nhttps://provider.test/live/utf16.ts\n"
        .toByteArray(java.nio.charset.StandardCharsets.UTF_16LE)
    val utf16Rows = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.importStream(source, java.io.ByteArrayInputStream(utf16Playlist)) { utf16Rows.addAll(it) } } == 1)
    check(utf16Rows.single().name == "UTF16 Channel")

    // A single Android document grant cannot resolve a sibling-relative stream
    // path. Validate that Source Test warns before import and that import refuses
    // to store a content:// URI which would never be a playable media address.
    val localPlaylistAbsolute = "#EXTM3U\n#EXTINF:-1,Local playlist item\nhttps://cdn.example/live/item.ts\n"
        .toByteArray(Charsets.UTF_8)
    check(M3uProvider.probeStream(java.io.ByteArrayInputStream(localPlaylistAbsolute))
        .contains("contains media entries"))
    val localPlaylistRelative = "#EXTM3U\n#EXTINF:-1,Relative item\nstreams/item.ts\n"
        .toByteArray(Charsets.UTF_8)
    check(M3uProvider.probeStream(java.io.ByteArrayInputStream(localPlaylistRelative))
        .contains("relative stream paths"))
    var rejectedRelativeLocal = false
    try {
        runSuspend {
            M3uProvider.importStream(source.copy(server="content://provider/document/1"),
                java.io.ByteArrayInputStream(localPlaylistRelative)) { }
        }
    } catch (_: java.io.IOException) { rejectedRelativeLocal = true }
    check(rejectedRelativeLocal)
    val localAbsoluteRows = mutableListOf<MediaEntry>()
    check(runSuspend {
        M3uProvider.importStream(source.copy(server="content://provider/document/1"),
            java.io.ByteArrayInputStream(localPlaylistAbsolute)) { localAbsoluteRows.addAll(it) }
    } == 1)
    check(localAbsoluteRows.single().url == "https://cdn.example/live/item.ts")

    // Source mode is a filter, not a blanket reclassification. EXTGRP is also
    // used for VOD/Series inference, and bare relative media URLs are supported.
    Network.mockPlaylist = """#EXTM3U
#EXTINF:-1 tvg-type="live",News
https://provider.test/live/news.ts
#EXTINF:-1 group-title="Movies",Film
https://provider.test/movie/film.mp4
"""
    val liveOnly = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source.copy(m3uMode="live")) { liveOnly.addAll(it) } } == 1)
    check(liveOnly.single().kind == Kind.LIVE)
    val vodOnly = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source.copy(m3uMode="vod")) { vodOnly.addAll(it) } } == 1)
    check(vodOnly.single().kind == Kind.MOVIE)
    Network.responseUrl = null
    Network.mockPlaylist = "#EXTM3U\nmedia/relative.ts\n"
    val relativeRows = mutableListOf<MediaEntry>()
    val relativeSource = source.copy(server="https://provider.test/lists/index.m3u")
    check(runSuspend { M3uProvider.import(relativeSource) { relativeRows.addAll(it) } } == 1)
    check(relativeRows.single().url == "https://provider.test/lists/media/relative.ts")

    // Minimal URL-only lists, EXTGRP, VLC request-header options and EXTHTTP
    // JSON headers are all retained at item scope.
    Network.mockPlaylist = """#EXTM3U
#EXTGRP:Sports
#EXTVLCOPT:http-user-agent=Custom Player/1.0
#EXTVLCOPT:http-referrer=https://ref.example/
https://cdn.example/live/sports.ts
#EXTHTTP:{"Cookie":"session=demo","Origin":"https://origin.example"}
https://cdn.example/live/news.ts
"""
    val minimal = mutableListOf<MediaEntry>()
    check(runSuspend { M3uProvider.import(source) { minimal.addAll(it) } } == 2)
    check(minimal[0].categoryName == "Sports")
    val firstHeaders = PlaylistUrls.parse(minimal[0].url).headers
    check(firstHeaders["User-Agent"] == "Custom Player/1.0")
    check(firstHeaders["Referer"] == "https://ref.example/")
    val secondHeaders = PlaylistUrls.parse(minimal[1].url).headers
    check(secondHeaders["Cookie"] == "session=demo")
    check(secondHeaders["Origin"] == "https://origin.example")

    // The estimator must not produce an ETA for unknown totals, or a stale speed
    // after the byte counter stops advancing.
    val estimator = com.techgorb.iptv.nativeapp.data.DownloadRateEstimator(staleAfterMs = 2_000L)
    estimator.reset(0L, 1_000L)
    val rate = estimator.sample(1_000_000L, 2_000_000L, 2_000L)
    check(rate.bytesPerSecond > 0L && rate.etaSeconds >= 0L)
    val unknownEta = estimator.sample(1_500_000L, 0L, 2_500L)
    check(unknownEta.etaSeconds == -1L)
    val stale = estimator.sample(1_500_000L, 0L, 5_000L)
    check(stale.bytesPerSecond == 0L && stale.etaSeconds == -1L)

    println("PASS: Kotlin native models, streamed M3U parsing, redirects, TS playlist export normalization and source settings")
}
