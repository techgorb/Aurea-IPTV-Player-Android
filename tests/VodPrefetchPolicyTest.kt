import com.techgorb.iptv.nativeapp.data.VodPrefetchPolicy as P

fun main() {
    check(P.nearEnd(0,-1))
    check(P.nearEnd(55,2))
    check(!P.nearEnd(180,20))
    check(P.nearEnd(180,132))
    check(P.pagesToLaunch(1,1,0,true)==listOf(1)) // bootstrap one request
    check(P.pagesToLaunch(1,2,1,true).isEmpty()) // wait for module probe
    check(P.pagesToLaunch(2,2,0,true)==listOf(2,3)) // parallel lookahead
    check(P.pagesToLaunch(2,4,2,true).isEmpty()) // bounded network work
    check(P.pagesToLaunch(3,4,1,true)==listOf(4))
    check(P.pagesToLaunch(3,4,0,false).isEmpty()) // no background crawl
    check(P.pagesToLaunch(3,7,0,true).isEmpty()) // window full
    check(P.pagesToLaunch(100,100,0,true,true)==listOf(100)) // resume bootstrap
    check(P.pagesToLaunch(101,101,0,true,false)==listOf(101,102))
    println("PASS: bounded TV VOD prefetch, bootstrap, near-end threshold, request backpressure")
}
