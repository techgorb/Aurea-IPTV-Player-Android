import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlin.coroutines.*

private fun <T> running(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>) {result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    val source=Source(9,"Portal",SourceType.STALKER,"http://tv.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    Network.reset();Network.hugeEpisodeSeason=true;Network.episodeReportedTotal=40;Network.repeatEpisodePage=true
    val provider=StalkerProvider(source)
    val series=MediaEntry(source.id,"1200",Kind.SERIES,"5","Drama","Daily Show",stalkerMeta="{\"module\":\"vod\"}")
    val season=StalkerSeason("7","Season 7",7)
    val pages=mutableListOf<StalkerProvider.EpisodePageBatch>()
    val all=running { provider.episodesWithPages(series,season) {pages.add(it)} }
    check(pages.size==60){"Expected 60 provider pages, got ${pages.size}"}
    check(pages[0].totalItems==40 && pages[0].pageSize==20) {"Test fixture should expose an under-reported provider total"}
    check(pages[0].entries.size==20 && pages[0].entries[0].name=="Episode 1200")
    check(pages[1].entries[0].name=="Episode 1180")
    check(all.size==1200 && all.last().name=="Episode 1")
    check(all.map {it.uid}.distinct().size==1200)
    val pageRequests=Network.calls.filter {it.url.contains("movie_id=1200") && it.url.contains("action=get_ordered_list")}
    check(pageRequests.size==61) {"Expected one repeated terminal page probe, got ${pageRequests.size}"}
    check(pageRequests.none {it.url.contains("p=62")})
    println("PASS: 1200 episodes in 60 pages despite provider total under-reporting 40; repeated page stopped safely; IDs preserved")

    // TiviMate-style fast path: the logical total is available after page one,
    // and the caller can request the final page directly without scanning p=2..59.
    Network.reset();Network.hugeEpisodeSeason=true;Network.episodeReportedTotal=40;Network.repeatEpisodePage=true
    val lazyProvider=StalkerProvider(source)
    val firstLazy=running {lazyProvider.episodePage(series,season,1)}
    check(firstLazy!=null && firstLazy.totalItems==40 && firstLazy.pageSize==20)
    check(firstLazy!!.entries.size==20 && firstLazy.module=="vod")
    val lastLazy=running {lazyProvider.episodePage(series,season,60,firstLazy.module)}
    check(lastLazy!=null && lastLazy.entries.size==20 && lastLazy.entries.first().name=="Episode 20")
    val lazyPageCalls=Network.calls.filter {it.url.contains("movie_id=1200") && it.url.contains("action=get_ordered_list")}
    check(lazyPageCalls.size==2) {"Lazy page lookup must request only page 1 and explicitly requested page 60; got ${lazyPageCalls.size}"}
    check(lazyPageCalls.any {it.url.contains("p=1")})
    check(lazyPageCalls.any {it.url.contains("p=60")})
    println("PASS: long-series lazy endpoint exposes provider count after page 1 and fetches page 60 directly in two requests")

    // Captured TiviMate long-series shape: 1,391 episodes, 14 rows per page.
    // Page 1 exposes the full logical count immediately; page 100 is directly
    // addressable and contains the oldest five playable episode records.
    Network.reset();Network.hugeEpisodeSeason=true
    Network.episodeFixtureCount=1391;Network.episodeFixturePageSize=14
    Network.episodeReportedTotal=1391;Network.repeatEpisodePage=false
    val capturedProvider=StalkerProvider(source)
    val capturedFirst=running {capturedProvider.episodePage(series,season,1)}
    check(capturedFirst!=null && capturedFirst.totalItems==1391 && capturedFirst.pageSize==14)
    check(capturedFirst!!.entries.size==14 && capturedFirst.entries.first().name=="Episode 1391")
    val capturedLast=running {capturedProvider.episodePage(series,season,100,capturedFirst.module)}
    check(capturedLast!=null && capturedLast.entries.size==5)
    check(capturedLast!!.entries.first().name=="Episode 5" && capturedLast.entries.last().name=="Episode 1")
    val capturedCalls=Network.calls.filter {it.url.contains("movie_id=1200") && it.url.contains("action=get_ordered_list")}
    check(capturedCalls.size==2) {"The captured first and last page must be directly addressable; calls=${capturedCalls.size}"}
    println("PASS: captured TiviMate pattern — 1,391 virtual episodes, 14 per page, final page 100 directly playable")

    // Full warm-up should be capable of filling all 1,391 actual IDs without
    // imposing a sequential wait before the virtual RecyclerView becomes usable.
    Network.reset();Network.hugeEpisodeSeason=true
    Network.episodeFixtureCount=1391;Network.episodeFixturePageSize=14
    Network.episodeReportedTotal=1391;Network.repeatEpisodePage=false
    val fullProvider=StalkerProvider(source)
    val fullPages=mutableListOf<StalkerProvider.EpisodePageBatch>()
    val fullList=running {fullProvider.episodesWithPages(series,season) {fullPages.add(it)} }
    check(fullPages.size==100) {"Expected 100 real data pages, got ${fullPages.size}"}
    check(fullList.size==1391 && fullList.map {it.uid}.distinct().size==1391)
    check(fullList.first().name=="Episode 1391" && fullList.last().name=="Episode 1")
    println("PASS: complete 1,391 episode enumeration — 100 provider pages, 1,391 distinct playable identities")

    // Some Stalker forks answer the primary VOD page one correctly but ignore
    // p=2. The resolver must retry through the dedicated Series route rather
    // than permanently truncating all remaining virtual slots.
    Network.reset();Network.fallbackEpisodePaging=true
    val fallbackProvider=StalkerProvider(source)
    val fallbackFirst=running {fallbackProvider.episodePage(series,season,1)}
    check(fallbackFirst!=null && fallbackFirst.module=="vod")
    val fallbackSecond=running {fallbackProvider.episodePage(series,season,2,fallbackFirst.module)}
    check(fallbackSecond!=null && fallbackSecond.module=="series")
    check(fallbackSecond!!.entries.first().name=="Episode 14")
    check(Network.calls.any {it.url.contains("type=vod") && it.url.contains("p=2")})
    check(Network.calls.any {it.url.contains("type=series") && it.url.contains("p=2")})
    println("PASS: ignored Stalker p= cursor falls back from vod to the validated series route")
}
