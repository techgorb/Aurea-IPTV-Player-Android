package com.techgorb.iptv.nativeapp.data

/**
 * Finds a TMDB title in the user's own catalogue. Names are compared after the
 * same cleaning used for TMDB searches ("EN | The Matrix (1999) 4K" = "the matrix"),
 * and a release year is used to tell remakes apart when both sides have one.
 */
object LibraryMatch {
    /**
     * [person]: for actor/director searches, the person's name. When the provider
     * lists a cast for a candidate and that person isn't in it, the candidate is a
     * different film that only shares the title ("Dilwale" 1994 vs 2015).
     */
    fun find(db: CatalogDatabase, sourceIds: List<Long>, kind: Kind, title: String, year: String = "", person: String = "",
             allowed: (MediaEntry) -> Boolean = { true }): MediaEntry? {
        val wanted = key(title)
        if (wanted.length < 2 || sourceIds.isEmpty()) return null
        // Search by the longest punctuation-free part so "Spider-Man: No Way Home"
        // also finds "Spider Man - No Way Home"; the cleaned-name check below decides.
        val term = queryTerm(title).ifBlank { title }
        val candidates = runCatching { db.mediaFromSources(sourceIds, kind, limit = 40, query = term) }.getOrDefault(emptyList())
            .filter { it.parentId.isBlank() && allowed(it) }
        val wantedYear = year.take(4).toIntOrNull()
        return candidates.mapNotNull { entry ->
            val parsed = runCatching { TitleCleaner.parse(entry.name) }.getOrNull() ?: return@mapNotNull null
            // The cleaned name, or one of its parts ("Spider Man - No Way Home" → whole / parts).
            val names = (listOf(parsed.title) + parsed.alternatives).map(::norm)
            if (wanted !in names && norm(entry.name.replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")) != wanted) return@mapNotNull null
            val theirYear = parsed.year.toIntOrNull() ?: metaYear(entry.stalkerMeta)
            if (wantedYear != null && theirYear != null && kotlin.math.abs(wantedYear - theirYear) > 1) return@mapNotNull null
            val cast = castMatch(entry.stalkerMeta, person)
            if (cast == false) return@mapNotNull null
            // Prefer: same year, then a confirmed cast, then a near year; an entry with
            // no year at all only wins when nothing better exists.
            var score = when {
                wantedYear == null -> 2
                theirYear == wantedYear -> 3
                theirYear != null -> 2
                else -> 1
            }
            if (cast == true) score += 2
            entry to score
        }.maxByOrNull { it.second }?.first ?: fuzzy(db, sourceIds, kind, title, wantedYear, person, allowed)
    }

    /**
     * Second try for spelling variants, common with Hindi/Indian titles:
     * "Zamaana Deewana" = "Zamana Diwana", "Chaahat" = "Chahat", "Kabhi Haan Kabhi Naa" = "…Na".
     * Compares a consonant skeleton; short titles also need the same year so "Darr"
     * isn't mistaken for "Door".
     */
    private fun fuzzy(db: CatalogDatabase, sourceIds: List<Long>, kind: Kind, title: String, wantedYear: Int?, person: String,
                      allowed: (MediaEntry) -> Boolean): MediaEntry? {
        val wantedSkeleton = skeleton(key(title))
        if (wantedSkeleton.replace(" ", "").length < 2) return null
        val initials = norm(title).split(' ').filter { it.length >= 3 }.take(3).map { it.first().toString() }
        if (initials.isEmpty()) return null
        val candidates = runCatching { db.mediaFromSources(sourceIds, kind, limit = 400, query = initials.joinToString(" ")) }.getOrDefault(emptyList())
            .filter { it.parentId.isBlank() && allowed(it) }
        return candidates.firstOrNull { entry ->
            val parsed = runCatching { TitleCleaner.parse(entry.name) }.getOrNull() ?: return@firstOrNull false
            val names = (listOf(parsed.title) + parsed.alternatives).map { skeleton(norm(it)) }
            if (wantedSkeleton !in names) return@firstOrNull false
            if (castMatch(entry.stalkerMeta, person) == false) return@firstOrNull false
            val theirYear = parsed.year.toIntOrNull() ?: metaYear(entry.stalkerMeta)
            when {
                wantedYear != null && theirYear != null -> kotlin.math.abs(wantedYear - theirYear) <= 1
                else -> wantedSkeleton.replace(" ", "").length >= 6
            }
        }
    }

    /** Release year from the provider's own details (Stalker "year", "release_date"…), if any. */
    internal fun metaYear(meta: String): Int? {
        if (meta.isBlank()) return null
        val root = runCatching { org.json.JSONObject(meta) }.getOrNull() ?: return null
        val nested = root.optJSONObject("info") ?: root.optJSONObject("movie_data")
        for (k in listOf("year", "release_year", "release_date", "released", "releasedate")) {
            val v = (root.opt(k)?.takeUnless { it == org.json.JSONObject.NULL } ?: nested?.opt(k))?.toString().orEmpty()
            Regex("(19|20)\\d{2}").find(v)?.value?.toIntOrNull()?.let { return it }
        }
        return null
    }

    /**
     * true: the provider's cast/director list names [person]; false: it lists people
     * and [person] isn't one of them; null: no person asked for, or no list to check.
     */
    internal fun castMatch(meta: String, person: String): Boolean? {
        if (person.isBlank() || meta.isBlank()) return null
        val root = runCatching { org.json.JSONObject(meta) }.getOrNull() ?: return null
        val nested = root.optJSONObject("info") ?: root.optJSONObject("movie_data")
        val people = listOf("actors", "cast", "stars", "director", "directors").flatMap { k ->
            when (val v = root.opt(k)?.takeUnless { it == org.json.JSONObject.NULL } ?: nested?.opt(k)) {
                is org.json.JSONArray -> (0 until v.length()).map { v.optString(it) }
                null -> emptyList()
                else -> v.toString().split(Regex("[,;/|]+"))
            }
        }.map { squashName(it) }.filter { it.length >= 3 && it != "null" && it != "na" }
        if (people.isEmpty()) return null
        val wanted = squashName(person).takeIf { it.length >= 4 } ?: return null
        return people.any { it == wanted || it.contains(wanted) || wanted.contains(it) && it.length >= 6 || pairSimilarity(it, wanted) >= 0.8 }
    }

    private fun squashName(s: String) = s.lowercase().replace(Regex("[^\\p{L}]"), "")

    private fun pairSimilarity(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val pa = a.windowed(2).groupingBy { it }.eachCount()
        val pb = b.windowed(2).groupingBy { it }.eachCount()
        val common = pa.entries.sumOf { (k, v) -> minOf(v, pb[k] ?: 0) }
        return 2.0 * common / (a.length - 1 + b.length - 1)
    }

    private fun skeleton(s: String): String = s.split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
        val collapsed = w.replace(Regex("(.)\\1+"), "$1")
        collapsed.first() + collapsed.drop(1).replace(Regex("[aeiouyh]"), "")
    }

    /**
     * Normal search with spelling tolerance: "pathan" finds "Pathaan", "dilwale dulhaniya"
     * finds "Dilwale Dulhania". Used when the exact search finds little.
     */
    fun fuzzySearch(db: CatalogDatabase, sourceIds: List<Long>, kind: Kind, term: String, limit: Int = 60): List<MediaEntry> {
        val words = norm(term).split(' ').filter { it.length >= 3 }
        if (words.isEmpty()) return emptyList()
        val wanted = words.map { skeleton(it) }
        val candidates = db.mediaBySkeleton(sourceIds, kind, wanted, 600)
        return candidates.filter { entry ->
            val nameWords = norm(entry.name).split(' ').filter { it.isNotBlank() }.map { skeleton(it) }
            // every typed word matches the start of some word in the name, in order
            var at = 0
            wanted.all { w -> val i = (at until nameWords.size).firstOrNull { nameWords[it] == w || (w.length >= 3 && nameWords[it].startsWith(w)) }
                if (i == null) false else { at = i + 1; true } }
        }.distinctBy { "${it.sourceId}:${it.uid}" }.take(limit)
    }

    fun queryTerm(title: String): String =
        title.split(Regex("[:;,.!?()\\[\\]\"'’&/–—-]+")).map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length >= 3 }.maxByOrNull { it.length }.orEmpty().take(40)

    private fun key(raw: String): String = norm(runCatching { TitleCleaner.parse(raw).title }.getOrDefault(raw))

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{Nd}]+"), " ").trim().replace(Regex("^the\\s+"), "").replace(Regex("\\s+"), " ")
}
