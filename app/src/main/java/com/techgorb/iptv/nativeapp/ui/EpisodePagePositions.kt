package com.techgorb.iptv.nativeapp.ui

/** Stable slot mapping for paginated episode catalogues.
 * The provider page order is retained; only the remote user's explicit sort
 * reverses the existing positions. No moving rows while pages arrive.
 */
object EpisodePagePositions {
    fun isDescending(numbers:List<Int>):Boolean {
        val known=numbers.filter {it in 1 until Int.MAX_VALUE}
        return known.size>=2 && known.first()>known.last()
    }
    fun index(total:Int,pageNumber:Int,pageSize:Int,itemOffset:Int,
        providerNewestFirst:Boolean,displayNewestFirst:Boolean):Int {
        require(total>0 && pageNumber>0 && pageSize>0 && itemOffset>=0)
        val providerIndex=(pageNumber-1).toLong()*pageSize+itemOffset
        if(providerIndex !in 0 until total.toLong())return -1
        return if(providerNewestFirst==displayNewestFirst)providerIndex.toInt()
            else (total-1L-providerIndex).toInt()
    }
}
