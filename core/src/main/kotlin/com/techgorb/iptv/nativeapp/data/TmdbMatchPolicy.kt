package com.techgorb.iptv.nativeapp.data

import java.text.Normalizer
import java.util.Locale

/** Pure, provider-agnostic TMDB title and metadata matching policy. */
object TmdbMatchPolicy {
    data class Hints(
        val title: String,
        val originalTitle: String = "",
        val year: String = "",
        val overview: String = "",
        val cast: List<String> = emptyList(),
        val director: String = "",
        val genres: List<String> = emptyList(),
        val runtimeMinutes: Int? = null,
        val language: String = "",
        val tmdbId: Long? = null,
        val imdbId: String = ""
    )

    data class Candidate(
        val title: String,
        val originalTitle: String = "",
        val releaseDate: String = "",
        val overview: String = "",
        val cast: List<String> = emptyList(),
        val directors: List<String> = emptyList(),
        val genres: List<String> = emptyList(),
        val runtimeMinutes: Int? = null,
        val language: String = "",
        val tmdbId: Long = 0L,
        val imdbId: String = ""
    )

    data class Score(val confidence: Double, val titleSimilarity: Double, val matchedSignals: List<String>)

    private val genericNoise = Regex(
        "(?i)\\b(2160p|1080p|720p|480p|4k|uhd|hdr10?|dv|web[- .]?dl|webrip|bluray|brrip|hdtv|dvdrip|x264|x265|h264|h265|hevc|aac|dts|ddp?5?1|proper|repack|extended|unrated|remux|dual[- .]?audio|multi[- .]?audio|dubbed|subbed|camrip|hdcam)\\b"
    )
    private val bracketedNoise = Regex("\\[[^\\]]{1,48}\\]|\\([^)]{1,48}\\)|\\{[^}]{1,48}\\}")
    private val stopWords = setOf("the", "and", "for", "with", "from", "that", "this", "into", "their", "about", "after", "before", "when", "where", "what", "while", "who", "which", "movie", "film")

    fun titleQueries(vararg rawTitles: String): List<String> {
        val output = LinkedHashSet<String>()
        val usable = rawTitles.filter(String::isNotBlank).distinct()

        // Keep complete provider/original titles and explicit delimiter-separated
        // names first. Delimiters are helpful, but many providers simply prepend
        // and append collection/quality labels without punctuation.
        usable.forEach { raw ->
            val cleaned = cleanTitle(raw)
            if (cleaned.length >= 2) output += cleaned
            val withoutBracketed = cleanTitle(bracketedNoise.replace(raw, " "))
            if (withoutBracketed.length >= 2) output += withoutBracketed
            raw.split(Regex("\\s+[|–—:]\\s+|\\s+-\\s+|\\s+\\|\\s+"))
                .map(::cleanTitle).filter { it.length >= 2 && it.split(' ').size >= 2 }
                .forEach { output += it }
        }

        // Generate contiguous title windows from the entire provider label. Prefer
        // plausible 3–5 word film/series names and windows near the centre, where
        // arbitrary prefixes and suffixes commonly surround the real title. The
        // algorithm is language/provider agnostic and never strips a language word
        // merely because it is also used in provider labels.
        usable.forEach { raw ->
            val tokens = cleanTitle(raw).split(' ').filter(String::isNotBlank)
            if (tokens.size < 2) return@forEach
            data class Window(val lengthPriority: Int, val centreDistance: Double, val text: String)
            val windows = ArrayList<Window>()
            val maxWindow = minOf(8, tokens.size)
            for (size in 2..maxWindow) {
                val lengthPriority = when (size) {
                    4 -> 0
                    3, 5 -> 1
                    6, 2 -> 2
                    else -> 3
                }
                val idealStart = (tokens.size - size) / 2.0
                for (begin in 0..(tokens.size - size)) {
                    val text = tokens.subList(begin, begin + size).joinToString(" ")
                    windows += Window(lengthPriority, kotlin.math.abs(begin - idealStart), text)
                }
            }
            windows.sortedWith(compareBy<Window>({ it.lengthPriority }, { it.centreDistance }, { it.text }))
                .forEach { output += it.text }
        }
        return output.filter { it.length >= 2 }.take(32)
    }

    fun cleanTitle(value: String): String = normalize(genericNoise.replace(bracketedNoise.replace(value, " "), " "))

    fun score(hints: Hints, candidate: Candidate): Score {
        // External IDs are strong evidence, but still cross-check the title and
        // any other provider metadata. A stale/mistyped ID must not override a
        // contradictory title or synopsis and attach the wrong movie details.
        val exactProviderId = (hints.tmdbId != null && hints.tmdbId > 0L && hints.tmdbId == candidate.tmdbId) ||
            (hints.imdbId.isNotBlank() && candidate.imdbId.isNotBlank() && hints.imdbId.equals(candidate.imdbId, true))

        // The same dynamic candidate generation used for TMDB searches must also
        // participate in scoring. Previously the query could find the right result
        // after removing a provider prefix/suffix, but scoring compared only the
        // untouched provider label and rejected the valid candidate.
        val providerTitles = (listOf(hints.title, hints.originalTitle) +
            titleQueries(hints.title, hints.originalTitle)).filter(String::isNotBlank).distinct()
        val candidateTitles = listOf(candidate.title, candidate.originalTitle).filter(String::isNotBlank)
        val titleSimilarity = providerTitles.flatMap { p -> candidateTitles.map { c -> titleSimilarity(cleanTitle(p), cleanTitle(c)) } }.maxOrNull() ?: 0.0
        if (titleSimilarity < 0.40) return Score(0.0, titleSimilarity, emptyList())

        var weighted = titleSimilarity * 35.0
        var weight = 35.0
        val signals = mutableListOf("title")
        if (exactProviderId) {
            weighted += 18.0
            weight += 18.0
            val tmdbIdMatched = hints.tmdbId != null && hints.tmdbId > 0L && hints.tmdbId == candidate.tmdbId
            signals += if (tmdbIdMatched) "provider TMDB ID" else "provider IMDb ID"
        }
        val providerYear = Regex("(?:19|20)\\d{2}").find(hints.year)?.value
        val candidateYear = Regex("^(?:19|20)\\d{2}").find(candidate.releaseDate)?.value
        if (providerYear != null && candidateYear != null) {
            weighted += (if (providerYear == candidateYear) 1.0 else 0.0) * 12.0
            weight += 12.0
            if (providerYear == candidateYear) signals += "year"
        }
        if (hints.overview.isNotBlank() && candidate.overview.isNotBlank()) {
            val match = similarity(textTokens(hints.overview), textTokens(candidate.overview))
            weighted += match * 30.0
            weight += 30.0
            if (match >= 0.35) signals += "description"
        }
        if (hints.cast.isNotEmpty() && candidate.cast.isNotEmpty()) {
            val match = nameOverlap(hints.cast, candidate.cast)
            weighted += match * 12.0; weight += 12.0
            if (match > 0.0) signals += "cast"
        }
        if (hints.director.isNotBlank() && candidate.directors.isNotEmpty()) {
            val match = nameOverlap(listOf(hints.director), candidate.directors)
            weighted += match * 5.0; weight += 5.0
            if (match > 0.0) signals += "director"
        }
        if (hints.genres.isNotEmpty() && candidate.genres.isNotEmpty()) {
            val match = nameOverlap(hints.genres, candidate.genres)
            weighted += match * 3.0; weight += 3.0
            if (match > 0.0) signals += "genre"
        }
        if (hints.runtimeMinutes != null && candidate.runtimeMinutes != null) {
            val delta = kotlin.math.abs(hints.runtimeMinutes - candidate.runtimeMinutes)
            val match = when { delta <= 2 -> 1.0; delta <= 8 -> 0.7; delta <= 20 -> 0.3; else -> 0.0 }
            weighted += match * 2.0; weight += 2.0
            if (match > 0.0) signals += "runtime"
        }
        if (hints.language.isNotBlank() && candidate.language.isNotBlank()) {
            val providerLanguages = languageTokens(hints.language)
            val candidateLanguages = languageTokens(candidate.language)
            val match = if (providerLanguages.intersect(candidateLanguages).isNotEmpty()) 1.0 else 0.0
            weighted += match; weight += 1.0
            if (match > 0.0) signals += "language"
        }
        return Score((weighted / weight).coerceIn(0.0, 1.0), titleSimilarity, signals)
    }


    private fun titleSimilarity(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        if (a == b) return 1.0
        val left = a.split(' ').filter(String::isNotBlank).toSet()
        val right = b.split(' ').filter(String::isNotBlank).toSet()
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val dice = 2.0 * left.intersect(right).size / (left.size + right.size)
        val containment = left.intersect(right).size.toDouble() / minOf(left.size, right.size)
        return maxOf(dice, if (containment == 1.0) 0.90 else 0.0).coerceIn(0.0, 1.0)
    }

    private fun normalize(value: String): String = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim().replace(Regex("\\s+"), " ")

    private fun textTokens(value: String): Set<String> = normalize(value).split(' ')
        .filter { it.length >= 3 && it !in stopWords }.toSet()

    private fun similarity(a: String, b: String): Double = similarity(textTokens(a), textTokens(b))

    private fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val intersection = a.intersect(b).size.toDouble()
        // Dice gives a little tolerance for provider synopsis length differences.
        return (2.0 * intersection / (a.size + b.size)).coerceIn(0.0, 1.0)
    }

    private fun nameOverlap(left: List<String>, right: List<String>): Double {
        val a = left.map(::normalize).filter(String::isNotBlank).distinct()
        val b = right.map(::normalize).filter(String::isNotBlank).distinct()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        // Providers often return only a handful of actors while TMDB returns a
        // longer cast list. Use overlap against the shorter list and tolerate
        // reordered full names (e.g. "Surname, Firstname") instead of Jaccard
        // penalizing a provider for supplying fewer cast members.
        val smaller = if (a.size <= b.size) a else b
        val larger = if (a.size <= b.size) b else a
        val matches = smaller.count { name -> larger.any { candidateName -> nameSimilarity(name, candidateName) >= 0.78 } }
        return matches.toDouble() / smaller.size.toDouble()
    }

    private fun nameSimilarity(left: String, right: String): Double {
        if (left == right) return 1.0
        val a = left.split(' ').filter(String::isNotBlank).toSet()
        val b = right.split(' ').filter(String::isNotBlank).toSet()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val overlap = a.intersect(b).size.toDouble()
        val dice = 2.0 * overlap / (a.size + b.size)
        val containment = overlap / minOf(a.size, b.size)
        return maxOf(dice, if (containment == 1.0) 0.92 else 0.0)
    }

    private fun languageTokens(raw: String): Set<String> {
        val aliases = mapOf(
            "english" to "en", "eng" to "en", "hindi" to "hi", "hin" to "hi",
            "tamil" to "ta", "tam" to "ta", "telugu" to "te", "tel" to "te",
            "french" to "fr", "fre" to "fr", "spanish" to "es", "spa" to "es",
            "german" to "de", "ger" to "de", "italian" to "it", "ita" to "it",
            "japanese" to "ja", "jpn" to "ja", "korean" to "ko", "kor" to "ko",
            "chinese" to "zh", "mandarin" to "zh", "arabic" to "ar", "russian" to "ru"
        )
        return raw.lowercase(Locale.ROOT).split(Regex("[^a-z]+"))
            .filter(String::isNotBlank).map { token -> aliases[token] ?: token }.toSet()
    }
}
