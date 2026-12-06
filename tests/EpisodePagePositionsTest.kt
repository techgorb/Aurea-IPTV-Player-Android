import com.techgorb.iptv.nativeapp.ui.EpisodePagePositions
fun main() {
    check(EpisodePagePositions.isDescending(listOf(1189,1188,1187)))
    check(!EpisodePagePositions.isDescending(listOf(1,2,3)))
    check(!EpisodePagePositions.isDescending(listOf(Int.MAX_VALUE,Int.MAX_VALUE)))
    check(EpisodePagePositions.index(1200,1,20,0,true,true)==0)
    check(EpisodePagePositions.index(1200,2,20,0,true,true)==20)
    check(EpisodePagePositions.index(1200,1,20,0,true,false)==1199)
    check(EpisodePagePositions.index(1200,2,20,0,true,false)==1179)
    check(EpisodePagePositions.index(1200,2,20,5,false,false)==25)
    check(EpisodePagePositions.index(1200,60,20,19,true,true)==1199)
    check(EpisodePagePositions.index(1200,61,20,0,true,true)==-1)
    // All 1,200 slots occupied exactly once in provider-page order.
    val used=BooleanArray(1200)
    for (page in 1..60) for(i in 0 until 20) {
        val slot=EpisodePagePositions.index(1200,page,20,i,true,true)
        check(!used[slot]);used[slot]=true
    }
    check(used.all {it})
    println("PASS — 1200 slot identities stable, both sort orders, page bounds")
}
