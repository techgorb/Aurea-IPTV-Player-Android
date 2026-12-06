import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.XmltvImporter
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.runBlocking
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun main() {
    val clock=1792166400_000L
    val xml="""<?xml version="1.0"?><tv>
      <programme channel="sports.ca" start="20261016130000 -0400" stop="20261016150000 -0400">
        <title>Live Hockey</title><desc>Team A versus Team B</desc></programme>
      <programme channel="BBC-N3" start="20261016150000 -0400" stop="20261016160000 -0400">
        <title>News at Five</title></programme>
      <programme channel="not.in.saved.source" start="20261016140000 -0400" stop="20261016150000 -0400"><title>Ignored</title></programme>
    </tv>""".trimIndent()
    val channels=listOf(
        MediaEntry(1,"42",Kind.LIVE,"g","Group","Sports Canada",epgId="sports.ca"),
        MediaEntry(1,"44",Kind.LIVE,"g","Group","BBC N3"))
    val guide=XmltvImporter.parse(xml.byteInputStream(),channels,clock)
    check(guide.size==2) { "Expected 2 matching guide programmes; got $guide" }
    check(guide.any { it.channelId=="42" && it.title=="Live Hockey" })
    check(guide.any { it.channelId=="44" && it.title=="News at Five" })
    check(guide.all { it.endMs>it.startMs })
    println("PASS: XMLTV parser matches guide IDs and names, excludes unknown channels")

    runBlocking {
        val db=TvDatabase()
        db.channels=listOf(MediaEntry(9,"channel-1",Kind.LIVE,"g","Group","Station One",epgId="station.one"))
        val format=SimpleDateFormat("yyyyMMddHHmmss Z",Locale.US)
        val start=format.format(Date(System.currentTimeMillis()-15*60_000L))
        val stop=format.format(Date(System.currentTimeMillis()+45*60_000L))
        Network.responseBody="""<tv><programme channel="station.one" start="$start" stop="$stop"><title>Verified News</title></programme></tv>"""
        val source=Source(id=9,name="Test",type=SourceType.M3U,server="http://guide.example/guide.xml",followRedirects=false,allowInsecureHttp=true)
        val imported=XmltvImporter.import(source,db,source.server)
        check(imported==1 && db.imported?.singleOrNull()?.title=="Verified News")
        check(Network.lastFollowRedirects==false) { "XMLTV import ignored the per-source redirect setting" }
        check(Network.lastAllowInsecureHttp==true) { "XMLTV import ignored explicit per-source HTTP approval" }
    }
    println("PASS: XMLTV import uses per-source redirect and explicit HTTP approval settings")
}
