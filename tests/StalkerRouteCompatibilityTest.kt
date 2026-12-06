import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*
private fun <T> runNow(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>){result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    check(StalkerVodRoute.decode("vod::5")==("vod" to "5"))
    check(StalkerVodRoute.decode("5")== (null to "5"))
    Network.reset();Network.routeCompatibilityVod=true
    val p=StalkerProvider(Source(15,"Compatibility",SourceType.STALKER,
        "http://test.example/stalker_portal/c",mac="00:1A:79:12:34:56"))
    val directory=runNow {p.catalogCategorySources()}
    check(directory.map {it.module}==listOf("vod","movie","series")) {directory}
    check(directory.flatMap {it.categories}.map {it.id}.toSet()==
        setOf("vod::5","movie::5","series::5"))
    val films=runNow {p.vodPage(Kind.MOVIE,"vod::5",1)}
    check(films.entries.map {it.name}==listOf("Classic Film")) {films.entries}
    check(films.entries.single().categoryId=="vod::5")
    val serial=runNow {p.vodPage(Kind.SERIES,"vod::5",1)}
    check(serial.entries.map {it.name}==listOf("Classic Serial")) {serial.entries}
    check(serial.entries.single().stalkerMeta.contains("__json_test_stub_"))
    val movieModule=runNow {p.vodPage(Kind.MOVIE,"movie::5",1)}
    check(movieModule.entries.single().name=="Film Category Title")
    val dedicated=runNow {p.vodPage(Kind.SERIES,"series::5",1)}
    check(dedicated.entries.single().name=="Dedicated Show")
    check(dedicated.entries.single().categoryId=="series::5")
    check(Network.calls.any{it.url.contains("type=vod") && it.url.contains("category=5") && it.url.contains("genre=5")})
    check(Network.calls.any{it.url.contains("type=series") && it.url.contains("category=5") && it.url.contains("genre=0")})
    check(films.entries.none {it.name=="Unrelated Global Film"})
    val both=runNow {p.searchVodAll("Classic")}
    check(both.map{it.name}.toSet()==setOf("Classic Film","Classic Serial")) {both}
    val vodSearchCalls=Network.calls.count {it.url.contains("type=vod") && it.url.contains("search=Classic")}
    check(vodSearchCalls<=2) {"Search sent duplicate mixed-module requests: $vodSearchCalls"}
    val mixed=runNow {p.vodPage(Kind.SERIES,"*",1)}
    check(mixed.entries.map{it.name}.toSet()==setOf("Classic Serial","Dedicated Show")) {mixed.entries}
    println("PASS: v40 filter fallback, route-scoped category IDs, JSON serial detection, separate movie/series modules")
}
