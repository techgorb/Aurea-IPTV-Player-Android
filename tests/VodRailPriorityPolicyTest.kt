import com.techgorb.iptv.nativeapp.data.VodRailPriorityPolicy as P

fun main() {
    check(P.FOREGROUND_SLOTS == 2 && P.BACKGROUND_SLOTS == 2)
    check(P.retryDelayMs(1)==2_500L && P.retryDelayMs(9)==10_000L)
    check(!P.mayAutoRetry(1,1_000L) && P.mayAutoRetry(1,2_600L) && !P.mayAutoRetry(5,60_000L) && !P.mayAutoRetry(0,60_000L))
    check(P.pageTarget(0,80)==12 && P.pageTarget(80,80)==80 && P.pageTarget(0,5)==5)
    check(P.shouldPromote(waitingInBackground=true,activeJob=true,focused=true))
    check(!P.shouldPromote(waitingInBackground=false,activeJob=true,focused=true))
    check(!P.shouldPromote(waitingInBackground=true,activeJob=true,focused=false))
    check(P.shouldResumeAfterPromotion(true,true,true,true,true))
    check(!P.shouldResumeAfterPromotion(true,true,true,false,true))
    check(!P.shouldResumeAfterPromotion(true,true,true,true,false))
    check(P.nextOffset(0,180)==180)
    check(P.nextOffset(60,35)==60)
    check(P.needsNextPage(25,30))
    check(!P.needsNextPage(5,30))
    println("PASS: priority reservation, focus promotion, safe resume, cache eviction cursor, prefetch edge")
}
