import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*
private fun <T> runNow(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(r:Result<T>){result=r}
    })
    return result!!.getOrThrow()
}
fun main(){
    Network.reset()
    Network.wildcardLanguageSearchVod=true
    val p=StalkerProvider(Source(3,"Test",SourceType.STALKER,"http://test.example/c",mac="00:11:22:33:44:55"))
    // Start with the captured global category=0 route; this test portal only
    // supports the wildcard dialect, so the provider should fall back and learn it.
    val first=runNow {p.searchVodPage("vod","Game of Thrones",1,"0")}
    val second=runNow {p.searchVodPage("vod","Game of Thrones",2,"0")}
    check(first.entries.size==3 && second.entries.size==2)
    check((first.entries+second.entries).all {it.kind==Kind.SERIES})
    check((first.entries+second.entries).map{it.name}.toSet().size==5)
    check(Network.calls.any{it.url.contains("category=%2A") && it.url.contains("search=Game")})
    Network.reset()
    Network.wildcardLanguageSearchVod = true
    val providerSearch = runNow { p.searchVod(Kind.SERIES, "Game of Thrones", 3) }
    check(providerSearch.size == 5)
    check(providerSearch.all { it.kind == Kind.SERIES })
    check(Network.calls.any { it.url.contains("category=%2A") && it.url.contains("search=Game") })
    println("PASS: Stalker high-level Series search retries wildcard category and returns all five fixture rows")
}
