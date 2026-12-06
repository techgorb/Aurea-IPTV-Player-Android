package com.techgorb.iptv.nativeapp.data

import com.techgorb.iptv.nativeapp.provider.M3uProvider
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability
import android.net.Uri
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.IOException

class CatalogRepository(private val db: TvDatabase) {
    companion object {
        /** Cross-activity/process-session guard: one catalogue replacement per source at a time. */
        private val sourceScanLocks = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
        private val stalkerDiscoveryLocks = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
    }
    private val stalkerLocks = mutableMapOf<Long,Mutex>()
    // Session cache is owned by StalkerProvider.shared across Activities.
    private fun provider(source:Source):StalkerProvider = StalkerProvider.shared(source)
    data class PagedResult(
        val entries:List<MediaEntry>,
        val hasMore:Boolean,
        val serverPageSignature:String="",
        val providerTotal:Int=0
    )
    private val vodSweepOffsets=java.util.concurrent.ConcurrentHashMap<Pair<Long,Kind>,Int>()
    private val sweepTrackers=java.util.concurrent.ConcurrentHashMap<Triple<Long,Kind,String>,VodPageTracker>()
    private val mobileCategoryTrackers=java.util.concurrent.ConcurrentHashMap<Triple<Long,Kind,String>,VodPageTracker>()
    private val mobileCategoryLocks=mutableMapOf<Triple<Long,Kind,String>,Mutex>()
    // The discovered VOD directory is not a type-specific directory on mixed
    // portals. Keep the raw routes in Movies provisionally, and add routes to
    // Series only after the provider identifies a series category or returns
    // series records. Foreground fetches always classify both types.
    private val seededStalkerDirectory=mutableMapOf<Long,Source>()
    private val sampledRoutes=mutableMapOf<Long,MutableSet<String>>()
    // A valid 200 response with an unrecognized first page is NOT a verified
    // empty category. Defer it for this activity session, retry on the next
    // discovery pass or source refresh instead of hiding it permanently.
    private val deferredRoutes=mutableMapOf<Long,MutableSet<String>>()
    private data class XtreamKindResult(
        val kind:Kind,val imported:Int,val available:Boolean,val error:Exception?=null
    )

    private fun registerObservedVod(source:Source,rows:List<MediaEntry>) {
        val rawLabels=db.rawVodDirectory(source.id).associate {it.id to it.name}
        for(actualKind in listOf(Kind.MOVIE,Kind.SERIES)) {
            val categories=rows.asSequence().filter {it.kind==actualKind && it.parentId.isBlank()}
                .flatMap {row -> (listOf(row.categoryId)+row.extraCategoryIds).asSequence().map {route ->
                    Category(route,rawLabels[route] ?: if(route==row.categoryId)row.categoryName else route,actualKind)
                } }
                .filter {it.id.isNotBlank() && it.id!="*" && it.id!="0"}
                .distinctBy {it.id}.toList()
            db.putVodCategoriesIfMissing(source.id,actualKind,categories)
        }
    }

    private suspend fun seedStalkerDirectory(source:Source,p:StalkerProvider) {
        if(synchronized(seededStalkerDirectory){seededStalkerDirectory[source.id]==source})return
        val discovered=p.catalogCategorySources()
        val raw=discovered.flatMap {it.categories}.distinctBy {it.id}.toMutableList()
        // Some portals expose module-wide All results without a category
        // directory for that module. Add a durable hidden route independently
        // per module so a missing Series directory cannot hide Series rows just
        // because the Movies module did expose categories (and vice versa).
        val modulesWithRoutes=raw.mapNotNull { com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(it.id).first }.toSet()
        for(module in listOf("vod","movie","series").filter {it !in modulesWithRoutes}) {
            currentCoroutineContext().ensureActive()
            val header=try { p.catalogHeader(module) }
                catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){continue}
            if(header.totalReported>0) {
                raw.add(Category("$module::0", "All", if(module=="series")Kind.SERIES else Kind.MOVIE))
            }
        }
        db.putRawVodDirectory(source.id,raw)
        val checked=db.checkedVodRoutes(source.id)
        // When the portal has its own Series module, type=vod is the Movies
        // directory (TiviMate lists it that way): publish it immediately.
        val hasSeriesModule=discovered.any {it.module=="series" && it.categories.isNotEmpty()}
        for(group in discovered) {
            // Do not restore provisional Movie categories after a prior scan
            // already verified the route as Series-only.
            val unresolved=group.categories.filter {it.id !in checked}
            // A mixed type=vod directory is NOT a Movie directory. Publishing
            // all its routes before a first-page check makes empty Movie rows
            // and hides the corresponding Series rows. Dedicated movie/series
            // modules and explicitly marked series routes can publish early.
            db.putVodCategories(source.id,Kind.MOVIE,
                unresolved.filter {it.kind==Kind.MOVIE && (group.module=="movie" || (group.module=="vod" && hasSeriesModule))})
            db.putVodCategories(source.id,Kind.SERIES,unresolved.filter {it.kind==Kind.SERIES})
        }
        val names=raw.associate {it.id to it.name}
        for(module in discovered.map {it.module}.distinct()) {
            val sample=try {p.quickAllSample(module,names)}
                catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){continue}
            if(sample.entries.isNotEmpty()) {
                db.putMedia(sample.entries)
                registerObservedVod(source,sample.entries)
            }
        }
        synchronized(seededStalkerDirectory){seededStalkerDirectory[source.id]=source}
    }

    data class SampleProgress(val sampled:Int,val newMovies:Int,val newSeries:Int,val hasMore:Boolean)
    /** v40-style quick discovery: inspect only page 1 of a few unvisited VOD
     * genres, never block Add Source or crawl every title. The browser calls
     * this in a background coroutine while foreground navigation keeps its
     * own request capacity. Each sample classifies BOTH media types. */
    suspend fun sampleStalkerCategoryBatch(source:Source,limit:Int=3):SampleProgress = withContext(Dispatchers.IO) {
        require(source.type==SourceType.STALKER)
        val routes=db.rawVodDirectory(source.id).ifEmpty {
            (db.vodCategories(source.id,Kind.MOVIE)+db.vodCategories(source.id,Kind.SERIES))
                .distinctBy {it.id}
        }.filter {it.id!="*" && it.id!="0"}
        val visited=synchronized(sampledRoutes){sampledRoutes.getOrPut(source.id){java.util.Collections.synchronizedSet(db.checkedVodRoutes(source.id).toMutableSet())}}
        val deferred=synchronized(deferredRoutes){deferredRoutes.getOrPut(source.id){java.util.Collections.synchronizedSet(mutableSetOf())}}
        val toSample=routes.filter {it.id !in visited && it.id !in deferred}.take(limit.coerceIn(1,6))
        var sampled=0
        var movies=0
        var series=0
        for(cat in toSample) {
            currentCoroutineContext().ensureActive()
            val (module,id)=com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(cat.id)
            if(module==null) {
                synchronized(sampledRoutes){visited.add(cat.id)}
                continue
            }
            val sample=try {provider(source).catalogSample(module,id,1,mapOf(cat.id to cat.name))}
                catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){null}
            if(sample!=null && (sample.entries.isNotEmpty() || sample.totalReported==0)) {
                synchronized(sampledRoutes){visited.add(cat.id)}
                db.markVodRouteChecked(source.id,cat.id)
                db.classifyVodCategory(source.id,cat,sample.entries,sample.totalReported)
                for(k in listOf(Kind.MOVIE,Kind.SERIES))
                    db.putVodPageProgress(source.id,k,cat.id,1,!sample.hasMore)
                db.putStalkerIndexProgress(source.id,cat.id,1,sample.signature,0,!sample.hasMore,sample.pageSize)
                sampled++
                movies+=sample.entries.count{it.kind==Kind.MOVIE}
                series+=sample.entries.count{it.kind==Kind.SERIES}
                db.putMedia(sample.entries)
                registerObservedVod(source,sample.entries)
            } else {
                synchronized(deferredRoutes){deferred.add(cat.id)}
            }
        }
        val remaining=routes.any {it.id !in visited && it.id !in deferred}
        SampleProgress(sampled,movies,series,remaining)
    }

    /** Round-robin deep catalog traversal for the All Movies / All Series view.
     * A single pass over only the first page of each category is insufficient
     * for large Stalker libraries. Keep a durable (category,page) cursor and
     * fetch a bounded number of provider pages only when the browser needs them.
     * Never run an unbounded provider crawl on setup or the D-pad thread.
     */
    suspend fun expandStalkerCategories(source:Source, kind:Kind, count:Int=4):PagedResult {
        require(source.type==SourceType.STALKER && kind!=Kind.LIVE)
        val lock=synchronized(stalkerLocks) {stalkerLocks.getOrPut(source.id){Mutex()} }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val provider=provider(source)
                val all=db.vodCategories(source.id,kind).ifEmpty {
                    provider.vodCategories(kind).also { db.putVodCategories(source.id,kind,it) }
                }
                val known=all.filter {it.id!="*" && it.id!="0"}
                if(known.isEmpty())return@withContext PagedResult(emptyList(),false)
                val names=all.associate {it.id to it.name}
                val key=source.id to kind
                val progress=db.vodPageProgressMap(source.id,kind).toMutableMap()
                var index=(vodSweepOffsets[key] ?: 0)%known.size
                val found=LinkedHashMap<String,MediaEntry>()
                var attempted=0
                var scanned=0
                // Visit each category at most once per invocation; skip finished
                // categories without generating extra network traffic.
                while(attempted<count.coerceIn(1,8) && scanned<known.size) {
                    currentCoroutineContext().ensureActive()
                    val category=known[index]
                    index=(index+1)%known.size
                    scanned++
                    val cursor=progress[category.id]
                    if(cursor?.finished==true)continue
                    val page=(cursor?.page ?: 0)+1
                    val batch=try {provider.vodPage(kind,category.id,page,names)}
                        catch(cancel:CancellationException) {throw cancel}
                        catch (_:Exception) { // Transient error: keep cursor so retry is possible.
                            break
                        }
                    attempted++
                    batch.entries.forEach {found.putIfAbsent(it.uid,it)}
                    registerObservedVod(source,batch.observed)
                    val trackerKey=Triple(source.id,kind,category.id)
                    val tracker=sweepTrackers.getOrPut(trackerKey) {VodPageTracker()}
                    val done=tracker.exhausted(page,batch.serverPageSignature,batch.hasMore)
                    db.putVodPageProgress(source.id,kind,category.id,page,done)
                    progress[category.id]=TvDatabase.VodPageProgress(page,done)
                }
                vodSweepOffsets[key]=index
                if(found.isNotEmpty())db.putMedia(found.values.toList())
                PagedResult(found.values.toList(),known.any {progress[it.id]?.finished!=true})
            }
        }
    }
    /** Load the next pages for the category the phone user is actually viewing.
     * This avoids the old mobile behaviour of sweeping unrelated categories when
     * one selected category ran out of cached rows. Page commits are durable and
     * each invocation is bounded so scrolling remains responsive.
     */
    suspend fun loadMoreStalkerCategory(source:Source,kind:Kind,category:String,
        targetCount:Int,maxPages:Int=4):PagedResult {
        require(source.type==SourceType.STALKER && kind!=Kind.LIVE)
        val key=Triple(source.id,kind,category)
        val lock=synchronized(mobileCategoryLocks) {mobileCategoryLocks.getOrPut(key){Mutex()} }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val alreadyLoaded=db.countCategoryBrowseTitles(source.id,kind,category)
                if(alreadyLoaded>=targetCount.coerceAtLeast(0)) {
                    val cursor=db.vodPageProgress(source.id,kind,category)
                    return@withContext PagedResult(emptyList(),cursor?.finished!=true)
                }
                val names=(db.rawVodDirectory(source.id)+db.vodCategories(source.id,kind))
                    .associate {it.id to it.name}
                val found=LinkedHashMap<String,MediaEntry>()
                var lastSignature=""
                var providerTotal=0
                var more=true
                var attempts=0
                while(attempts<maxPages.coerceIn(1,8) && more) {
                    currentCoroutineContext().ensureActive()
                    val cursor=db.vodPageProgress(source.id,kind,category)
                    if(cursor?.finished==true) {more=false;break}
                    val page=(cursor?.page ?: 0)+1
                    val result=provider(source).vodPage(kind,category,page,names)
                    // An empty filtered response with a positive total is not
                    // proof the category is empty. Leave its cursor untouched so
                    // an explicit Retry or a later refresh can ask again.
                    if(result.observed.isEmpty() && result.providerTotal>0)
                        throw IOException("Provider returned no classifiable items for a non-empty category")
                    if(result.observed.isNotEmpty()) {
                        db.putMedia(result.observed)
                        registerObservedVod(source,result.observed)
                    }
                    result.entries.forEach {found.putIfAbsent(it.uid,it)}
                    providerTotal=maxOf(providerTotal,result.providerTotal)
                    lastSignature=result.serverPageSignature
                    val tracker=mobileCategoryTrackers.getOrPut(key){VodPageTracker()}
                    val finished=tracker.exhausted(page,result.serverPageSignature,result.hasMore)
                    db.putVodPageProgress(source.id,kind,category,page,finished)
                    attempts++
                    more=!finished
                    if(db.countCategoryBrowseTitles(source.id,kind,category)>=targetCount.coerceAtLeast(0))break
                    // No result of either kind and no provider continuation is a
                    // genuine end; otherwise a mixed page may still lead to the
                    // requested type on the next page.
                    if(result.observed.isEmpty())break
                }
                PagedResult(found.values.toList(),more,lastSignature,providerTotal)
            }
        }
    }

    suspend fun moreStalker(source:Source,kind:Kind,category:String,page:Int):PagedResult {
        require(source.type==SourceType.STALKER && kind!=Kind.LIVE)
        // Page reads may run concurrently (bounded to two by the TV browser).
        // The provider protects authentication refresh; OkHttp and SQLite both
        // support concurrent reads/serialized writes. A repository-wide mutex
        // here previously made look-ahead perform like synchronous paging.
        return withContext(Dispatchers.IO) {
            // Verified category rows may not yet be published for the opposite
            // media type; use the raw discovered route directory for labels.
            val names=(db.rawVodDirectory(source.id)+db.vodCategories(source.id,kind))
                .associate {it.id to it.name}
            val result=provider(source).vodPage(kind,category,page,names)
            db.putMedia(result.observed)
            registerObservedVod(source,result.observed)
            PagedResult(result.entries,result.hasMore,result.serverPageSignature,result.providerTotal)
        }
    }
    private val xtreamLocks=mutableMapOf<String,Mutex>()
    /** Xtream returns a category as an array, not reliable remote pages. Fetch
     * ONLY the requested category and subsequently page from local SQLite. */
    suspend fun moreXtream(source:Source,kind:Kind,category:String?,
        onProgress:(Int)->Unit = {}):Int {
        val apiSource = XtreamM3uApiCapability.providerSource(db.applicationContext(), source)
            ?: throw IllegalArgumentException("This source has no verified Xtream API catalogue")
        require(kind!=Kind.LIVE)
        val key="${source.id}:${kind.name}:${category ?: "*"}"
        val lock=synchronized(xtreamLocks){xtreamLocks.getOrPut(key){Mutex()}}
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val cat=category?.let {id -> db.vodCategories(source.id,kind).firstOrNull {it.id==id}
                    ?: Category(id,id,kind)}
                val progress=db.vodPageProgress(source.id,kind,category ?: "*")
                    ?: db.vodPageProgress(source.id,kind,"*")
                if(progress?.finished==true)return@withContext db.count(source.id,kind)
                // Incremental SQLite batches; never allocate an entire massive
                // Xtream category. Mark complete only after all bytes are parsed.
                var imported=0
                val total=XtreamProvider(apiSource).streamItems(kind,cat) { batch ->
                    db.putMedia(batch)
                    imported+=batch.size
                    onProgress(imported)
                }
                db.putVodPageProgress(source.id,kind,category ?: "*",1,true)
                total
            }
        }
    }
    suspend fun discoverStalkerCategories(source:Source,kind:Kind):List<Category> {
        require(kind!=Kind.LIVE && source.type==SourceType.STALKER)
        val cached=withContext(Dispatchers.IO){db.vodCategories(source.id,kind)}
        if(cached.isNotEmpty())return cached
        val lock=synchronized(stalkerLocks) {stalkerLocks.getOrPut(source.id){Mutex()} }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                seedStalkerDirectory(source,provider(source))
                db.vodCategories(source.id,kind)
            }
        }
    }
    suspend fun stalkerSeasons(source:Source,series:MediaEntry):List<StalkerSeason> = withContext(Dispatchers.IO) {
        provider(source).seasons(series)
    }
    suspend fun stalkerEpisodes(source:Source,series:MediaEntry,season:StalkerSeason):List<MediaEntry> = withContext(Dispatchers.IO) {
        provider(source).episodes(series,season)
    }

    suspend fun stalkerEpisodesProgressive(source:Source,series:MediaEntry,season:StalkerSeason,
        onBatch:suspend (List<MediaEntry>)->Unit):List<MediaEntry> = withContext(Dispatchers.IO) {
        provider(source).episodesProgressive(series,season,onBatch)
    }

    suspend fun stalkerEpisodePages(source:Source,series:MediaEntry,season:StalkerSeason,
        onPage:suspend (StalkerProvider.EpisodePageBatch)->Unit):List<MediaEntry> = withContext(Dispatchers.IO) {
        provider(source).episodesWithPages(series,season,onPage)
    }

    data class VodIndexProgress(
        val stage:String, val movies:Int, val series:Int,
        val movieCategories:Int, val seriesCategories:Int,
        /** First-page route attempts completed, including failed attempts. */
        val requestsFinished:Int, val requestsPlanned:Int,
        /** Routes with a valid first-page response durably checkpointed. */
        val routesVerified:Int = 0,
        /** Routes left retryable after transport/parse/provider-filter failures. */
        val retryableFailures:Int = 0,
        /** Distinct first-page poster records cached locally, not provider totals. */
        val moviePreviews:Int = 0,
        val seriesPreviews:Int = 0
    ) {
        val isDiscoveryComplete:Boolean get() = requestsPlanned > 0 &&
            requestsFinished >= requestsPlanned && retryableFailures == 0 && routesVerified >= requestsPlanned
    }

    /** First-page/category discovery based on the captured Stalker request pattern.
     * It publishes categories, provider totals and the initial usable preview.
     * Remaining category pages and series episode pages are fetched on demand;
     * global Stalker search uses the provider's own search endpoint. This avoids
     * a 150K+ background crawl competing with the user's search and playback.
     *
     * Requests are bounded (3 initially, adaptively 2–5) and committed page-by-page.
     * An empty page with a positive provider total remains retryable; preview counts
     * are never presented as proof that the full catalogue is indexed.
     */
    /**
     * TiviMate-style Stalker setup: fetch the Movies/Series category directories
     * (plus a first "All" page per module) and stop. Titles inside a category are
     * loaded page by page only when the user opens it; nothing is bulk-indexed.
     */
    suspend fun quickStalkerSetup(source:Source) {
        require(source.type==SourceType.STALKER)
        withContext(Dispatchers.IO) {
            stalkerDiscoveryLocks.computeIfAbsent(source.id) { Mutex() }.withLock {
                synchronized(seededStalkerDirectory){seededStalkerDirectory.remove(source.id)}
                val p=provider(source)
                seedStalkerDirectory(source,p)
                // One header request per module: provider-reported Movies/Series totals
                // for the source summary, without indexing any titles.
                val categoriesByModule=runCatching { db.rawVodDirectory(source.id)
                    .groupingBy { com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(it.id).first }.eachCount() }.getOrDefault(emptyMap())
                for(module in listOf("vod","movie","series")) {
                    currentCoroutineContext().ensureActive()
                    val header=try {p.catalogHeader(module)}
                        catch(cancel:CancellationException){throw cancel}
                        catch(_:Exception){continue}
                    var total=header.totalReported
                    // Some portals put the number of PAGES in total_items. A real title
                    // total can't be smaller than one full page or than the number of
                    // categories, so convert it (pages x page size) in that case.
                    val categories=categoriesByModule[module] ?: 0
                    val looksLikePages=total>0 && header.pageSize>0 && header.firstPageRows>=header.pageSize &&
                        (total<header.pageSize || (categories>0 && total<categories))
                    if(looksLikePages) total*=header.pageSize
                    AppLog.record(db.applicationContext(),"SOURCE","STALKER_MODULE_TOTAL",
                        "module=$module total_items=${header.totalReported} pageSize=${header.pageSize} categories=$categories pagesFix=$looksLikePages")
                    if(total>0)db.putVodCategoryTotal(source.id,module,"0",total,
                        when(module){"movie"->Kind.MOVIE;"series"->Kind.SERIES;else->null})
                }
                // Background warm-up (as in 0.10.85 and TiviMate's capture): page 1 of
                // each category, which gives per-category totals for the Movies/Series
                // counts. One request per category; it never blocks setup.
                StalkerCatalogIndexWorker.schedule(db.applicationContext(),source.id)
            }
        }
    }

    suspend fun prepareStalkerVod(source:Source, report:suspend (VodIndexProgress)->Unit):VodIndexProgress {
        require(source.type==SourceType.STALKER)
        return withContext(Dispatchers.IO) {
          stalkerDiscoveryLocks.computeIfAbsent(source.id) { Mutex() }.withLock {
            val p=provider(source)
            seedStalkerDirectory(source,p)
            val routes=db.rawVodDirectory(source.id)
            val names=routes.associate {it.id to it.name}
            val routeIds=routes.map {it.id}.toSet()
            // Checkpoints from categories removed by a provider refresh must not
            // inflate this generation's completion percentage.
            val initialChecked=db.checkedVodRoutes(source.id).intersect(routeIds)
            val pending=routes.filter {it.id !in initialChecked}
            var attempted=0
            var successes=initialChecked.size
            var concurrency=StalkerDiscoveryConcurrencyPolicy.INITIAL
            suspend fun publish(stage:String):VodIndexProgress {
                val checked=db.checkedVodRoutes(source.id).intersect(routeIds)
                val failures=(routes.size-checked.size).coerceAtLeast(0)
                val value=VodIndexProgress(
                    stage=stage,
                    movies=db.count(source.id,Kind.MOVIE),
                    series=db.count(source.id,Kind.SERIES),
                    movieCategories=db.vodCategories(source.id,Kind.MOVIE).size,
                    seriesCategories=db.vodCategories(source.id,Kind.SERIES).size,
                    requestsFinished=(initialChecked.size+attempted).coerceAtMost(routes.size),
                    requestsPlanned=routes.size,
                    routesVerified=checked.size,
                    retryableFailures=failures,
                    moviePreviews=db.count(source.id,Kind.MOVIE),
                    seriesPreviews=db.count(source.id,Kind.SERIES)
                )
                report(value)
                return value
            }
            publish(if(pending.isEmpty()) "Refreshing provider totals" else "Discovering VOD categories")
            for(batch in pending.chunked(8)) {
                currentCoroutineContext().ensureActive()
                val groups=batch.chunked(concurrency)
                for(group in groups) {
                    val samples=coroutineScope { group.map {cat -> async(Dispatchers.IO) {
                        val startedAt=System.nanoTime()
                        val (module,id)=com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(cat.id)
                        if(module==null)null else try {
                            val result=p.catalogSample(module,id,1,names)
                            Triple(cat,result,((System.nanoTime()-startedAt)/1_000_000L).coerceAtLeast(1L))
                        } catch(cancel:CancellationException){throw cancel}
                          catch(_:Exception){null}
                    } }.awaitAll() }
                    val completed=samples.filterNotNull()
                    val latencies=completed.map { it.third }
                    val averageLatency=if(latencies.isEmpty()) 0L else latencies.average().toLong()
                    var failedInGroup=samples.count { it==null }
                    for(result in samples) {
                        attempted++
                        if(result==null)continue
                        val (cat,sample,_)=result
                        // Empty + positive total means a filtered page failed to yield
                        // usable records. Keep it retryable instead of recording zero.
                        if(sample.entries.isEmpty() && sample.totalReported>0) {
                            failedInGroup++
                            continue
                        }
                        successes++
                        // Preserve both kinds for mixed pages and every primary/secondary
                        // category ID. Database writes are idempotent by source/module/id.
                        if(sample.entries.isNotEmpty())db.putMedia(sample.entries)
                        db.classifyVodCategory(source.id,cat,sample.entries,sample.totalReported)
                        for(k in listOf(Kind.MOVIE,Kind.SERIES))
                            db.putVodPageProgress(source.id,k,cat.id,1,!sample.hasMore)
                        db.putStalkerIndexProgress(source.id,cat.id,1,sample.signature,0,!sample.hasMore,sample.pageSize)
                        registerObservedVod(source,sample.entries)
                        db.markVodRouteChecked(source.id,cat.id)
                        synchronized(sampledRoutes) {
                            sampledRoutes.getOrPut(source.id){java.util.Collections.synchronizedSet(mutableSetOf())}.add(cat.id)
                        }
                    }
                    concurrency=StalkerDiscoveryConcurrencyPolicy.next(
                        current=concurrency,
                        attempts=samples.size,
                        failures=failedInGroup.coerceAtMost(samples.size),
                        averageLatencyMs=averageLatency
                    )
                }
                publish("Discovering VOD categories")
            }
            // Keep the observed two-layer pattern: category pages provide category
            // totals/previews; one All/header read per available module records the
            // module total separately. A mixed `vod` total is never Movies or Series.
            for(module in listOf("vod","movie","series")) {
                currentCoroutineContext().ensureActive()
                val header=try {p.catalogHeader(module)}
                    catch(cancel:CancellationException){throw cancel}
                    catch(_:Exception){continue}
                if(header.totalReported>0)db.putVodCategoryTotal(source.id,module,"0",header.totalReported,
                    when(module){"movie"->Kind.MOVIE;"series"->Kind.SERIES;else->null})
            }
            val verifiedFinal=db.checkedVodRoutes(source.id).count {it in routeIds}
            val final=publish(if(routes.isEmpty()) "Provider did not expose a VOD category directory"
                else if(verifiedFinal==routes.size) "Initial VOD discovery complete"
                else "Initial VOD discovery partial · retryable categories remain")
            final
          }
        }
    }

    /**
     * Resumable background Stalker catalogue crawl. Each provider page is
     * committed before the next request; the route/page/signature cursor lives
     * in SQLite so Android process death never restarts a 150K+ catalogue from
     * zero. One worker invocation is deliberately bounded; WorkManager queues
     * continuation jobs until every discovered route is exhausted.
     */
    suspend fun indexStalkerVodBatch(source:Source,maxPages:Int=60):Boolean {
        require(source.type==SourceType.STALKER)
        return withContext(Dispatchers.IO) {
            stalkerDiscoveryLocks.computeIfAbsent(source.id) { Mutex() }.withLock {
                val p=provider(source)
                if(db.rawVodDirectory(source.id).isEmpty()) seedStalkerDirectory(source,p)
                val routes=db.rawVodDirectory(source.id)
                if(routes.isEmpty()) {
                    // A zero-route source is complete only when each Stalker VOD
                    // module independently confirms an empty catalogue. A failed
                    // header request propagates and WorkManager retries it.
                    val totals=listOf("vod","movie","series").map { p.catalogHeader(it).totalReported }
                    if(totals.any {it>0}) throw IOException("Stalker reports VOD items but exposes no indexable category route")
                    return@withLock true
                }
                val names=routes.associate {it.id to it.name}
                val pending=java.util.ArrayDeque(routes.filter { route ->
                    db.stalkerIndexProgress(source.id,route.id)?.finished != true
                })
                var requests=0
                val requestBudget=maxPages.coerceIn(1,100)
                val networkConcurrency=4
                while(pending.isNotEmpty() && requests<requestBudget) {
                    currentCoroutineContext().ensureActive()
                    val round=buildList {
                        repeat(minOf(networkConcurrency,pending.size,requestBudget-requests)) {
                            add(pending.removeFirst())
                        }
                    }
                    // Network calls run concurrently, but SQLite commits remain
                    // serial on this coroutine to avoid overlapping write transactions.
                    val fetched=coroutineScope {
                        round.map { route -> async(Dispatchers.IO) {
                            val cursor=db.stalkerIndexProgress(source.id,route.id)
                            val page=(cursor?.page ?: 0)+1
                            Triple(route, cursor, runCatching {
                                p.vodPage(Kind.MOVIE,route.id,page,names)
                            })
                        } }.awaitAll()
                    }
                    var firstFailure:Throwable?=null
                    for(result in fetched) {
                        val route=result.first
                        val cursor=result.second
                        val page=(cursor?.page ?: 0)+1
                        val attempt=result.third
                        if(attempt.isFailure) {
                            if(firstFailure==null) firstFailure=attempt.exceptionOrNull()
                            pending.addLast(route)
                            continue
                        }
                        val batch=attempt.getOrThrow()
                        val observed=batch.observed
                        val pageSize=batch.providerPageSize.takeIf {it>0} ?: cursor?.pageSize ?: 0
                        val totalStillExpectsRows=CatalogPagePolicy.hasMore(page,batch.providerTotal,pageSize,observed.size)
                        val pageHasMore=batch.hasMore || totalStillExpectsRows
                        if(observed.isEmpty() && batch.providerTotal>0 && (pageHasMore || page==1)) {
                            if(firstFailure==null) firstFailure=IOException("Stalker returned an empty page before its reported catalogue end")
                            pending.addLast(route)
                            continue
                        }
                        if(observed.isNotEmpty()) {
                            db.putMedia(observed)
                            registerObservedVod(source,observed)
                        }
                        val repeated=if(batch.serverPageSignature.isNotBlank() &&
                            batch.serverPageSignature==cursor?.signature) cursor.repeatCount+1 else 0
                        if(repeated>=2) {
                            if(firstFailure==null) firstFailure=IOException("Stalker portal repeated a catalogue page; route left incomplete")
                            pending.addLast(route)
                            continue
                        }
                        if(page>=10_000) {
                            if(firstFailure==null) firstFailure=IOException("Stalker catalogue reached the safety page limit; route left incomplete")
                            pending.addLast(route)
                            continue
                        }
                        val finished=!pageHasMore
                        db.putStalkerIndexProgress(source.id,route.id,page,batch.serverPageSignature,repeated,finished,pageSize)
                        // Both user-facing kinds share the completed network cursor;
                        // the returned page may contain Movies and Series together.
                        for(k in listOf(Kind.MOVIE,Kind.SERIES))
                            db.putVodPageProgress(source.id,k,route.id,page,finished)
                        if(!finished) pending.addLast(route)
                    }
                    requests+=round.size
                    if(firstFailure!=null) throw IOException("Stalker catalogue indexing paused after a provider page failed",firstFailure)
                }
                db.stalkerIndexFinished(source.id)
            }
        }
    }

    /** Search exactly one provider page. The browser keeps page cursors so
     * results can continue well beyond the former fixed four-page cutoff. */
    suspend fun searchStalkerVodPage(source:Source,term:String,module:String,page:Int,category:String="0"):StalkerProvider.SearchPage {
        require(source.type==SourceType.STALKER)
        return withContext(Dispatchers.IO) {
            val result=provider(source).searchVodPage(module,term,page,category)
            if(result.entries.isNotEmpty())db.putMedia(result.entries)
            result
        }
    }

    /**
     * Provider-compatible global Stalker VOD search. The portal's `vod` module and
     * category=0 are queried once per page; every page is classified into both
     * Movies and Series. This is also the shared implementation for per-kind
     * library screens, preventing separate duplicated module searches.
     */
    suspend fun searchStalkerVodGlobal(source:Source,term:String,maxPages:Int=250,quiet:Boolean=false):List<MediaEntry> {
        require(source.type==SourceType.STALKER)
        require(maxPages in 1..500)
        return withContext(Dispatchers.IO) {
            val found=java.util.concurrent.ConcurrentHashMap<String,MediaEntry>()
            // Portal-side search (like TiviMate: get_ordered_list&category=0&search=).
            // Portals with a separate Series module are searched there too, in parallel.
            coroutineScope {
                stalkerSearchModules(source).map { module -> async(Dispatchers.IO) {
                    var previousSignature=""
                    var consecutiveUnmatchedPages=0
                    for(page in 1..maxPages) {
                        currentCoroutineContext().ensureActive()
                        val batch=try {provider(source).searchVodPage(module,term,page,"0")}
                            catch(cancel:CancellationException){throw cancel}
                            catch(e:Exception){ if(module=="vod" && page==1)throw e else break }
                        if(batch.signature.isBlank() || batch.signature==previousSignature)break
                        previousSignature=batch.signature
                        batch.entries.forEach { row -> found.putIfAbsent("${row.sourceId}:${row.kind}:${row.uid}",row) }
                        // A few Stalker forks ignore search= and return ordinary catalogue
                        // pages. Never turn a search into an exhaustive catalogue crawl.
                        consecutiveUnmatchedPages = if(batch.rawCount>0 && batch.entries.isEmpty()) consecutiveUnmatchedPages+1 else 0
                        if(consecutiveUnmatchedPages>=2 || !batch.hasMore)break
                    }
                } }.awaitAll()
            }
            val rows=found.values.toList()
            if(rows.isNotEmpty())db.putMedia(rows)
            if(!quiet) AppLog.record(db.applicationContext(),"SEARCH","PROVIDER_SEARCH","source=STALKER term=\"${term.take(40)}\" results=${rows.size}")
            rows
        }
    }

    /** Stalker modules to search: always `vod`, plus `series` when the portal has one. */
    fun stalkerSearchModules(source:Source):List<String> {
        val hasSeries=runCatching { db.rawVodDirectory(source.id).any {
            com.techgorb.iptv.nativeapp.provider.StalkerVodRoute.decode(it.id).first=="series" } }.getOrDefault(false)
        return if(hasSeries) listOf("vod","series") else listOf("vod")
    }

    /**
     * Xtream has no real search API (TiviMate searches its local copy of the full
     * lists). Ask the provider only when this kind is not fully indexed yet — e.g.
     * the first import is still running or failed — and then scan the whole list.
     */
    fun xtreamNeedsProviderSearch(source:Source,kind:Kind):Boolean =
        db.count(source.id,kind)==0 ||
            SourceRefreshWorker.lastSuccessfulRefresh(db.applicationContext(),source.id)==0L
    suspend fun searchStalkerVodAll(source:Source,term:String):List<MediaEntry> =
        searchStalkerVodGlobal(source,term)

    /** Per-kind library search filters the same global page stream, not a second provider request. */
    suspend fun searchStalkerVod(source:Source,kind:Kind,term:String,maxPages:Int=250):List<MediaEntry> {
        require(source.type==SourceType.STALKER && kind!=Kind.LIVE)
        return searchStalkerVodGlobal(source,term,maxPages).filter {it.kind==kind}
    }

    /** This runs only on a worker dispatcher. No network/database work on a D-pad event. */
    /** Full catalogue refresh, recorded in Settings > App log. */
    suspend fun scan(source:Source,report:suspend(String)->Unit):Int {
        // One catalogue refresh at a time: parallel refreshes (after an update, plus a
        // manual tap) fought over the database and failed with "database is locked".
        if (CatalogRefreshQueue.lock.isLocked) report("Waiting for another source to finish refreshing…")
        return CatalogRefreshQueue.lock.withLock { scanSerialized(source, report) }
    }

    private suspend fun scanSerialized(source:Source,report:suspend(String)->Unit):Int {
        val ctx = db.applicationContext()
        val started = System.currentTimeMillis()
        AppLog.record(ctx, "SOURCE", "REFRESH_STARTED", "source=\"${source.name.take(40)}\" type=${source.type.name} server=${source.server}")
        return try {
            scanInner(source, report).also { count ->
                AppLog.record(ctx, "SOURCE", "REFRESH_FINISHED",
                    "source=\"${source.name.take(40)}\" items=$count tookSec=${(System.currentTimeMillis() - started) / 1000}")
                autoImportPlaylistGuide(ctx, source)
                // New titles may now match TMDB rows: rebuild them next time Home opens.
                runCatching { com.techgorb.iptv.nativeapp.ui.TmdbHomeRails.markStale(ctx) }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            AppLog.record(ctx, "SOURCE", "REFRESH_CANCELLED", "source=\"${source.name.take(40)}\"")
            throw cancel
        } catch (error: Exception) {
            AppLog.recordError(ctx, "SOURCE", "REFRESH_FAILED", error, "source=\"${source.name.take(40)}\" type=${source.type.name}")
            throw error
        }
    }

    /**
     * M3U playlists often name their own XMLTV guide in the first line. Use it when
     * the user hasn't set a guide, and import it (HTTP only if approved for the source).
     */
    private suspend fun autoImportPlaylistGuide(ctx: android.content.Context, source: Source) {
        if (source.type != SourceType.M3U) return
        val url = M3uProvider.headerGuides.remove(source.id) ?: return
        val prefs = ctx.getSharedPreferences("native_tv_epg", android.content.Context.MODE_PRIVATE)
        val existing = runCatching { CredentialVault.decrypt(prefs.getString("xmltv_${source.id}", "").orEmpty()) }.getOrDefault("")
        if (existing.isNotBlank()) return
        prefs.edit().putString("xmltv_${source.id}", CredentialVault.encrypt(url)).apply()
        AppLog.record(ctx, "SOURCE", "PLAYLIST_GUIDE_FOUND", "server=$url")
        if (url.startsWith("http://", true) && !source.allowInsecureHttp) return
        runCatching { com.techgorb.iptv.nativeapp.provider.XmltvImporter.import(source, db, url) }
            .onSuccess { AppLog.record(ctx, "SOURCE", "GUIDE_IMPORTED", "entries=$it") }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; AppLog.recordError(ctx, "SOURCE", "GUIDE_IMPORT_FAILED", it) }
    }

    private suspend fun scanInner(source:Source,report:suspend(String)->Unit):Int = withContext(Dispatchers.IO) {
      sourceScanLocks.computeIfAbsent(source.id) { Mutex() }.withLock {
        var session=java.util.UUID.randomUUID().toString()
        val verifiedXtreamVod=mutableSetOf<Kind>()
        try {
            // Credentialed get.php URLs can be used to derive player_api.php credentials
            // M3U URLs. When those credentials are present, this is a selected
            // Xtream-backed catalogue: authenticate and scan that API rather than
            // silently replacing the user's selected library with every M3U row.
            // Plain/local M3U sources (without a credential-bearing get.php URL)
            // continue to use the direct playlist importer below.
            val m3uXtreamSource = XtreamM3uCompanion.asXtreamSource(source)
            val useM3uXtreamApi = m3uXtreamSource != null
            if (m3uXtreamSource != null) {
                report("Verifying Xtream API access for the selected get.php catalogue")
                try {
                    withTimeout(15_000L) {
                        XtreamProvider(m3uXtreamSource).authenticate()
                    }
                } catch (timeout: TimeoutCancellationException) {
                    throw IOException(
                        "Xtream API verification timed out. The full M3U playlist was not imported; the previous library was retained.",
                        timeout
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    throw IOException(
                        "Xtream API verification failed. The full M3U playlist was not imported; the previous library was retained.",
                        error
                    )
                }
            }
            val scanSource = m3uXtreamSource ?: source
            suspend fun importM3uPlaylist(): Int {
                report("Downloading M3U playlist")
                var indexed=0
                val emitBatch: suspend (List<MediaEntry>) -> Unit = { batch ->
                    db.putScanMedia(session,batch)
                    indexed+=batch.size
                    if(indexed%5_000<batch.size)
                        report("Indexed $indexed playlist entries…")
                }
                return if (com.techgorb.iptv.nativeapp.provider.PlaylistUrls.isLocalFile(source.server)) {
                    val uri = Uri.parse(source.server)
                    val input = db.applicationContext().contentResolver.openInputStream(uri)
                        ?: throw IOException("The selected playlist file could not be opened")
                    input.use { M3uProvider.importStream(source, it, emitBatch) }
                } else {
                    M3uProvider.import(source, emitBatch)
                }
            }
            var count = try {
              when(scanSource.type) {
                SourceType.M3U -> importM3uPlaylist()
                SourceType.XTREAM -> {
                    val p=XtreamProvider(scanSource)
                    if (!useM3uXtreamApi) {
                        report("Authenticating Xtream")
                        p.authenticate()
                    } else {
                        report("Loading the Xtream catalogue linked to this M3U account")
                    }

                    // Separate Live, Movies and Series list requests start in
                    // parallel. Fetch the three category directories concurrently
                    // too, then stream the three full catalogues concurrently.
                    val contentKinds=listOf(Kind.LIVE,Kind.MOVIE,Kind.SERIES)
                    val categoryResults=coroutineScope {
                        contentKinds.map { kind -> async(Dispatchers.IO) {
                            val categories=try {p.categories(kind)}
                                catch(cancel:CancellationException){throw cancel}
                                catch(_:Exception){emptyList()}
                            kind to categories
                        } }.awaitAll()
                    }
                    val categoryMap=categoryResults.toMap()
                    // First import: list categories right away so the library is
                    // browsable while titles stream in. A re-scan keeps the old
                    // directory until the new catalogue has been validated.
                    for((kind,cats) in categoryMap) {
                        if(cats.isEmpty() || db.count(source.id,kind)>0)continue
                        if(kind==Kind.LIVE)db.putLiveCategories(source.id,cats) else db.putVodCategories(source.id,kind,cats)
                    }
                    val vodNames=mutableMapOf<Kind,Map<String,String>>()
                    var vodCategories=0
                    for(kind in listOf(Kind.MOVIE,Kind.SERIES)) {
                        val categories=categoryMap[kind].orEmpty()
                        // Keep category writes staged in memory until all required
                        // catalogue modules have completed successfully. A failed
                        // companion scan must not partially replace the old library.
                        vodNames[kind]=categories.associate {it.id to it.name}
                        vodCategories+=categories.size
                    }
                    report("Indexing Live, Movies and Series concurrently")

                    // OkHttp streams may read in parallel; Android SQLite writes
                    // are deliberately serialized through one mutex. The JsonReader
                    // keeps each response bounded to small batches in memory.
                    val writeMutex=Mutex()
                    val importResults=coroutineScope {
                        contentKinds.map {kind -> async(Dispatchers.IO) {
                            val categories=categoryMap[kind].orEmpty()
                            val labels=categories.associate {it.id to it.name}
                            var imported=0
                            var globalError:Exception?=null
                            try {
                                imported=p.streamItems(kind) {batch ->
                                    val labelled=batch.map {row ->
                                        row.copy(categoryName=labels[row.categoryId] ?: row.categoryName)
                                    }
                                    writeMutex.withLock {db.putScanMedia(session,labelled)}
                                }
                            } catch(cancel:CancellationException){throw cancel}
                              catch(error:Exception){globalError=error}

                            // Only fall back to category-scoped requests if the
                            // global endpoint failed or yielded nothing. Do not
                            // duplicate a partially streamed global response.
                            if((globalError!=null || imported==0) && categories.isNotEmpty()) {
                                imported=0
                                var failures=0
                                for(category in categories) {
                                    currentCoroutineContext().ensureActive()
                                    try {
                                        imported+=p.streamItems(kind,category) {batch ->
                                            writeMutex.withLock {db.putScanMedia(session,batch)}
                                        }
                                    } catch(cancel:CancellationException){throw cancel}
                                      catch(_:Exception){failures++}
                                }
                                if(failures>0)throw IOException("Xtream ${kind.name.lowercase()} categories were incomplete")
                                globalError=null
                            }
                            val available=globalError==null
                            // A VOD-only Xtream account may reject an absent
                            // module. Preserve the previous database for that kind.
                            XtreamKindResult(kind,imported,available,globalError)
                        } }.awaitAll()
                    }
                    val byKind=importResults.associateBy {it.kind}
                    byKind[Kind.MOVIE]?.takeIf {it.available}?.let {verifiedXtreamVod.add(Kind.MOVIE)}
                    byKind[Kind.SERIES]?.takeIf {it.available}?.let {verifiedXtreamVod.add(Kind.SERIES)}
                    val liveResult=byKind[Kind.LIVE]
                    if(liveResult?.error!=null && db.count(source.id,Kind.LIVE)>0)
                        throw IOException("Live TV could not be refreshed; previous channels were kept",liveResult.error)
                    val importedLive=liveResult?.imported ?: 0
                    val importedVod=importResults.filter {it.kind!=Kind.LIVE}.sumOf {it.imported}
                    if (useM3uXtreamApi) {
                        val incomplete = importResults.filterNot { it.available }
                        if (incomplete.isNotEmpty()) {
                            val names = incomplete.joinToString { it.kind.name.lowercase() }
                            throw IOException("The provider did not return a complete selected catalogue for: $names. The previous library was retained.")
                        }
                    }
                    if(importedLive==0 && importedVod==0 && (vodCategories==0 || useM3uXtreamApi)) {
                        if (useM3uXtreamApi) {
                            throw IOException(
                                "The selected Xtream catalogue did not provide playable content. The previous library was retained.",
                                liveResult?.error
                            )
                        }
                        throw (liveResult?.error ?: IOException("Xtream did not provide playable content"))
                    }
                    // Publish Xtream category directories only after the complete
                    // catalogue passed validation. A failed get.php companion scan
                    // must leave the previously committed catalogue untouched.
                    for(kind in listOf(Kind.MOVIE,Kind.SERIES)) {
                        db.putVodCategories(source.id,kind,categoryMap[kind].orEmpty())
                    }
                    val importedTotal = importedLive + importedVod
                    report("Indexed $importedLive Live · ${byKind[Kind.MOVIE]?.imported ?: 0} Movies · ${byKind[Kind.SERIES]?.imported ?: 0} Series")
                    importedTotal
                }
                SourceType.STALKER -> {
                    report("Connecting to Stalker portal")
                    val p=provider(source);p.authenticate()
                    report("Loading Live TV categories")
                    // Persist the Stalker genre directory independently from
                    // media rows. Some portals omit genre IDs from get_all_channels;
                    // the phone category selector must still have the directory.
                    val liveCategories=try {p.liveCategories()} catch(cancel:CancellationException) {throw cancel}
                        catch(_:Exception) {emptyList()}
                    if(liveCategories.isNotEmpty())db.putLiveCategories(source.id,liveCategories)
                    report("Loading live channels")
                    val rows=try {p.channels(liveCategories)} catch(cancel:CancellationException) {throw cancel}
                        catch (e:Exception) {
                            // Some valid accounts offer only Movies/Series.
                            // Confirm a working VOD directory/header before
                            // treating an empty Live module as an error.
                            val hasVod=runCatching {
                                p.catalogCategorySources().any {it.categories.isNotEmpty()} ||
                                    listOf("vod","movie","series").any {p.catalogHeader(it).totalReported>0}
                            }.getOrElse {ex ->
                                if(ex is CancellationException)throw ex
                                false
                            }
                            if(!hasVod)throw e
                            emptyList()
                        }
                    rows.chunked(200).forEach {db.putScanMedia(session,it)}
                    rows.size
                }
              }
            } catch (error: Exception) {
                // The outer scan handler aborts this staging session. The previous
                // committed library and its verified API capability remain untouched.
                // Credentialed get.php sources must never silently downgrade to a
                // full playlist import after a partial or failed Xtream catalogue scan.
                throw error
            }
            // A wrong endpoint can return a 200/HTML page or zero records; never
            // replace a previously working catalog with an empty scan.
            if (count <= 0 && scanSource.type==SourceType.M3U)
                throw IOException("Playlist contained no playable entries")
            // No live results from a VOD-only portal must not erase the last
            // working Live catalogue on a temporary provider failure.
            val kinds=when(scanSource.type) {
                SourceType.M3U -> Kind.entries.toSet()
                SourceType.XTREAM -> setOf(Kind.LIVE)+verifiedXtreamVod
                else -> if(count>0)setOf(Kind.LIVE) else emptySet()
            }
            db.commitScan(session,source.id,kinds)
            if (source.type == SourceType.M3U) {
                XtreamM3uApiCapability.setApiEnabled(db.applicationContext(), source, useM3uXtreamApi)
            }
            if(scanSource.type==SourceType.XTREAM) {
                // Complete global indexing means each category is already local.
                verifiedXtreamVod.forEach {db.putVodPageProgress(source.id,it,"*",1,true)}
            }
            report("Imported $count items")
            count
        } catch(e:Exception) {db.abortScan(session);throw e}
      }
    }
    suspend fun resolve(source: Source, item: MediaEntry): String = withContext(Dispatchers.IO) {
        com.techgorb.iptv.nativeapp.provider.SourceMediaResolver.resolve(db.applicationContext(), source, item)
    }
    /** Seasons are lightweight descriptors; episode data is not downloaded until a season is opened. */
    suspend fun seriesSeasons(source:Source,item:MediaEntry):List<StalkerSeason> = withContext(Dispatchers.IO) {
        when(source.type) {
            SourceType.STALKER -> provider(source).seasons(item)
            SourceType.XTREAM, SourceType.M3U -> listOf(StalkerSeason("__all__","All episodes",1))
        }
    }

    /** One Stalker series page for virtual episode-list slots. Saves only the
     * records actually returned by the provider; a declared total never creates
     * fabricated playback entries. */
    suspend fun seriesEpisodePage(
        source:Source,item:MediaEntry,season:StalkerSeason,page:Int,moduleHint:String=""
    ):StalkerProvider.EpisodePageBatch? = withContext(Dispatchers.IO) {
        require(source.type==SourceType.STALKER && page>0)
        val batch=provider(source).episodePage(item,season,page,moduleHint)
        if(batch?.entries?.isNotEmpty()==true) db.putMedia(batch.entries)
        batch
    }

    /**
     * Stream episode pages to the UI and persist each page before publishing it.
     * Stalker is provider-paginated (including long 1,000+ episode seasons).
     * Xtream/M3U adapters currently expose a bounded local/provider result and
     * are split into small batches for RecyclerView rendering.
     */
    suspend fun seriesEpisodePages(
        source:Source, item:MediaEntry, season:StalkerSeason,
        onPage:suspend (StalkerProvider.EpisodePageBatch)->Unit
    ):List<MediaEntry> = withContext(Dispatchers.IO) {
        when(source.type) {
            SourceType.STALKER -> provider(source).episodesWithPages(item,season) { batch ->
                if(batch.entries.isNotEmpty()) db.putMedia(batch.entries)
                onPage(batch)
            }
            SourceType.XTREAM, SourceType.M3U -> {
                val all=when {
                    source.type==SourceType.XTREAM -> XtreamProvider(source).episodes(item)
                    source.type==SourceType.M3U && XtreamM3uApiCapability.providerSource(db.applicationContext(), source)!=null ->
                        XtreamM3uApiCapability.episodes(db.applicationContext(), source, item).orEmpty()
                    source.type==SourceType.M3U -> db.episodesForParent(source.id,item.name,item.categoryId)
                    else -> emptyList()
                }.distinctBy { it.uid }
                val batchSize=50
                all.chunked(batchSize).forEachIndexed { index,entries ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    db.putMedia(entries)
                    onPage(StalkerProvider.EpisodePageBatch(entries,index+1,all.size,batchSize))
                }
                all
            }
        }
    }

    suspend fun episodes(source: Source, item: MediaEntry): List<MediaEntry> = withContext(Dispatchers.IO) {
        when(source.type) {
            SourceType.XTREAM -> XtreamProvider(source).episodes(item)
            SourceType.M3U -> XtreamM3uApiCapability.episodes(db.applicationContext(), source, item)
                ?: db.episodesForParent(source.id,item.name,item.categoryId)
            SourceType.STALKER -> {
                val p=provider(source)
                val season=p.seasons(item).firstOrNull()
                if(season!=null) p.episodes(item,season) else emptyList()
            }
        }
    }
}

/** Process-wide queue so only one source refresh writes the catalogue at a time. */
object CatalogRefreshQueue {
    val lock = kotlinx.coroutines.sync.Mutex()
}
