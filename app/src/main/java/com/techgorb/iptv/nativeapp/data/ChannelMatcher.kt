package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.text.Normalizer
import java.util.Locale

/**
 * Finds the same live channel when one fails: another copy in the same playlist
 * (e.g. "Star Plus HD" when "Star Plus FHD" stops) or on the user's other sources.
 *
 * Evidence, strongest first:
 *  1. Same TV-guide id (tvg-id / epg_channel_id / xmltv_id)  -> STRONG
 *  2. Same programme on air now (both have a guide)           -> STRONG
 *  3. Same cleaned name + same country (UK = United Kingdom)   -> candidate only (ASK)
 * Country must agree (Zee TV UK is never Zee TV India). HD/FHD/4K/SD are versions of
 * the same channel: allowed, closest quality first. A user-confirmed pairing is
 * remembered and treated as STRONG next time.
 */
object ChannelMatcher {
    enum class Strength { STRONG, CANDIDATE }
    data class Match(val channel: MediaEntry, val strength: Strength, val reason: String)
    private data class Key(val base: String, val country: String, val quality: Int)

    private const val PREFS = "aurea_channel_links"

    private val countries = mapOf(
        "uk" to "gb", "gb" to "gb", "united kingdom" to "gb", "england" to "gb", "britain" to "gb",
        "us" to "us", "usa" to "us", "united states" to "us", "america" to "us",
        "ca" to "ca", "canada" to "ca", "in" to "in", "ind" to "in", "india" to "in",
        "pk" to "pk", "pakistan" to "pk", "au" to "au", "australia" to "au", "nz" to "nz",
        "de" to "de", "germany" to "de", "fr" to "fr", "france" to "fr", "es" to "es", "spain" to "es",
        "it" to "it", "italy" to "it", "nl" to "nl", "netherlands" to "nl", "pt" to "pt", "portugal" to "pt",
        "br" to "br", "brazil" to "br", "mx" to "mx", "mexico" to "mx", "ae" to "ae", "uae" to "ae",
        "sa" to "sa", "ksa" to "sa", "tr" to "tr", "turkey" to "tr", "ie" to "ie", "ireland" to "ie",
        "za" to "za", "bd" to "bd", "bangla" to "bd", "lk" to "lk", "ar" to "ar", "arab" to "ar", "arabic" to "ar"
    )
    private val qualityWords = mapOf("sd" to 1, "hd" to 2, "720p" to 2, "fhd" to 3, "1080p" to 3, "uhd" to 4, "4k" to 4, "2160p" to 4)
    private val noise = setOf("tv", "channel", "ch", "live", "hevc", "h265", "h264", "backup", "vip", "raw", "plus+", "the")

    fun linkKey(c: MediaEntry) = "${c.sourceId}:${c.uid}"

    fun remember(context: Context, failed: MediaEntry, chosen: MediaEntry) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(linkKey(failed), linkKey(chosen)).putString(linkKey(chosen), linkKey(failed)).apply()
    }

    fun forget(context: Context, channel: MediaEntry) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(linkKey(channel)).apply()
    }

    /**
     * Best backups among [sourceIds] (the failed channel's own source may be included:
     * other copies in the same playlist count), strongest first (max 5). DB/IO thread.
     */
    fun findBackups(context: Context, db: CatalogDatabase, failed: MediaEntry, sourceIds: List<Long>): List<Match> {
        val others = sourceIds.distinct()
        if (others.isEmpty()) return emptyList()
        val self = linkKey(failed)
        val out = LinkedHashMap<String, Match>()
        // 0) remembered pairing
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(linkKey(failed), null)?.let { link ->
            val sid = link.substringBefore(':').toLongOrNull(); val uid = link.substringAfter(':')
            if (sid != null && sid in others) db.mediaById(sid, Kind.LIVE, uid)?.let { out[linkKey(it)] = Match(it, Strength.STRONG, "linked by you") }
        }
        // 1) same guide id
        db.liveByEpgId(others, failed.epgId).forEach { c -> out.putIfAbsent(linkKey(c), Match(c, Strength.STRONG, "same TV-guide id")) }
        // 3) name candidates (then upgraded by 2)
        val mine = key(failed.name, failed.categoryName)
        if (mine.base.length >= 2) {
            val pool = runCatching { db.mediaFromSources(others, Kind.LIVE, limit = 80, query = mine.base) }.getOrDefault(emptyList())
            pool.filter { c ->
                val k = key(c.name, c.categoryName)
                k.base == mine.base && (k.country == mine.country || (k.country.isEmpty() && mine.country.isEmpty()))
            }.forEach { c -> out.putIfAbsent(linkKey(c), Match(c, Strength.CANDIDATE, "same name and country")) }
        }
        out.remove(self) // never "back up" a channel with itself
        // 2) same programme on air now -> STRONG
        val myNow = nowTitle(db, failed)
        val upgraded = out.values.map { m ->
            if (m.strength == Strength.CANDIDATE && myNow != null && nowTitle(db, m.channel)?.equals(myNow, true) == true)
                m.copy(strength = Strength.STRONG, reason = "same programme on now") else m
        }
        return upgraded.sortedWith(compareBy<Match> { if (it.strength == Strength.STRONG) 0 else 1 }
            .thenBy { kotlin.math.abs(key(it.channel.name, it.channel.categoryName).quality - mine.quality) }).take(5)
    }

    private fun nowTitle(db: CatalogDatabase, c: MediaEntry): String? {
        val now = System.currentTimeMillis()
        return listOf(c.epgId, c.id).filter { it.isNotBlank() }.firstNotNullOfOrNull { id ->
            runCatching { db.epg(c.sourceId, id, now) }.getOrNull()?.firstOrNull { it.startMs <= now && it.endMs > now }?.title?.trim()?.takeIf { it.length >= 3 }
        }
    }

    private fun key(name: String, category: String): Key {
        val norm = Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        var country = ""
        // Country from "UK |", "(UK)", "[UK]", "UK-", "(United Kingdom)" … in the name, else the category.
        fun findCountry(text: String): String {
            val t = text.lowercase(Locale.ROOT)
            countries.keys.sortedByDescending { it.length }.forEach { word ->
                if (Regex("(^|[^a-z])${Regex.escape(word)}([^a-z]|$)").containsMatchIn(t)) return countries.getValue(word)
            }
            return ""
        }
        val tagged = Regex("^\\s*([a-z]{2,3})\\s*[|:\\-]|[(\\[]([a-z ]{2,20})[)\\]]").findAll(norm).mapNotNull { m ->
            (m.groupValues[1].ifBlank { m.groupValues[2] }).trim().let { countries[it] }
        }.firstOrNull()
        country = tagged ?: findCountry(norm.replace(Regex("[^a-z ]"), " ").split(' ').filter { it.length in 2..3 || it in countries }.joinToString(" "))
            .ifEmpty { findCountry(category) }
        var quality = 2
        val words = norm.replace(Regex("\\(.*?\\)|\\[.*?]"), " ").replace(Regex("[^\\p{L}\\p{Nd}+]+"), " ").trim().split(' ')
            .filter { it.isNotBlank() }
            .filterNot { w -> (qualityWords[w]?.also { quality = it }) != null }
            .filterNot { it in noise || countries[it] != null }
        // "ZZee" style doubled first letter: collapse doubled leading letters.
        val base = words.joinToString(" ").replace(Regex("^([a-z])\\1+"), "$1")
        return Key(base, country, quality)
    }
}
