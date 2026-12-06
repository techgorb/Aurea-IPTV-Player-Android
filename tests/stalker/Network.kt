package com.techgorb.iptv.nativeapp.provider

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

object Network {
    data class Call(val url:String,val headers:Map<String,String>,val operation:String)
    val calls=mutableListOf<Call>()
    var redirectTo:String?=null
    var wildcardChannels=false
    var vodSimulation=false
    var hugeEpisodeSeason=false
    var episodeReportedTotal:Int?=null
    var episodeFixtureCount=1200
    var episodeFixturePageSize=20
    var repeatEpisodePage=false
    var fallbackEpisodePaging=false
    var routeCompatibilityVod=false
    var diagnosticMixedVod=false
    var secondaryMembershipVod=false
    var fileIdOnlyVod=false
    var allOnlyVod=false
    var vodTinyWildcard=false
    var captureStyleVod=false
    var longPagedSearchVod=false
    var tivimatePushpaSearch=false
    var unfilteredPagedSearchVod=false
    var wildcardLanguageSearchVod=false
    var deepPagination=false
    var repeatWildcardPage=false
    var categoriesPresent=false
    var rejectAuth=false
    var rejectFirstProfile=false
    var denyGenres=false
    var supplyChannels=false
    var supplyUncategorizedChannels=false
    var supplyCategoryScopedLiveChannels=false
    var expireFirstCatalogToken=false
    private var catalogExpirationUsed=false
    fun reset() {
        calls.clear()
        redirectTo=null
        wildcardChannels=false
        vodSimulation=false
        hugeEpisodeSeason=false
        episodeReportedTotal=null
        episodeFixtureCount=1200
        episodeFixturePageSize=20
        repeatEpisodePage=false
        fallbackEpisodePaging=false
        routeCompatibilityVod=false
        diagnosticMixedVod=false
        secondaryMembershipVod=false
        fileIdOnlyVod=false
        allOnlyVod=false
        vodTinyWildcard=false
        captureStyleVod=false
        longPagedSearchVod=false
        tivimatePushpaSearch=false
        unfilteredPagedSearchVod=false
        wildcardLanguageSearchVod=false
        deepPagination=false
        repeatWildcardPage=false
        categoriesPresent=false
        rejectAuth=false
        rejectFirstProfile=false
        denyGenres=false
        supplyChannels=false
        supplyUncategorizedChannels=false
        supplyCategoryScopedLiveChannels=false
        expireFirstCatalogToken=false
        catalogExpirationUsed=false
    }
    fun normalize(s:String)=s.trimEnd('/')
    suspend fun portalRedirectTargets(url:String, headers:Map<String,String>, followRedirects:Boolean=true, allowInsecureHttp:Boolean=false)=redirectTo?.let {listOf(it)} ?: emptyList<String>()
    fun encode(s:String)=s.replace(" ","%20").replace("*","%2A")
    suspend fun json(url:String,headers:Map<String,String> = emptyMap(),operation:String = "Provider request",followRedirects:Boolean=true,allowInsecureHttp:Boolean=false):JSONObject {
        calls.add(Call(url,headers,operation))
        // Primary VOD module ignores p= after page one; the Series module has
        // genuine paging. The client must detect the repeat and try the fallback.
        if(fallbackEpisodePaging && url.contains("action=get_ordered_list") &&
            url.contains("movie_id=1200") && url.contains("season_id=7")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val requested=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val served=if(module=="vod" && requested>1)1 else requested
            val rows=if(module in listOf("vod","series") && served in 1..2) {
                (0 until 14).map {offset ->
                    val n=28-(served-1)*14-offset
                    JSONObject(mapOf("id" to "fallback$n","name" to "Episode $n",
                        "is_episode" to 1,"season_id" to "7","series_number" to n,
                        "cmd" to "/media/file_$n.mpg"))
                }
            } else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to 28,"max_page_items" to 14))))
        }
        // 1,200-episode daily show, deliberately returned newest-first over 60 pages.
        // Validate that the production adapter publishes pages and preserves row ids.
        if(hugeEpisodeSeason && url.contains("action=get_ordered_list") &&
            url.contains("movie_id=1200") && url.contains("season_id=7")) {
            val pg=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val pageSize=episodeFixturePageSize.coerceAtLeast(1)
            val lastPage=(episodeFixtureCount+pageSize-1)/pageSize
            val servedPage=if(repeatEpisodePage && pg>lastPage)lastPage else pg
            val start=(servedPage-1)*pageSize
            val rows=if(servedPage in 1..lastPage) (0 until pageSize).mapNotNull {offset ->
                val n=episodeFixtureCount-start-offset
                if(n<=0)null else JSONObject(mapOf("id" to "ep$n", "name" to "Episode $n",
                    "is_episode" to 1,"season_id" to "7","series_number" to n,
                    "cmd" to "/media/file_$n.mpg"))
            } else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to (episodeReportedTotal ?: episodeFixtureCount),"max_page_items" to pageSize))))
        }
        if(url.contains("action=handshake")) {
            if(rejectAuth) throw IOException("Stalker handshake: provider rejected authorization")
            if(!url.contains("/stalker_portal/portal.php") && !url.contains("/stalker_portal/server/load.php")) throw IOException("Provider returned HTML")
            return JSONObject(mapOf("js" to JSONObject(mapOf("token" to "test-token"))))
        }
        if(rejectFirstProfile && url.contains("/stalker_portal/portal.php") && url.contains("action=get_profile")) throw IOException("Stalker get_profile: provider rejected authorization")
        // Synthetic regression derived from the redacted TiviMate PCAP:
        // a page for category 7 contains primary category 9 but secondary 7.
        if(wildcardLanguageSearchVod && url.contains("action=get_ordered_list") && url.contains("search=")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val category=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val titles=if(module=="vod" && category=="%2A") when(page) {
                1->listOf("Game of Thrones Hindi", "Game of Thrones English", "Game of Thrones Tamil")
                2->listOf("Game of Thrones Telugu", "Game of Thrones Arabic")
                else->emptyList()
            } else emptyList()
            val rows=titles.mapIndexed {i,title-> JSONObject(mapOf("id" to "${page*10+i}",
                "name" to title,"category_id" to "5","is_series" to 1)) }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to 5,"max_page_items" to 3))))
        }
        if(tivimatePushpaSearch && url.contains("action=get_ordered_list") && url.contains("search=")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val count=when(page){1,2,3->14;4->9;else->0}
            val rows=if(module=="vod") (0 until count).map {i ->
                val serial=(page-1)*14+i+1
                JSONObject(mapOf("id" to "pushpa-$serial","name" to "Pushpa Impossible $serial",
                    "category_id" to "7","is_series" to if(serial%7==0)1 else 0))
            } else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to if(module=="vod")51 else 0,"max_page_items" to 14))))
        }
        if((longPagedSearchVod || unfilteredPagedSearchVod) &&
            url.contains("action=get_ordered_list") && url.contains("search=")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val rows=if(module=="vod" && page<=7) (1..14).map { i ->
                JSONObject(mapOf("id" to (page*100+i).toString(),
                    "name" to if(longPagedSearchVod) "Orbit Title $page.$i" else "Unrelated Title $page.$i",
                    "category_id" to "5", "is_series" to if(i%3==0)1 else 0))
            } else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to if(unfilteredPagedSearchVod)103286 else 98,
                "max_page_items" to 14))))
        }
        if(fileIdOnlyVod && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val cats=if(module=="vod")listOf(JSONObject(mapOf("id" to "12","title" to "File ID fallback"))) else emptyList()
            return JSONObject(mapOf("js" to JSONArray(cats)))
        }
        if(fileIdOnlyVod && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val category=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val rows=if(module=="vod" && category in listOf("0","12"))listOf(
                JSONObject(mapOf("file_id" to "88123","name" to "File-ID Only Movie",
                    "category_id_1" to "12","is_series" to 0,"cmd" to "/media/file_88123.mpg"))
            ) else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to if(category=="0")1 else 1,"max_page_items" to 14))))
        }
        if(secondaryMembershipVod && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val cats=if(module=="vod")listOf(7,9).map {n ->
                JSONObject(mapOf("id" to n.toString(),"title" to "Genre $n"))
            } else emptyList()
            return JSONObject(mapOf("js" to JSONArray(cats)))
        }
        if(secondaryMembershipVod && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val cat=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val rows=if(module=="vod" && page=="1" && cat in listOf("0","7","9"))listOf(
                JSONObject(mapOf("id" to "123", "name" to "Cross Genre Movie",
                    "category_id" to "9","category_id_1" to "7","is_series" to 0)),
                JSONObject(mapOf("id" to "124", "name" to "Cross Genre Show",
                    "category_id" to "9","category_id_2" to "7","is_series" to 1))
            ) else emptyList()
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to if(cat=="0")103286 else 800,
                "max_page_items" to 14))))
        }
        // Regression based on the redacted user diagnostic: 162 mixed VOD
        // categories, vod/all=9 movies+5 series, total_items=103286, while
        // dedicated series/all and movie/all return no rows.
        if(diagnosticMixedVod && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val entries=if(module=="vod") (1..162).map {n ->
                JSONObject(mapOf("id" to n.toString(),"title" to when(n){1->"Films";2->"Series";3->"Mixed";else->"Category $n"}))
            } else emptyList()
            return JSONObject(mapOf("js" to JSONArray(entries)))
        }
        if(diagnosticMixedVod && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val category=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            fun item(id:Int,cat:Int,show:Boolean)=JSONObject(mapOf("id" to id.toString(),
                "name" to if(show)"Show $id" else "Movie $id", "category_id" to cat.toString(),
                "is_serial" to if(show)1 else 0))
            val rows=if(module!="vod" || page!="1")emptyList() else when(category) {
                "0" -> (1..9).map{item(it,1,false)} + (10..14).map{item(it,2,true)}
                "1" -> (100..113).map{item(it,1,false)}
                "2" -> (200..213).map{item(it,2,true)}
                "3" -> (300..306).map{item(it,3,false)}+(307..313).map{item(it,3,true)}
                else -> emptyList()
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to if(module=="vod" && category=="0")103286 else if(rows.isNotEmpty())767 else 0,
                "max_page_items" to 14))))
        }
        // Three distinct namespaces reuse category=5. The VOD route only
        // honours the older v40 dual-filter request; dedicated movie/series
        // routes honour capture-style genre=0. A wrong filter returns an
        // unrelated All page, which must not leak into category=5.
        if(routeCompatibilityVod && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val name=when(module) {"vod"->"Mixed Drama";"movie"->"Film Collection";"series"->"TV Collection";else->""}
            return JSONObject(mapOf("js" to JSONArray(if(name.isBlank())emptyList() else
                listOf(JSONObject(mapOf("id" to "5","title" to name))))))
        }
        if(routeCompatibilityVod && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val category=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val genre=Regex("[?&]genre=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            fun item(vararg pairs:Pair<String,Any>)=JSONObject(mapOf(*pairs))
            val entries:List<JSONObject> = when {
                page!="1" -> emptyList()
                module=="vod" && category=="5" && genre=="5" -> listOf(
                    item("id" to "10","name" to "Classic Film","category_id" to "5"),
                    item("id" to "11","name" to "Classic Serial","category_id" to "5",
                        "is_serial" to "1","series" to "[1,2,3]"))
                module=="vod" && category=="5" && genre=="0" -> listOf(
                    item("id" to "999","name" to "Unrelated Global Film","category_id" to "77"))
                module=="movie" && category=="5" && genre=="0" -> listOf(
                    item("id" to "410","name" to "Film Category Title","category_id" to "5"))
                module=="series" && category=="5" && genre=="0" -> listOf(
                    item("id" to "510","name" to "Dedicated Show","category_id" to "5"))
                category=="0" && module=="vod" -> listOf(item("id" to "10","name" to "Classic Film","category_id" to "5"),
                    item("id" to "11","name" to "Classic Serial","category_id" to "5","is_serial" to "1"))
                category=="0" && module=="movie" -> listOf(item("id" to "410","name" to "Film Category Title","category_id" to "5"))
                category=="0" && module=="series" -> listOf(item("id" to "510","name" to "Dedicated Show","category_id" to "5"))
                else -> emptyList()
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(entries),
                "total_items" to 100,"max_page_items" to 10))))
        }
        if(allOnlyVod && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            return JSONObject(mapOf("js" to JSONArray(listOf(
                JSONObject(mapOf("id" to "9", "title" to "Films")),
                JSONObject(mapOf("id" to "10", "title" to "Shows"))
            ))))
        }
        if(allOnlyVod && url.contains("action=get_ordered_list")) {
            val all=url.contains("category=0")
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val rows=if(!all) emptyList() else when(module) {
                "vod" -> listOf(JSONObject(mapOf("movie_id" to "700", "name" to "Recovered Movie", "category_id" to "9")))
                "series" -> listOf(JSONObject(mapOf("id" to "701", "name" to "Recovered Show", "category_id" to "10")))
                else -> emptyList()
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),
                "total_items" to 5,"max_page_items" to 10))))
        }
        if(captureStyleVod && url.contains("action=get_categories")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val rows=if(module=="vod") listOf(
                JSONObject(mapOf("id" to "5","title" to "Movies Drama")),
                JSONObject(mapOf("id" to "6","title" to "Shows Action")))
                else if(module=="series") listOf(JSONObject(mapOf("id" to "50","title" to "Shows Featured")))
                else emptyList()
            return JSONObject(mapOf("js" to JSONArray(rows)))
        }
        if(captureStyleVod && url.contains("action=get_ordered_list") &&
            (url.contains("type=vod") || url.contains("type=series"))) {
            val category=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val isSearch=url.contains("search=")
            if(!isSearch && (!url.contains("genre=0") || !url.contains("sortby=")))
                throw IOException("Incorrect VOD protocol parameters")
            if(isSearch && (!url.contains("category=0") || !url.contains("sortby=name")))
                throw IOException("Incorrect search protocol parameters")
            val rows=when {
                isSearch && module=="vod" -> listOf(
                    JSONObject(mapOf("id" to "90","name" to "Game of Thrones movie special","category_id" to "5")),
                    JSONObject(mapOf("id" to "91","name" to "Game of Thrones","category_id" to "50","is_series" to 1)))
                deepPagination && module=="vod" && category=="5" && url.contains("p=2") ->
                    listOf(JSONObject(mapOf("id" to "20","name" to "Second Drama Film","category_id" to "5")))
                deepPagination && module=="vod" && category=="5" && url.contains("p=3") ->
                    listOf(JSONObject(mapOf("id" to "30","name" to "Third Drama Film","category_id" to "5")))
                deepPagination && module=="vod" && category=="5" && !url.contains("p=1") -> emptyList()
                module=="vod" && category=="5" -> listOf(JSONObject(mapOf("id" to "10","name" to "Drama Film","category_id" to "5")))
                module=="vod" && category=="6" -> listOf(JSONObject(mapOf("id" to "11","name" to "TV Drama","category_id" to "6","is_series" to 1)))
                module=="series" && category=="50" -> listOf(JSONObject(mapOf("id" to "12","name" to "Featured Series","category_id" to "50","is_series" to 1)))
                else -> emptyList()
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),"total_items" to 120,"max_page_items" to 14))))
        }
        if(vodTinyWildcard && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            return JSONObject(mapOf("js" to JSONArray(listOf(
                JSONObject(mapOf("id" to "5","title" to "Drama")),
                JSONObject(mapOf("id" to "6","title" to "Action")),
                JSONObject(mapOf("id" to "7","title" to "Comedy"))
            ))))
        }
        if(vodSimulation && (url.contains("action=get_categories") || url.contains("action=get_genres"))) {
            return JSONObject(mapOf("js" to JSONArray(listOf(JSONObject(mapOf("id" to "5","title" to "Drama"))))))
        }
        if(vodSimulation && url.contains("action=create_link")) {
            return JSONObject(mapOf("js" to JSONObject(mapOf("cmd" to "ffmpeg http://media.example/movie-or-episode.m3u8"))))
        }
        if(vodTinyWildcard && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val genre=Regex("[?&]category=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            fun item(id:String,name:String,genre:String,series:Boolean=false)=JSONObject(mapOf(
                "id" to id,"name" to name,"category_id" to genre,"is_series" to if(series)1 else 0))
            val rows= when {
                module=="series" && (genre=="0" || genre=="%2A" || genre=="*") && page=="1" -> listOf(item("50","Featured Series","5",true))
                module=="vod" && (genre=="0" || genre=="%2A" || genre=="*") && page=="1" -> listOf(item("10","Featured Movie","5"),item("51","Mixed Series","6",true))
                module=="vod" && genre=="5" && page=="1" -> listOf(item("11","Category Movie","5"))
                module=="vod" && genre=="6" && page=="1" -> listOf(item("12","Ignored Filter Movie","5"),item("52","Action Series","6",true))
                module=="vod" && genre=="7" && page=="1" -> listOf(item("13","Comedy Movie","7"))
                else -> emptyList()
            }
            // Misleading small total: the client must still probe the next page.
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),"total_items" to 1,"max_page_items" to 30))))
        }
        if(vodSimulation && url.contains("action=get_ordered_list")) {
            val module=Regex("[?&]type=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val page=Regex("[?&]p=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val movieId=Regex("[?&]movie_id=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            val seasonId=Regex("[?&]season_id=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            fun item(vararg values:Pair<String,Any>)=JSONObject(mapOf(*values))
            val rows:List<JSONObject> = when {
                movieId=="200" && seasonId=="11" -> listOf(item("id" to "501","name" to "Episode 1","is_episode" to 1,"season_id" to "11","series_number" to 1,"file_id" to "901","cmd" to "/media/file_901.mpg"))
                movieId=="200" -> listOf(item("id" to "11","name" to "Season 1","is_season" to 1),item("id" to "12","name" to "Season 2","is_season" to 1))
                movieId=="100" -> emptyList() // classic series[] metadata fallback
                module=="series" && page=="1" -> listOf(item("id" to "200","name" to "Series Module Show","category_id" to "5","cmd" to "/series/200"))
                module=="vod" && page=="1" -> listOf(item("id" to "10","name" to "A movie","category_id" to "5","cmd" to "/movie/10"),item("id" to "100","name" to "Classic Show","category_id" to "5","is_series" to 1,"series" to JSONArray(listOf(1,2,3)),"cmd" to "/movie/100"))
                module=="vod" && page=="2" -> listOf(item("id" to "20","name" to "B movie","category_id" to "5","cmd" to "/movie/20"))
                else -> emptyList()
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(rows),"total_items" to if(movieId.isNotBlank())rows.size else 4,"max_page_items" to if(movieId.isNotBlank())rows.size else 2))))
        }
        if(url.contains("action=get_all_channels")) {
            if(expireFirstCatalogToken && !catalogExpirationUsed) {
                catalogExpirationUsed=true
                throw IOException("Stalker get_all_channels: provider rejected authorization")
            }
            return when {
                supplyChannels -> JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(listOf(
                    JSONObject(mapOf("id" to "101", "name" to "A channel", "tv_genre_id" to "4", "cmd" to "ffmpeg http://example.org/stream"))
                ))))))
                supplyUncategorizedChannels -> JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(listOf(
                    JSONObject(mapOf("id" to "201", "name" to "Uncategorized channel", "cmd" to "ffmpeg http://example.org/stream"))
                ))))))
                else -> JSONObject(mapOf("js" to JSONArray()))
            }
        }
        if(url.contains("action=get_ordered_list")) {
            val isWildcard=url.contains("genre=%2A") || url.contains("genre=*")
            val requestedGenre=Regex("[?&]genre=([^&]+)").find(url)?.groupValues?.get(1).orEmpty()
            if(supplyCategoryScopedLiveChannels && requestedGenre=="4") {
                val data=JSONArray(listOf(JSONObject(mapOf(
                    "id" to "202", "name" to "News channel without genre field", "cmd" to "ffmpeg http://example.org/stream"
                ))))
                return JSONObject(mapOf("js" to JSONObject(mapOf(
                    "data" to data, "total_items" to 1, "max_page_items" to 1
                ))))
            }
            if (isWildcard && wildcardChannels) {
                val page2=url.contains("p=2")
                val id=if(page2 && !repeatWildcardPage) "102" else "101"
                val data=if(!page2 || repeatWildcardPage || url.contains("p=2"))
                    JSONArray(listOf(JSONObject(mapOf("id" to id,"name" to "Wildcard channel $id", "tv_genre_id" to "4","cmd" to "ffmpeg http://example.org/stream")))) else JSONArray()
                return JSONObject(mapOf("js" to JSONObject(mapOf("data" to data,"total_items" to 2,"max_page_items" to 1))))
            }
            return JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray()))))
        }
        if(url.contains("action=get_genres") && denyGenres) throw IOException("Stalker get_genres: provider rejected authorization")
        if(url.contains("action=get_genres") && categoriesPresent) return JSONObject(mapOf("js" to JSONArray(listOf(JSONObject(mapOf("id" to "4", "title" to "News"))))))
        return JSONObject(mapOf("js" to JSONObject()))
    }
}
