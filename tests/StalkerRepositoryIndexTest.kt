import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.runBlocking
fun main()=runBlocking {
    Network.reset(); Network.captureStyleVod=true
    val src=Source(1,"Example",SourceType.STALKER,"http://test.example/c",mac="00:1A:79:12:34:56")
    val db=TvDatabase()
    val repo=CatalogRepository(db)
    val progress=mutableListOf<CatalogRepository.VodIndexProgress>()
    val result=repo.prepareStalkerVod(src) {progress.add(it)}
    check(progress.isNotEmpty())
    // v65-style setup probes one page per category and publishes those rows.
    check(result.movies>=1 && result.series>=1) {"Page-one contents missing: $result"}
    check(db.rawVodDirectory(src.id).size==3)
    check(db.vodCategories(src.id,Kind.MOVIE).any{it.id=="vod::5"})
    check(db.vodCategories(src.id,Kind.SERIES).any{it.id=="series::50"})
    val setupQueries=Network.calls.filter { it.url.contains("action=get_ordered_list") }
    check(setupQueries.count{it.url.contains("category=5")}>0) {"Missing category-one probe"}
    check(db.checkedVodRoutes(src.id).size==3) {"Each first page should be checkpointed"}
    check(db.count(src.id,Kind.MOVIE)>0)
    // Opening a real category requests that category directly.
    val movies=repo.moreStalker(src,Kind.MOVIE,"5",1)
    check(movies.entries.any {it.name=="Drama Film"})
    val series=repo.moreStalker(src,Kind.SERIES,"50",1)
    check(series.entries.any {it.name=="Featured Series"})
    // Phone scrolling must request the selected category's next provider pages,
    // not sweep unrelated category routes. The 120-item total is intentionally
    // misleading relative to the small synthetic pages; paging uses cursor and
    // repeated-page protection rather than trusting the first page's count.
    Network.deepPagination=true
    val progressive=repo.loadMoreStalkerCategory(src,Kind.MOVIE,"vod::5",targetCount=3,maxPages=4)
    check(progressive.entries.map {it.name}.containsAll(listOf("Second Drama Film","Third Drama Film"))) {progressive}
    check(db.countCategoryBrowseTitles(src.id,Kind.MOVIE,"vod::5")==3L)
    val progressiveCalls=Network.calls.filter {it.url.contains("action=get_ordered_list") && it.url.contains("category=5")}
    check(progressiveCalls.any {it.url.contains("p=2")} && progressiveCalls.any {it.url.contains("p=3")}) {"Selected category did not advance page cursors"}
    check(progressiveCalls.none {it.url.contains("category=6")}) {"Selected category paging fetched an unrelated route"}
    val found=repo.searchStalkerVod(src,Kind.SERIES,"Game of Thrones")
    check(found.any {it.name=="Game of Thrones"})

    // Verify the phone repository writes each 1,200-episode page to SQLite
    // before publishing it to the UI, even when the provider total lies (40).
    Network.reset();Network.hugeEpisodeSeason=true;Network.episodeReportedTotal=40;Network.repeatEpisodePage=true
    val episodeDb=TvDatabase()
    val episodeRepo=CatalogRepository(episodeDb)
    val longSeries=MediaEntry(src.id,"1200",Kind.SERIES,"vod::5","Drama","Daily Show",
        stalkerMeta="{\"module\":\"vod\"}")
    val season=StalkerSeason("7","Season 7",7)
    val episodeBatches=mutableListOf<StalkerProvider.EpisodePageBatch>()
    val allEpisodes=episodeRepo.seriesEpisodePages(src,longSeries,season) { batch ->
        check(episodeDb.count(src.id,Kind.SERIES)>=batch.pageNumber*20) {
            "Episode page was emitted before its rows were persisted"
        }
        episodeBatches.add(batch)
    }
    check(allEpisodes.size==1200 && episodeDb.count(src.id,Kind.SERIES)==1200)
    check(episodeBatches.size==60 && episodeBatches.last().pageNumber==60)
    println("PASS: first-page discovery, selected-category continuation and 1,200 episode pages persisted before UI callbacks despite an under-reported total")
}
