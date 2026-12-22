package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.EpgProgram
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Parse real guide entries only. Unknown timestamps must not become fake schedules. */
object EpgParser {
    private fun timestamp(value:Any?):Long? {
        if(value==null || value==JSONObject.NULL)return null
        val raw=value.toString().trim()
        val numeric=raw.toLongOrNull()
        if(numeric!=null)return if(numeric>100_000_000_000L)numeric else if(numeric>1_000_000_000L)numeric*1000L else null
        for(pattern in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            try {
                return SimpleDateFormat(pattern,Locale.US).apply {isLenient=false;timeZone=TimeZone.getDefault()}.parse(raw)?.time
            } catch(_:Exception) {}
        }
        return null
    }
    fun parse(channelId:String,reply:JSONObject):List<EpgProgram> {
        val js=reply.opt("js")
        val rows=when(js) {
            is JSONArray -> js
            is JSONObject -> js.optJSONArray("data") ?: js.optJSONArray("epg") ?: js.optJSONArray("programs") ?: JSONArray()
            else -> JSONArray()
        }
        val entries=ArrayList<EpgProgram>()
        for(i in 0 until rows.length()) {
            val entry=rows.optJSONObject(i) ?: continue
            val start=sequenceOf("start_timestamp","start_time","start","time","date_start")
                .mapNotNull {timestamp(entry.opt(it))}.firstOrNull() ?: continue
            val end=sequenceOf("stop_timestamp","end_timestamp","stop","end","time_to","date_end")
                .mapNotNull {timestamp(entry.opt(it))}.firstOrNull()
                ?: entry.optLong("duration").takeIf {it in 1..86400}?.let {start+it*1000L}
                ?: continue
            val name=sequenceOf("name","title","program_name").map {entry.optString(it)}.firstOrNull {it.isNotBlank()} ?: continue
            if(end<=start || end-start>48*3600_000L)continue
            entries.add(EpgProgram(channelId,start,end,name,entry.optString("descr",entry.optString("description",""))))
        }
        return entries.distinctBy {it.startMs}.sortedBy {it.startMs }
    }
}
