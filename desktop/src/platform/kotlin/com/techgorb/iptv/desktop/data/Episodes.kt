package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.ui.SeasonEpisodeOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** An episode and its place in the show; [season] or [number] is 0 when the provider doesn't say. */
data class Episode(val entry: MediaEntry, val season: Int, val number: Int)

/**
 * A show's episodes in order. [complete] means the provider gave the whole list; only then may the
 * next episode be one that isn't simply the following number, as on Android.
 */
data class EpisodeList(val episodes: List<Episode>, val complete: Boolean) {
    val seasons: List<Int> = episodes.map { it.season }.distinct()

    fun next(uid: String): Episode? {
        val index = episodes.indexOfFirst { it.entry.uid == uid }
        val here = episodes.getOrNull(index)?.takeIf { it.number > 0 } ?: return null
        val next = episodes.drop(index + 1).firstOrNull { it.season > here.season || it.number > here.number } ?: return null
        return next.takeIf { complete || it.season == here.season && it.number == here.number + 1 }
    }

    fun previous(uid: String): Episode? {
        val index = episodes.indexOfFirst { it.entry.uid == uid }
        val here = episodes.getOrNull(index)?.takeIf { it.number > 0 } ?: return null
        return episodes.take(index).lastOrNull { it.season < here.season || it.number < here.number }
    }
}

/** Saved episodes at once, the provider's list right behind them. */
class Episodes(private val library: Library, private val links: PlayLinks) {
    suspend fun saved(source: Source, show: MediaEntry): EpisodeList = withContext(Dispatchers.IO) {
        if (links.provider(source) == null) order(library.episodes(source.id, show.name, show.categoryId), complete = false)
        else order(library.episodes(source.id, show.id), complete = false)
    }

    /** Asks the provider. Null when there is nothing to ask, or it gave no list: what is saved stays. */
    suspend fun refresh(source: Source, show: MediaEntry): EpisodeList? = withContext(Dispatchers.IO) {
        val provider = links.provider(source) ?: return@withContext null
        val fetched = XtreamProvider(provider).episodes(show).distinctBy { it.uid }
        if (fetched.isEmpty()) return@withContext null
        library.putEpisodes(source.id, show.id, fetched)
        order(fetched, complete = true)
    }

    /** The list for the player: the provider's if it answers, otherwise the saved one. */
    suspend fun around(source: Source, episode: MediaEntry): EpisodeList = withContext(Dispatchers.IO) {
        val show = episode.copy(id = episode.parentId, uid = episode.parentId, name = episode.parentId, parentId = "")
        try { refresh(source, show) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null } ?: saved(source, show)
    }

    companion object {
        fun order(entries: List<MediaEntry>, complete: Boolean): EpisodeList {
            val episodes = entries.map { e ->
                Episode(e, SeasonEpisodeOrder.episodeSeasonNumber(e.name, e.subtitle, e.stalkerMeta, e.categoryId).known(),
                    SeasonEpisodeOrder.episodeNumberFromMetadata(e.name, e.subtitle, e.stalkerMeta).known())
            }
            // Stable: episodes without a number keep the provider's order, after the numbered ones.
            return EpisodeList(episodes.sortedWith(compareBy({ it.season.orLast() }, { it.number.orLast() })), complete && episodes.all { it.number > 0 })
        }
        private fun Int.known() = if (this == Int.MAX_VALUE) 0 else this
        private fun Int.orLast() = if (this == 0) Int.MAX_VALUE else this
    }
}
