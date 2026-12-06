package com.techgorb.iptv.nativeapp.ui

import com.techgorb.iptv.nativeapp.data.Category

/** Keep restricted genres at the end, not hidden. Parental rules are separate. */
object CategoryOrdering {
    const val RECENT="__recent_played__"
    private val adultRegex=Regex("(?:^|[^a-z0-9])(?:adult|xxx|porn|erotic|18\\+|18plus|sex)(?:$|[^a-z0-9])",RegexOption.IGNORE_CASE)
    fun isAdult(name:String):Boolean=adultRegex.containsMatchIn(name)
    fun order(categories:List<Category>):List<Category> = categories.sortedWith(
        compareBy<Category> { if(it.id==RECENT) -2 else if(it.id=="*") -1 else if(isAdult(it.name)) 1 else 0 }
            .thenBy { if(it.id==RECENT || it.id=="*") "" else it.name.lowercase() }
    )
}
