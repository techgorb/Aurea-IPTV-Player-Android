import com.techgorb.iptv.nativeapp.data.TvFocusPolicy
fun main() {
    check(TvFocusPolicy.lastLoadedRow(46,48,6))
    check(!TvFocusPolicy.lastLoadedRow(40,48,6))
    check(TvFocusPolicy.lastLoadedRow(47,48,6))
    check(TvFocusPolicy.lastLoadedRow(9,10,5))
    check(TvFocusPolicy.firstLoadedRow(3,6))
    check(!TvFocusPolicy.firstLoadedRow(6,6))
    check(TvFocusPolicy.firstColumn(12,6))
    check(!TvFocusPolicy.firstColumn(13,6))
    check(TvFocusPolicy.lastColumn(9,10,6)) // last partial row
    check(TvFocusPolicy.lastColumn(5,10,6)) // right edge
    check(!TvFocusPolicy.lastColumn(6,10,6))
    check(!TvFocusPolicy.lastLoadedRow(-1,10,5))
    println("PASS: focus boundaries keep D-pad within visible VOD grid; no Home escape")
}
