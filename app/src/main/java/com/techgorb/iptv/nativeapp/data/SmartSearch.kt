package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Smart search: understands searches like "shah rukh khan latest movies",
 * "hits of 2000 hollywood", "90s bollywood comedy", "best tom hanks movies",
 * "new horror series". It turns the words into a TMDB query (person, years,
 * industry/language, genre, order) and keeps only titles your sources have.
 * Plain title searches are left to the normal search.
 */
object SmartSearch {
    enum class Order { LATEST, POPULAR, HITS, BEST }

    data class Plan(
        val kind: Kind,
        val personId: Long = 0L,
        val personName: String = "",
        val personIsDirector: Boolean = false,
        val yearFrom: Int? = null,
        val yearTo: Int? = null,
        val language: String = "",
        val languageLabel: String = "",
        val genreIds: List<Int> = emptyList(),
        val genreLabel: String = "",
        val order: Order = Order.POPULAR,
        /** "movies like Drishyam": the title the results should resemble. */
        val likeOf: TmdbClient.ListItem? = null,
        /** "harry potter series in order": a TMDB collection, shown in release order. */
        val collectionId: Long = 0L,
        val collectionName: String = "",
        /** "marvel movies": a studio. */
        val companyId: Long = 0L,
        val companyName: String = "",
        /** "time travel movies": a TMDB keyword (topic). */
        val keywordId: Long = 0L,
        val keywordName: String = ""
    ) {
        /** Results keep TMDB's order (collections: part 1, 2, 3…). */
        val ordered: Boolean get() = collectionId > 0L
        /** e.g. "Shah Rukh Khan · newest first" or "Hindi comedy movies · 1990–1999". */
        fun describe(): String {
            if (likeOf != null) return "Like ${likeOf.title}" + (if (likeOf.year.isNotBlank()) " (${likeOf.year})" else "")
            if (collectionId > 0L) return "$collectionName · in release order"
            val what = listOf(languageLabel, genreLabel, if (kind == Kind.SERIES) "series" else "movies").filter { it.isNotBlank() }.joinToString(" ")
            val years = when {
                yearFrom != null && yearTo != null && yearFrom != yearTo -> "$yearFrom–$yearTo"
                yearFrom != null -> "$yearFrom"
                else -> ""
            }
            val order = when (order) { Order.LATEST -> "newest first"; Order.BEST -> "best rated"; Order.HITS -> "biggest hits"; Order.POPULAR -> "most popular" }
            val head = when {
                personName.isNotBlank() -> "$personName ${if (personIsDirector) "(director)" else ""} · $what".replace("  ", " ")
                companyName.isNotBlank() -> "$companyName $what"
                keywordName.isNotBlank() -> "${keywordName.replaceFirstChar { it.uppercase() }} $what"
                else -> what
            }
            return listOf(head.replaceFirstChar { it.uppercase() }, years, order).filter { it.isNotBlank() }.joinToString(" · ")
        }
    }

    private val industries = linkedMapOf(
        "hollywood" to ("en" to "English"), "bollywood" to ("hi" to "Hindi"), "tollywood" to ("te" to "Telugu"),
        "kollywood" to ("ta" to "Tamil"), "mollywood" to ("ml" to "Malayalam"), "sandalwood" to ("kn" to "Kannada"),
        "pollywood" to ("pa" to "Punjabi"), "english" to ("en" to "English"), "hindi" to ("hi" to "Hindi"),
        "telugu" to ("te" to "Telugu"), "tamil" to ("ta" to "Tamil"), "malayalam" to ("ml" to "Malayalam"),
        "kannada" to ("kn" to "Kannada"), "punjabi" to ("pa" to "Punjabi"), "marathi" to ("mr" to "Marathi"),
        "bengali" to ("bn" to "Bengali"), "gujarati" to ("gu" to "Gujarati"), "korean" to ("ko" to "Korean"),
        "kdrama" to ("ko" to "Korean"), "japanese" to ("ja" to "Japanese"), "chinese" to ("zh" to "Chinese"),
        "spanish" to ("es" to "Spanish"), "french" to ("fr" to "French"), "german" to ("de" to "German"),
        "italian" to ("it" to "Italian"), "turkish" to ("tr" to "Turkish"), "arabic" to ("ar" to "Arabic"),
        "urdu" to ("ur" to "Urdu"), "russian" to ("ru" to "Russian"), "portuguese" to ("pt" to "Portuguese"),
        "thai" to ("th" to "Thai")
    )
    // TMDB genre ids: movie id to TV id (TV has fewer, combined genres).
    private val genres = linkedMapOf(
        "action" to (28 to 10759), "adventure" to (12 to 10759), "animation" to (16 to 16), "animated" to (16 to 16),
        "anime" to (16 to 16), "cartoon" to (16 to 16), "comedy" to (35 to 35), "comedies" to (35 to 35),
        "crime" to (80 to 80), "documentary" to (99 to 99), "documentaries" to (99 to 99), "drama" to (18 to 18),
        "family" to (10751 to 10751), "kids" to (10751 to 10762), "fantasy" to (14 to 10765), "history" to (36 to 36),
        "historical" to (36 to 36), "horror" to (27 to 9648), "music" to (10402 to 10402), "musical" to (10402 to 10402),
        "mystery" to (9648 to 9648), "romance" to (10749 to 10749), "romantic" to (10749 to 10749),
        "scifi" to (878 to 10765), "thriller" to (53 to 80), "thrillers" to (53 to 80), "war" to (10752 to 10768),
        "western" to (37 to 37), "reality" to (10770 to 10764),
        "funny" to (35 to 35), "scary" to (27 to 9648), "thrilling" to (53 to 80), "suspense" to (53 to 80),
        "emotional" to (18 to 18), "feelgood" to (35 to 35)
    )
    private val latestWords = setOf("latest", "new", "newest", "recent", "upcoming")
    private val hitsWords = setOf("hits", "hit", "blockbuster", "blockbusters", "superhit", "superhits")
    private val popularWords = setOf("popular", "trending", "famous")
    private val bestWords = setOf("best", "top", "greatest", "classic", "classics", "highest", "rated", "acclaimed")
    private val seriesWords = setOf("series", "show", "shows", "tv", "season", "seasons", "drama", "dramas", "webseries")
    private val movieWords = setOf("movie", "movies", "film", "films", "cinema", "picture", "pictures")
    private val filler = setOf("of", "in", "from", "the", "by", "with", "starring", "all", "list", "some", "good", "and", "a", "an", "s", "era", "year", "years", "to", "watch", "me", "show", "for")

    /** Nicknames people type for actors and directors; TMDB's person search doesn't know them. */
    private val nicknames = mapOf(
        "srk" to "shah rukh khan", "shahrukh" to "shah rukh khan", "king khan" to "shah rukh khan",
        "salman" to "salman khan", "bhai" to "salman khan", "bhaijaan" to "salman khan", "sallu" to "salman khan",
        "aamir" to "aamir khan", "big b" to "amitabh bachchan", "amitabh" to "amitabh bachchan", "bachchan" to "amitabh bachchan",
        "akki" to "akshay kumar", "akshay" to "akshay kumar", "hrithik" to "hrithik roshan", "ranbir" to "ranbir kapoor",
        "ranveer" to "ranveer singh", "ajay" to "ajay devgn", "ajay devgan" to "ajay devgn", "tiger" to "tiger shroff",
        "kareena" to "kareena kapoor khan", "bebo" to "kareena kapoor khan", "deepika" to "deepika padukone",
        "priyanka" to "priyanka chopra jonas", "pc" to "priyanka chopra jonas", "alia" to "alia bhatt", "katrina" to "katrina kaif",
        "kartik" to "kartik aaryan", "vicky" to "vicky kaushal", "rajkummar" to "rajkummar rao", "nawaz" to "nawazuddin siddiqui",
        "rajini" to "rajinikanth", "thalaiva" to "rajinikanth", "thalapathy" to "vijay", "kamal" to "kamal haasan",
        "prabhas" to "prabhas", "ntr" to "n.t. rama rao jr.", "jr ntr" to "n.t. rama rao jr.", "ram charan" to "ram charan",
        "allu arjun" to "allu arjun", "bunny" to "allu arjun", "mahesh babu" to "mahesh babu", "dq" to "dulquer salmaan",
        "mammootty" to "mammootty", "mohanlal" to "mohanlal", "yash" to "yash", "rajamouli" to "s. s. rajamouli",
        "ss rajamouli" to "s. s. rajamouli", "nolan" to "christopher nolan", "spielberg" to "steven spielberg",
        "tarantino" to "quentin tarantino", "scorsese" to "martin scorsese", "the rock" to "dwayne johnson",
        "rdj" to "robert downey jr.", "leo" to "leonardo dicaprio", "dicaprio" to "leonardo dicaprio",
        "tom cruise" to "tom cruise", "jackie" to "jackie chan", "arnold" to "arnold schwarzenegger", "sly" to "sylvester stallone"
    )

    /** Quick check (no network): is this worth treating as a smart search? */
    fun looksSmart(text: String): Boolean {
        val words = tokens(text)
        if (likeTarget(text) != null) return true
        if (words.size < 2) return false
        if (words.any { it in sequenceWords } || words.any { it in studios }) return true
        val hints = words.count { it in industries || it in genres || it in latestWords || it in hitsWords || it in bestWords ||
            it in popularWords || it in movieWords || (it in seriesWords && it != "drama") || decade(it) != null || year(it) != null }
        return hints >= 1
    }

    /** Builds the TMDB plan (may look the person up on TMDB). Network: call from Dispatchers.IO. */
    fun plan(context: Context, text: String): Plan? {
        likeTarget(text)?.let { (target, series) -> return likePlan(context, target, series) }
        val words = tokens(text)
        if (words.size < 2) return null
        val used = HashSet<String>()
        var kind = Kind.MOVIE
        if (words.any { it in seriesWords && it != "drama" } && words.none { it in movieWords }) kind = Kind.SERIES
        words.filter { (it in seriesWords && it != "drama") || it in movieWords }.forEach { used += it }
        var yearFrom: Int? = null; var yearTo: Int? = null
        words.firstNotNullOfOrNull { w -> decade(w)?.also { used += w } }?.let { yearFrom = it; yearTo = it + 9 }
        if (yearFrom == null) words.firstNotNullOfOrNull { w -> year(w)?.also { used += w } }?.let { yearFrom = it; yearTo = it }
        val industry = words.firstNotNullOfOrNull { w -> industries[w]?.also { used += w } }
        val genreHits = words.filter { it in genres && it !in used }.also { used.addAll(it) }
        val genreIds = genreHits.mapNotNull { genres[it]?.let { p -> if (kind == Kind.SERIES) p.second else p.first } }.distinct()
        val order = when {
            words.any { it in latestWords && it !in used } -> Order.LATEST
            words.any { it in hitsWords } -> Order.HITS
            words.any { it in bestWords } -> Order.BEST
            else -> Order.POPULAR
        }
        words.filter { it in latestWords || it in hitsWords || it in bestWords || it in popularWords }.forEach { used += it }
        val wantsSequence = words.any { it in sequenceWords }
        words.filter { it in sequenceWords }.forEach { used += it }
        val rest = words.filter { it !in used && it !in filler && it.length >= 2 }
        val genreLabel = genreHits.firstOrNull()?.replaceFirstChar { it.uppercase() }.orEmpty().let { if (it == "Scifi") "Sci-fi" else it }
        val base = Plan(kind, 0L, "", false, yearFrom, yearTo, industry?.first.orEmpty(), industry?.second.orEmpty(), genreIds, genreLabel, order)
        if (rest.isNotEmpty()) {
            val phrase = rest.joinToString(" ")
            // 1) A franchise "in order" (Harry Potter, Fast & Furious, Golmaal…)
            if (wantsSequence) findCollection(context, phrase)?.let { (id, name) -> return base.copy(collectionId = id, collectionName = name) }
            // 2) A known studio (Marvel, Pixar, YRF…)
            studios[phrase]?.let { studio -> findCompany(context, studio)?.let { (id, name) -> return base.copy(companyId = id, companyName = name) } }
            // 3) An actor or director (nicknames such as "SRK" mean the full name)
            findPerson(context, nicknames[phrase] ?: phrase)?.let { (id, name, dir) -> return base.copy(personId = id, personName = name, personIsDirector = dir) }
            // 4) A franchise even without "in order" (e.g. "harry potter movies")
            findCollection(context, phrase)?.let { (id, name) -> return base.copy(collectionId = id, collectionName = name) }
            // 5) A topic (time travel, zombie, heist, based on a true story…)
            findKeyword(context, topics[phrase] ?: phrase)?.let { (id, name) -> return base.copy(keywordId = id, keywordName = name) }
            return null // unknown words: leave it to the normal title search
        }
        if (industry == null && genreIds.isEmpty() && yearFrom == null && order == Order.POPULAR) return null
        return base
    }

    // ---- "movies like X" ---------------------------------------------------------------

    /** ("drishyam", isSeries) for "drishyam like movies", "movies like drishyam", "similar to drishyam"… */
    fun likeTarget(text: String): Pair<String, Boolean>? {
        val t = text.lowercase().trim()
        val series = Regex("\\b(series|shows?|tv)\\b").containsMatchIn(t)
        val patterns = listOf(
            Regex("^(?:movies?|films?|series|shows?|something|anything)?\\s*(?:like|similar to|same as)\\s+(.+)$"),
            Regex("^(.+?)\\s+(?:like|type|style|kind)\\s*(?:movies?|films?|series|shows?)?$"),
            Regex("^(?:more like|if i liked|if i loved)\\s+(.+)$")
        )
        val target = patterns.firstNotNullOfOrNull { it.find(t)?.groupValues?.get(1) }
            ?.replace(Regex("\\b(movies?|films?|series|shows?|please)\\b"), " ")?.replace(Regex("\\s+"), " ")?.trim()
        return target?.takeIf { it.length >= 2 }?.let { it to series }
    }

    private fun likePlan(context: Context, target: String, series: Boolean): Plan? {
        val json = TmdbClient.json(context, "search/multi", mapOf("query" to target, "include_adult" to "false")) ?: return null
        val results = json.optJSONArray("results") ?: return null
        var best: TmdbClient.ListItem? = null
        for (i in 0 until minOf(results.length(), 8)) {
            val row = results.optJSONObject(i) ?: continue
            val type = row.optString("media_type")
            if (type != "movie" && type != "tv") continue
            if (series && type != "tv" && best != null) continue
            val title = row.optString("title").ifBlank { row.optString("name") }
            val year = row.optString("release_date").ifBlank { row.optString("first_air_date") }.take(4)
            best = TmdbClient.ListItem(row.optLong("id"), type, title, year, TmdbClient.posterUrl(row.optString("poster_path")))
            if (!series || type == "tv") break
        }
        val found = best ?: return null
        return Plan(if (found.mediaType == "tv") Kind.SERIES else Kind.MOVIE, likeOf = found)
    }

    // ---- franchises, studios, topics ---------------------------------------------------

    private val sequenceWords = setOf("order", "sequence", "sequential", "chronological", "franchise", "saga", "collection", "parts", "trilogy", "chronology")
    /** Common studio words → TMDB company search text. */
    private val studios = mapOf(
        "marvel" to "Marvel Studios", "mcu" to "Marvel Studios", "pixar" to "Pixar", "disney" to "Walt Disney Pictures",
        "dreamworks" to "DreamWorks Animation", "dc" to "DC Studios", "dceu" to "DC Films", "ghibli" to "Studio Ghibli",
        "studio ghibli" to "Studio Ghibli", "yrf" to "Yash Raj Films", "yash raj" to "Yash Raj Films",
        "dharma" to "Dharma Productions", "red chillies" to "Red Chillies Entertainment", "illumination" to "Illumination",
        "blumhouse" to "Blumhouse Productions", "a24" to "A24", "lucasfilm" to "Lucasfilm", "hbo" to "HBO",
        "netflix" to "Netflix", "t series" to "T-Series", "excel" to "Excel Entertainment", "hombale" to "Hombale Films"
    )
    /** Everyday topic words → TMDB keyword search text. */
    private val topics = mapOf(
        "true story" to "based on true story", "real story" to "based on true story", "real life" to "based on true story",
        "biopic" to "biography", "zombies" to "zombie", "heist" to "heist", "robbery" to "heist", "time travel" to "time travel",
        "space" to "space travel", "aliens" to "alien", "superhero" to "superhero", "superheroes" to "superhero",
        "christmas" to "christmas", "cricket" to "cricket", "football" to "football (soccer)", "spy" to "spy",
        "vampire" to "vampire", "vampires" to "vampire", "dinosaur" to "dinosaur", "dinosaurs" to "dinosaur",
        "serial killer" to "serial killer", "courtroom" to "courtroom", "survival" to "survival", "revenge" to "revenge"
    )

    private fun findCollection(context: Context, phrase: String): Pair<Long, String>? {
        val json = TmdbClient.json(context, "search/collection", mapOf("query" to phrase)) ?: return null
        val row = json.optJSONArray("results")?.optJSONObject(0) ?: return null
        val name = row.optString("name")
        val wanted = squash(phrase)
        // "Harry Potter Collection" for "harry potter": the words must really match.
        return if (squash(name).contains(wanted) || similarity(squash(name.replace(Regex("(?i)\\s*collection$"), "")), wanted) >= 0.75)
            row.optLong("id") to name.replace(Regex("(?i)\\s*collection$"), "") else null
    }

    private fun findCompany(context: Context, name: String): Pair<Long, String>? {
        val json = TmdbClient.json(context, "search/company", mapOf("query" to name)) ?: return null
        val row = json.optJSONArray("results")?.optJSONObject(0) ?: return null
        return row.optLong("id").takeIf { it > 0L }?.let { it to row.optString("name") }
    }

    private fun findKeyword(context: Context, phrase: String): Pair<Long, String>? {
        val json = TmdbClient.json(context, "search/keyword", mapOf("query" to phrase)) ?: return null
        val results = json.optJSONArray("results") ?: return null
        val wanted = squash(phrase)
        for (i in 0 until minOf(results.length(), 5)) {
            val row = results.optJSONObject(i) ?: continue
            if (squash(row.optString("name")) == wanted) return row.optLong("id") to row.optString("name")
        }
        return null // only exact topic names; anything looser is better as a title search
    }

    /**
     * Titles plus the row's label. When a year makes the list empty ("shahrukh khan movies
     * 2025" before any 2025 film is out), drop the year and show the latest instead of nothing.
     */
    fun resolve(context: Context, plan: Plan): Pair<String, List<TmdbClient.ListItem>> {
        val found = titles(context, plan)
        if (found.isNotEmpty() || plan.yearFrom == null) return plan.describe() to found
        val wider = plan.copy(yearFrom = null, yearTo = null, order = Order.LATEST)
        val latest = titles(context, wider)
        if (latest.isEmpty()) return plan.describe() to found
        val years = if (plan.yearTo != null && plan.yearTo != plan.yearFrom) "${plan.yearFrom}–${plan.yearTo}" else "${plan.yearFrom}"
        return "Nothing from $years yet · ${wider.describe()}" to latest
    }

    /** TMDB titles for the plan, best first (up to ~60). Network: call from Dispatchers.IO. */
    fun titles(context: Context, plan: Plan): List<TmdbClient.ListItem> {
        val type = if (plan.kind == Kind.SERIES) "tv" else "movie"
        plan.likeOf?.let { like ->
            val t = like.mediaType
            val recs = TmdbClient.list(context, "$t/${like.tmdbId}/recommendations", t, pages = 2)
            val similar = TmdbClient.list(context, "$t/${like.tmdbId}/similar", t, pages = 1)
            return (recs + similar).distinctBy { it.tmdbId }.filter { it.tmdbId != like.tmdbId }.take(60)
        }
        if (plan.collectionId > 0L) {
            val json = TmdbClient.json(context, "collection/${plan.collectionId}") ?: return emptyList()
            val parts = json.optJSONArray("parts") ?: return emptyList()
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            return (0 until parts.length()).mapNotNull { parts.optJSONObject(it) }
                .filter { val d = it.optString("release_date"); d.isNotBlank() && d <= today }
                .sortedBy { it.optString("release_date") }
                .map { row -> TmdbClient.ListItem(row.optLong("id"), "movie", row.optString("title"), row.optString("release_date").take(4),
                    TmdbClient.posterUrl(row.optString("poster_path"))) }
        }
        if (plan.personId > 0L) {
            val credits = TmdbClient.json(context, "person/${plan.personId}/${if (type == "tv") "tv_credits" else "movie_credits"}") ?: return emptyList()
            val rows = ArrayList<org.json.JSONObject>()
            val list = if (plan.personIsDirector) credits.optJSONArray("crew") else credits.optJSONArray("cast")
            if (list != null) for (i in 0 until list.length()) list.optJSONObject(i)?.let { row ->
                if (plan.personIsDirector) { if (row.optString("job") == "Director") rows += row }
                else if (isRealRole(row, plan)) rows += row
            }
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val filtered = rows.filter { row ->
                val date = row.optString("release_date").ifBlank { row.optString("first_air_date") }
                val y = date.take(4).toIntOrNull()
                date.isNotBlank() && date <= today &&
                    (plan.yearFrom == null || (y != null && y >= plan.yearFrom && y <= (plan.yearTo ?: plan.yearFrom))) &&
                    (plan.genreIds.isEmpty() || plan.genreIds.any { g -> row.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).any { a.optInt(it) == g } } == true }) &&
                    (plan.language.isBlank() || row.optString("original_language") == plan.language)
            }
            val sorted = when (plan.order) {
                Order.LATEST -> filtered.sortedByDescending { it.optString("release_date").ifBlank { it.optString("first_air_date") } }
                Order.BEST -> filtered.filter { it.optInt("vote_count") >= 50 }.sortedByDescending { it.optDouble("vote_average") }
                else -> filtered.sortedByDescending { it.optDouble("popularity") * (1 + it.optInt("vote_count") / 500.0) }
            }
            return sorted.mapNotNull { row ->
                val id = row.optLong("id").takeIf { it > 0L } ?: return@mapNotNull null
                val title = row.optString("title").ifBlank { row.optString("name") }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                TmdbClient.ListItem(id, type, title, row.optString("release_date").ifBlank { row.optString("first_air_date") }.take(4),
                    TmdbClient.posterUrl(row.optString("poster_path")))
            }.distinctBy { it.tmdbId }.take(60)
        }
        val dateField = if (type == "tv") "first_air_date" else "primary_release_date"
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val params = linkedMapOf("include_adult" to "false")
        plan.yearFrom?.let { params["$dateField.gte"] = "$it-01-01" }
        params["$dateField.lte"] = plan.yearTo?.let { "$it-12-31" }?.takeIf { it < today } ?: today
        if (plan.language.isNotBlank()) params["with_original_language"] = plan.language
        if (plan.genreIds.isNotEmpty()) params["with_genres"] = plan.genreIds.joinToString(",")
        if (plan.companyId > 0L) params["with_companies"] = plan.companyId.toString()
        if (plan.keywordId > 0L) params["with_keywords"] = plan.keywordId.toString()
        when (plan.order) {
            Order.LATEST -> { params["sort_by"] = "$dateField.desc"; params["vote_count.gte"] = "5" }
            Order.BEST -> { params["sort_by"] = "vote_average.desc"; params["vote_count.gte"] = if (plan.language.isBlank() || plan.language == "en") "300" else "50" }
            Order.HITS -> { params["sort_by"] = if (type == "movie") "revenue.desc" else "popularity.desc"; params["vote_count.gte"] = "20" }
            Order.POPULAR -> { params["sort_by"] = "popularity.desc"; params["vote_count.gte"] = "20" }
        }
        // Studio/topic lists: skip obscure entries so the known titles come first.
        if ((plan.companyId > 0L || plan.keywordId > 0L) && plan.order == Order.POPULAR) params["vote_count.gte"] = "50"
        if (plan.genreIds.isEmpty()) return TmdbClient.list(context, "discover/$type", type, params, pages = 3)
        return genreRanked(context, type, params, plan.genreIds)
    }

    /**
     * Genre lists, with films that are only loosely tagged moved back or left out.
     * TMDB tags many romantic dramas "Comedy" too (Dilwale Dulhania Le Jayenge, Kal Ho
     * Naa Ho), so a "comedy" list sorted by popularity is led by them. Titles tagged with
     * neither Drama nor Romance come first, then those with one of them; titles with both
     * are left out. Asking for "romantic comedy" or "comedy drama" keeps them, since
     * then those genres are wanted.
     */
    private fun genreRanked(context: Context, type: String, params: Map<String, String>, wanted: List<Int>): List<TmdbClient.ListItem> {
        val diluters = setOf(DRAMA, ROMANCE) - wanted.toSet()
        val tiers = List(3) { ArrayList<TmdbClient.ListItem>() }
        val seen = HashSet<Long>()
        for (page in 1..5) {
            val json = TmdbClient.json(context, "discover/$type", params + ("page" to page.toString())) ?: break
            val results = json.optJSONArray("results") ?: break
            for (i in 0 until results.length()) {
                val row = results.optJSONObject(i) ?: continue
                val id = row.optLong("id").takeIf { it > 0L && seen.add(it) } ?: continue
                val title = row.optString("title").ifBlank { row.optString("name") }.takeIf { it.isNotBlank() } ?: continue
                val ids = row.optJSONArray("genre_ids")?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
                val tier = ids.count { it in diluters }
                if (tier >= 2) continue
                tiers[tier] += TmdbClient.ListItem(id, type, title,
                    row.optString("release_date").ifBlank { row.optString("first_air_date") }.take(4),
                    TmdbClient.posterUrl(row.optString("poster_path")))
            }
            if (page >= json.optInt("total_pages", 1) || tiers[0].size + tiers[1].size >= 60) break
        }
        return (tiers[0] + tiers[1]).take(60)
    }

    private const val DRAMA = 18
    private const val ROMANCE = 10749
    private const val DOCUMENTARY = 99

    private fun isRealRole(row: org.json.JSONObject, plan: Plan): Boolean =
        TmdbCredits.isRealRole(row, plan.kind == Kind.SERIES, DOCUMENTARY in plan.genreIds)

    /** (id, name, isDirector) for a confidently matched actor or director. */
    private fun findPerson(context: Context, query: String): Triple<Long, String, Boolean>? {
        // Exact words first; for misspellings ("shhrukh khan") retry with each long word.
        val attempts = (listOf(query) + query.split(' ').filter { it.length >= 4 }.sortedByDescending { it.length }).distinct().take(3)
        for (attempt in attempts) personMatch(context, attempt, query)?.let { return it }
        return null
    }

    private fun personMatch(context: Context, search: String, query: String): Triple<Long, String, Boolean>? {
        val json = TmdbClient.json(context, "search/person", mapOf("query" to search, "include_adult" to "false")) ?: return null
        val results = json.optJSONArray("results") ?: return null
        val wanted = squash(query)
        for (i in 0 until minOf(results.length(), 5)) {
            val row = results.optJSONObject(i) ?: continue
            val name = row.optString("name")
            val aka = row.optJSONArray("also_known_as")
            val names = listOf(name) + (if (aka == null) emptyList() else (0 until aka.length()).map { aka.optString(it) })
            // Spacing/spelling tolerant: "shahrukh khan" = "Shah Rukh Khan".
            val close = names.any { n -> squash(n) == wanted || similarity(squash(n), wanted) >= 0.8 }
            if (close && row.optDouble("popularity") >= 1.0) {
                return Triple(row.optLong("id"), name, row.optString("known_for_department") == "Directing")
            }
        }
        return null
    }

    private fun tokens(text: String): List<String> = text.lowercase()
        .replace("sci-fi", "scifi").replace("sci fi", "scifi").replace("k-drama", "kdrama").replace("web series", "webseries")
        .replace(Regex("[^\\p{L}\\p{Nd}']+"), " ").replace("'", "").trim().split(' ').filter { it.isNotBlank() }

    private fun decade(w: String): Int? = Regex("^(?:(19|20)(\\d)0s|(\\d)0s)$").find(w)?.let { m ->
        if (m.groupValues[1].isNotEmpty()) (m.groupValues[1] + m.groupValues[2] + "0").toInt()
        else m.groupValues[3].toInt().let { d -> if (d <= 2) 2000 + d * 10 else 1900 + d * 10 }
    }
    private fun year(w: String): Int? = w.toIntOrNull()?.takeIf { it in 1930..2035 }

    private fun squash(s: String) = s.lowercase().replace(Regex("[^\\p{L}]"), "")

    /** Simple letter-pair similarity (0..1), tolerant of small spelling differences. */
    private fun similarity(a: String, b: String): Double {
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0
        val pa = a.windowed(2).groupingBy { it }.eachCount()
        val pb = b.windowed(2).groupingBy { it }.eachCount()
        val common = pa.entries.sumOf { (k, v) -> minOf(v, pb[k] ?: 0) }
        return 2.0 * common / (a.length - 1 + b.length - 1)
    }
}
