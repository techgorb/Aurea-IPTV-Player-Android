import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*
private fun <T> awaitCaptured(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>){result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    check(StalkerVodQuery.catalog("5",1)["category"]=="5")
    check(StalkerVodQuery.catalog("5",1)["genre"]=="0")
    check(StalkerVodQuery.catalog("*",1)["category"]=="0")
    check(StalkerVodQuery.catalog("0",1,"game of thrones")["sortby"]=="name")
    check(StalkerVodQuery.catalog("0",1,"game of thrones")["search"]=="game of thrones")
    Network.reset();Network.captureStyleVod=true
    val p=StalkerProvider(Source(1,"Test",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56"))
    val cats=awaitCaptured{p.catalogCategorySources()}
    check(cats.map{it.module}==listOf("vod","series"))
    val group=cats.associate{it.module to it.categories.associate{c->c.id to c.name}}
    check(awaitCaptured{p.catalogSample("vod","5",1,group["vod"].orEmpty())}.entries.single().kind==Kind.MOVIE)
    check(awaitCaptured{p.catalogSample("vod","6",1,group["vod"].orEmpty())}.entries.single().kind==Kind.SERIES)
    check(awaitCaptured{p.catalogSample("series","50",1,group["series"].orEmpty())}.entries.single().kind==Kind.SERIES)
    val movies=awaitCaptured{p.searchVod(Kind.MOVIE,"Game of Thrones")}
    val shows=awaitCaptured{p.searchVod(Kind.SERIES,"Game of Thrones")}
    check(movies.any{it.name.contains("Game of Thrones")})
    check(shows.any{it.name=="Game of Thrones"})
    val calls=Network.calls.map{it.url}
    check(calls.any{it.contains("category=5") && it.contains("genre=0")})
    check(calls.any{it.contains("category=0") && it.contains("search=Game%20of%20Thrones") && it.contains("sortby=name")})
    val searchCalls=calls.filter {it.contains("action=get_ordered_list") && it.contains("search=")}
    check(searchCalls.isNotEmpty() && searchCalls.all {it.contains("type=vod")}) {"Universal Stalker search must use the single global VOD module"}
    println("PASS: captured Stalker VOD category, search, movie/series classification and request formats")
}
