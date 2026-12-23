package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.TitleCleaner
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * "Do I have this film?" The rules are those of Android's LibraryMatch: names are compared after cleaning
 * ("EN | The Matrix (1999) 4K" is "matrix"), and the year tells remakes apart. A PC has the memory to keep
 * all cleaned names, so hundreds of titles are looked up at once instead of searching the library for each.
 */
class TitleIndex(private val library: Library) {
    private class Ref(val sourceId: Long, val uid: String, val year: Int?)
    private val names = HashMap<String, MutableList<Ref>>()
    private val spellings = HashMap<String, MutableList<Ref>>()
    private var lastRow = 0L
    private var scans = -1

    /** Reads what is new in the library. The first time takes a few seconds for a very large one. */
    @Synchronized fun update() {
        val now = library.scans.get()
        if (now != scans) { names.clear(); spellings.clear(); lastRow = 0; scans = now }
        while (true) {
            val rows = library.names(lastRow, 5_000)
            rows.forEach(::add)
            lastRow = rows.lastOrNull()?.row ?: return
        }
    }

    private fun add(row: Library.NameRow) {
        val parsed = runCatching { TitleCleaner.parse(row.name) }.getOrNull() ?: return
        val ref = Ref(row.sourceId, row.uid, parsed.year.toIntOrNull() ?: YEAR.find(row.meta)?.groupValues?.get(1)?.toIntOrNull())
        val cleaned = (listOf(parsed.title) + parsed.alternatives).map(::norm)
        (cleaned + norm(row.name.replace(BRACKETS, " "))).filter { it.length >= 2 }.distinct().forEach { names.getOrPut("${row.kind}:$it") { ArrayList(1) } += ref }
        cleaned.map(::skeleton).filter { it.length >= 2 }.distinct().forEach { spellings.getOrPut("${row.kind}:$it") { ArrayList(1) } += ref }
    }

    /**
     * [person]: for an actor's or director's titles. When the provider names a cast without them,
     * it is another film of the same name.
     */
    @Synchronized fun find(kind: Kind, title: String, year: String, sources: Collection<Long>, person: String = "", allowed: (MediaEntry) -> Boolean = { true }): MediaEntry? {
        val wanted = norm(runCatching { TitleCleaner.parse(title).title }.getOrDefault(title))
        if (wanted.length < 2) return null
        val wantedYear = year.take(4).toIntOrNull()
        fun near(ref: Ref) = wantedYear == null || ref.year == null || abs(wantedYear - ref.year) <= 1
        val exact = names["$kind:$wanted"].orEmpty().filter { it.sourceId in sources && near(it) }.map { ref ->
            ref to when { wantedYear == null -> 2; ref.year == wantedYear -> 3; ref.year != null -> 2; else -> 1 }
        }.sortedByDescending { it.second }.take(12).mapNotNull { (ref, score) ->
            val entry = library.title(ref.sourceId, kind, ref.uid)?.takeIf(allowed) ?: return@mapNotNull null
            when (castMatch(entry.stalkerMeta, person)) { false -> null; true -> entry to score + 2; null -> entry to score }
        }.maxByOrNull { it.second }?.first
        if (exact != null) return exact
        // "Zamaana Deewana" is "Zamana Diwana". Short names need the year as well: "Darr" isn't "Door".
        val spelled = skeleton(wanted)
        val letters = spelled.replace(" ", "").length
        if (letters < 2) return null
        return spellings["$kind:$spelled"].orEmpty().asSequence()
            .filter { it.sourceId in sources && (if (wantedYear != null && it.year != null) near(it) else letters >= 6) }.take(12)
            .mapNotNull { library.title(it.sourceId, kind, it.uid) }.firstOrNull { allowed(it) && castMatch(it.stalkerMeta, person) != false }
    }

    companion object {
        private val BRACKETS = Regex("\\(.*?\\)|\\[.*?\\]")
        private val YEAR = Regex("\"(?:year|release_year|release_date|released|releasedate)\"\\s*:\\s*\"?[^\",}]{0,8}?((?:19|20)\\d{2})")
        private val OTHER = Regex("[^\\p{L}\\p{Nd}]+")
        private val THE = Regex("^the\\s+")
        private val TWICE = Regex("(.)\\1+")
        private val SOFT = Regex("[aeiouyh]")

        internal fun norm(s: String) = s.lowercase().replace(OTHER, " ").trim().replace(THE, "")
        internal fun skeleton(s: String) = s.split(' ').filter { it.isNotBlank() }.joinToString(" ") { word -> word.replace(TWICE, "$1").let { it.first() + it.drop(1).replace(SOFT, "") } }

        /** The longest part without punctuation: what a portal's own search is asked for. */
        fun searchTerm(title: String) = title.split(Regex("[:;,.!?()\\[\\]\"'’&/–—-]+")).map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.length >= 3 }.maxByOrNull { it.length }.orEmpty().take(40)

        /** True: the provider's cast names them. False: it names others only. Null: nothing to compare. */
        internal fun castMatch(meta: String, person: String): Boolean? {
            if (person.isBlank() || meta.isBlank()) return null
            val root = runCatching { JSONObject(meta) }.getOrNull() ?: return null
            val nested = root.optJSONObject("info") ?: root.optJSONObject("movie_data")
            val people = listOf("actors", "cast", "stars", "director", "directors").flatMap { key ->
                when (val value = root.opt(key)?.takeUnless { it == JSONObject.NULL } ?: nested?.opt(key)) {
                    is JSONArray -> (0 until value.length()).map { value.optString(it) }
                    null -> emptyList()
                    else -> value.toString().split(Regex("[,;/|]+"))
                }
            }.map(::letters).filter { it.length >= 3 && it != "null" }
            val wanted = letters(person).takeIf { it.length >= 4 && people.isNotEmpty() } ?: return null
            return people.any { it.contains(wanted) || wanted.contains(it) && it.length >= 6 || pairs(it, wanted) >= 0.8 }
        }
        private fun letters(s: String) = s.lowercase().replace(Regex("[^\\p{L}]"), "")
        private fun pairs(a: String, b: String): Double {
            val left = a.windowed(2).groupingBy { it }.eachCount(); val right = b.windowed(2).groupingBy { it }.eachCount()
            return 2.0 * left.entries.sumOf { (pair, count) -> minOf(count, right[pair] ?: 0) } / (a.length - 1 + b.length - 1)
        }
    }
}
