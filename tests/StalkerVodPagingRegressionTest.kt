import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlin.coroutines.*
private fun <T> awaitVod(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>){result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    Network.reset();Network.vodTinyWildcard=true
    val source=Source(2,"Test",SourceType.STALKER,"http://host.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    val p=StalkerProvider(source)
    val firstMovies=awaitVod {p.vodPage(Kind.MOVIE,"*",1)}
    check(firstMovies.entries.map {it.name}==listOf("Featured Movie")) {"Movie screen must not contain series"}
    check(firstMovies.hasMore) {"Misreported total_items must not terminate catalog after the first page"}
    val firstSeries=awaitVod {p.vodPage(Kind.SERIES,"*",1)}
    check(firstSeries.entries.map {it.name}.toSet()==setOf("Featured Series","Mixed Series")) {
        "Series screen must merge dedicated and mixed VOD modules"
    }
    val categories=awaitVod {p.vodCategories(Kind.SERIES)}
    check(categories.map {it.id}.toSet().containsAll(setOf("vod::5","vod::6","vod::7"))) {"Mixed VOD categories must retain their provider route"}
    val movie6=awaitVod {p.vodPage(Kind.MOVIE,"6",1)}
    check(movie6.entries.isEmpty()) {"Ignore a provider returning an unrelated category despite requested genre=6"}
    val series6=awaitVod {p.vodPage(Kind.SERIES,"6",1)}
    check(series6.entries.single().name=="Action Series")
    val movie7=awaitVod {p.vodPage(Kind.MOVIE,"7",1)}
    check(movie7.entries.single().name=="Comedy Movie")
    check(awaitVod {p.vodPage(Kind.MOVIE,"*",2)}.entries.isEmpty())
    println("PASS: kind classification, mixed+dedicated series, misleading totals, category fallback and ignoring wrong-category rows")
}
