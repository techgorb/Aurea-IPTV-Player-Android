package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.techgorb.iptv.nativeapp.data.Source

/** The selected browser sources are a subset of the enabled, saved sources.
 * An explicitly empty selection means SHOW NOTHING, never silently show all. */
object SourceSelection {
    private const val PREFS = "native_tv_sources"
    private const val PREFIX = "enabled_source_"
    private const val SELECTION = "browser_selected_ids"
    fun isEnabled(context:Context,id:Long):Boolean =
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("$PREFIX$id",true)
    fun enabled(context:Context,sources:List<Source>):List<Source> = sources.filter {isEnabled(context,it.id)}
    fun selectedIds(context:Context,sources:List<Source>):Set<Long> {
        val prefs=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val enabled=enabled(context,sources).map {it.id}.toSet()
        val chosen=if(prefs.contains(SELECTION))
            prefs.getString(SELECTION,"").orEmpty().split(',').mapNotNull {it.toLongOrNull()}.toSet()
            else null
        return SourceMembership.visibleIds(enabled,chosen)
    }
    fun selected(context:Context,sources:List<Source>):List<Source> {
        val ids=selectedIds(context,sources)
        return sources.filter {it.id in ids}
    }
    private fun save(context:Context,selected:Set<Long>) {
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putString(SELECTION,selected.sorted().joinToString(","))
            .putLong("catalog_revision",revision(context)+1L).apply()
    }
    private fun revision(context:Context):Long =
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getLong("catalog_revision",0L)
    fun toggleSelected(context:Context,sources:List<Source>,sourceId:Long,checked:Boolean) {
        if(sourceId !in enabled(context,sources).map {it.id})return
        val next=selectedIds(context,sources).toMutableSet()
        if(checked)next.add(sourceId) else next.remove(sourceId)
        save(context,next)
    }
    fun setEnabled(context:Context,sources:List<Source>,sourceId:Long,enabled:Boolean) {
        val selected=selectedIds(context,sources).toMutableSet()
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit()
            .putBoolean("$PREFIX$sourceId",enabled).apply()
        if(enabled)selected.add(sourceId) else selected.remove(sourceId)
        save(context,selected)
    }
    fun forget(context:Context,sources:List<Source>,id:Long) {
        val selected=selectedIds(context,sources)-id
        context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().remove("$PREFIX$id").apply()
        save(context,selected)
    }
}
