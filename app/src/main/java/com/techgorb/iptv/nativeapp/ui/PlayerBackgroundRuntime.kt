package com.techgorb.iptv.nativeapp.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source

/** The single process-wide playback session shared by the player screen, mini-player and service. */
@OptIn(UnstableApi::class)
object PlayerBackgroundRuntime {
    data class Snapshot(
        val player: ExoPlayer,
        val source: Source,
        val item: MediaEntry,
        val kind: Kind,
        val title: String,
        val resolvedUrl: String,
        val mimeType: String,
        val cacheKey: String,
        val offline: Boolean,
        val offlineCacheId: String
    )

    @Volatile private var current: Snapshot? = null
    @Volatile private var dismissedMiniSession: String? = null
    @Volatile private var playerUiVisible: Boolean = false

    private fun sessionKey(snapshot: Snapshot): String = "${snapshot.source.id}:${snapshot.kind.name}:${snapshot.item.uid}"

    @Synchronized
    fun keep(
        player: ExoPlayer,
        source: Source,
        item: MediaEntry,
        resolvedUrl: String = "",
        mimeType: String = "",
        cacheKey: String = "",
        offline: Boolean = false,
        offlineCacheId: String = ""
    ) {
        val previous = current
        val old = previous?.player
        val newKey = "${source.id}:${item.kind.name}:${item.uid}"
        if (previous == null || sessionKey(previous) != newKey) dismissedMiniSession = null
        if (old !== player) {
            PlaybackRecoveryManager.detach(old)
            old?.runCatching { release() }
        }
        current = Snapshot(player, source, item, item.kind, item.name, resolvedUrl, mimeType, cacheKey, offline, offlineCacheId)
    }

    @Synchronized fun snapshot(): Snapshot? = current
    fun setPlayerUiVisible(visible: Boolean) { playerUiVisible = visible }
    fun isPlayerUiVisible(): Boolean = playerUiVisible
    @Synchronized fun isMiniPlayerDismissed(): Boolean = current?.let { dismissedMiniSession == sessionKey(it) } ?: false
    @Synchronized fun dismissMiniPlayer() { current?.let { dismissedMiniSession = sessionKey(it) } }
    @Synchronized fun player(): ExoPlayer? = current?.player

    /** True only while something is really playing (a paused mini-player session doesn't count). Any thread. */
    fun isActivelyPlaying(): Boolean {
        val p = player() ?: return false
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) return runCatching { p.isPlaying }.getOrDefault(false)
        val latch = java.util.concurrent.CountDownLatch(1)
        var playing = false
        android.os.Handler(main).post { playing = runCatching { p.isPlaying }.getOrDefault(false); latch.countDown() }
        latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
        return playing
    }
    fun kind(): Kind? = current?.kind
    fun title(): String = current?.title ?: "AUREA playback"

    /** Update the active identity when a system media controller changes the Live channel. */
    @Synchronized
    fun updateItem(player: ExoPlayer, source: Source, item: MediaEntry, resolvedUrl: String) {
        val active = current ?: return
        if (active.player !== player) return
        current = active.copy(
            source = source,
            item = item,
            kind = item.kind,
            title = item.name,
            resolvedUrl = resolvedUrl,
            mimeType = item.extension,
            cacheKey = "",
            offline = false,
            offlineCacheId = ""
        )
        dismissedMiniSession = null
    }

    /** Keep the latest refreshed provider/CDN URL when an Activity is recreated. */
    @Synchronized
    fun updateResolvedUrl(player: ExoPlayer, url: String) {
        val active = current ?: return
        if (active.player === player && url.isNotBlank()) current = active.copy(resolvedUrl = url)
    }

    /** Notification and mini-player Play actions also recover an errored/idle player. */
    @Synchronized
    fun play() {
        val active = current?.player ?: return
        if (active.playbackState == androidx.media3.common.Player.STATE_IDLE) active.prepare()
        active.play()
    }

    @Synchronized
    fun matches(sourceId: Long, kind: Kind, itemUid: String): Boolean {
        val active = current ?: return false
        return active.source.id == sourceId && active.kind == kind && active.item.uid == itemUid &&
            active.player.playbackState != androidx.media3.common.Player.STATE_ENDED
    }

    @Synchronized fun clearIf(player: ExoPlayer?) {
        if (player != null && current?.player === player) {
            current = null
            dismissedMiniSession = null
            playerUiVisible = false
        }
    }

    /** Release only the exact player owned by the caller/service instance. */
    @Synchronized
    fun releaseIf(player: androidx.media3.common.Player?): Boolean {
        val active = current ?: return false
        if (player == null || active.player !== player) return false
        current = null
        dismissedMiniSession = null
        playerUiVisible = false
        PlaybackRecoveryManager.detach(active.player)
        runCatching { active.player.release() }
        return true
    }

    /** A content-type preference may stop only a session of that same type. */
    @Synchronized
    fun releaseIfKind(kind: Kind): Boolean {
        val active = current ?: return false
        if (active.kind != kind) return false
        return releaseIf(active.player)
    }

    /** Release only when this exact source/category has become ineligible. */
    @Synchronized
    fun releaseIfCategory(sourceId: Long, kind: Kind, categoryId: String?): Boolean {
        val active = current ?: return false
        if (active.source.id != sourceId || active.kind != kind) return false
        if (!categoryId.isNullOrBlank() && active.item.categoryId != categoryId) return false
        return releaseIf(active.player)
    }

}
