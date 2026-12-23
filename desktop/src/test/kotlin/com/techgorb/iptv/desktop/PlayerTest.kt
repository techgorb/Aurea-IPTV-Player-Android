package com.techgorb.iptv.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import com.techgorb.iptv.desktop.data.Episodes
import com.techgorb.iptv.desktop.data.Library
import com.techgorb.iptv.desktop.data.WatchMemory
import com.techgorb.iptv.desktop.platform.AppLog
import com.techgorb.iptv.desktop.platform.DataFolder
import com.techgorb.iptv.desktop.platform.DesktopCorePlatform
import com.techgorb.iptv.desktop.platform.FileSettings
import com.techgorb.iptv.desktop.player.OpenRequest
import com.techgorb.iptv.desktop.player.Phase
import com.techgorb.iptv.desktop.player.PlayLinks
import com.techgorb.iptv.desktop.player.Playback
import com.techgorb.iptv.desktop.player.PlaybackEngine
import com.techgorb.iptv.desktop.player.Player
import com.techgorb.iptv.desktop.player.PlayerView
import com.techgorb.iptv.desktop.player.Track
import com.techgorb.iptv.desktop.player.VideoFrames
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.SecretStore
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.CorePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher

/** What the player decides, with an engine that only does what the test says. */
class FakeEngine : PlaybackEngine {
    override val playback = MutableStateFlow(Playback())
    override val frames = VideoFrames()
    val opened = java.util.concurrent.CopyOnWriteArrayList<OpenRequest>()
    @Volatile var volume = 0; @Volatile var audio = -1; @Volatile var subtitle = -2
    override fun open(request: OpenRequest): Int { opened += request; playback.value = Playback(opened.size, Phase.OPENING, request.startAt); return opened.size }
    override fun pause(on: Boolean) { playback.value = playback.value.copy(phase = if (on) Phase.PAUSED else Phase.PLAYING) }
    override fun seek(position: Long) { playback.value = playback.value.copy(position = position) }
    override fun setRate(rate: Float) = Unit
    override fun setVolume(percent: Int, muted: Boolean) { volume = if (muted) 0 else percent }
    override fun selectAudio(id: Int) { audio = id }
    override fun selectSubtitle(id: Int) { subtitle = id }
    override fun addSubtitle(file: File) = Unit
    override fun setDelays(audioMs: Long, subtitleMs: Long) = Unit
    override fun stop() { playback.value = Playback(session = -1) }
    override fun close() = Unit
    fun plays(position: Long, length: Long = 2_400_000) {
        playback.value = playback.value.copy(phase = Phase.PLAYING, position = position, length = length, seekable = true, started = true,
            audio = listOf(Track(1, "English"), Track(2, "Track 2 - [Hindi]")), audioId = 1, subtitles = listOf(Track(5, "English")))
    }
    fun ends(phase: Phase = Phase.ENDED, refused: Int = 0) { playback.value = playback.value.copy(phase = phase, refused = refused) }
}

class PlayerTest {
    @get:Rule val temp = TemporaryFolder()
    private val ui = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + ui)
    private val vlc = FakeEngine()
    private lateinit var library: Library
    private lateinit var settings: FileSettings
    private lateinit var player: Player
    private lateinit var log: AppLog

    @Before fun start() = runBlocking {
        CorePlatform.install(DesktopCorePlatform)
        val folder = DataFolder(temp.root, true)
        settings = FileSettings(folder.settings)
        library = Library(folder.database, object : SecretStore { override fun encrypt(plain: String) = plain.reversed(); override fun decrypt(stored: String) = stored.reversed() }, settings)
        library.save(Source(0, "Test", SourceType.M3U, "http://a.example/list.m3u"))
        log = AppLog(folder.logs, settings)
        val links = PlayLinks(settings)
        withContext(ui) { player = Player(vlc, library, links, Episodes(library, links), WatchMemory(FileSettings(folder.history)), settings, log, scope) }
        library.putEpisodes(1, "Show", (1..3).map(::episode))
    }
    @After fun stop() { scope.cancel(); ui.close(); library.close(); settings.close() }

    private fun episode(n: Int) = MediaEntry(1, "e$n", Kind.SERIES, "1", "", "Show S01E0$n", "http://a.example/e$n.mkv", parentId = "Show")
    private fun channel(n: Int) = MediaEntry(1, "c$n", Kind.LIVE, "1", "News", "Channel $n", "http://a.example/live/$n.ts")
    private val film = MediaEntry(1, "f", Kind.MOVIE, "1", "", "Film", "http://a.example/f.mkv")
    private fun <T> on(action: Player.() -> T): T = runBlocking(ui) { player.action() }
    private fun waitFor(what: String, seconds: Int = 10, test: Player.() -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) { if (on(test)) return; Thread.sleep(20) }
        throw AssertionError("$what: ${vlc.playback.value} opened=${vlc.opened.map { it.startAt }} status=${player.status} error=${player.error}")
    }

    @Test fun repeatsAPartAndTheWholeAndRemembersHowItLooks() {
        on { play(film) }; waitFor("opens") { vlc.opened.size == 1 }
        vlc.plays(600_000); waitFor("plays") { status == null }
        on { loop() }; vlc.plays(620_000); on { loop() }
        assertEquals(600_000L, vlc.playback.value.position)
        vlc.plays(619_000); Thread.sleep(50); assertEquals(619_000L, vlc.playback.value.position)
        vlc.plays(620_100); waitFor("goes back to the beginning of the part") { vlc.playback.value.position == 600_000L }
        on { loop() }; vlc.plays(620_200); Thread.sleep(50); assertEquals(620_200L, vlc.playback.value.position)
        on { changeRepeat() }; vlc.plays(2_399_900); Thread.sleep(50); vlc.ends()
        waitFor("starts again") { vlc.opened.size == 2 }; assertEquals(0L, vlc.opened[1].startAt)
        on { changeRepeat(); change { it.copy(equalizer = List(11) { n -> n.toFloat() }, subtitleSize = 140, deinterlace = false) }; change(com.techgorb.iptv.desktop.player.Look(1.2f, 0.9f, 1f, 1f)) }
        val again = runBlocking(ui) { PlayLinks(settings).let { Player(FakeEngine(), library, it, Episodes(library, it), player.memory, settings, log, scope) } }
        assertEquals(player.effects, again.effects); assertEquals(player.look, again.look)
    }

    @Test fun goesOnWhereYouStoppedAndAfterACutConnection() {
        on { play(film) }
        waitFor("opens") { vlc.opened.size == 1 }
        vlc.plays(600_000)
        waitFor("plays") { status == null }
        on { togglePause() }
        waitFor("saves on pause") { memory.resume(film) == 600_000L }
        on { togglePause() }
        // The connection drops in the middle: it goes on from there by itself.
        vlc.plays(700_000); Thread.sleep(50); vlc.ends()
        waitFor("reopens") { vlc.opened.size == 2 }
        assertEquals(700_000, vlc.opened[1].startAt)
        vlc.plays(700_500); waitFor("plays again") { status == null && error == null }
        on { close() }
        assertEquals(PlayerView.CLOSED, player.view)
        on { play(film) }
        waitFor("opens again") { vlc.opened.size == 3 }
        assertEquals(700_500, vlc.opened[2].startAt)
        waitFor("offers to start again") { resumedAt == 700_500L }
        vlc.plays(700_600); waitFor("plays") { status == null }
        on { startAgain() }
        assertEquals(0L, vlc.playback.value.position)
    }

    @Test fun playsTheNextEpisodeWithTheSameLanguage() {
        on { play(episode(1)) }
        waitFor("knows the episodes") { vlc.opened.size == 1 && next?.entry?.uid == "e2" }
        vlc.plays(1_000); waitFor("plays") { status == null }
        on { chooseAudio(Track(2, "Track 2 - [Hindi]")); chooseSubtitle(null) }
        vlc.audio = -1; vlc.subtitle = -2
        vlc.plays(2_399_000); Thread.sleep(50); vlc.ends()
        waitFor("counts down") { countdown != null && ended }
        assertTrue(on { memory.isWatched(episode(1)) })
        on { playNextNow() }
        waitFor("next one") { item?.uid == "e2" && vlc.opened.size == 2 && countdown == null }
        vlc.plays(500)
        waitFor("same language") { vlc.audio == 2 && vlc.subtitle == -1 }
        // Without automatic playing it stays at the end.
        on { changeAutoNext(false) }
        vlc.plays(2_399_000); Thread.sleep(50); vlc.ends()
        waitFor("ends") { ended }
        assertNull(player.countdown)
        on { step(1) }
        waitFor("by hand") { item?.uid == "e3" && vlc.opened.size == 3 }
        assertNull(player.next)
    }

    @Test fun zapsAroundAndSaysWhenAChannelIsDown() {
        val list = (1..3).map(::channel)
        on { play(list[0], list) }
        waitFor("opens") { vlc.opened.size == 1 && vlc.opened[0].live }
        on { step(-1) }
        waitFor("goes around") { item?.uid == "c3" && vlc.opened.size == 2 }
        // Quick zapping: only the last one counts, and nothing old comes back.
        on { step(1); step(1); step(1) }
        waitFor("ends at the last") { item?.uid == "c3" && vlc.opened.last().link.url.contains("/3.") }
        val before = vlc.opened.size
        repeat(6) { if (player.error == null) { vlc.ends(Phase.FAILED, 403); Thread.sleep(900) } }
        waitFor("gives up") { error != null }
        assertTrue(player.error!!, "refused" in player.error!!)
        assertTrue("it tried a few times: ${vlc.opened.size - before}", vlc.opened.size - before in 1..4)
        log.flush()
        assertFalse("no address in the log", "a.example" in log.read())
        on { retry() }
        waitFor("tries again") { error == null && vlc.opened.size > before }
    }

    @Test fun volumeAndBoost() {
        on { changeVolume(50); changeBoost(100) }
        assertEquals(100, vlc.volume)
        on { toggleMute() }; assertEquals(0, vlc.volume)
        on { changeVolume(120) }; assertEquals(200, vlc.volume)
    }

    @Test fun removingTheSourceStopsItsFilm() {
        on { play(film) }
        waitFor("opens") { vlc.opened.size == 1 }
        vlc.plays(600_000); waitFor("plays") { status == null }
        on { sourceRemoved(1) }
        assertEquals(PlayerView.CLOSED, player.view)
        assertEquals(0, player.memory.resume(film))
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun miniPlayer() {
        on { play(film) }
        waitFor("opens") { vlc.opened.size == 1 }
        vlc.plays(600_000); waitFor("plays") { status == null }
        on { fullScreen = true; showMini() }
        assertFalse(player.fullScreen)
        var full = 0
        androidx.compose.ui.test.runDesktopComposeUiTest(420, 236) {
            setContent { com.techgorb.iptv.desktop.ui.MiniPlayer(player, { full++ }) { _, _ -> } }
            onNodeWithContentDescription("Stop").assertDoesNotExist()
            onRoot().performMouseInput { moveTo(center) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Stop").fetchSemanticsNodes().isNotEmpty() }
            val file = File("build/screens/27-mini.png").apply { parentFile.mkdirs() }
            javax.imageio.ImageIO.write(captureToImage().toAwtImage(), "png", file)
            onNodeWithContentDescription("Back to the big player").performClick()
            onNodeWithContentDescription("Play or pause").performClick()
        }
        assertEquals(1, full)
        waitFor("pauses") { vlc.playback.value.phase == Phase.PAUSED }
        on { close() }
        assertEquals(PlayerView.CLOSED, player.view)
    }

    @Test fun readsTimes() {
        assertEquals(listOf(5_400_000L, 90_000L, 5_025_000L, null, null), listOf("90", "1:30", "1:23:45", "x", "").map { com.techgorb.iptv.desktop.ui.readTime(it) })
    }

    @Test fun skipsInFilmsAndSaysSoOtherwise() {
        on { play(film) }; waitFor("opens") { vlc.opened.size == 1 }
        vlc.plays(600_000); waitFor("plays") { status == null }
        on { skip(-10_000) }; assertEquals(590_000L, vlc.playback.value.position)
        vlc.playback.value = vlc.playback.value.copy(seekable = false)
        on { skip(-10_000) }; assertEquals(590_000L, vlc.playback.value.position); assertEquals("The provider doesn't allow skipping in this title", on { notice })
        on { play(channel(1), listOf(channel(1))) }; waitFor("channel") { vlc.opened.size == 2 }
        vlc.plays(50_000); on { skip(-10_000) }
        assertEquals(50_000L, vlc.playback.value.position); assertEquals("Live TV can't go back or forward", on { notice })
    }
}
