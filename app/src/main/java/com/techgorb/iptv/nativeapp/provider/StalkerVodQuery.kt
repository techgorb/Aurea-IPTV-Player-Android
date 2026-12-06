package com.techgorb.iptv.nativeapp.provider

/** MAG/Ministra VOD requests observed in a redacted provider capture.
 * Live TV uses a DIFFERENT API contract and must not use this query builder.
 */
object StalkerVodQuery {
    fun dual(category:String,page:Int):Map<String,String> = linkedMapOf(
        "genre" to category, "category" to category, "sortby" to "", "p" to page.toString())
    fun wildcard(page:Int):Map<String,String> = linkedMapOf(
        "category" to "*", "genre" to "*", "sortby" to "", "p" to page.toString())
    fun searchDual(category:String,page:Int,search:String):Map<String,String> {
        require(page >= 1)
        return linkedMapOf(
            "category" to category,
            "genre" to category,
            "search" to search.trim(),
            "sortby" to "name",
            "p" to page.toString()
        )
    }
    fun catalog(category: String, page: Int, search: String? = null): Map<String,String> {
        require(page >= 1)
        val params = linkedMapOf(
            "category" to (if(search != null && search.isNotBlank()) category.ifBlank { "0" } else category.takeUnless { it == "*" || it.isBlank() } ?: "0")
        )
        if (search != null && search.isNotBlank()) {
            params["search"] = search.trim()
            params["sortby"] = "name"
        } else {
            params["genre"] = "0"
            params["sortby"] = ""
        }
        params["p"] = page.toString()
        return params
    }
}
