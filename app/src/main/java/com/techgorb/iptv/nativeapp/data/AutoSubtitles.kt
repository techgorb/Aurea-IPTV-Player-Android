package com.techgorb.iptv.nativeapp.data

import android.content.Context
import java.io.File
import java.util.Collections

/**
 * Settings > Subtitles > "Download subtitles automatically": when a movie or episode
 * starts and it has no saved subtitle, search OpenSubtitles in the preferred
 * language (device language + English by default), download the most popular match
 * and enable it. Runs once per title per app session; never blocks playback.
 */
object AutoSubtitles {
    private val attempted = Collections.synchronizedSet(HashSet<String>())

    fun shouldTry(context: Context, sourceId: Long, itemUid: String, kind: Kind, requireKey: Boolean = true): Boolean {
        if (kind == Kind.LIVE || sourceId <= 0L || itemUid.isBlank()) return false
        if (itemUid.startsWith("catchup:") || itemUid.startsWith("recording:")) return false
        if (!FeaturePreferences.autoSubtitles(context) || (requireKey && !OpenSubtitlesClient.enabled(context))) return false
        if (runCatching { SubtitleMemory.get(context, sourceId, itemUid) }.getOrNull() != null) return false
        // You deleted this title's subtitle: never fetch one again by itself.
        if (context.getSharedPreferences(DECLINED, Context.MODE_PRIVATE).contains("$sourceId:$itemUid")) return false
        return attempted.add("$sourceId:$itemUid")
    }

    private const val DECLINED = "auto_subtitles_declined"

    /** The viewer deleted the downloaded subtitle: no automatic download for this title any more. */
    fun declined(context: Context, sourceId: Long, itemUid: String) {
        val prefs = context.getSharedPreferences(DECLINED, Context.MODE_PRIVATE)
        val edit = prefs.edit().putLong("$sourceId:$itemUid", System.currentTimeMillis())
        if (prefs.all.size > 2000) prefs.all.entries.sortedBy { it.value as? Long ?: 0L }.take(500).forEach { edit.remove(it.key) }
        edit.apply()
    }

    /** Blocking network call; run on Dispatchers.IO. Returns the saved file or null. */
    fun fetch(context: Context, sourceId: Long, itemUid: String, title: String, kind: Kind, languages: String,
              hint: SubtitleSearchHint.Hint? = null): File? = runCatching {
        // Same cleaner as TMDB: provider labels removed, year kept as a filter.
        val parsed = TitleCleaner.parse(title)
        val episode = Regex("(?i)S(\\d{1,2})\\s*E(\\d{1,3})").find(title)
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
        // Episodes: the series name with season/episode numbers (see SubtitleSearchHint).
        val query = hint?.query?.takeIf { it.isNotBlank() }
            ?: parsed.title.ifBlank { OpenSubtitlesClient.suggestedQuery(title).first }
        val year = if (hint != null) hint.year else parsed.year.toIntOrNull() ?: OpenSubtitlesClient.suggestedQuery(title).second
        val season = hint?.season ?: episode?.first
        val episodeNumber = hint?.episode ?: episode?.second
        val results = OpenSubtitlesClient.search(context, query, languages.ifBlank { OpenSubtitlesClient.defaultLanguages() },
            isEpisode = kind == Kind.SERIES, seasonNumber = season, episodeNumber = episodeNumber,
            year = if (kind == Kind.MOVIE) year else null)
        val best = results.maxByOrNull { it.downloads } ?: return@runCatching null
        val file = OpenSubtitlesClient.download(context, best.fileId, "${sourceId}_$itemUid")
        if (!file.isFile || file.length() <= 0L) return@runCatching null
        SubtitleMemory.save(context, sourceId, itemUid, file, 0L, best.language)
        file
    }.getOrNull()
}
