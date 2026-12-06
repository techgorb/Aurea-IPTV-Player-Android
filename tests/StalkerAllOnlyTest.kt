import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*
private fun <T> synchronously(block:suspend ()->T):T {
    var value:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(result:Result<T>) {value=result}
    })
    return value!!.getOrThrow()
}
fun main() {
    Network.reset(); Network.allOnlyVod=true
    val source=Source(1,"All-only fixture",SourceType.STALKER,
        "http://test.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    val provider=StalkerProvider(source)
    check(synchronously {provider.vodCategories(Kind.MOVIE)}.isNotEmpty())
    check(synchronously {provider.vodPage(Kind.MOVIE,"9",1)}.entries.isEmpty())
    check(synchronously {provider.vodPage(Kind.MOVIE,"*",1)}.entries.single().name=="Recovered Movie")
    check(synchronously {provider.vodPage(Kind.SERIES,"*",1)}.entries.single().name=="Recovered Show")
    val report=synchronously {provider.diagnoseVod("9","10")}
    check(report.contains("vod/all: raw=1, ids=1, movies=1, series=0")) {report}
    check(report.contains("vod/category: raw=0")) {report}
    check(report.contains("series/all: raw=1, ids=1, movies=0, series=1")) {report}
    check(!report.contains("test.example") && !report.contains("00:1A") && !report.contains("test-token"))
    println("PASS: category directory with empty category requests still has working All catalogue; diagnostic is redacted")
}
