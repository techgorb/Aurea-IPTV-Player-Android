package com.techgorb.iptv.nativeapp.data

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Turns an IPTV provider label into the real title for TMDB.
 *
 * Providers add arbitrary prefixes/suffixes ("4K-IN", "EN |", "NEW", "HINDI", "2011",
 * "extended uncut", "Harrypotter 7 - …"). A fixed word list can never cover them, so:
 *  1. Learned labels: words that start or end a large share of THIS source's titles
 *     are that provider's labels (computed per source and kind, any language).
 *  2. A small built-in list of universal quality/edition tags.
 *  3. Separator handling: "A - B" keeps the most title-like part.
 *  4. Patterns: "part 2 of 2" -> "part 2", year pulled out as a filter, S01E02 removed.
 * Sequel numbers are kept so "Part 1" and "Part 2" can never be confused.
 */
object TitleCleaner {
    data class Parsed(val title: String, val alternatives: List<String>, val year: String, val numbers: Set<Int>)

    private val builtIn = setOf(
        "4k", "uhd", "fhd", "hd", "sd", "hq", "2160p", "1080p", "720p", "480p", "hdr", "hdr10", "dv", "dolby", "atmos",
        "hevc", "x264", "x265", "h264", "h265", "aac", "ac3", "dts", "web", "webdl", "webrip", "bluray", "brrip", "hdtv",
        "dvdrip", "remux", "camrip", "hdcam", "cam", "ts", "proper", "repack", "extended", "uncut", "unrated", "remastered",
        "imax", "3d", "60fps", "new", "latest", "vip", "vod", "multi", "dual", "audio", "dubbed", "dub", "subbed", "sub",
        "subs", "vostfr", "esub", "esubs", "hc", "theatrical", "edition", "cut", "directors", "version", "full", "movie", "film"
    )
    private val stop = setOf("the", "a", "an", "of", "and", "la", "le", "les", "el", "los", "las", "die", "der", "das", "il", "lo", "de")
    private val roman = mapOf("ii" to 2, "iii" to 3, "iv" to 4, "v" to 5, "vi" to 6, "vii" to 7, "viii" to 8, "ix" to 9, "x" to 10)

    private data class Learned(val labels: Set<String>, val at: Long)
    private val learned = ConcurrentHashMap<String, Learned>()

    /** Provider labels for a source+kind, learned from its own catalogue (cached 6 h). */
    fun labelsFor(db: CatalogDatabase, sourceId: Long, kind: Kind): Set<String> {
        val key = "$sourceId:${kind.name}"
        learned[key]?.takeIf { System.currentTimeMillis() - it.at < 6 * 3600_000L }?.let { return it.labels }
        val names = runCatching { db.mediaNames(sourceId, kind, 30_000) }.getOrDefault(emptyList())
        val labels = learnLabels(names)
        learned[key] = Learned(labels, System.currentTimeMillis())
        return labels
    }

    fun learnLabels(names: List<String>): Set<String> {
        if (names.size < 40) return emptySet()
        val edge = HashMap<String, Int>()
        names.forEach { raw ->
            val t = tokens(raw)
            if (t.size < 2) return@forEach
            t.take(2).toSet().forEach { edge[it] = (edge[it] ?: 0) + 1 }
            t.takeLast(2).toSet().forEach { edge[it] = (edge[it] ?: 0) + 1 }
        }
        val threshold = maxOf(20, (names.size * 0.015).toInt())
        return edge.filter { (w, n) -> n >= threshold && w !in stop && w.length <= 12 && w.toIntOrNull() == null }.keys
    }

    fun parse(raw: String, labels: Set<String> = emptySet()): Parsed {
        var text = Normalizer.normalize(raw, Normalizer.Form.NFKC)
        text = text.replace(Regex("\\[[^\\]]{0,40}\\]|\\{[^}]{0,40}\\}"), " ")
        // "(2011)", "(Hindi)", "(4K)": keep a year, drop the rest of the brackets.
        val bracketYear = Regex("\\((?:19|20)\\d{2}\\)").find(text)?.value?.trim('(', ')').orEmpty()
        text = text.replace(Regex("\\([^)]{0,40}\\)"), " ")
        text = text.replace(Regex("(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b"), " ")
        // "Wednesday S01", "Dark Season 2": the season number is not part of the title.
        text = text.replace(Regex("(?i)\\b(?:S\\d{1,2}|season\\s*\\d{1,2})\\s*$"), " ")
        text = text.replace(Regex("(?i)\\bpart\\s*(\\d+)\\s*(?:of|/)\\s*\\d+\\b"), "part $1")
        text = text.replace(Regex("(?i)\\b4k\\s*-\\s*[a-z]{2}\\b"), " ")
        val segments = text.split(Regex("\\s+[-–—|]\\s+|\\s*\\|\\s*|^\\s*[a-zA-Z]{2,3}\\s*[:|]\\s*"))
            .map { clean(it, labels) }.filter { it.isNotBlank() }
        val year = bracketYear.ifBlank { segments.firstNotNullOfOrNull { yearIn(it) }.orEmpty() }
        fun withoutYear(s: String): String {
            if (year.isBlank()) return s
            val stripped = s.replace(Regex("\\b$year\\b"), " ").replace(Regex("\\s+"), " ").trim()
            return stripped.ifBlank { s } // titles like "1917" or "2012"
        }
        val candidates = segments.map(::withoutYear).filter { it.any(Char::isLetterOrDigit) }
        val primary = candidates.maxByOrNull { titleLikeness(it) } ?: clean(raw, emptySet())
        val joined = withoutYear(clean(text, labels))
        val alternatives = (candidates + joined).distinct().filter { it != primary && it.length >= 2 }
        return Parsed(primary, alternatives, year, numbers(primary))
    }

    /** "Part 1" vs "Part 2", "Pushpa 2" vs "Pushpa": different films. */
    fun numberConflict(providerNumbers: Set<Int>, candidateTitle: String): Boolean {
        if (providerNumbers.isEmpty()) return false
        val theirs = numbers(clean(candidateTitle, emptySet()))
        if (theirs.isEmpty()) return providerNumbers.any { it >= 2 }
        return providerNumbers.intersect(theirs).isEmpty()
    }

    private fun titleLikeness(s: String): Int {
        val words = s.split(' ').filter { it.any(Char::isLetter) }
        return words.sumOf { it.length } + words.size * 2 - (if (words.size <= 1) 4 else 0)
    }

    private fun yearIn(s: String): String? =
        Regex("\\b(19[3-9]\\d|20[0-4]\\d)\\b").findAll(s).lastOrNull()?.value

    private fun numbers(s: String): Set<Int> = s.split(' ').mapNotNull { w ->
        w.toIntOrNull()?.takeIf { it in 1..30 } ?: roman[w]
    }.toSet()

    private fun tokens(s: String): List<String> =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace(Regex("[^\\p{L}\\p{Nd}]+"), " ")
            .trim().split(' ').filter { it.isNotBlank() }

    /** Lower-case words with labels removed from both ends only (never the middle). */
    private fun clean(s: String, labels: Set<String>): String {
        val t = tokens(s).toMutableList()
        fun isLabel(w: String) = w in builtIn || w in labels
        while (t.size > 1 && isLabel(t.first())) t.removeAt(0)
        while (t.size > 1 && isLabel(t.last())) t.removeAt(t.lastIndex)
        // Quality tags sitting inside the label run ("4k extended uncut") at the end.
        while (t.size > 1 && t.last() in builtIn) t.removeAt(t.lastIndex)
        if (t.size == 1 && isLabel(t[0])) return ""
        return t.joinToString(" ")
    }
}
