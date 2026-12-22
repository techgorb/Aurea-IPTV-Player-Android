package com.techgorb.iptv.nativeapp.data

import com.techgorb.iptv.nativeapp.provider.M3uProvider
import com.techgorb.iptv.nativeapp.provider.PlaylistUrls
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.io.InputStream

/**
 * Loads an M3U or Xtream source for Android and Windows. Rows are only set aside: the saved library
 * stays as it was until the caller commits the session. Call from a background dispatcher.
 */
class CatalogImporter(private val store: CatalogImportStore, private val openPlaylistFile: (String) -> InputStream?) {
    class Loaded(
        val count: Int,
        /** What to replace in the saved library. A part the provider didn't return is left out. */
        val kinds: Set<Kind>,
        /** Movies/Series lists that were loaded completely. */
        val completeVod: Set<Kind>,
        /** The playlist link's own Xtream API was used instead of the playlist. */
        val usedLinkedApi: Boolean
    )

    private data class XtreamKindResult(
        val kind:Kind,val imported:Int,val available:Boolean,val error:Exception?=null
    )

    suspend fun load(session: String, source: Source, report: suspend (String) -> Unit): Loaded {
        val verifiedXtreamVod=mutableSetOf<Kind>()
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
                store.putScanMedia(session,batch)
                indexed+=batch.size
                if(indexed%5_000<batch.size)
                    report("Indexed $indexed playlist entries…")
            }
            return if (PlaylistUrls.isLocalFile(source.server)) {
                val input = openPlaylistFile(source.server)
                    ?: throw IOException("The selected playlist file could not be opened")
                input.use { M3uProvider.importStream(source, it, emitBatch) }
            } else {
                M3uProvider.import(source, emitBatch)
            }
        }
        val count = when(scanSource.type) {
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
                    if(cats.isEmpty() || store.count(source.id,kind)>0)continue
                    if(kind==Kind.LIVE)store.putLiveCategories(source.id,cats) else store.putVodCategories(source.id,kind,cats)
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
                                writeMutex.withLock {store.putScanMedia(session,labelled)}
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
                                        writeMutex.withLock {store.putScanMedia(session,batch)}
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
                if(liveResult?.error!=null && store.count(source.id,Kind.LIVE)>0)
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
                    store.putVodCategories(source.id,kind,categoryMap[kind].orEmpty())
                }
                val importedTotal = importedLive + importedVod
                report("Indexed $importedLive Live · ${byKind[Kind.MOVIE]?.imported ?: 0} Movies · ${byKind[Kind.SERIES]?.imported ?: 0} Series")
                importedTotal
            }
            SourceType.STALKER -> throw IllegalArgumentException("Portals are loaded by the portal provider")
        }
        // A wrong endpoint can return a 200/HTML page or zero records; never
        // replace a previously working catalog with an empty scan.
        if (count <= 0 && scanSource.type==SourceType.M3U)
            throw IOException("Playlist contained no playable entries")
        return Loaded(
            count,
            if(scanSource.type==SourceType.M3U) Kind.entries.toSet() else setOf(Kind.LIVE)+verifiedXtreamVod,
            verifiedXtreamVod, useM3uXtreamApi)
    }
}
