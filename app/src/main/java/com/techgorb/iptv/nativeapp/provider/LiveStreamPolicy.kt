package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SourceType

/** Try the common Xtream transport first and the HLS variant only on error.
 * This is used by BOTH the small preview and the full-screen player. */
object LiveStreamPolicy {
    fun candidates(type:SourceType,entry:MediaEntry,resolvedUrl:String):List<String> {
        if(type!=SourceType.XTREAM || entry.kind!=Kind.LIVE)return listOf(resolvedUrl)
        val path=resolvedUrl.substringBefore('?')
        val suffix=resolvedUrl.substring(path.length)
        val alternatives=when {
            path.endsWith(".ts",true) -> listOf(resolvedUrl,path.dropLast(3)+".m3u8"+suffix)
            path.endsWith(".m3u8",true) -> listOf(resolvedUrl,path.dropLast(5)+".ts"+suffix)
            else -> listOf(resolvedUrl)
        }
        return alternatives.distinct()
    }
}
