import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.runBlocking

fun main()=runBlocking {
    Network.reset(); Network.diagnosticMixedVod=true
    val src=Source(19,"Mixed provider",SourceType.STALKER,"http://test.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    val db=TvDatabase()
    val repo=CatalogRepository(db)
    repo.prepareStalkerVod(src) { }
    val initialMovies=db.vodCategories(src.id,Kind.MOVIE)
    val initialShows=db.vodCategories(src.id,Kind.SERIES)
    check(db.rawVodDirectory(src.id).size==162)
    check(initialMovies.map {it.id}.toSet()==setOf("vod::1","vod::3")) {
        "First-page verification must hide empty and Series-only Movie categories: $initialMovies"
    }
    check(initialShows.map{it.id}.toSet()==setOf("vod::2","vod::3")) {
        "Mixed and Series-only categories missing: $initialShows"
    }
    check(db.count(src.id,Kind.MOVIE)>=30) {"Movie first pages were not cached"}
    check(db.count(src.id,Kind.SERIES)>=26) {"Series first pages were not cached"}
    val probes=Network.calls.count {it.url.contains("action=get_ordered_list")}
    check(probes in 162..330) {"Only page one and bounded request-format fallback may run: $probes"}
    check(db.checkedVodRoutes(src.id).size==162) {"First-page checks were not checkpointed"}
    val resumed=CatalogRepository(db).sampleStalkerCategoryBatch(src,3)
    check(resumed.sampled==0 && !resumed.hasMore)
    val shows=db.vodCategories(src.id,Kind.SERIES)
    check(shows.any{it.id=="vod::3"})
    val fromMovieView=repo.moreStalker(src,Kind.MOVIE,"vod::3",1)
    check(fromMovieView.entries.size==7)
    check(db.media(src.id,Kind.SERIES,"vod::3").size==7) {"Opening Movies must not discard the mixed page's shows"}
    val fromSeriesView=repo.moreStalker(src,Kind.SERIES,"vod::3",1)
    check(fromSeriesView.entries.size==7)
    println("PASS: diagnostic 103286 total is mixed; 162 unverified categories are not duplicated in Series; first-page discovery and both-kind caching work")
}
