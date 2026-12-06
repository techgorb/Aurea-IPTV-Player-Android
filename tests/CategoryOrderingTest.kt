import com.techgorb.iptv.nativeapp.data.Category
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.ui.CategoryOrdering
fun main() {
    val kind=Kind.LIVE
    val cats=listOf(Category("10","XXX Adult",kind),Category("11","News",kind),
        Category("12","18+ Entertainment",kind),Category("*","All",kind),
        Category(CategoryOrdering.RECENT,"Recently Played",kind),Category("13","Sports",kind))
    val ordered=CategoryOrdering.order(cats)
    check(ordered.map{it.id}==listOf(CategoryOrdering.RECENT,"*","11","13","12","10")) {ordered}
    check(CategoryOrdering.isAdult("ADULT | USA"))
    check(!CategoryOrdering.isAdult("Essex Local"))
    check(!CategoryOrdering.isAdult("News & Sports"))
    println("PASS: Recently Played first, All second, adult categories last")
}
