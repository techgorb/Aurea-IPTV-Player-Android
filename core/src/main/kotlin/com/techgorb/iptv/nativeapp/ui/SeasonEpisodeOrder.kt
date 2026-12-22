package com.techgorb.iptv.nativeapp.ui

/** Stable numeric ordering for IPTV metadata from multiple providers.
 * Display titles are frequently identical for all episodes, therefore sort by
 * provider episode_number before relying on names or IDs. Pure Kotlin helper.
 */
object SeasonEpisodeOrder {
    private val seasonLabel = Regex("""(?i)\b(?:season|s)\s*[-:#.]?\s*(\d{1,3})\b""")
    private val seasonEpisodeLabel = Regex("""(?i)\bs\s*(\d{1,3})\s*e\s*\d{1,6}\b""")
    private val episodeLabel = Regex("""(?i)\b(?:s\s*\d{1,3}\s*e|episode|ep|e)\s*[-:#.]?\s*(\d{1,6})\b""")
    private val jsonNumber = Regex("""[\"]episode_number[\"]\s*:\s*[\"]?(\d{1,6})""")
    private val jsonSeasonNumber = Regex("""[\"](?:season_number|season)[\"]\s*:\s*[\"]?(\d{1,3})""")
    fun seasonNumber(title:String,id:String,number:Int):Int {
        // Prefer the explicit ordinal parsed from the provider row. The season
        // identifier can be a database key (e.g. 58721), not a season number.
        episodeSeasonNumber(title, "", "", "").takeIf { it != Int.MAX_VALUE }?.let { return it }
        number.takeIf { it in 1..999 }?.let { return it }
        // Classic Stalker season identifiers deliberately encode their ordinal.
        Regex("^__classic:(\\d{1,3})$").matchEntire(id)?.groupValues?.getOrNull(1)
            ?.toIntOrNull()?.takeIf { it in 1..999 }?.let { return it }
        return Int.MAX_VALUE
    }
    /** Reads S01E02, Season 1, or explicit season_number metadata without treating arbitrary provider IDs as season numbers. */
    fun episodeSeasonNumber(name:String,subtitle:String,meta:String,categoryId:String=""):Int {
        jsonSeasonNumber.find(meta)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf {it in 1..999}?.let{return it}
        for (label in listOf(subtitle, name, categoryId)) {
            seasonEpisodeLabel.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf {it in 1..999}?.let{return it}
            seasonLabel.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf {it in 1..999}?.let{return it}
        }
        return Int.MAX_VALUE
    }
    /** True only when the candidate is strictly later, including season rollover. */
    fun isAfter(currentSeason:Int,currentEpisode:Int,candidateSeason:Int,candidateEpisode:Int):Boolean =
        candidateSeason > currentSeason || (candidateSeason == currentSeason && candidateEpisode > currentEpisode)

    /** Stable season-first ordering; episode numbers intentionally reset each season. */
    fun compare(seasonA:Int,episodeA:Int,seasonB:Int,episodeB:Int):Int =
        compareValuesBy(seasonA to episodeA, seasonB to episodeB, { it.first }, { it.second })

    /** Choose the earliest candidate strictly after the current position. */
    fun <T> nextAfter(
        currentSeason: Int,
        currentEpisode: Int,
        candidates: List<Triple<T, Int, Int>>
    ): T? = candidates.asSequence()
        .filter { (_, season, episode) -> isAfter(currentSeason, currentEpisode, season, episode) }
        .minWithOrNull(compareBy<Triple<T, Int, Int>>({ it.second }, { it.third }))
        ?.first

    /** Conservative cached-only fallback: never skip a missing episode in a partial index. */
    fun <T> nextConsecutiveAfter(
        currentSeason: Int,
        currentEpisode: Int,
        candidates: List<Triple<T, Int, Int>>
    ): T? = candidates.asSequence()
        .filter { (_, season, episode) -> season == currentSeason && episode == currentEpisode + 1 }
        .minWithOrNull(compareBy<Triple<T, Int, Int>>({ it.second }, { it.third }))
        ?.first

    /** Choose the first episode from a fully-loaded later season. */
    fun <T> firstInSeason(targetSeason: Int, candidates: List<Triple<T, Int, Int>>): T? =
        candidates.asSequence()
            .filter { (_, season, episode) -> season == targetSeason && episode > 0 }
            .minWithOrNull(compareBy<Triple<T, Int, Int>>({ it.third }))
            ?.first

    /** Strict order for automatic transitions: provider metadata/title only, never a numeric stream ID. */
    fun episodeNumberFromMetadata(name:String,subtitle:String,meta:String):Int {
        jsonNumber.find(meta)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        for (label in listOf(subtitle, name)) {
            episodeLabel.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        }
        return Int.MAX_VALUE
    }

    /** Display sorting helper retains the historic numeric-ID fallback for legacy lists. */
    fun episodeNumber(name:String,subtitle:String,meta:String,id:String):Int {
        episodeNumberFromMetadata(name, subtitle, meta).takeIf { it != Int.MAX_VALUE }?.let { return it }
        val last=id.substringAfterLast(':')
        last.toIntOrNull()?.takeIf {it in 1..1_000_000}?.let{return it}
        return Int.MAX_VALUE
    }
}
