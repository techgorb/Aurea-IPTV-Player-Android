import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlin.coroutines.*
private fun <T> runSuspendVod(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T> {
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>){result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    val source=Source(9,"Portal",SourceType.STALKER,"http://tv.example/stalker_portal/c",mac="00:1A:79:12:34:56")
    Network.reset();Network.vodSimulation=true
    val provider=StalkerProvider(source)
    val categories=runSuspendVod {provider.vodCategories(Kind.MOVIE)}
    check(categories.any {it.id=="vod::5" && it.name=="Drama"})
    val movieBatch=runSuspendVod {provider.vodPage(Kind.MOVIE,"*",1,mapOf("5" to "Drama"))}
    check(movieBatch.entries.map {it.name}==listOf("A movie") && movieBatch.hasMore)
    val movie2=runSuspendVod {provider.vodPage(Kind.MOVIE,"*",2)}
    check(movie2.entries.map{it.id}==listOf("20"))
    val classic=runSuspendVod {provider.vodPage(Kind.SERIES,"5",1)}
    // The dedicated series module also works, independent of mixed VOD.
    check(classic.entries.any {it.id=="200"})
    val series=classic.entries.first{it.id=="200"}
    val seasons=runSuspendVod {provider.seasons(series)}
    check(seasons.map{it.id}==listOf("11","12"))
    val episodes=runSuspendVod {provider.episodes(series,seasons.first())}
    check(episodes.single().name=="Episode 1" && episodes.single().parentId==series.id)
    val episodeUrl=runSuspendVod {provider.vodPlayUrl(episodes.single())}
    check(PlaylistUrls.parse(episodeUrl).url=="http://media.example/movie-or-episode.m3u8")
    check(episodeUrl.contains("User-Agent=") && episodeUrl.contains("X-User-Agent="))
    check(!episodeUrl.contains("Cookie=") && !episodeUrl.contains("Authorization="))
    val linkCalls=Network.calls.filter{it.url.contains("action=create_link")}
    check(linkCalls.any{it.url.contains("file_901")}) {"Episode file command must be preferred"}
    val vod=runSuspendVod{provider.vodPage(Kind.SERIES,"*",1)}
    // Dedicated module wins if it provides series; mixed VOD fallback remains supported.
    check(vod.entries.isNotEmpty())
    val classicRecord=MediaEntry(source.id,"100",Kind.SERIES,"5","Drama","Classic Show","/movie/100",
        stalkerMeta=org.json.JSONObject().put("module","vod").put("is_series",1)
            .put("series",org.json.JSONArray(listOf(1,2,3))).toString())
    check(runSuspendVod {provider.seasons(classicRecord)}.single().id=="__classic")
    val episodesClassic=runSuspendVod {provider.episodes(classicRecord,StalkerSeason("__classic","Season 1",1))}
    check(episodesClassic.map {it.name}==listOf("Episode 1","Episode 2","Episode 3"))
    val sharedUrl=runSuspendVod {provider.vodPlayUrl(episodesClassic[2])}
    check(sharedUrl.startsWith("http"))
    check(Network.calls.any{it.url.contains("action=create_link") && it.url.contains("series=3")})
    val moduleSharedEpisode=MediaEntry(source.id,"200:11:501",Kind.SERIES,"5","Drama","Episode 1","/series/200",
        parentId="200",stalkerMeta=org.json.JSONObject().put("module","series")
            .put("series_id","200").put("season_id","11").put("episode_id","501")
            .put("episode_number",1).put("shared_cmd",true).put("cmd","/series/200").toString())
    val moduleSharedUrl=runSuspendVod {provider.vodPlayUrl(moduleSharedEpisode)}
    check(moduleSharedUrl.startsWith("http"))
    check(Network.calls.any{it.url.contains("type=series") && it.url.contains("episode_id=501")})
    val seasonMapSeries=MediaEntry(source.id,"300",Kind.SERIES,"5","Drama","Multi-season","/movie/300",
        stalkerMeta=org.json.JSONObject().put("module","vod").put("is_series",1)
            .put("seasons",org.json.JSONObject().put("1",org.json.JSONArray(listOf(1,2)))
                .put("2",org.json.JSONArray(listOf(1,2,3)))).toString())
    val mappedSeasons=runSuspendVod {provider.seasons(seasonMapSeries)}
    check(mappedSeasons.map{it.number}==listOf(1,2))
    val secondSeason=runSuspendVod {provider.episodes(seasonMapSeries,mappedSeasons[1])}
    check(secondSeason.size==3 && secondSeason[2].subtitle=="Season 2 · Episode 3")
    check(Network.calls.none{it.url.contains("type=itv") && it.url.contains("get_ordered_list")})
    println("PASS: native VOD categories, bounded pages, mixed/dedicated series, seasons, episode files, classic numbered episodes and playable links")
}
