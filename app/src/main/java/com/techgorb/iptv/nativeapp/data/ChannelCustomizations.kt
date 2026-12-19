package com.techgorb.iptv.nativeapp.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Channel management that works the same for Stalker, Xtream and M3U, because it is
 * stored on the device and keyed by source + channel, never sent to the provider:
 *  - rename a channel;
 *  - give it a channel number (numbered channels come first, in number order);
 *  - move categories to the top of the list;
 *  - tidy names: drop country prefixes such as "UK:", "|EN|" or "[US]", and decorations.
 * A provider refresh keeps all of it, because channel ids don't change.
 */
object ChannelCustomizations {
    private const val PREFS = "aurea_channel_custom"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun key(sourceId: Long, uid: String) = "$sourceId:$uid"
    private fun key(item: MediaEntry) = key(item.sourceId, item.uid)

    @Volatile private var cache: Snapshot? = null
    private class Snapshot(val names: Map<String, String>, val numbers: Map<String, Int>, val topCategories: List<String>, val tidy: Boolean)

    private fun snapshot(c: Context): Snapshot = cache ?: run {
        val p = prefs(c)
        fun obj(name: String) = runCatching { JSONObject(p.getString(name, "{}") ?: "{}") }.getOrDefault(JSONObject())
        val names = obj("names").let { o -> o.keys().asSequence().associateWith { o.optString(it) } }
        val numbers = obj("numbers").let { o -> o.keys().asSequence().associateWith { o.optInt(it) }.filterValues { it > 0 } }
        val top = runCatching { JSONArray(p.getString("top_categories", "[]")) }.getOrDefault(JSONArray())
            .let { a -> (0 until a.length()).map { a.optString(it) } }
        Snapshot(names, numbers, top, p.getBoolean("tidy", false)).also { cache = it }
    }

    private fun save(c: Context, names: Map<String, String>? = null, numbers: Map<String, Int>? = null, top: List<String>? = null, tidy: Boolean? = null) {
        val e = prefs(c).edit()
        names?.let { e.putString("names", JSONObject(it).toString()) }
        numbers?.let { e.putString("numbers", JSONObject(it as Map<*, *>).toString()) }
        top?.let { e.putString("top_categories", JSONArray(it).toString()) }
        tidy?.let { e.putBoolean("tidy", it) }
        e.apply()
        cache = null
    }

    // ---- names ----
    fun tidyNames(c: Context) = snapshot(c).tidy
    fun setTidyNames(c: Context, on: Boolean) = save(c, tidy = on)
    fun customName(c: Context, item: MediaEntry): String? = snapshot(c).names[key(item)]
    fun rename(c: Context, item: MediaEntry, name: String) {
        val names = snapshot(c).names.toMutableMap()
        if (name.isBlank()) names.remove(key(item)) else names[key(item)] = name.trim()
        save(c, names = names)
    }
    fun displayName(c: Context, item: MediaEntry): String {
        val s = snapshot(c)
        s.names[key(item)]?.let { return it }
        return if (s.tidy && item.kind == Kind.LIVE) tidy(item.name) else item.name
    }

    // ---- numbers ----
    fun number(c: Context, item: MediaEntry): Int? = snapshot(c).numbers[key(item)]
    /** Number shown and dialled: the user's own number, else the provider's channel number. */
    fun displayNumber(c: Context, item: MediaEntry): Int? =
        number(c, item) ?: if (item.kind == Kind.LIVE) item.subtitle.trim().toIntOrNull()?.takeIf { it > 0 } else null
    /** Channel with this number in these sources: a user number first, then the provider's. */
    fun channelByNumber(c: Context, db: CatalogDatabase, sourceIds: Collection<Long>, number: Int): MediaEntry? {
        numberedChannels(c, db, sourceIds.toSet()).firstOrNull { number(c, it) == number }?.let { return it }
        for (id in sourceIds) runCatching { db.liveByNumber(id, number) }.getOrNull()
            ?.takeIf { number(c, it) == null }?.let { return it }
        return null
    }
    fun setNumber(c: Context, item: MediaEntry, number: Int?) {
        val numbers = snapshot(c).numbers.toMutableMap()
        // One channel per number: giving a number to a channel takes it from the other one.
        if (number == null || number <= 0) numbers.remove(key(item))
        else { numbers.entries.removeAll { it.value == number }; numbers[key(item)] = number }
        save(c, numbers = numbers)
    }
    /** (sourceId, uid) of numbered channels, in number order. */
    fun numbered(c: Context): List<Pair<Long, String>> = snapshot(c).numbers.entries.sortedBy { it.value }.mapNotNull { e ->
        val cut = e.key.indexOf(':'); if (cut <= 0) null else e.key.substring(0, cut).toLongOrNull()?.let { it to e.key.substring(cut + 1) }
    }
    fun numberedKeys(c: Context): Set<String> = snapshot(c).numbers.keys

    /** Display names applied, for showing a list. */
    fun apply(c: Context, items: List<MediaEntry>): List<MediaEntry> {
        val s = snapshot(c)
        if (s.names.isEmpty() && !s.tidy) return items
        return items.map { item -> displayName(c, item).let { if (it == item.name) item else item.copy(name = it) } }
    }

    /** Numbered channels of these sources, in number order, as stored entries (filters still apply). */
    fun numberedChannels(c: Context, db: CatalogDatabase, sourceIds: Set<Long>): List<MediaEntry> =
        numbered(c).filter { it.first in sourceIds }.mapNotNull { (sid, uid) -> runCatching { db.mediaById(sid, Kind.LIVE, uid) }.getOrNull() }

    // ---- categories ----
    fun isTop(c: Context, sourceId: Long, categoryId: String) = "$sourceId:$categoryId" in snapshot(c).topCategories
    fun setTop(c: Context, sourceId: Long, categoryId: String, top: Boolean) {
        val k = "$sourceId:$categoryId"
        val list = snapshot(c).topCategories.filter { it != k }.toMutableList()
        if (top) list += k
        save(c, top = list)
    }
    /** Categories moved to the top first (in the order they were moved), the rest unchanged. */
    fun orderCategories(c: Context, sourceId: Long, categories: List<Category>): List<Category> {
        val top = snapshot(c).topCategories
        if (top.isEmpty()) return categories
        val rank = top.withIndex().associate { it.value to it.index }
        val (pinned, rest) = categories.partition { "$sourceId:${it.id}" in rank }
        return pinned.sortedBy { rank["$sourceId:${it.id}"] } + rest
    }

    fun resetAll(c: Context) { prefs(c).edit().clear().apply(); cache = null }
    fun summary(c: Context): String {
        val s = snapshot(c)
        val parts = ArrayList<String>()
        if (s.names.isNotEmpty()) parts += "${s.names.size} renamed"
        if (s.numbers.isNotEmpty()) parts += "${s.numbers.size} numbered"
        if (s.topCategories.isNotEmpty()) parts += "${s.topCategories.size} categories on top"
        if (s.tidy) parts += "tidy names on"
        return parts.joinToString(" · ").ifEmpty { "Nothing changed yet" }
    }

    // ---- tidy names ----
    private val codes = "USA|UAE|KSA|ARB|ARA|LAT|LATAM|POR|ESP|FRA|GER|DEU|ITA|NLD|TUR|IND|PAK|CAN|AUS|IRL|POL|ROM|RUS|SWE|NOR|DEN|DNK|FIN|BRA|MEX|AFR|EXYU|ALB|BEL|SUI|AUT|GRE|ISR|IRN|PHI|CHN|JPN|KOR|VIP"
    private val bracketPrefix = Regex("^\\s*[\\[(|]\\s*(?:[A-Z]{2}|$codes)(?:[ -][A-Z0-9]{1,4})?\\s*[\\])|]\\s*[:\\-–|]?\\s*")
    private val plainPrefix = Regex("^\\s*(?:[A-Z]{2}|$codes)\\s*(?::|\\||\\s[-–]\\s)\\s*")
    private val decorations = Regex("[★☆◉●▶►◆♦✪⭐✦✧♛♚⚽️]+")
    private val superscriptHd = Regex("ᴴᴰ|ᶠᴴᴰ|ᵁᴴᴰ")

    fun tidy(raw: String): String {
        var s = raw
        s = superscriptHd.replace(s) { m -> " " + m.value.map { ch -> when (ch) { 'ᴴ' -> 'H'; 'ᴰ' -> 'D'; 'ᶠ' -> 'F'; 'ᵁ' -> 'U'; else -> ch } }.joinToString("") }
        repeat(2) { s = bracketPrefix.replaceFirst(s, ""); s = plainPrefix.replaceFirst(s, "") }
        s = decorations.replace(s, " ").replace(Regex("\\s{2,}"), " ").trim().trim('|', '-', ':', ' ')
        return s.ifBlank { raw.trim() }
    }
}
