package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Bounded, device-local history. Stream credentials and URLs are never persisted here. */
object WatchHistory {
    data class Entry(val sourceId:Long,val id:String,val kind:String,val title:String,val position:Long,val duration:Long,val watchedAt:Long,
        val categoryId:String="", val parentId:String="")
    private const val STORE="native_tv_watch_history"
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
    }
    @Synchronized fun removeSource(context:Context,sourceId:Long) {
        val items=list(context).filterNot {it.sourceId==sourceId}
        val array=JSONArray()
        items.forEach {e -> array.put(JSONObject().put("sourceId",e.sourceId).put("id",e.id)
            .put("kind",e.kind).put("title",e.title).put("position",e.position)
            .put("duration",e.duration).put("watchedAt",e.watchedAt).put("categoryId",e.categoryId).put("parentId",e.parentId)) }
        context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).edit()
            .putString("entries",array.toString()).putLong("revision",System.currentTimeMillis()).apply()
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
    }
    fun revision(context:Context):Long=context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE).getLong("revision",0L)
    fun clear(context:Context) {
        val prefs=context.getSharedPreferences(com.techgorb.iptv.nativeapp.data.ProfileStore.historyStore(context),Context.MODE_PRIVATE)
        prefs.edit().remove("entries").putLong("revision",prefs.getLong("revision",0L)+1L).apply()
    }
    fun resume(context:Context,sourceId:Long,id:String,kind:String,legacyId:String=""):Long = list(context).firstOrNull {
        it.sourceId==sourceId && (it.id==id || (legacyId.isNotBlank() && it.id==legacyId)) && it.kind==kind && (it.duration<=0 || it.position<it.duration*95/100)
    }?.position ?: 0L
}
