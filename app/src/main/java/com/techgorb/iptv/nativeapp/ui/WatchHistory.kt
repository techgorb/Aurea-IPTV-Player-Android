package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bounded, device-local history. Stream credentials and URLs are never persisted here. */
object WatchHistory {
    data class Entry(val sourceId:Long,val id:String,val kind:String,val title:String,val position:Long,val duration:Long,val watchedAt:Long,
        val categoryId:String="", val parentId:String="")
    @Synchronized fun list(context:Context):List<Entry> = runCatching {
        val array=JSONArray(context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).getString("entries","[]"))
        (0 until array.length()).map { i -> val o=array.getJSONObject(i)
            Entry(o.getLong("sourceId"),o.getString("id"),o.getString("kind"),o.getString("title"),o.getLong("position"),o.getLong("duration"),o.getLong("watchedAt"),o.optString("categoryId",""),o.optString("parentId",""))
        }
    }.getOrDefault(emptyList())
    @Synchronized fun save(context:Context,entry:Entry,legacyId:String="") {
        if(entry.id.isBlank() || (entry.kind!="LIVE" && entry.position<5_000L))return
        if(entry.kind!="LIVE") runCatching { WatchedMarks.noteProgress(context,entry.sourceId,entry.id,entry.position,entry.duration) }
        val items=(list(context).filterNot {it.sourceId==entry.sourceId && it.kind==entry.kind &&
            (it.id==entry.id || (legacyId.isNotBlank() && it.id==legacyId))}+entry)
            .sortedByDescending {it.watchedAt}.take(80)
        val array=JSONArray()
        items.forEach {e -> array.put(JSONObject().put("sourceId",e.sourceId).put("id",e.id).put("kind",e.kind)
            .put("title",e.title).put("position",e.position).put("duration",e.duration).put("watchedAt",e.watchedAt).put("categoryId",e.categoryId).put("parentId",e.parentId))}
        context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).edit().putString("entries",array.toString())
            .putLong("revision",System.currentTimeMillis()).apply()
        WatchNextSync.request(context)
    }
    /** Upgrade history keys on stable-M3U-ID refresh without discarding resume times. */
    @Synchronized fun remapIds(context:Context,sourceId:Long,map:Map<Pair<String,String>,String>) {
        if(map.isEmpty())return
        val updated=list(context).map {entry ->
            if(entry.sourceId!=sourceId)entry else {
                val newId=map[entry.kind to entry.id]
                if(newId==null)entry else entry.copy(id=newId)
            }
        }
        val array=JSONArray()
        updated.distinctBy {Triple(it.sourceId,it.kind,it.id)}.forEach {e ->
            array.put(JSONObject().put("sourceId",e.sourceId).put("id",e.id)
                .put("kind",e.kind).put("title",e.title).put("position",e.position)
                .put("duration",e.duration).put("watchedAt",e.watchedAt)
                .put("categoryId",e.categoryId).put("parentId",e.parentId))
        }
        context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).edit()
            .putString("entries",array.toString()).putLong("revision",System.currentTimeMillis()).apply()
        WatchNextSync.request(context)
    }
    @Synchronized fun removeSource(context:Context,sourceId:Long) {
        val items=list(context).filterNot {it.sourceId==sourceId}
        val array=JSONArray()
        items.forEach {e -> array.put(JSONObject().put("sourceId",e.sourceId).put("id",e.id)
            .put("kind",e.kind).put("title",e.title).put("position",e.position)
            .put("duration",e.duration).put("watchedAt",e.watchedAt).put("categoryId",e.categoryId).put("parentId",e.parentId)) }
        context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).edit()
            .putString("entries",array.toString()).putLong("revision",System.currentTimeMillis()).apply()
        WatchNextSync.request(context)
    }
    @Synchronized fun remove(context:Context, sourceId:Long, kind:String, id:String) {
        val items = list(context).filterNot { it.sourceId == sourceId && it.kind == kind && it.id == id }
        val array = JSONArray()
        items.forEach { e -> array.put(JSONObject().put("sourceId",e.sourceId).put("id",e.id)
            .put("kind",e.kind).put("title",e.title).put("position",e.position)
            .put("duration",e.duration).put("watchedAt",e.watchedAt)
            .put("categoryId",e.categoryId).put("parentId",e.parentId)) }
        context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).edit()
            .putString("entries",array.toString()).putLong("revision",System.currentTimeMillis()).apply()
        WatchNextSync.request(context)
    }
    /** Removes a title from history; for a series, its played episodes go too. */
    @Synchronized fun removeTitle(context:Context, sourceId:Long, kind:String, id:String) {
        list(context).filter { it.sourceId == sourceId && it.kind == kind && (it.id == id || it.parentId == id) }
            .forEach { remove(context, it.sourceId, it.kind, it.id) }
    }
    /** One history row per title: a series' episodes collapse into its latest-played episode. */
    fun titleKey(e:Entry):String = if (e.parentId.isNotBlank() && e.kind == "SERIES") "${e.sourceId}:${e.kind}:series:${e.parentId}" else "${e.sourceId}:${e.kind}:${e.id}"
    /** Watched to the end (over 95%): Recently watched only, never Continue watching. */
    fun finished(e: Entry): Boolean = e.duration > 0L && e.position >= e.duration * 95L / 100L
    /** Continue watching: each title's latest entry, unless it was watched to the end. */
    fun toContinue(entries:List<Entry>):List<Entry> = latestPerTitle(entries).filterNot { finished(it) }
    fun latestPerTitle(entries:List<Entry>):List<Entry> = entries.sortedByDescending { it.watchedAt }.distinctBy { titleKey(it) }
    /** The series for a played episode (falls back to the episode), otherwise the item itself. */
    fun resolveTitle(db:com.techgorb.iptv.nativeapp.data.CatalogDatabase, e:Entry):com.techgorb.iptv.nativeapp.data.MediaEntry? {
        val kind = runCatching { com.techgorb.iptv.nativeapp.data.Kind.valueOf(e.kind) }.getOrNull() ?: return null
        if (kind == com.techgorb.iptv.nativeapp.data.Kind.SERIES && e.parentId.isNotBlank()) {
            runCatching { db.mediaById(e.sourceId, kind, e.parentId) }.getOrNull()?.let { return it }
        }
        return runCatching { db.mediaById(e.sourceId, kind, e.id) }.getOrNull()
    }
    fun revision(context:Context):Long=context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).getLong("revision",0L)
    fun clear(context:Context) {
        val prefs=context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE)
        prefs.edit().remove("entries").putLong("revision",prefs.getLong("revision",0L)+1L).apply()
        WatchNextSync.request(context)
    }
    fun resume(context:Context,sourceId:Long,id:String,kind:String,legacyId:String=""):Long = list(context).firstOrNull {
        it.sourceId==sourceId && (it.id==id || (legacyId.isNotBlank() && it.id==legacyId)) && it.kind==kind && (it.duration<=0 || it.position<it.duration*95/100)
    }?.position ?: 0L
}
