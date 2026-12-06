package com.techgorb.iptv.nativeapp.ui

/** Stay within the focused rail even when loading/recycling makes the next
 * poster view temporarily unavailable. Platform independent for regression tests. */
object RailFocusPolicy {
    fun next(index:Int,count:Int,delta:Int):Int = if(count<=0)0 else
        (index.coerceIn(0,count-1)+delta.coerceIn(-1,1)).coerceIn(0,count-1)
}
