package com.techgorb.iptv.nativeapp.data

import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** Focus-triggered guide loading: cache-first, 10-minute TTL, no network on UI thread. */
class EpgRepository(private val db:CatalogDatabase) {
    private val providers=mutableMapOf<Long,StalkerProvider>()
    suspend fun schedule(source:Source,channel:MediaEntry):List<EpgProgram> = withContext(Dispatchers.IO) {
        val cache=db.epg(source.id,channel.id)
        if(source.type!=SourceType.STALKER || db.epgFresh(source.id,channel.id)) return@withContext cache
        try {
            val provider=providers.getOrPut(source.id){StalkerProvider.shared(source)}
            val result=provider.shortEpg(channel.id)
            db.replaceEpg(source.id,channel.id,result)
            db.epg(source.id,channel.id)
        } catch(cancel:CancellationException) {
            throw cancel
        } catch(_:Exception) {
            // Avoid hammering an unsupported portal on every scroll.
            db.replaceEpg(source.id,channel.id,cache)
            cache
        }
    }
}
