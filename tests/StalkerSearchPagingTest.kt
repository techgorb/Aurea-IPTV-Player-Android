import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*

private fun <T> run(block:suspend()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(resultValue:Result<T>) {result=resultValue}
    })
    return result!!.getOrThrow()
}

fun main() {
    Network.reset()
    Network.longPagedSearchVod=true
    val provider=StalkerProvider(Source(1,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    val found=LinkedHashSet<String>()
    for(page in 1..7) {
        val response=run {provider.searchVodPage("vod","Orbit",page)}
        check(response.rawCount==14) {"Missing provider search page $page"}
        check(response.entries.size==14) {"Missing classified results on page $page"}
        check(response.hasMore==(page<7)) {"Incorrect continuation on page $page"}
        response.entries.forEach{found.add("${it.kind}:${it.uid}")}
    }
    check(found.size==98) {"Expected 98 searchable titles across seven pages, got ${found.size}"}
    check(Network.calls.any{it.url.contains("search=Orbit") && it.url.contains("p=7")})
    Network.reset()
    Network.unfilteredPagedSearchVod=true
    val irrelevant=StalkerProvider(Source(2,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    val first=run {irrelevant.searchVodPage("vod","Orbit",1)}
    check(first.rawCount==14 && first.entries.isEmpty() && first.hasMore)
    // The Browser's remote search cursor stops after two consecutive nonmatching pages,
    // showing an explicit 'provider search may be incomplete' notice.
    val second=run {irrelevant.searchVodPage("vod","Orbit",2)}
    check(second.rawCount==14 && second.entries.isEmpty())
    Network.reset()
    Network.tivimatePushpaSearch=true
    val pushpaProvider=StalkerProvider(Source(3,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    val pushpaMovies=LinkedHashSet<String>()
    val pushpaSeries=LinkedHashSet<String>()
    var pageHasMore=true
    for(page in 1..4) {
        val response=run {pushpaProvider.searchVodPage("vod","pushpa",page,"0")}
        response.entries.filter {it.kind==Kind.MOVIE}.forEach {pushpaMovies.add(it.uid)}
        response.entries.filter {it.kind==Kind.SERIES}.forEach {pushpaSeries.add(it.uid)}
        pageHasMore=response.hasMore
        check(response.rawCount==if(page<4)14 else 9)
        check(response.reportedTotal==51)
        check(response.entries.all {it.name.contains("Pushpa",ignoreCase=true)})
    }
    check(pushpaMovies.size+pushpaSeries.size==51) {"Expected all 51 Pushpa matches across both result groups; got ${pushpaMovies.size+pushpaSeries.size}"}
    check(pushpaMovies.isNotEmpty() && pushpaSeries.isNotEmpty()) {"Global VOD search must classify both Movies and Series"}
    check(!pageHasMore)
    val globalCalls=Network.calls.filter {it.url.contains("search=pushpa") && it.url.contains("action=get_ordered_list") }
    check(globalCalls.size==4) {"Expected one global VOD request per page, got ${globalCalls.size}"}
    check(globalCalls.all {it.url.contains("type=vod") && it.url.contains("category=0") && it.url.contains("sortby=name")})
    check(globalCalls.mapNotNull {Regex("[?&]p=([0-9]+)").find(it.url)?.groupValues?.get(1)?.toIntOrNull()}==listOf(1,2,3,4))
    // Legacy convenience methods must also use the one global VOD route.
    Network.reset(); Network.captureStyleVod=true
    val mixedProvider=StalkerProvider(Source(4,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    val mixedMovies=run {mixedProvider.searchVod(Kind.MOVIE,"Game of Thrones")}
    val movieSearchCalls=Network.calls.filter {it.url.contains("search=") && it.url.contains("action=get_ordered_list")}
    check(movieSearchCalls.isNotEmpty() && movieSearchCalls.all {it.url.contains("type=vod")})
    check(mixedMovies.any {it.kind==Kind.MOVIE})
    Network.reset(); Network.unfilteredPagedSearchVod=true
    val ignoredProvider=StalkerProvider(Source(5,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    check(run {ignoredProvider.searchVodAll("Orbit",250)}.isEmpty())
    val ignoredCalls=Network.calls.filter {it.url.contains("search=") && it.url.contains("action=get_ordered_list")}
    val ignoredPages=ignoredCalls.mapNotNull {Regex("[?&]p=([0-9]+)").find(it.url)?.groupValues?.get(1)?.toIntOrNull()}.toSet()
    check(ignoredPages==setOf(1,2)) {"Provider ignoring search should stop after two unmatched pages: $ignoredPages"}
    check(ignoredCalls.all {it.url.contains("type=vod")})
    println("PASS: TiviMate-style global Pushpa search returns all 51 results, grouped into Movies and Series, over four category=0 VOD pages")
    println("PASS: shared global route is used by per-kind helper; ignored provider stops after two unmatched pages")
    println("PASS: Stalker search traverses 7+ pages, classifies Movies/Series and detects unfiltered replies")
}
