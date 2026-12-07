package com.techgorb.iptv.nativeapp.provider

import android.util.Xml
import com.techgorb.iptv.nativeapp.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.PushbackInputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/** Streaming XMLTV reader. Retains upcoming shows only for known LIVE channels.
 * Optional URL is entered by the user in Settings; does not infer credentials.
 */
object XmltvImporter {
    // SimpleDateFormat is mutable; one set per import thread, not 4 allocations
    // per programme across potentially millions of XMLTV records.
    private val dateFormats=ThreadLocal.withInitial {
        listOf("yyyyMMddHHmmss Z","yyyyMMddHHmm Z","yyyyMMddHHmmss","yyyyMMddHHmm")
            .map {pattern -> SimpleDateFormat(pattern,Locale.US).apply {
                isLenient=false;timeZone=TimeZone.getDefault()
            }}
    }
    private val stripNonLetters=Regex("[^a-z0-9]+")
    private fun whenMs(text:String?):Long? {
        if(text.isNullOrBlank())return null
        val value=text.trim()
        for(format in dateFormats.get()) {
            try {
                val parsed=format.parse(value)
                if(parsed!=null)return parsed.time
            } catch(_:Exception) {}
        }
        return null
    }
    private fun normalize(text:String)=text.lowercase(Locale.ROOT)
        .replace(stripNonLetters,"").trim()
    fun parse(stream:InputStream,channelEntries:List<MediaEntry>,now:Long=System.currentTimeMillis()):List<EpgProgram> {
        val channelIds=HashMap<String,MutableList<String>>()
        channelEntries.forEach { entry ->
            for(key in listOf(entry.epgId,entry.name)) if(key.isNotBlank())
                channelIds.getOrPut(normalize(key)) {ArrayList(1)}.add(entry.id)
        }
        val parser=Xml.newPullParser()
        parser.setInput(stream,"UTF-8")
        val found=ArrayList<EpgProgram>()
        val perChannel=HashMap<String,Int>()
        val startWindow=now-3*3600_000L
        val endWindow=now+48*3600_000L
        // A fair cap per known channel prevents early stations from starving
        // channels located late in large XMLTV files.
        val programmeLimit=(100_000/channelEntries.size.coerceAtLeast(1)).coerceIn(2,100)
        var event=parser.eventType
        while(event!=XmlPullParser.END_DOCUMENT) {
            if(event==XmlPullParser.START_TAG && parser.name=="programme") {
                val key=normalize(parser.getAttributeValue(null,"channel").orEmpty())
                val ids=channelIds[key].orEmpty().distinct()
                val start=whenMs(parser.getAttributeValue(null,"start"))
                val stop=whenMs(parser.getAttributeValue(null,"stop"))
                if(ids.isEmpty() || start==null || stop==null || start>=endWindow || stop<=startWindow || stop<=start) {
                    // Skip everything until the closing </programme>, with no buffering.
                    var depth=1
                    while(depth>0) {
                        event=parser.next()
                        if(event==XmlPullParser.END_DOCUMENT)break
                        if(event==XmlPullParser.START_TAG)depth++
                        if(event==XmlPullParser.END_TAG)depth--
                    }
                } else {
                    var title=""
                    var desc=""
                    var depth=1
                    while(depth>0) {
                        event=parser.next()
                        if(event==XmlPullParser.END_DOCUMENT)break
                        if(event==XmlPullParser.START_TAG) {
                            depth++
                            when(parser.name) {
                                "title" -> {title=parser.nextText().take(250);depth--}
                                "desc" -> {desc=parser.nextText().take(700);depth--}
                            }
                        } else if(event==XmlPullParser.END_TAG) depth--
                    }
                    if(title.isNotBlank())for(id in ids) {
                        val count=perChannel[id] ?: 0
                        if(count<programmeLimit) {
                            found.add(EpgProgram(id,start,stop,title,desc))
                            perChannel[id]=count+1
                        }
                    }
                }
            }
            if(event!=XmlPullParser.END_DOCUMENT)event=parser.next()
        }
        return found
    }
    suspend fun import(source:Source,db:CatalogDatabase,url:String):Int = withContext(Dispatchers.IO) {
        val channels=ArrayList<MediaEntry>()
        var offset=0
        do {
            val batch=db.media(source.id,Kind.LIVE,limit=500,offset=offset)
            channels.addAll(batch)
            offset+=batch.size
        } while(batch.size==500 && channels.size<40_000)
        if(channels.isEmpty())return@withContext 0
        val entries=Network.stream(
            url,
            followRedirects=source.followRedirects,
            allowInsecureHttp=source.allowInsecureHttp
        ) { incoming ->
            val sniff=PushbackInputStream(incoming,2)
            val first=sniff.read();val second=sniff.read()
            if(second>=0)sniff.unread(second)
            if(first>=0)sniff.unread(first)
            val input=if(first==0x1f && second==0x8b)GZIPInputStream(sniff) else sniff
            input.use { parse(it,channels) }
        }
        // Replace only after the entire feed has succeeded; a failed download
        // must not destroy yesterday's working EPG cache.
        db.replaceEpgFeed(source.id,entries)
        entries.size
    }
}
