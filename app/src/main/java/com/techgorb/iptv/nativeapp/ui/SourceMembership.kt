package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.data.Category

/** Provider-independent source filtering. Null selection means initial default ALL;
 * an empty explicit selection means no content, not a silent fallback. */
object SourceMembership {
    fun visibleIds(enabled:Set<Long>,chosen:Set<Long>?):Set<Long> =
        if(chosen==null)enabled else chosen.intersect(enabled)
    fun categoryKey(category:Category):String =
        "${category.sourceId}|${category.kind.name}|${category.id}"
}
