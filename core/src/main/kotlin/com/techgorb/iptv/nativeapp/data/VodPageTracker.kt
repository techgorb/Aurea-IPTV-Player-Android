package com.techgorb.iptv.nativeapp.data

/** A pagination endpoint may return already-cached titles on the first pages.
 * Detect repeated raw provider pages instead of using SQLite insertion counts.
 * This class is independent of Android and deliberately cheap on the UI thread.
 */
class VodPageTracker(private val maxPages:Int=10000) {
    private var lastRawPage:String?=null
    private var repeats=0
    fun exhausted(page:Int, rawPage:String, providerHasMore:Boolean):Boolean {
        if(rawPage.isNotBlank()) {
            repeats=if(rawPage==lastRawPage) repeats+1 else 0
            lastRawPage=rawPage
        }
        return !providerHasMore || repeats>=2 || page>=maxPages
    }
}
