package com.techgorb.iptv.nativeapp.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import com.techgorb.iptv.nativeapp.data.AppLog
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.TmdbClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * TV app: puts the unfinished movies and episodes into the TV home screen's
 * "Continue watching" / "Play next" row (Android TV's Watch Next list), so they can be
 * resumed without opening Aurea first. Selecting one opens ContinueFromHomeActivity.
 *
 * It mirrors the app's own Continue watching row: the newest 10 unfinished titles of the
 * active profile and switched-on sources. Runs a few seconds after history changes,
 * off the main thread, and writes only rows that actually changed. A title the user
 * removed from the home screen comes back only after it is watched again.
 */
object WatchNextSync {
    private const val MAX_ITEMS = 10
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null
    @Volatile private var failureLogged = false

    // Column names and values of android.media.tv.TvContract (stable since Android 8).
    private const val ID = "_id"
    private const val TYPE = "type"
    private const val WATCH_NEXT_TYPE = "watch_next_type"
    private const val TITLE = "title"
    private const val EPISODE_TITLE = "episode_title"
    private const val DESCRIPTION = "short_description"
    private const val POSTER = "poster_art_uri"
    private const val POSTER_RATIO = "poster_art_aspect_ratio"
    private const val INTENT_URI = "intent_uri"
    private const val PROVIDER_ID = "internal_provider_id"
    private const val POSITION = "last_playback_position_millis"
    private const val DURATION = "duration_millis"
    private const val ENGAGED = "last_engagement_time_utc_millis"
    private const val BROWSABLE = "browsable"
    private const val TYPE_MOVIE = 0
    private const val TYPE_TV_EPISODE = 3
    private const val WATCH_NEXT_CONTINUE = 0
    private const val RATIO_2_3 = 4

    @Volatile private var unsupported = false

    fun request(context: Context) {
        val app = context.applicationContext
        // This TV has no Watch Next provider: stop asking (it failed after every played title).
        if (unsupported) return
        synchronized(this) {
            pending?.cancel()
            pending = scope.launch {
                delay(4_000)
                runCatching { sync(app) }.onFailure { error ->
                    if (error is IllegalArgumentException && error.message.orEmpty().contains("Unknown URL")) unsupported = true
                    // Logged once per app version, not on every start.
                    val prefs = app.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE)
                    val version = com.techgorb.iptv.nativeapp.BuildConfig.VERSION_CODE
                    if (!failureLogged && prefs.getInt("watch_next_logged_version", 0) != version) {
                        failureLogged = true
                        prefs.edit().putInt("watch_next_logged_version", version).apply()
                        AppLog.record(app, "HOME_SCREEN", "WATCH_NEXT_UNAVAILABLE", error.javaClass.simpleName + ": " + error.message.orEmpty().take(120))
                    }
                }
            }
        }
    }

    private data class Wanted(val key: String, val values: ContentValues, val position: Long, val engaged: Long)
    private data class Existing(val id: Long, val browsable: Boolean, val position: Long, val engaged: Long, val title: String, val episode: String)

    private fun sync(app: Context) {
        val wanted = wanted(app)
        val resolver = app.contentResolver
        val uri = TvContract.WatchNextPrograms.CONTENT_URI
        val existing = HashMap<String, Existing>()
        resolver.query(uri, arrayOf(ID, PROVIDER_ID, BROWSABLE, POSITION, ENGAGED, TITLE, EPISODE_TITLE), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val key = c.getString(1) ?: continue
                existing[key] = Existing(c.getLong(0), c.getInt(2) != 0, c.getLong(3), c.getLong(4), c.getString(5).orEmpty(), c.getString(6).orEmpty())
            }
        }
        val keep = wanted.map { it.key }.toSet()
        // Gone from Continue watching (finished, removed, source switched off): remove here too.
        existing.filterKeys { it !in keep }.values.forEach { row ->
            runCatching { resolver.delete(TvContract.buildWatchNextProgramUri(row.id), null, null) }
        }
        for (item in wanted) {
            val row = existing[item.key]
            when {
                row == null -> resolver.insert(uri, item.values)
                !row.browsable -> {
                    // The user removed it from the home screen: only bring it back once watched again.
                    if (item.engaged > row.engaged + 60_000L) {
                        resolver.delete(TvContract.buildWatchNextProgramUri(row.id), null, null)
                        resolver.insert(uri, item.values)
                    }
                }
                kotlin.math.abs(row.position - item.position) > 20_000L || row.engaged != item.engaged ||
                    row.title != item.values.getAsString(TITLE) || row.episode != item.values.getAsString(EPISODE_TITLE).orEmpty() ->
                    resolver.update(TvContract.buildWatchNextProgramUri(row.id), item.values, null, null)
            }
        }
    }

    private fun wanted(app: Context): List<Wanted> {
        val history = WatchHistory.list(app)
        if (history.isEmpty()) return emptyList()
        return CatalogDatabase(app).use { db ->
            val enabled = SourceSelection.enabled(app, db.sources()).map { it.id }.toSet()
            val visible = HiddenContentStore.visibleFilter(app)
            WatchHistory.toContinue(history.filter { it.sourceId in enabled && it.kind != Kind.LIVE.name })
                .filter { it.duration <= 0L || it.position < it.duration * 95 / 100 }
                .asSequence()
                .mapNotNull { h ->
                    val kind = runCatching { Kind.valueOf(h.kind) }.getOrNull() ?: return@mapNotNull null
                    val item = runCatching { db.mediaById(h.sourceId, kind, h.id) }.getOrNull() ?: return@mapNotNull null
                    val series = if (kind == Kind.SERIES && h.parentId.isNotBlank())
                        runCatching { db.mediaById(h.sourceId, Kind.SERIES, h.parentId) }.getOrNull() else null
                    val title = series ?: item
                    if (!visible(title)) return@mapNotNull null
                    val poster = listOf(title.artwork, item.artwork, runCatching { TmdbClient.cachedArtwork(app, title) }.getOrDefault(""))
                        .firstOrNull { it.startsWith("https://", true) || it.startsWith("http://", true) }
                    val open = Intent(app, ContinueFromHomeActivity::class.java)
                        .putExtra("sourceId", h.sourceId).putExtra("itemId", h.id).putExtra("kind", kind.name)
                    val values = ContentValues().apply {
                        put(TYPE, if (series != null) TYPE_TV_EPISODE else TYPE_MOVIE)
                        put(WATCH_NEXT_TYPE, WATCH_NEXT_CONTINUE)
                        put(TITLE, title.name.take(120))
                        if (series != null) put(EPISODE_TITLE, item.name.take(120)) else putNull(EPISODE_TITLE)
                        item.subtitle.takeIf { it.isNotBlank() }?.let { put(DESCRIPTION, it.take(200)) }
                        if (poster != null) { put(POSTER, poster); put(POSTER_RATIO, RATIO_2_3) }
                        put(INTENT_URI, open.toUri(Intent.URI_INTENT_SCHEME))
                        put(PROVIDER_ID, WatchHistory.titleKey(h))
                        put(POSITION, h.position.coerceAtLeast(0L))
                        if (h.duration > 0L) put(DURATION, h.duration.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        put(ENGAGED, h.watchedAt)
                    }
                    Wanted(WatchHistory.titleKey(h), values, h.position, h.watchedAt)
                }
                .take(MAX_ITEMS).toList()
        }
    }
}
