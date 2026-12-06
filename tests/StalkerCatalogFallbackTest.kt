import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlin.coroutines.*

private fun <T> runSuspend(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T>{
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(resultValue:Result<T>){result=resultValue}
    })
    return result!!.getOrThrow()
}
fun main() {
    val source=Source(11,"Saved source",SourceType.STALKER,"http://iptv.test/stalker_portal/c",mac="00:1A:79:12:34:56")
    Network.reset()
    Network.supplyChannels=true
    Network.denyGenres=true
    val channels=runSuspend {StalkerProvider(source).channels()}
    check(channels.size==1 && channels[0].name=="A channel") {
        "get_genres rejection must not block successfully retrieved get_all_channels"
    }
    val firstCatalog=Network.calls.indexOfFirst {it.url.contains("action=get_all_channels")}
    val firstGenres=Network.calls.indexOfFirst {it.url.contains("action=get_genres")}
    check(firstCatalog>=0 && firstGenres>=0) {
        "Both the global channel list and independent genre directory should be attempted"
    }
    Network.reset()
    Network.supplyChannels=true
    Network.expireFirstCatalogToken=true
    val recovered=runSuspend {StalkerProvider(source).channels()}
    check(recovered.size==1)
    check(Network.calls.count{it.url.contains("action=handshake")}>=2) {
        "Expired token should trigger new handshake before catalog retry"
    }
    // v2.0.4 regression: get_all_channels EMPTY plus get_genres denied must
    // still retrieve the licensed catalog via wildcard get_ordered_list.
    Network.reset()
    Network.denyGenres=true
    Network.wildcardChannels=true
    val recoveredWildcard=runSuspend {StalkerProvider(source).channels()}
    check(recoveredWildcard.map{it.id} == listOf("101","102")) {
        "Wildcard fallback should load both pages without genre metadata"
    }
    val orderedCalls=Network.calls.filter {it.url.contains("action=get_ordered_list")}
    check(orderedCalls.size>=2 && orderedCalls.first().url.contains("category=%2A") && orderedCalls.first().url.contains("genre=%2A")) {
        "Send BOTH category and genre as the old working client did"
    }
    val firstOrdered=Network.calls.indexOfFirst {it.url.contains("action=get_ordered_list")}
    val firstGenre=Network.calls.indexOfFirst {it.url.contains("action=get_genres")}
    check(firstOrdered>=0 && firstGenre>=0) {
        "Wildcard paging and the optional genre directory should both be attempted"
    }

    // A valid global list without genre IDs must not strand the Live screen
    // with only All channels: fetch the persisted genre directory and resolve
    // each category through its own ordered-list route.
    Network.reset()
    Network.categoriesPresent=true
    Network.supplyUncategorizedChannels=true
    Network.supplyCategoryScopedLiveChannels=true
    val categorized=runSuspend {StalkerProvider(source).channels()}
    check(categorized.any {it.id=="202" && it.categoryId=="4" && it.categoryName=="News"}) {
        "Category-scoped fallback should assign the requested genre when row metadata omits it"
    }
    check(categorized.any {it.id=="201"}) {
        "Unclassified global rows should be preserved alongside category-scoped results"
    }

    // Broken portals can return page one repeatedly. Never hang scanning.
    Network.reset()
    Network.wildcardChannels=true
    Network.repeatWildcardPage=true
    val repeated=runSuspend {StalkerProvider(source).channels()}
    check(repeated.size==1 && Network.calls.count{it.url.contains("action=get_ordered_list")}<=2)

    Network.reset()
    Network.denyGenres=true
    val failed=runCatching {runSuspend {StalkerProvider(source).channels()}}.exceptionOrNull()
    check(failed!=null && (failed.message.orEmpty().contains("No channels were returned") || failed.message.orEmpty().contains("catalog requests were rejected"))) {
        "If both APIs fail, show a useful error without falsely claiming the MAC was invalid"
    }
    println("PASS: full channels, wildcard 2-page fallback, optional genres, loop guard, reauthentication, failure")
}
