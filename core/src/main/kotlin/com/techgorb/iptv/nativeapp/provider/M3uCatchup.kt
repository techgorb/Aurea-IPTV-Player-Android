package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.MediaEntry
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Catch-up for M3U channels that declare it (catchup / catchup-source / catchup-days),
 * covering the common Kodi/TiviMate formats: default (template), append, shift,
 * flussonic and xtream-style. Templates support {utc}, {start}, {end}, {lutc},
 * {duration}, {offset}, {Y}{m}{d}{H}{M}{S}, ${start}, ${end}, ${timestamp}, ${duration}.
 */
object M3uCatchup {
    data class Info(val type: String, val template: String, val days: Int)

    fun info(channel: MediaEntry): Info? = runCatching {
        val json = JSONObject(channel.stalkerMeta.ifBlank { "{}" })
        val type = json.optString("catchup").takeIf { it.isNotBlank() } ?: return null
        Info(type, json.optString("catchup_source"), json.optInt("catchup_days", 7).coerceIn(1, 30))
    }.getOrNull()

    fun available(channel: MediaEntry, startMs: Long, now: Long = System.currentTimeMillis()): Boolean {
        val i = info(channel) ?: return false
        return startMs < now && startMs > now - i.days * 86_400_000L
    }

    fun url(channel: MediaEntry, startMs: Long, endMs: Long, now: Long = System.currentTimeMillis()): String? {
        val i = info(channel) ?: return null
        val base = PlaylistUrls.parse(channel.url)
        val live = base.url
        val start = startMs / 1000; val end = endMs / 1000; val duration = (end - start).coerceAtLeast(60)
        val offset = (now / 1000 - start).coerceAtLeast(0)
        fun fill(t: String): String {
            val utc = TimeZone.getTimeZone("UTC")
            fun f(p: String) = SimpleDateFormat(p, Locale.US).apply { timeZone = utc }.format(Date(startMs))
            var out = t
            // {utc:YmdHMS}-style formatted placeholders
            out = Regex("\\{(utc|start|lutc|end)(?::([^}]+))?\\}").replace(out) { m ->
                val value = if (m.groupValues[1] == "end") endMs else if (m.groupValues[1] == "lutc") now else startMs
                val fmt = m.groupValues[2]
                if (fmt.isBlank()) (value / 1000).toString()
                else SimpleDateFormat(fmt.replace("Y", "yyyy").replace("m", "MM").replace("d", "dd").replace("H", "HH").replace("M", "mm").replace("S", "ss"), Locale.US)
                    .apply { timeZone = utc }.format(Date(value))
            }
            return out.replace("{duration}", duration.toString()).replace("{offset}", offset.toString())
                .replace("{Y}", f("yyyy")).replace("{m}", f("MM")).replace("{d}", f("dd"))
                .replace("{H}", f("HH")).replace("{M}", f("mm")).replace("{S}", f("ss"))
                .replace("\${start}", start.toString()).replace("\${end}", end.toString())
                .replace("\${timestamp}", start.toString()).replace("\${duration}", duration.toString())
                .replace("{duration:60}", (duration / 60).toString())
        }
        val built = when (i.type) {
            "append" -> live + fill(i.template)
            "shift", "timeshift" -> live + (if ('?' in live) "&" else "?") + "utc=$start&lutc=${now / 1000}"
            "flussonic", "flussonic-hls", "fs" -> {
                val m = Regex("^(.*)/(?:index|video|mono)\\.m3u8(\\?.*)?$").find(live)
                    ?: Regex("^(.*)/mpegts(\\?.*)?$").find(live)
                if (m != null) "${m.groupValues[1]}/timeshift_abs-$start.m3u8${m.groupValues[2]}"
                else "$live/timeshift_abs-$start.ts"
            }
            "xc", "xtream" -> {
                val m = Regex("^(https?://[^/]+)/(?:live/)?([^/]+)/([^/]+)/(\\d+)").find(live) ?: return null
                val t = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US).format(Date(startMs))
                "${m.groupValues[1]}/timeshift/${m.groupValues[2]}/${m.groupValues[3]}/${duration / 60}/$t/${m.groupValues[4]}.ts"
            }
            else -> if (i.template.isNotBlank()) fill(i.template) else live + (if ('?' in live) "&" else "?") + "utc=$start&lutc=${now / 1000}"
        }
        return if (base.headers.isEmpty()) built else PlaylistUrls.withHeaders(built, base.headers)
    }
}
