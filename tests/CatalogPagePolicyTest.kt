import com.techgorb.iptv.nativeapp.data.CatalogPagePolicy

fun main() {
    check(!CatalogPagePolicy.hasMore(1,14,14,14)) // exact one-page category
    check(CatalogPagePolicy.hasMore(1,15,14,14)) // one more provider row exists
    check(!CatalogPagePolicy.hasMore(2,15,14,1)) // short final page
    check(!CatalogPagePolicy.hasMore(2,15,14,0)) // empty only after reported end
    check(CatalogPagePolicy.hasMore(1,15,14,0)) // empty before reported end is retryable
    check(CatalogPagePolicy.hasMore(1,0,14,14)) // no total: allow bounded continuation
    check(!CatalogPagePolicy.hasMore(1,0,14,7)) // short page, no total
    check(!CatalogPagePolicy.hasMore(0,100,14,14))
    println("PASS: provider page continuation uses exact totals, short-page fallback, and retries an empty page only when a known positive total proves it arrived too early")
}
