import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.ui.MobileEpisodeSortPolicy

fun episode(n: Int) = MediaEntry(
    sourceId = 1, id = n.toString(), kind = Kind.SERIES, categoryId = "s1", categoryName = "Season 1",
    name = "Episode $n", uid = "episode-$n", stalkerMeta = "{\"episode_number\":$n}"
)

fun main() {
    // Simulate 60 provider pages arriving in deliberately scrambled order.
    val pages = (0 until 60).map { page -> (page * 20 + 1..page * 20 + 20).map(::episode) }
    val all = pages.reversed().flatten() + episode(1200)
    val oldest = MobileEpisodeSortPolicy.sort(all, newestFirst = false)
    val newest = MobileEpisodeSortPolicy.sort(all, newestFirst = true)
    check(oldest.size == 1200)
    check(newest.size == 1200)
    check(oldest.first().id == "1" && oldest.last().id == "1200")
    check(newest.first().id == "1200" && newest.last().id == "1")
    check(MobileEpisodeSortPolicy.sort(all + episode(1200), false).size == 1200)
    println("PASS: 1,200 episodes across 60 shuffled pages sort globally in both directions with duplicate suppression")
}
