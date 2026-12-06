package com.techgorb.iptv.nativeapp.data

/**
 * Finds a TMDB title in the user's own catalogue. Names are compared after the
 * same cleaning used for TMDB searches ("EN | The Matrix (1999) 4K" = "the matrix"),
 * and a release year is used to tell remakes apart when both sides have one.
 */
object LibraryMatch {
    fun find(db: TvDatabase, sourceIds: List<Long>, kind: Kind, title: String, year: String = ""): MediaEntry? {
        val wanted = key(title)
        if (wanted.length < 2 || sourceIds.isEmpty()) return null
        // Search by the longest punctuation-free part so "Spider-Man: No Way Home"
        // also finds "Spider Man - No Way Home"; the cleaned-name check below decides.
        val term = queryTerm(title).ifBlank { title }
        val candidates = runCatching { db.mediaFromSources(sourceIds, kind, limit = 40, query = term) }.getOrDefault(emptyList())
            .filter { it.parentId.isBlank() }
        val wantedYear = year.take(4).toIntOrNull()
        return candidates.mapNotNull { entry ->
            val parsed = runCatching { TitleCleaner.parse(entry.name) }.getOrNull() ?: return@mapNotNull null
            // The cleaned name, or one of its parts ("Spider Man - No Way Home" → whole / parts).
            val names = (listOf(parsed.title) + parsed.alternatives).map(::norm)
            if (wanted !in names && norm(entry.name.replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")) != wanted) return@mapNotNull null
            val theirYear = parsed.year.toIntOrNull()
            if (wantedYear != null && theirYear != null && kotlin.math.abs(wantedYear - theirYear) > 1) return@mapNotNull null
            entry to (if (wantedYear != null && theirYear == wantedYear) 2 else 1)
        }.maxByOrNull { it.second }?.first ?: fuzzy(db, sourceIds, kind, title, wantedYear)
    }

    /**
     * Second try for spelling variants, common with Hindi/Indian titles:
     * "Zamaana Deewana" = "Zamana Diwana", "Chaahat" = "Chahat", "Kabhi Haan Kabhi Naa" = "…Na".
     * Compares a consonant skeleton; short titles also need the same year so "Darr"
     * isn't mistaken for "Door".
     */
    private fun fuzzy(db: TvDatabase, sourceIds: List<Long>, kind: Kind, title: String, wantedYear: Int?): MediaEntry? {
        val wantedSkeleton = skeleton(key(title))
        if (wantedSkeleton.replace(" ", "").length < 2) return null
        val initials = norm(title).split(' ').filter { it.length >= 3 }.take(3).map { it.first().toString() }
        if (initials.isEmpty()) return null
        val candidates = runCatching { db.mediaFromSources(sourceIds, kind, limit = 400, query = initials.joinToString(" ")) }.getOrDefault(emptyList())
            .filter { it.parentId.isBlank() }
        return candidates.firstOrNull { entry ->
            val parsed = runCatching { TitleCleaner.parse(entry.name) }.getOrNull() ?: return@firstOrNull false
            val names = (listOf(parsed.title) + parsed.alternatives).map { skeleton(norm(it)) }
            if (wantedSkeleton !in names) return@firstOrNull false
            val theirYear = parsed.year.toIntOrNull()
            when {
                wantedYear != null && theirYear != null -> kotlin.math.abs(wantedYear - theirYear) <= 1
                else -> wantedSkeleton.replace(" ", "").length >= 6
            }
        }
    }

    private fun skeleton(s: String): String = s.split(' ').filter { it.isNotBlank() }.joinToString(" ") { w ->
        val collapsed = w.replace(Regex("(.)\\1+"), "$1")
        collapsed.first() + collapsed.drop(1).replace(Regex("[aeiouyh]"), "")
    }

    /**
     * Normal search with spelling tolerance: "pathan" finds "Pathaan", "dilwale dulhaniya"
     * finds "Dilwale Dulhania". Used when the exact search finds little.
     */
    fun fuzzySearch(db: TvDatabase, sourceIds: List<Long>, kind: Kind, term: String, limit: Int = 60): List<MediaEntry> {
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
