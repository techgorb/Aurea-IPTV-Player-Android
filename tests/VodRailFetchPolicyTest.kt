import com.techgorb.iptv.nativeapp.data.VodRailFetchPolicy as P

fun main() {
    check(!P.hasBrowsableCategories(emptyList()))
    check(!P.hasBrowsableCategories(listOf("*", "0", "")))
    check(P.hasBrowsableCategories(listOf("*", "7")))
    check(P.PAGE_SIZE > 0 && P.PAGE_SIZE <= 100)
    check(P.MAX_EMPTY_KIND_PROBES in 2..4)
    check(P.MAX_CACHED_CATEGORIES in 3..10)
    check(P.MAX_FOREGROUND_EMPTY_KIND_PROBES > P.MAX_BACKGROUND_EMPTY_KIND_PROBES)
    check(P.shouldContinueEmptyProbe(4,0,true,maxProbes=P.MAX_FOREGROUND_EMPTY_KIND_PROBES))
    check(!P.shouldContinueEmptyProbe(8,0,true,maxProbes=P.MAX_FOREGROUND_EMPTY_KIND_PROBES))
    check(P.shouldContinueEmptyProbe(1,0,true))
    check(P.shouldContinueEmptyProbe(2,0,true))
    check(!P.shouldContinueEmptyProbe(3,0,true))
    check(!P.shouldContinueEmptyProbe(1,1,true))
    check(!P.shouldContinueEmptyProbe(0,0,false))
    check(!P.shouldContinueEmptyProbe(0,0,true,true))
    println("PASS: All VOD empty-first-page probing, bounded category fetches and forward-only mixed-provider paging")
}
