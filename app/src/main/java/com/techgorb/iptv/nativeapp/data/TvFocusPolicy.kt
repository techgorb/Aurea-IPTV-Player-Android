package com.techgorb.iptv.nativeapp.data

/** Pure remote navigation boundaries, independent of Android views.
 * A focus move with no neighboring tile must never jump to an unrelated pane.
 */
object TvFocusPolicy {
    fun lastLoadedRow(position:Int, loaded:Int, span:Int):Boolean =
        position>=0 && loaded>0 && position+span.coerceAtLeast(1)>=loaded

    fun firstLoadedRow(position:Int, span:Int):Boolean =
        position>=0 && position<span.coerceAtLeast(1)

    fun firstColumn(position:Int, span:Int):Boolean =
        position>=0 && position%span.coerceAtLeast(1)==0

    fun lastColumn(position:Int, loaded:Int, span:Int):Boolean =
        position>=0 && loaded>0 &&
            (position==loaded-1 || position%span.coerceAtLeast(1)==span.coerceAtLeast(1)-1)
}
