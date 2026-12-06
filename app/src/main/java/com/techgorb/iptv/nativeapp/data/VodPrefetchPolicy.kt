package com.techgorb.iptv.nativeapp.data

/** TV browsing backpressure, independent from UI and HTTP implementations.
 * First request discovers the Stalker module; then keep at most four ordered
 * pages pending (two concurrent), only near the end of rendered titles.
 */
object VodPrefetchPolicy {
    const val MAX_IN_FLIGHT = 2
    const val LOOK_AHEAD_PAGES = 4
    const val LOOK_AHEAD_ITEMS = 48

    fun nearEnd(loaded:Int,lastVisible:Int):Boolean =
        loaded < 60 || (lastVisible >= 0 && lastVisible >= loaded - LOOK_AHEAD_ITEMS)

    fun pagesToLaunch(nextToCommit:Int,nextToRequest:Int,inFlight:Int,shouldFetch:Boolean,bootstrap:Boolean=nextToCommit==1):List<Int> {
        if(!shouldFetch)return emptyList()
        val window=if(bootstrap)1 else LOOK_AHEAD_PAGES
        val capacity=(MAX_IN_FLIGHT-inFlight).coerceAtLeast(0)
        val until=(nextToCommit+window).coerceAtMost(nextToRequest+capacity)
        return if(until>nextToRequest)(nextToRequest until until).toList() else emptyList()
    }
}
