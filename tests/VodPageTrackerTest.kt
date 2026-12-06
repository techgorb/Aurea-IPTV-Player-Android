import com.techgorb.iptv.nativeapp.data.VodPageTracker

fun main() {
    val tracker=VodPageTracker()
    // All first pages were indexed at setup. Zero SQLite inserts must NOT
    // stop page 2, 3, 4 ... because the raw provider page is new.
    for(page in 1..100) check(!tracker.exhausted(page,"server-page-$page",true))
    check(tracker.exhausted(101,"server-page-101",false))
    val broken=VodPageTracker()
    check(!broken.exhausted(1,"same-rows",true))
    check(!broken.exhausted(2,"same-rows",true))
    check(broken.exhausted(3,"same-rows",true))
    val bounded=VodPageTracker(4)
    for(i in 1..3)check(!bounded.exhausted(i,"unique-$i",true))
    check(bounded.exhausted(4,"unique-4",true))
    println("PASS: cached pages do not end remote VOD pagination; actual server repeats and finite provider endings do")
}
