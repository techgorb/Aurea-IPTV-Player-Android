package com.techgorb.iptv.nativeapp.data

/** In-memory DB for verifying the repository's 45-second catalog preparation.
 * Production uses SQLite; this fake only checks request orchestration and data grouping. */
class TvDatabase {
    private val rows=linkedMapOf<Triple<Long,Kind,String>,MediaEntry>()
    private val vodCats=linkedMapOf<Pair<Long,Kind>,MutableMap<String,Category>>()
    private val reported=mutableMapOf<Triple<Long,String,String>,Int>()
    private val rawDirectory=mutableMapOf<Long,MutableMap<String,Category>>()
    private val liveDirectory=mutableMapOf<Long,MutableMap<String,Category>>()
    private val memberships=mutableMapOf<Triple<Long,Kind,String>,MutableSet<String>>()
    data class StalkerIndexProgress(val page:Int,val signature:String,val repeatCount:Int,val finished:Boolean,val pageSize:Int=0)
    private val indexProgress=mutableMapOf<Pair<Long,String>,StalkerIndexProgress>()
    fun stalkerIndexProgress(sourceId:Long,route:String):StalkerIndexProgress? = indexProgress[sourceId to route]
    fun putStalkerIndexProgress(sourceId:Long,route:String,page:Int,signature:String,repeatCount:Int,finished:Boolean,pageSize:Int=0) {
        val key=sourceId to route
        val previous=indexProgress[key]
        if(previous==null || page>=previous.page)indexProgress[key]=StalkerIndexProgress(page,signature,repeatCount,finished,pageSize.takeIf {it>0} ?: previous?.pageSize ?: 0)
    }
    fun stalkerIndexFinished(sourceId:Long):Boolean {
        val routes=rawVodDirectory(sourceId)
        return routes.isNotEmpty() && routes.all {indexProgress[sourceId to it.id]?.finished==true}
    }
    fun putRawVodDirectory(sourceId:Long,categories:List<Category>) {
        val x=rawDirectory.getOrPut(sourceId){linkedMapOf()}
        categories.forEach{x[it.id]=it}
    }
    fun rawVodDirectory(sourceId:Long):List<Category> = rawDirectory[sourceId]?.values?.toList().orEmpty()
    /** Mirrors production's non-empty replacement of the Stalker Live category directory. */
    fun putLiveCategories(sourceId:Long,categories:List<Category>) {
        if(categories.isEmpty())return
        val target=liveDirectory.getOrPut(sourceId){linkedMapOf()}
        target.clear()
        categories.distinctBy {it.id}.forEach {target[it.id]=it}
    }
    fun liveCategories(sourceId:Long):List<Category> = liveDirectory[sourceId]?.values?.toList().orEmpty()
    fun classifyVodCategory(sourceId:Long,route:Category,entries:List<MediaEntry>,total:Int) {
        val kinds=entries.map{it.kind}.toSet()
        if(kinds.isEmpty() && total>0)return
        for(kind in listOf(Kind.MOVIE,Kind.SERIES)) vodCats[sourceId to kind]?.remove(route.id)
        for(kind in kinds)putVodCategories(sourceId,kind,listOf(route.copy(kind=kind)))
        val (module,raw)=com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(route.id)
        if(module!=null)putVodCategoryTotal(sourceId,module,raw,total,kinds.singleOrNull())
    }
    data class VodPageProgress(val page:Int,val finished:Boolean)
    private val cursors=mutableMapOf<Triple<Long,Kind,String>,VodPageProgress>()
    fun vodPageProgress(id:Long,kind:Kind,cat:String):VodPageProgress? = cursors[Triple(id,kind,cat)]
    fun episodesForParent(sourceId:Long,parent:String,category:String):List<MediaEntry> = rows.values.filter {
        it.sourceId==sourceId && it.kind==Kind.SERIES && it.parentId==parent && it.categoryId==category
    }
    fun vodPageProgressMap(id:Long,kind:Kind):Map<String,VodPageProgress> = cursors
        .filterKeys {it.first==id && it.second==kind}
        .mapKeys {it.key.third}
    fun putVodPageProgress(id:Long,kind:Kind,cat:String,page:Int,done:Boolean) {
        val key=Triple(id,kind,cat)
        val prior=cursors[key]
        if(prior==null || prior.page<=page)cursors[key]=VodPageProgress(page,done)
    }
    private val verifiedRoutes=mutableMapOf<Long,MutableSet<String>>()
    fun checkedVodRoutes(sourceId:Long)=verifiedRoutes[sourceId]?.toSet().orEmpty()
    fun markVodRouteChecked(sourceId:Long,route:String) { verifiedRoutes.getOrPut(sourceId){mutableSetOf()}.add(route) }
    fun vodCategories(id:Long,kind:Kind)=vodCats[id to kind]?.values?.toList().orEmpty()
    fun putVodCategories(id:Long,kind:Kind,list:List<Category>) {
        val found=vodCats.getOrPut(id to kind){linkedMapOf()}
        list.forEach {found[it.id]=it}
    }
    fun putVodCategoriesIfMissing(id:Long,kind:Kind,list:List<Category>) {
        val found=vodCats.getOrPut(id to kind){linkedMapOf()}
        list.forEach {found.putIfAbsent(it.id,it)}
    }
    fun putVodCategoryTotal(sourceId:Long,module:String,category:String,total:Int,kindHint:Kind?) {
        reported[Triple(sourceId,module,category)]=total
    }
    fun putMedia(items:List<MediaEntry>) {items.forEach {
        val key=Triple(it.sourceId,it.kind,it.uid)
        rows[key]=it
        memberships.getOrPut(key){mutableSetOf()}.addAll(listOf(it.categoryId)+it.extraCategoryIds)
    }}
    fun count(id:Long,kind:Kind)=rows.values.count {it.sourceId==id && it.kind==kind}
    fun countCategoryBrowseTitles(id:Long,kind:Kind,category:String)=rows.values.count { row ->
        row.sourceId==id && row.kind==kind && (kind!=Kind.SERIES || row.parentId.isBlank()) &&
            (memberships[Triple(row.sourceId,row.kind,row.uid)]?.contains(category)==true)
    }.toLong()
    fun categories(id:Long,kind:Kind)=rows.values.filter {it.sourceId==id && it.kind==kind}
        .distinctBy {it.categoryId}.map {Category(it.categoryId,it.categoryName,kind)}
    fun media(sourceId:Long,kind:Kind,cat:String?=null,search:String?=null,onlyFavorites:Boolean=false,limit:Int=300,offset:Int=0)=rows.values
        .filter {it.sourceId==sourceId && it.kind==kind && (cat==null || memberships[Triple(it.sourceId,it.kind,it.uid)]?.contains(cat)==true) && (search==null || it.name.contains(search,true))}
        .drop(offset).take(limit)
    fun putScanMedia(session:String,items:List<MediaEntry>)=putMedia(items)
    fun commitScan(session:String,sourceId:Long,kinds:Set<Kind>) {}
    fun abortScan(session:String) {}
    fun clearScanKind(session:String,sourceId:Long,kind:Kind) {}
    fun applicationContext()=com.techgorb.iptv.nativeapp.provider.FakeApplicationContext()
}
