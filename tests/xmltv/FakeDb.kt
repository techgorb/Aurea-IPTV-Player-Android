package com.techgorb.iptv.nativeapp.data
class TvDatabase {
    var channels:List<MediaEntry> = emptyList()
    var imported:List<EpgProgram>? = null
    fun media(sourceId:Long,kind:Kind,limit:Int,offset:Int):List<MediaEntry> = channels.drop(offset).take(limit)
    fun replaceEpgFeed(sourceId:Long,entries:List<EpgProgram>) { imported=entries }
}
