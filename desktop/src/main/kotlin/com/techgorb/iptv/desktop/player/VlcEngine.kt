package com.techgorb.iptv.desktop.player

import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * VLC. All its functions are called on one thread of its own, and a title is closed on another one:
 * VLC can take seconds to let go of a slow connection, and neither the window nor the next title waits for that.
 */
class VlcEngine(private val options: List<String> = emptyList(), private val onCard: () -> Unit = {}, private val onError: (Throwable) -> Unit) : PlaybackEngine {
    private val state = MutableStateFlow(Playback())
    override val playback = state.asStateFlow()
    override val frames = VideoFrames(onError)
    override val isHdr get() = current?.stream?.isHdr == true

    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "aurea-player").apply { isDaemon = true } }
    private val closing = Executors.newCachedThreadPool { Thread(it, "aurea-player-close").apply { isDaemon = true } }
    private val relay by lazy { StreamRelay() }
    private val api by lazy { LibVlc.load() }
    private val vlc: Pointer by lazy {
        checkNotNull(api.libvlc_new(BASE.size + options.size, (BASE + options).toTypedArray())) { "VLC could not start" }
    }
    private val sessions = AtomicInteger()
    @Volatile private var current: Session? = null
    private var volume = 100
    private var muted = false
    private var audioDelay = 0L
    private var subtitleDelay = 0L
    private var effects = Effects()

    val version: String get() = api.libvlc_get_version()
    /** The graphics card's name and whether it decodes video, for the log. */
    val graphics: String get() = GraphicsCard.here.run { "\"$name\" decodes=$decodesVideo" }

    private inner class Session(val number: Int, val player: Pointer, val stream: StreamRelay.Stream, val live: Boolean) {
        val receiver = frames.Receiver { video { it.getInt(4) to it.getInt(0) } }
        val tracksWaiting = AtomicBoolean()
        // VLC keeps only the address of this function, so it has to stay in memory as long as the player.
        val events = LibVlc.EventCallback { event, _ ->
            // Only numbers are read here; anything that calls VLC goes to its own thread.
            when (val type = event.getInt(0)) {
                LibVlc.OPENING -> change { it.copy(phase = Phase.OPENING) }
                LibVlc.BUFFERING -> {
                    val full = event.getFloat(16) >= 100f
                    if (!full) change { if (it.phase == Phase.PLAYING) it.copy(phase = Phase.BUFFERING) else it }
                    else change { if (it.phase == Phase.BUFFERING) it.copy(phase = Phase.PLAYING) else it }
                }
                LibVlc.PLAYING -> { change { it.copy(phase = Phase.PLAYING) }; onVlc { settle() } }
                LibVlc.PAUSED -> change { it.copy(phase = Phase.PAUSED) }
                LibVlc.ENDED -> change { it.copy(phase = Phase.ENDED, refused = stream.refused) }
                LibVlc.FAILED -> change { it.copy(phase = Phase.FAILED, refused = stream.refused) }
                LibVlc.TIME -> { val time = event.getLong(16); measure(time); if (arrived(time)) change { it.copy(position = time, started = true, phase = if (it.phase == Phase.BUFFERING || it.phase == Phase.OPENING) Phase.PLAYING else it.phase) } }
                LibVlc.LENGTH -> { val length = event.getLong(16); if (length > 0) change { it.copy(length = length) } }
                LibVlc.SEEKABLE -> { val on = event.getInt(16) != 0; change { it.copy(seekable = on) } }
                else -> if (type in LibVlc.TRACK_ADDED..LibVlc.TRACK_SELECTED && tracksWaiting.compareAndSet(false, true))
                    runCatching { work.schedule({ tracksWaiting.set(false); guarded { if (current === this) { readTracks(); readShape() } } }, 120, TimeUnit.MILLISECONDS) }
            }
        }

        /** Where it was told to go and isn't yet, or -1. */
        @Volatile var goal = -1L
        @Volatile var goalAt = 0L
        private var tries = 0
        fun head(to: Long) { goal = to; goalAt = System.currentTimeMillis(); tries = 0 }

        /** Whether [time] counts. Right after a skip VLC still tells the old place; files without an index don't go there at all by time. */
        private fun arrived(time: Long): Boolean {
            val to = goal
            if (to < 0) return true
            if (time in to - 6_000..to + 6_000) { goal = -1; return true }
            if (System.currentTimeMillis() - goalAt < 1_500) return false
            if (tries >= 3) { goal = -1; return true }
            if (time < 1_500 && state.value.length <= 0) return false
            // The first guess in a film without a length can be far off; from there the next one is close.
            tries++; goalAt = System.currentTimeMillis()
            onVlc { if (goal == to) share(to)?.let { api.libvlc_media_player_set_position(player, it) } }
            return false
        }

        /** [time] as a part of the whole file. TS films don't say how long they are: then it follows from how far it is now. */
        private fun share(time: Long): Float? {
            val length = state.value.length.takeIf { it > 0 } ?: guessLength() ?: return null
            // From the first seconds the guess is rough: rather too early than past the end. The next try is close.
            return (time.toFloat() / length).coerceIn(0f, if (tries <= 1) 0.8f else 0.99f)
        }
        private fun guessLength(): Long? {
            val part = api.libvlc_media_player_get_position(player); val time = api.libvlc_media_player_get_time(player)
            return if (part > 0.0001f && part < 1f && time > 1_000) ((time + CACHE) / part).toLong() else null // it has read a little ahead
        }

        private var guessedAt = 0L
        /** Without a length there is no timeline, so it is worked out while playing. */
        private fun measure(time: Long) {
            if (live || time < 4_000 || state.value.length > 0 && guessedAt == 0L || !state.value.seekable || System.currentTimeMillis() - guessedAt < 20_000) return
            guessedAt = System.currentTimeMillis()
            onVlc { guessLength()?.let { guess -> change { if (kotlin.math.abs(it.length - guess) > guess / 20) it.copy(length = guess) else it } } }
        }

        fun go(to: Long) {
            goalAt = System.currentTimeMillis()
            if (api.libvlc_media_player_get_length(player) > 0) api.libvlc_media_player_set_time(player, to)
            else share(to)?.let { api.libvlc_media_player_set_position(player, it) } ?: api.libvlc_media_player_set_time(player, to)
        }

        fun change(edit: (Playback) -> Playback) { if (current === this) state.update { if (it.session == number) edit(it) else it } }

        fun settle() {
            api.libvlc_audio_set_volume(player, volume)
            api.libvlc_audio_set_mute(player, if (muted) 1 else 0)
            if (audioDelay != 0L) api.libvlc_audio_set_delay(player, audioDelay * 1000)
            if (subtitleDelay != 0L) api.libvlc_video_set_spu_delay(player, subtitleDelay * 1000)
            if (!settled) { settled = true; sound(Effects(), effects); readChapters() }
            readTracks(); readShape()
            val length = api.libvlc_media_player_get_length(player).coerceAtLeast(0)
            val seekable = api.libvlc_media_player_is_seekable(player) != 0
            change { it.copy(length = if (length > 0) length else it.length, seekable = seekable) }
        }

        private var settled = false
        /** Only what differs: changing some of these interrupts the sound for a moment. */
        fun sound(was: Effects, now: Effects) {
            if (was.equalizer != now.equalizer) {
                val equalizer = now.equalizer?.let { values ->
                    api.libvlc_audio_equalizer_new()?.also { api.libvlc_audio_equalizer_set_preamp(it, values[0]); values.drop(1).forEachIndexed { band, value -> api.libvlc_audio_equalizer_set_amp_at_index(it, value, band) } }
                }
                api.libvlc_media_player_set_equalizer(player, equalizer)
                equalizer?.let(api::libvlc_audio_equalizer_release)
            }
            if (was.stereo != now.stereo) api.libvlc_audio_set_channel(player, now.stereo)
            // Another PC has other loudspeakers: only one that is here.
            if (was.device != now.device && (now.device.isEmpty() || devices().any { it.id == now.device })) api.libvlc_audio_output_device_set(player, null, now.device)
        }

        fun devices(): List<SoundDevice> = buildList {
            val list = api.libvlc_audio_output_device_enum(player)
            var item = list
            while (item != null) {
                add(SoundDevice(item.getPointer(8)?.getString(0, "UTF-8").orEmpty(), item.getPointer(16)?.getString(0, "UTF-8").orEmpty()))
                item = item.getPointer(0)
            }
            if (list != null) api.libvlc_audio_output_device_list_release(list)
        }.filter { it.id.isNotEmpty() }

        private fun readChapters() {
            val found = PointerByReference()
            val count = api.libvlc_media_player_get_full_chapter_descriptions(player, -1, found)
            if (count <= 0) return
            try {
                val chapters = (0 until count).map { found.value.getPointer(it * 8L) }.mapIndexed { at, one -> Chapter(one.getPointer(16)?.getString(0, "UTF-8").orEmpty().trim().ifBlank { "Chapter ${at + 1}" }, one.getLong(0)) }
                if (count > 1) change { it.copy(chapters = chapters) }
            } finally { api.libvlc_chapter_descriptions_release(found.value, count) }
        }

        fun details(): List<Pair<String, String>> = buildList {
            val media = api.libvlc_media_player_get_media(player) ?: return@buildList
            val found = PointerByReference()
            val count = api.libvlc_media_tracks_get(media, found)
            try {
                for (track in (0 until count).map { found.value.getPointer(it * 8L) }) {
                    val type = track.getInt(12); val more = track.getPointer(24)
                    val codec = api.libvlc_media_get_codec_description(type, track.getInt(0)).orEmpty()
                    val rate = track.getInt(32).takeIf { it > 0 }?.let { if (it >= 1_000_000) "%.1f Mbit/s".format(it / 1e6) else "${it / 1000} kbit/s" }
                    val language = track.getPointer(40)?.getString(0, "UTF-8")?.takeIf { it != "und" }
                    when (type) {
                        1 -> {
                            val pictures = more.getInt(20).takeIf { it > 0 }?.let { java.math.BigDecimal("%.2f".format(java.util.Locale.ROOT, more.getInt(16).toFloat() / it)).stripTrailingZeros().toPlainString() + " pictures a second" }
                            add("Picture" to listOfNotNull("${more.getInt(4)} × ${more.getInt(0)}", pictures, codec, rate).filter { it.isNotEmpty() }.joinToString("\n"))
                        }
                        0 -> add("Sound" to listOfNotNull(codec, "${more.getInt(0)} channels, ${more.getInt(4) / 1000f} kHz", rate, language).filter { it.isNotEmpty() }.joinToString("\n"))
                        2 -> add("Subtitles" to listOfNotNull(codec, language).filter { it.isNotEmpty() }.joinToString("\n"))
                    }
                }
            } finally {
                if (count > 0) api.libvlc_media_tracks_release(found.value, count)
                api.libvlc_media_release(media)
            }
        }

        fun readTracks() {
            val audio = tracks(api.libvlc_audio_get_track_description(player))
            val subtitles = tracks(api.libvlc_video_get_spu_description(player))
            val audioId = api.libvlc_audio_get_track(player)
            val subtitleId = api.libvlc_video_get_spu(player)
            change { it.copy(audio = audio, audioId = audioId, subtitles = subtitles, subtitleId = subtitleId) }
        }

        private fun tracks(list: Pointer?): List<Track> = buildList {
            var item = list
            while (item != null) {
                val id = item.getInt(0)
                if (id >= 0) add(Track(id, item.getPointer(8)?.getString(0, "UTF-8").orEmpty()))
                item = item.getPointer(16)
            }
            if (list != null) api.libvlc_track_description_list_release(list)
        }

        /** The details of the picture as the file or channel gives them. */
        private fun <T> video(read: (Pointer) -> T): T? {
            val media = api.libvlc_media_player_get_media(player) ?: return null
            val found = PointerByReference()
            val count = api.libvlc_media_tracks_get(media, found)
            try {
                return (0 until count).map { found.value.getPointer(it * 8L) }.firstOrNull { it.getInt(12) == 1 }?.let { read(it.getPointer(24)) }
            } finally {
                if (count > 0) api.libvlc_media_tracks_release(found.value, count)
                api.libvlc_media_release(media)
            }
        }

        /** Pictures of TV channels often have pixels that aren't square; only the track's details say so. */
        fun readShape() {
            video { video ->
                val (height, width) = video.getInt(0) to video.getInt(4)
                val (across, down) = video.getInt(8) to video.getInt(12)
                val turned = video.getInt(24) >= 4 // filmed upright: VLC has already turned the picture
                if (width > 0 && height > 0) {
                    val aspect = width.toFloat() / height * (if (across > 0 && down > 0) across.toFloat() / down else 1f)
                    frames.setAspect(if (turned) 1 / aspect else aspect)
                }
            }
        }

        fun release() {
            receiver.active = false
            stream.close()
            val events = api.libvlc_media_player_event_manager(player)
            LibVlc.EVENTS.forEach { api.libvlc_event_detach(events, it, this.events, null) }
            api.libvlc_media_player_stop(player)
            api.libvlc_media_player_release(player)
        }
    }

    private fun guarded(action: () -> Unit) { try { action() } catch (error: Throwable) { onError(error) } }
    private fun onVlc(action: Session.() -> Unit) { runCatching { work.execute { guarded { current?.action() } } } }

    override fun prepare() { work.execute { guarded { GraphicsCard.here; vlc } } }

    override fun open(request: OpenRequest): Int {
        val number = sessions.incrementAndGet()
        state.value = Playback(number, Phase.OPENING, request.startAt)
        work.execute {
            // Several titles chosen quickly: only the last one is opened.
            if (number != sessions.get()) return@execute
            try {
                // The one before gives its connection back first: many accounts allow only one.
                end()?.let { runCatching { it.get(1500, TimeUnit.MILLISECONDS) } }
                if (number == sessions.get()) start(number, request)
            } catch (error: Throwable) {
                onError(error)
                state.update { if (it.session == number) it.copy(phase = Phase.FAILED) else it }
            }
        }
        return number
    }

    private fun start(number: Int, request: OpenRequest) {
        val card = request.hardware && GraphicsCard.here.decodesVideo
        if (card) onCard()
        val stream = relay.open(request.link.url, request.link.headers, request.link.saved)
        val media = checkNotNull(api.libvlc_media_new_location(vlc, stream.address))
        listOfNotNull(
            ":network-caching=$CACHE", if (card) ":avcodec-hw=any" else ":avcodec-hw=none",
            // Not for TS films: without a length VLC looks for the place beyond their end. They are moved once they play.
            ":start-time=${request.startAt / 1000.0}".takeIf { request.startAt > 0 && !stream.address.endsWith(".ts") },
        ).forEach { api.libvlc_media_add_option(media, it) }
        val player = checkNotNull(api.libvlc_media_player_new_from_media(media))
        api.libvlc_media_release(media)
        val session = Session(number, player, stream, request.live)
        val receiver = session.receiver
        listOf(session.events, receiver.setup, receiver.lock, receiver.unlock).forEach { Native.setCallbackThreadInitializer(it, threads) }
        api.libvlc_video_set_format_callbacks(player, receiver.setup, null)
        api.libvlc_video_set_callbacks(player, receiver.lock, receiver.unlock, null, null)
        val events = api.libvlc_media_player_event_manager(player)
        LibVlc.EVENTS.forEach { api.libvlc_event_attach(events, it, session.events, null) }
        if (request.startAt > 0) session.head(request.startAt)
        effects.run {
            if (subtitleSize != 100) LibVlc.setting(player, "sub-text-scale", subtitleSize.toLong())
            if (subtitleColour != 0xFFFFFF) LibVlc.setting(player, "freetype-color", subtitleColour.toLong())
            if (subtitleBox) LibVlc.setting(player, "freetype-background-opacity", 160)
            if (deinterlace != null) api.libvlc_video_set_deinterlace(player, if (deinterlace) "yadif" else null)
        }
        current = session
        if (request.rate != 1f) api.libvlc_media_player_set_rate(player, request.rate)
        check(api.libvlc_media_player_play(player) == 0) { "VLC could not play this" }
    }

    /** Takes the current title away; VLC lets go of it in its own time. */
    private fun end(): java.util.concurrent.Future<*>? {
        val old = current ?: return null
        current = null
        old.receiver.active = false
        old.stream.close()
        return closing.submit { guarded { old.release() } }
    }

    override fun pause(on: Boolean) = onVlc { api.libvlc_media_player_set_pause(player, if (on) 1 else 0) }
    @Volatile private var lastSeek = 0L
    override fun seek(position: Long) {
        val session = current ?: return
        session.head(position)
        session.change { it.copy(position = position) }
        // Several clicks quickly are one skip: each one would ask the provider for another connection.
        val now = System.currentTimeMillis()
        val wait = if (now - lastSeek < 500) 300L else 0L
        lastSeek = now
        runCatching {
            work.schedule({ guarded { if (current === session && session.goal == position) session.go(position) } }, wait, TimeUnit.MILLISECONDS)
            // What isn't here yet has to come from the provider: say so.
            work.schedule({ if (session.goal == position) session.change { if (it.phase == Phase.PLAYING) it.copy(phase = Phase.BUFFERING) else it } }, wait + 450, TimeUnit.MILLISECONDS)
        }
    }
    override fun setRate(rate: Float) = onVlc { api.libvlc_media_player_set_rate(player, rate) }
    override fun setVolume(percent: Int, muted: Boolean) {
        work.execute { guarded {
            this.volume = percent; this.muted = muted
            current?.run { api.libvlc_audio_set_volume(player, percent); api.libvlc_audio_set_mute(player, if (muted) 1 else 0) }
        } }
    }
    override fun selectAudio(id: Int) = onVlc { api.libvlc_audio_set_track(player, id); readTracks() }
    override fun selectSubtitle(id: Int) = onVlc { api.libvlc_video_set_spu(player, id); readTracks() }
    override fun addSubtitle(file: File) = onVlc { api.libvlc_media_player_add_slave(player, 0, file.toURI().toASCIIString().replaceFirst("file:/", "file:///").replace("file:////", "file:///"), true) }
    override fun setDelays(audioMs: Long, subtitleMs: Long) {
        work.execute { guarded {
            audioDelay = audioMs; subtitleDelay = subtitleMs
            current?.run { api.libvlc_audio_set_delay(player, audioMs * 1000); api.libvlc_video_set_spu_delay(player, subtitleMs * 1000) }
        } }
    }

    override fun nextFrame() = onVlc { api.libvlc_media_player_next_frame(player) }
    override fun setEffects(effects: Effects) {
        work.execute { guarded {
            val was = this.effects; this.effects = effects
            current?.run {
                sound(was, effects)
                if (was.deinterlace != effects.deinterlace && effects.deinterlace != null) api.libvlc_video_set_deinterlace(player, if (effects.deinterlace) "yadif" else null)
            }
        } }
    }
    override fun presets(then: (List<Preset>) -> Unit) = work.execute { guarded {
        then((0 until api.libvlc_audio_equalizer_get_preset_count()).mapNotNull { at ->
            val one = api.libvlc_audio_equalizer_new_from_preset(at) ?: return@mapNotNull null
            Preset(api.libvlc_audio_equalizer_get_preset_name(at).orEmpty(), listOf(api.libvlc_audio_equalizer_get_preamp(one)) + (0..9).map { api.libvlc_audio_equalizer_get_amp_at_index(one, it) })
                .also { api.libvlc_audio_equalizer_release(one) }
        })
    } }
    override fun soundDevices(then: (List<SoundDevice>) -> Unit) = onVlc { then(devices()) }
    override fun details(then: (List<Pair<String, String>>) -> Unit) = onVlc { then(details()) }

    override fun stop() {
        sessions.incrementAndGet()
        state.value = Playback(sessions.get())
        work.execute { end(); frames.clear() }
    }

    /** When Aurea closes: the provider's connection ends properly, but the app doesn't wait long for VLC. */
    override fun close() {
        sessions.incrementAndGet()
        runCatching { work.submit { end()?.get(2, TimeUnit.SECONDS) }.get(3, TimeUnit.SECONDS) }
        work.shutdownNow()
    }

    companion object {
        private const val CACHE = 1_500
        /** Whether VLC can be loaded on this PC. */
        val isHere: Boolean by lazy { runCatching { LibVlc.load().libvlc_get_version() }.isSuccess }
        // Only options of parts that are packaged (see build.gradle.kts): VLC refuses to start with one it doesn't know.
        private val BASE = listOf("--no-video-title-show", "--no-osd", "--no-stats", "--no-snapshot-preview", "--intf=dummy", "--no-http-forward-cookies", "--file-caching=1500")
        // Java lets go of VLC's threads after every call. Doing it only when such a thread ends is a little faster,
        // but on Windows that happens at a moment when waiting for Java can stop both for good.
        private val threads = CallbackThreadInitializer(true, true, "vlc")
    }
}
