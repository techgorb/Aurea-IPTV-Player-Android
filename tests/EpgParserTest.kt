import com.techgorb.iptv.nativeapp.provider.EpgParser
import org.json.JSONArray
import org.json.JSONObject

fun main() {
    val start=1792166400L
    val stop=start+1800L
    val valid=JSONObject(mapOf("name" to "Evening News", "start_timestamp" to start,
        "stop_timestamp" to stop, "descr" to "Headline updates"))
    val bad=JSONObject(mapOf("name" to "Invalid time", "start_timestamp" to "bogus", "stop_timestamp" to stop))
    val reply=JSONObject(mapOf("js" to JSONObject(mapOf("data" to JSONArray(listOf(valid,bad))))))
    val rows=EpgParser.parse("channel-101",reply)
    check(rows.size==1) {"Only valid programme entries should survive"}
    check(rows.first().startMs==start*1000L)
    check(rows.first().endMs==stop*1000L)
    check(rows.first().channelId=="channel-101")
    check(rows.first().title=="Evening News")
    check(EpgParser.parse("empty",JSONObject(mapOf("js" to JSONArray()))).isEmpty())
    println("PASS: Stalker EPG real timestamps, invalid row exclusion, no invented guide")
}
