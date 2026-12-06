import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlinx.coroutines.runBlocking

fun main()=runBlocking {
    Network.reset();Network.secondaryMembershipVod=true
    val src=Source(77,"PCAP fixture",SourceType.STALKER,"http://test.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    val provider=StalkerProvider(src)
    val movies=provider.vodPage(Kind.MOVIE,"vod::7",1)
    val movie=movies.entries.single()
    check(movie.categoryId=="vod::7") {movie}
    check("vod::9" in movie.extraCategoryIds) {movie.extraCategoryIds}
    val series=provider.vodPage(Kind.SERIES,"vod::7",1)
    val show=series.entries.single()
    check(show.categoryId=="vod::7")
    check("vod::9" in show.extraCategoryIds)
    val db=TvDatabase()
    val repo=CatalogRepository(db)
    val progress=repo.prepareStalkerVod(src){}
    check(progress.requestsFinished==progress.requestsPlanned)
    check(db.checkedVodRoutes(src.id).size==2)
    for(kind in listOf(Kind.MOVIE,Kind.SERIES)) {
        check(db.media(src.id,kind,"vod::7").size==1)
        check(db.media(src.id,kind,"vod::9").size==1)
        check(db.vodCategories(src.id,kind).any {it.id=="vod::7"})
    }
    check(db.vodPageProgress(src.id,Kind.MOVIE,"vod::7")?.page==1)
    // Repeated imports with different primary categories cannot evict a title
    // from its previous category.
    db.putMedia(provider.vodPage(Kind.MOVIE,"vod::9",1).entries)
    check(db.media(src.id,Kind.MOVIE,"vod::7").size==1)
    // Some portal variants expose only file_id. It must remain a catalogue
    // identity (and keep its playback command) rather than disappearing.
    Network.reset();Network.fileIdOnlyVod=true
    val fileOnly=StalkerProvider(src).vodPage(Kind.MOVIE,"vod::12",1).entries.single()
    check(fileOnly.id=="88123") {fileOnly}
    check(fileOnly.url=="/media/file_88123.mpg") {fileOnly.url}
    println("PASS: PCAP secondary category memberships, counts discovery, file_id identity fallback and playback IDs")
}
