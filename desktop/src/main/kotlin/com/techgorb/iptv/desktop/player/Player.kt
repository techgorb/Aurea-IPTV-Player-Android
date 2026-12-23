package com.techgorb.iptv.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.techgorb.iptv.desktop.data.Downloads
import com.techgorb.iptv.desktop.data.Episode
import com.techgorb.iptv.desktop.data.EpisodeList
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.PlainWords
import com.techgorb.iptv.desktop.data.TrackChoice
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.nativeapp.data.KeyValueStore
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** PREVIEW is the picture next to the channel list. */
enum class PlayerView { CLOSED, PREVIEW, FULL, MINI }

enum class PictureFit(val label: String, val ratio: Float? = null) {
    FIT("Best fit"), FILL("Fill screen"), STRETCH("Stretch"), WIDE("16:9", 16f / 9), CLASSIC("4:3", 4f / 3), CINEMA("21:9", 21f / 9)
}

/**
 * Decides what plays and what happens when something goes wrong. The screens show its values and call its
 * functions; [engine] does the playing. Used from the UI thread; reading and asking the provider happen elsewhere.
 */
class Player(
    val engine: PlaybackEngine, private val library: Library, private val links: PlayLinks, private val episodes: Episodes,
    val memory: WatchMemory, private val settings: KeyValueStore, private val log: AppLog, private val scope: CoroutineScope,
    private val downloads: Downloads? = null, private val keepAwake: () -> Unit = {},
) {
    var view by mutableStateOf(PlayerView.CLOSED); private set
    var fullScreen by mutableStateOf(false)
    var item by mutableStateOf<MediaEntry?>(null); private set
    /** "Connecting…" and the like, or null while it plays. */
    var status by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    /** A short message that goes away by itself. */
    var notice by mutableStateOf<String?>(null); private set
    /** Where it went on from, to offer "Start again". */
    var resumedAt by mutableStateOf(0L); private set
    var ended by mutableStateOf(false); private set
    var channels by mutableStateOf<List<MediaEntry>>(emptyList()); private set
    var episodeList by mutableStateOf<EpisodeList?>(null); private set
    /** Seconds until the next episode starts, or null. */
    var countdown by mutableStateOf<Int?>(null); private set
    /** Goes up when history changes, so lists show the new progress. */
    var historyVersion by mutableStateOf(0); private set

    var volume by mutableStateOf(settings.getLong("player.volume", 100).toInt().coerceIn(0, 100)); private set
    var muted by mutableStateOf(false); private set
    var boost by mutableStateOf(settings.getLong("player.boost").toInt().coerceIn(0, 100)); private set
    var rate by mutableStateOf(1f); private set
    var fit by mutableStateOf(runCatching { PictureFit.valueOf(settings.getString("player.fit", "FIT")) }.getOrDefault(PictureFit.FIT)); private set
    var audioDelay by mutableStateOf(0L); private set
    var subtitleDelay by mutableStateOf(0L); private set
    /** null = as the film says. */
    var hdr by mutableStateOf<Boolean?>(null)
    var effects by mutableStateOf(readEffects()); private set
    var look by mutableStateOf(Look()); private set
    /** Quarter turns to the right, and mirrored; both only for this title. */
    var turns by mutableStateOf(0)
    var mirrored by mutableStateOf(false)
    var repeat by mutableStateOf(false); private set
    /** Playing between two moments again and again. */
    var loopFrom by mutableStateOf<Long?>(null); private set
    var loopTo by mutableStateOf<Long?>(null); private set
    /** When it pauses by itself, or null. */
    var sleepAt by mutableStateOf<Long?>(null); private set
    var autoNext by mutableStateOf(settings.getBoolean("player.auto_next", true)); private set
    var hardware by mutableStateOf(settings.getBoolean("player.hardware")); private set

    /** The channel before this one, for going back and forth. */
    var lastChannel by mutableStateOf<MediaEntry?>(null); private set
    /** The channel number being typed. */
    var typedNumber by mutableStateOf(""); private set
    private var typing: Job? = null
    /** Full screen came from the preview, and goes back to it. */
    private var previewed = false

    val live get() = item?.kind == Kind.LIVE
    /** It plays from this PC, without the provider. */
    var offline by mutableStateOf(false); private set
    val next: Episode? get() = item?.let { episodeList?.next(it.uid) }
    val previous: Episode? get() = item?.let { episodeList?.previous(it.uid) }
    val showHdr get() = hdr ?: engine.isHdr

    private var source: Source? = null
    private var opening: Job? = null
    private var listing: Job? = null
    private var counting: Job? = null
    private var noticeJob: Job? = null
    private var session = 0
    private var found: List<PlayLinks.Link> = emptyList()
    private var linkIndex = 0
    private var refreshed = false
    private var drops = 0
    private var everStarted = false
    private var tracksRestored = false
    private var startedAt = 0L
    private var pausedAt = 0L
    private var lastMove = 0L
    private var lastPosition = -1L
    private var lastSaved = 0L

    init {
        runCatching { settings.getString("player.look").split(';').map { it.toFloat().coerceIn(0f, 3f) }.let { (a, b, c, d) -> look = Look(a, b, c, d) } }
        applyVolume(); engine.setEffects(effects)
        scope.launch { engine.playback.collect(::changed) }
        scope.launch { while (true) { delay(1000); everySecond() } }
    }

    // ---- Choosing what to play ----

    /** Plays a channel, a film or an episode. [channels] is the list that next and previous go through. */
    fun play(title: MediaEntry, channels: List<MediaEntry> = emptyList(), fromStart: Boolean = false) {
        remember()
        item?.takeIf { live && title.kind == Kind.LIVE && !same(it, title) }?.let { lastChannel = it }
        if (title.kind != Kind.LIVE) { previewed = false; if (view == PlayerView.PREVIEW) view = PlayerView.FULL }
        val sameShow = item?.let { it.parentId.isNotBlank() && it.parentId == title.parentId && it.sourceId == title.sourceId } == true
        stopWaiting()
        if (!sameShow) { rate = 1f; episodeList = null; audioDelay = 0; subtitleDelay = 0; engine.setDelays(0, 0) }
        item = title; error = null; ended = false; hdr = null; turns = 0; mirrored = false; loopFrom = null; loopTo = null
        if (title.kind == Kind.LIVE) { if (channels.isNotEmpty()) this.channels = channels } else this.channels = emptyList()
        if (view == PlayerView.CLOSED) view = PlayerView.FULL
        found = emptyList(); linkIndex = 0; refreshed = false; drops = 0; everStarted = false; tracksRestored = false; startedAt = 0; lastSaved = 0
        val from = if (fromStart || title.kind == Kind.LIVE) 0 else memory.resume(title)
        resumedAt = from
        status = "Connecting…"
        log.record("PLAYBACK", "PLAYER_STARTED", "kind=${title.kind} title=\"${title.name.take(60)}\" from=${from / 1000}s hardware=$hardware")
        opening = scope.launch { findAndOpen(title, from, refresh = false) }
        if (title.kind == Kind.SERIES && title.parentId.isNotBlank() && !sameShow) listing = scope.launch {
            try {
                val saved = library.sources().firstOrNull { it.id == title.sourceId } ?: return@launch
                episodeList = episodes.around(saved, title)
            } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { log.recordError("PLAYBACK", "EPISODES_FAILED", error) }
        }
    }

    /** A channel next to the list. Choosing the one that already plays there makes it big. */
    fun preview(channel: MediaEntry, channels: List<MediaEntry>) {
        val again = view == PlayerView.PREVIEW && item?.let { same(it, channel) } == true && error == null
        previewed = true
        if (again) return showFull()
        view = PlayerView.PREVIEW
        play(channel, channels)
    }
    /** The channel list was left. */
    fun previewGone() { previewed = false; if (view == PlayerView.PREVIEW) close() }

    /** Back: from full screen to the preview, if that is where it came from. */
    fun leave() { if (previewed && live && view == PlayerView.FULL) { fullScreen = false; view = PlayerView.PREVIEW } else close() }

    fun backToLastChannel() { lastChannel?.let { play(it, channels) } }

    /** Number keys: the channel comes a moment after the last digit, as on a TV. */
    fun digit(number: Int, list: List<MediaEntry> = channels, choose: (MediaEntry) -> Unit = { play(it, list) }) {
        if (list.isEmpty() || typedNumber.isEmpty() && number == 0) return
        typedNumber = (typedNumber + number).takeLast(5)
        typing?.cancel()
        typing = scope.launch {
            delay(1500)
            val at = typedNumber.toInt(); typedNumber = ""
            list.getOrNull(at - 1)?.let(choose) ?: say("There is no channel $at")
        }
    }

    private fun same(a: MediaEntry, b: MediaEntry) = a.uid == b.uid && a.sourceId == b.sourceId

    private suspend fun findAndOpen(title: MediaEntry, from: Long, refresh: Boolean) {
        try {
            val started = System.currentTimeMillis()
            // A downloaded title needs no internet. If its file doesn't play, the provider is asked after all.
            val kept = if (refresh) null else withContext(Dispatchers.IO) { downloads?.saved(title) }
            offline = kept != null
            // Most accounts allow one connection: a download gives it back now.
            downloads?.watching(!offline)
            if (kept != null) {
                source = null; found = listOf(PlayLinks.Link("", emptyMap(), kept)); linkIndex = 0
                log.record("LINK", "PLAYS_FROM_THIS_PC", "kind=${title.kind} encrypted=${downloads?.of(title)?.encrypted}")
                return open(from)
            }
            found = withContext(Dispatchers.IO) {
                val saved = library.sources().firstOrNull { it.id == title.sourceId } ?: error("The source of this title was removed")
                source = saved
                links.find(saved, title, refresh)
            }
            linkIndex = 0
            log.record("LINK", "MEDIA_LINK_READY", "source=${source?.type} kind=${title.kind} retry=$refresh tookMs=${System.currentTimeMillis() - started}")
            open(from)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (problem: Exception) {
            log.recordError("LINK", "MEDIA_LINK_FAILED", problem)
            fail(PlainWords.error(problem))
        }
    }

    private fun open(from: Long) {
        status = if (everStarted) "Reconnecting…" else "Connecting…"
        lastMove = System.currentTimeMillis(); lastPosition = -1; pausedAt = 0
        session = engine.open(OpenRequest(found[linkIndex], live, from, rate, hardware))
    }

    /** The full list behind the channel that was just started from a part of it. */
    fun useChannels(from: MediaEntry, all: List<MediaEntry>) { if (item?.uid == from.uid && item?.sourceId == from.sourceId && live) channels = all }

    fun retry() { item?.let { play(it, channels) } }
    fun startAgain() { resumedAt = 0; if (ended) item?.let { play(it, fromStart = true) } else engine.seek(0) }

    /** The next or previous episode, or channel. */
    fun step(by: Int) {
        if (live) {
            val here = channels.indexOfFirst { it.uid == item?.uid && it.sourceId == item?.sourceId }
            if (channels.size > 1 && here >= 0) play(channels[Math.floorMod(here + by, channels.size)])
        } else (if (by > 0) next else previous)?.let { play(it.entry) }
    }
    val canStep get() = (live && channels.size > 1)

    // ---- What the engine reports ----

    private fun changed(now: Playback) {
        if (now.session != session || item == null) return
        if (now.started && !everStarted) {
            everStarted = true; startedAt = System.currentTimeMillis()
            log.record("PLAYBACK", "PLAYING", "link=${linkIndex + 1}/${found.size}")
            if (live) remember()
        }
        if (now.started && !tracksRestored && now.audio.isNotEmpty()) { tracksRestored = true; restoreTracks(now) }
        loopTo?.let { to -> if (now.phase == Phase.PLAYING && now.position in to..to + 5_000) loopFrom?.let(engine::seek) }
        when (now.phase) {
            Phase.PLAYING -> { status = null; pausedAt = 0 }
            Phase.PAUSED -> { status = null; if (pausedAt == 0L) { pausedAt = System.currentTimeMillis(); remember() } }
            Phase.BUFFERING -> status = "Loading…"
            Phase.ENDED -> finished(now)
            Phase.FAILED -> broken(now)
            else -> Unit
        }
    }

    private fun finished(now: Playback) {
        val atEnd = now.started && (now.length <= 0 || now.position > now.length - 15_000)
        if (live || !atEnd) return broken(now)
        if (repeat) { item?.let { play(it, fromStart = true) }; return }
        session = 0
        item?.let { memory.save(it, now.length.coerceAtLeast(now.position), now.length); historyVersion++ }
        ended = true; status = null
        log.record("PLAYBACK", "FINISHED")
        val following = next
        if (following != null && autoNext) counting = scope.launch {
            for (left in 10 downTo 1) { countdown = left; delay(1000) }
            countdown = null
            play(following.entry)
        }
    }

    /** It stopped although it shouldn't have: first the other addresses, then a new one from the provider. */
    private fun broken(now: Playback) {
        session = 0
        val title = item ?: return
        log.record("PLAYBACK", "STREAM_PROBLEM", "started=${now.started} refused=${now.refused} at=${now.position / 1000}s link=${linkIndex + 1}/${found.size} drops=$drops")
        val position = if (live) 0 else if (now.position > 0) now.position else memory.resume(title)
        status = "Reconnecting…"
        // After a good while of playing, a new problem starts counting from zero.
        if (everStarted && System.currentTimeMillis() - startedAt > 60_000) { drops = 0; refreshed = false }
        opening = scope.launch {
            when {
                everStarted && drops < (if (live) 6 else 3) -> { 
                    delay(longArrayOf(300, 1000, 2000, 4000, 8000, 8000)[drops++]); startedAt = System.currentTimeMillis()
                    // A portal's link may have worked only once.
                    if (source?.type == SourceType.STALKER) findAndOpen(title, position, refresh = false) else open(position)
                }
                !everStarted && linkIndex + 1 < found.size -> { linkIndex++; open(position) }
                !refreshed -> { refreshed = true; delay(500); findAndOpen(title, position, refresh = true) }
                else -> fail(when (now.refused) {
                    401, 403, 429, 458, 509 -> "The provider refused this. Your account may already be playing on another device, or this title isn't part of it."
                    404, 410 -> "The provider doesn't have this title any more. Refreshing the source may help."
                    in 500..599 -> "The provider's server has a problem. Try again later."
                    else -> if (live) "This channel isn't working right now." else "This title couldn't be played."
                })
            }
        }
    }

    private fun fail(message: String) {
        session = 0; status = null; error = message
        log.record("PLAYBACK", "GAVE_UP")
        engine.stop()
    }

    private fun everySecond() {
        val now = engine.playback.value
        if (item == null || now.session != session || session == 0) return
        val time = System.currentTimeMillis()
        if (sleepAt?.let { time >= it } == true) { sleepAt = null; engine.pause(true); say("Paused by the sleep timer") }
        if (now.position != lastPosition) { lastPosition = now.position; lastMove = time }
        when (now.phase) {
            Phase.PLAYING -> {
                keepAwake()
                if (!live && time - lastSaved > 10_000) remember()
                if (live && now.started && time - lastMove > 20_000) broken(now)
            }
            Phase.OPENING, Phase.BUFFERING -> { keepAwake(); if (time - lastMove > (if (live) 20_000 else 40_000)) broken(now) }
            else -> Unit
        }
        if (resumedAt > 0 && everStarted && time - startedAt > 8_000) resumedAt = 0
    }

    /** Saves where it is now. */
    private fun remember() {
        val now = engine.playback.value
        val title = item ?: return
        if (!everStarted || now.session != session || session == 0) return
        lastSaved = System.currentTimeMillis()
        memory.save(title, now.position, now.length)
        historyVersion++
    }

    // ---- Controls ----

    fun togglePause() {
        val now = engine.playback.value
        when {
            error != null -> retry()
            ended -> startAgain()
            now.phase == Phase.PAUSED && live && System.currentTimeMillis() - pausedAt > 10_000 -> open(0) // back to what is on now
            else -> engine.pause(now.phase != Phase.PAUSED)
        }
    }
    fun seekTo(position: Long) {
        val now = engine.playback.value
        if (live || !now.seekable || now.session != session) return
        engine.seek(position.coerceIn(0, if (now.length > 0) (now.length - 2_000).coerceAtLeast(0) else Long.MAX_VALUE))
        lastMove = System.currentTimeMillis()
    }
    fun skip(ms: Long) {
        val now = engine.playback.value
        when {
            live -> say("Live TV can't go back or forward")
            now.seekable -> { seekTo(now.position + ms); say(if (ms > 0) "+${ms / 1000} s" else "−${-ms / 1000} s") }
            // Before it plays, nobody knows yet.
            now.started -> say("The provider doesn't allow skipping in this title")
        }
    }

    fun changeVolume(to: Int) {
        volume = to.coerceIn(0, 100); muted = false
        settings.put("player.volume", volume.toLong())
        applyVolume(); say("Volume $volume%")
    }
    fun toggleMute() { muted = !muted; applyVolume(); say(if (muted) "Sound off" else "Sound on") }
    fun changeBoost(to: Int) { boost = to; settings.put("player.boost", to.toLong()); applyVolume() }
    private fun applyVolume() = engine.setVolume(volume * (100 + boost) / 100, muted)

    fun changeRate(to: Float) { rate = (Math.round(to * 100) / 100f).coerceIn(0.25f, 4f); engine.setRate(rate); say(if (rate == 1f) "Normal speed" else "Speed $rate×") }
    fun nextFrame() { if (error == null && !ended) engine.nextFrame() }

    fun change(edit: (Effects) -> Effects) {
        val was = effects
        effects = edit(was); engine.setEffects(effects); saveEffects()
        // Some of it is only read when a title is opened.
        val again = was.subtitleSize != effects.subtitleSize || was.subtitleColour != effects.subtitleColour || was.subtitleBox != effects.subtitleBox || was.deinterlace != null && effects.deinterlace == null
        if (again && session != 0 && everStarted && !ended) open(if (live) 0 else engine.playback.value.position)
    }
    fun change(to: Look) { look = to; to.run { settings.put("player.look", "$brightness;$contrast;$colour;$gamma") } }
    private fun saveEffects() = effects.run {
        settings.put("player.effects", listOf(equalizer?.joinToString(",").orEmpty(), stereo, deinterlace?.toString().orEmpty(), subtitleSize, subtitleColour, subtitleBox).joinToString(";"))
        settings.put("player.sound_device", device)
    }
    private fun readEffects(): Effects = runCatching {
        val (equalizer, stereo, stripes, size, colour) = settings.getString("player.effects").split(';').also { require(it.size == 6) }
        Effects(equalizer.split(',').mapNotNull { it.toFloatOrNull() }.takeIf { it.size == 11 }, stereo.toInt(), settings.getString("player.sound_device"), stripes.toBooleanStrictOrNull(),
            size.toInt(), colour.toInt(), settings.getString("player.effects").endsWith("true"))
    }.getOrDefault(Effects(device = settings.getString("player.sound_device")))

    fun changeRepeat() { repeat = !repeat; say(if (repeat) "Repeats this title" else "Doesn't repeat") }
    /** First the beginning, then the end, then off. */
    fun loop() {
        val now = engine.playback.value.position
        if (live) return
        when {
            loopFrom == null -> { loopFrom = now; say("Repeats from ${time(now)}. Choose the end too.") }
            loopTo == null && now > loopFrom!! + 1_000 -> { loopTo = now; say("Repeats ${time(loopFrom!!)} to ${time(now)}"); engine.seek(loopFrom!!) }
            else -> { loopFrom = null; loopTo = null; say("Plays on normally") }
        }
    }
    private fun time(ms: Long) = "%d:%02d:%02d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60)
    fun sleep(minutes: Int) { sleepAt = if (minutes == 0) null else System.currentTimeMillis() + minutes * 60_000L; say(if (minutes == 0) "Sleep timer off" else "Pauses in $minutes minutes") }

    fun stepChapter(by: Int) {
        val now = engine.playback.value; if (now.chapters.isEmpty()) return
        val here = now.chapters.indexOfLast { it.at <= now.position + 500 }
        // Back goes to the beginning of this one first, unless it has just begun.
        val to = if (by < 0 && here >= 0 && now.position - now.chapters[here].at > 4_000) here else here + by
        now.chapters.getOrNull(to.coerceAtLeast(0))?.let(::goTo)
    }
    fun goTo(chapter: Chapter) { seekTo(chapter.at); say(chapter.name) }
    fun changeFit(to: PictureFit) { fit = to; settings.put("player.fit", to.name); say(to.label) }
    fun nextFit() = changeFit(PictureFit.entries[(fit.ordinal + 1) % PictureFit.entries.size])
    fun changeDelays(audio: Long = audioDelay, subtitle: Long = subtitleDelay) { audioDelay = audio; subtitleDelay = subtitle; engine.setDelays(audio, subtitle) }
    fun changeAutoNext(on: Boolean) { autoNext = on; settings.put("player.auto_next", on) }
    fun changeHardware(on: Boolean) { hardware = on; settings.put("player.hardware", on) }

    fun chooseAudio(track: Track) { engine.selectAudio(track.id); note { it.copy(audio = track.name) }; say(track.name) }
    fun chooseSubtitle(track: Track?) {
        engine.selectSubtitle(track?.id ?: -1)
        note { it.copy(subtitle = track?.name.orEmpty(), subtitlesOff = track == null) }
        say(if (track == null) "Subtitles off" else track.name)
    }
    fun addSubtitle(file: File) { engine.addSubtitle(file); say("Subtitles added") }
    fun delaySound(by: Long) { changeDelays(audio = audioDelay + by); say("Sound ${audioDelay} ms") }
    fun delaySubtitles(by: Long) { changeDelays(subtitle = subtitleDelay + by); say("Subtitles ${subtitleDelay} ms") }
    fun toggleSubtitles() { val now = engine.playback.value
        if (now.subtitles.isEmpty()) say("No subtitles in this title") else if (now.subtitles.any { it.id == now.subtitleId }) chooseSubtitle(null) else chooseSubtitle(now.subtitles.first()) }
    fun nextAudio() = engine.playback.value.let { now -> if (now.audio.size > 1) chooseAudio(now.audio[(now.audio.indexOfFirst { it.id == now.audioId } + 1) % now.audio.size]) }
    fun nextSubtitle() = engine.playback.value.let { now ->
        if (now.subtitles.isEmpty()) say("No subtitles in this title") else chooseSubtitle(now.subtitles.getOrNull(now.subtitles.indexOfFirst { it.id == now.subtitleId } + 1))
    }

    private fun note(edit: (TrackChoice) -> TrackChoice) { item?.let { memory.setTracks(it, edit(memory.tracks(it) ?: TrackChoice())) } }

    private fun restoreTracks(now: Playback) {
        val choice = item?.let(memory::tracks) ?: return
        match(now.audio, choice.audio)?.takeIf { it.id != now.audioId }?.let { engine.selectAudio(it.id) }
        if (choice.subtitlesOff) engine.selectSubtitle(-1) else match(now.subtitles, choice.subtitle)?.let { engine.selectSubtitle(it.id) }
    }

    /** The same language can be called a bit differently in the next episode. */
    private fun match(tracks: List<Track>, name: String): Track? {
        fun plain(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
        val wanted = plain(name).ifEmpty { return null }
        return tracks.firstOrNull { plain(it.name) == wanted } ?: tracks.firstOrNull { plain(it.name).let { p -> p.isNotEmpty() && (wanted in p || p in wanted) } }
    }

    fun say(text: String) {
        notice = text
        noticeJob?.cancel()
        noticeJob = scope.launch { delay(1500); notice = null }
    }

    fun cancelCountdown() { counting?.cancel(); countdown = null }
    fun playNextNow() { next?.let { play(it.entry) } }

    fun showMini() { fullScreen = false; view = PlayerView.MINI }
    fun showFull() { view = PlayerView.FULL }

    fun close() {
        if (view == PlayerView.CLOSED) return
        remember()
        stopWaiting()
        session = 0
        engine.stop()
        downloads?.watching(false); offline = false
        view = PlayerView.CLOSED; fullScreen = false; item = null; status = null; error = null; episodeList = null; channels = emptyList(); ended = false
        log.record("PLAYBACK", "PLAYER_CLOSED")
    }

    /** Stops if it plays something of this source, which is being removed. */
    /** The history was changed from outside the player. */
    fun edit(change: WatchMemory.() -> Unit) { memory.change(); historyVersion++ }

    fun sourceRemoved(id: Long) { if (lastChannel?.sourceId == id) lastChannel = null; if (item?.sourceId == id) close(); memory.removeSource(id); historyVersion++ }

    private fun stopWaiting() { opening?.cancel(); listing?.takeIf { episodeList == null }?.cancel(); cancelCountdown() }
}
