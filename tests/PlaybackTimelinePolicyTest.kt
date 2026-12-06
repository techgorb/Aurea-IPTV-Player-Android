import com.techgorb.iptv.nativeapp.data.PlaybackTimelinePolicy

fun main() {
    check(PlaybackTimelinePolicy.parseDuration("01:02:03") == 3_723_000L)
    check(PlaybackTimelinePolicy.parseDuration("92:15") == 5_535_000L)
    check(PlaybackTimelinePolicy.parseDuration("5400") == 5_400_000L)
    check(PlaybackTimelinePolicy.parseDuration("5400000") == 5_400_000L)
    check(PlaybackTimelinePolicy.parseDuration("1h 45m") == 6_300_000L)
    check(PlaybackTimelinePolicy.parseDuration("95m") == 5_700_000L)
    check(PlaybackTimelinePolicy.durationMillis(listOf("0", "", "01:32:00")) == 5_520_000L)
    check(PlaybackTimelinePolicy.progressPermille(45_000L, 180_000L) == 250)
    check(PlaybackTimelinePolicy.progressPermille(400_000L, 180_000L) == 1000)
    check(PlaybackTimelinePolicy.progressPermille(1L, 0L) == null)
    println("PASS: provider duration formats, fallback across missing/zero hints and exact player seek-bar progress")
}
