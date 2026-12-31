package com.techgorb.iptv.nativeapp.provider

import com.techgorb.iptv.nativeapp.data.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import java.net.URI
import java.util.TimeZone
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A Stalker module is a provider route, NOT a movie/series label.
 * Distinct modules may reuse a numeric category ID for unrelated content.
 * The route is stored in existing category IDs, avoiding a destructive schema rewrite.
 */
object StalkerVodRoute {
    private val modules = setOf("vod", "movie", "series")
    fun key(module:String, category:String):String =
        if(module in modules && category.isNotBlank() && category!="*" && category!="0")
            "$module::$category" else category
    fun decode(category:String):Pair<String?,String> {
        val separator=category.indexOf("::")
        if(separator<0)return null to category
        val module=category.substring(0,separator)
        return if(module in modules)module to category.substring(separator+2) else null to category
    }
}

/** Stalker portal adapter: keep Live TV stable, load VOD in bounded pages on demand. */
class StalkerProvider(private val source: Source) {
    private val agent = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
    private data class Session(val endpoint:String,val token:String,
        val establishedAtNanos:Long=System.nanoTime())
    private fun stale(session:Session?):Boolean = session==null ||
        (System.nanoTime()-session.establishedAtNanos) > java.util.concurrent.TimeUnit.MINUTES.toNanos(45)
    private class ExpiredSessionResponse:IOException("Stalker session needs refreshing")
    private class UnsupportedAction(type:String,action:String):IOException("Stalker $type $action: not offered by this portal")
    private val unsupportedActions=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var activeSession:Session? = null
    private val authMutex=Mutex()
    private fun headersFor(token:String=""):Map<String,String> = buildMap {
        put("User-Agent",agent)
        put("X-User-Agent","Model: MAG250; Link: WiFi")
        put("Cookie","mac=${source.mac}; stb_lang=en; timezone=${TimeZone.getDefault().id}")
        if(token.isNotBlank())put("Authorization","Bearer $token")
    }
    private val headers:Map<String,String> get()=headersFor(activeSession?.token.orEmpty())
    companion object {
        private val sharedSessions=mutableMapOf<Long,Pair<Source,StalkerProvider>>()
        /** All screens use one handshake per unchanged source in this process. */
        fun shared(source:Source):StalkerProvider = synchronized(sharedSessions) {
            val current=sharedSessions[source.id]
            if(current?.first==source)current.second
            else StalkerProvider(source).also {sharedSessions[source.id]=source to it}
        }
        fun forget(sourceId:Long){synchronized(sharedSessions){sharedSessions.remove(sourceId)}}
    }
    private fun query(params: Map<String,String>): String = params.entries.joinToString("&") { (k,v) -> "${Network.encode(k)}=${Network.encode(v)}" }

    // Restore the pre-2.9 MAG/STB landing-page probe and endpoint priority.
    // On failure, retain the improved anonymous multi-hop resolver introduced
    // in 2.9.5 and 2.9.6. Never replace the saved user-entered alias.
    private suspend fun candidates(): List<String> {
        val entered = Network.normalize(source.server)
        val uri = try { URI(entered) } catch (_:Exception) { throw IOException("Invalid Stalker portal URL") }
        val host = "${uri.scheme}://${uri.rawAuthority}"
        val paths = listOf(
            "/portal.php", "/server/load.php", "/stalker_portal/server/load.php",
            "/stalker_portal/portal.php", "/c/portal.php", "/c/server/load.php", "/load.php"
        )
        val bases = linkedSetOf<String>()
        fun addBase(raw: String) {
            var base = Network.normalize(raw).substringBefore('?').substringBefore('#').trimEnd('/')
            // Remove URL suffixes repeatedly: .../stalker_portal/c/ => .../stalker_portal
            do {
                val old = base
                base = base.replace(Regex("/(?:c|portal\\.php|server/load\\.php|load\\.php)$", RegexOption.IGNORE_CASE), "")
                if (old == base) break
            } while (true)
            if (base.isNotBlank()) bases.add(base)
        }
        // Priority: the location indicated by HTTP redirects, then typed URL,
        // then the conventional Mag/Ministra portal locations.
        val redirectBases = linkedSetOf<String>()
        val probes=if(entered.endsWith(".php",true)) listOf(entered) else
            listOf(entered, entered.trimEnd('/') + "/c/")
        probes.forEach { probe ->
            try { redirectBases.addAll(Network.portalRedirectTargets(probe, headers, source.followRedirects, source.allowInsecureHttp)) } catch (e:Exception) {if(e is CancellationException)throw e}
        }
        redirectBases.forEach(::addBase)
        addBase(entered)
        addBase(host)
        addBase("$host/stalker_portal")
        val resolved = linkedSetOf<String>()
        if (entered.endsWith(".php", true)) resolved.add(entered)
        for (base in bases) for (path in paths) resolved.add(base + path)
        return resolved.toList()
    }

    private fun safeStatus(error: Exception?): String = when {
        error == null -> "empty"
        authorizationError(error) -> "authorization"
        error.message.orEmpty().contains("HTTP 5") -> "server_error"
        error.message.orEmpty().contains("HTTP 4") -> "http_error"
        error.message.orEmpty().contains("timeout", true) -> "timeout"
        else -> "request_error"
    }

    private fun authorizationError(error: Throwable): Boolean {
        val message=error.message.orEmpty()
        return listOf("authorization", "unauthorized", "access denied", "invalid token", "HTTP 401", "HTTP 403", "session expired", "token expired", "login required")
            .any {message.contains(it,ignoreCase=true)}
    }
    private suspend fun requestCurrent(type:String,action:String,extra:Map<String,String>): JSONObject {
        val params=mapOf("type" to type,"action" to action,"JsHttpRequest" to "1-xml")+extra
        val session=activeSession ?: throw IOException("Stalker session unavailable")
        val response=Network.json("${session.endpoint}?${query(params)}",headersFor(session.token),"Stalker $action",source.followRedirects,source.allowInsecureHttp)
        val js=response.opt("js")
        // Most Stalker API actions require a js payload. An invalidated MAG
        // session frequently responds with js:false rather than HTTP 401.
        // An unsupported short-EPG action may legitimately return js:false;
        // do not re-login for every highlighted Live channel without EPG.
        if(type!="stb" && action!="get_short_epg" &&
            (js==false || js==null || js==JSONObject.NULL)) {
            // js:false is also how a portal says "no such section" (e.g. type=movie / series on
            // portals that keep both under vod). Logging in again for those cost ~1.5 s per request
            // (5-6 extra requests each): only a session older than two minutes is treated as expired,
            // and an action that still fails right after a fresh login is not retried again.
            val young=System.nanoTime()-session.establishedAtNanos < java.util.concurrent.TimeUnit.MINUTES.toNanos(2)
            if(young || "$type/$action" in unsupportedActions) throw UnsupportedAction(type,action)
            throw ExpiredSessionResponse()
        }
        val text=when(js) {
            is String -> js
            is JSONObject -> listOf(js.optString("error"), js.optString("message"))
                .firstOrNull { it.isNotBlank() }.orEmpty()
            else -> ""
        }
        if(listOf("authorization", "unauthorized", "access denied", "invalid token", "not authorized", "session expired", "token expired", "login required")
                .any {text.contains(it,true)}) {
            throw ProviderAuthException("Stalker $action: provider rejected authorization")
        }
        return response
    }
    /** Subscription end from get_main_info (epoch ms), 0 when the portal doesn't say. */
    suspend fun accountExpiry():Long {
        val js=runCatching { call("account_info","get_main_info").optJSONObject("js") }.getOrNull() ?: return 0L
        val raw=listOf("end_date","expire_billing_date","phone","expire_date").map { js.optString(it) }
            .firstOrNull { Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(it) } ?: return 0L
        val date=Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(raw) ?: return 0L
        return runCatching {
            java.util.Calendar.getInstance().apply {
                clear(); set(date.groupValues[1].toInt(), date.groupValues[2].toInt()-1, date.groupValues[3].toInt(), 23, 59)
            }.timeInMillis
        }.getOrDefault(0L)
    }

    /** Portal requests slower than 1.5 s go to the app log (action and time only). */
    private suspend fun call(type:String,action:String,extra:Map<String,String> = emptyMap()): JSONObject {
        val started=System.currentTimeMillis()
        try { return callInner(type,action,extra) }
        finally {
            val took=System.currentTimeMillis()-started
            if(took>1_500L) com.techgorb.iptv.nativeapp.data.AppLog.recordApp("PORTAL","SLOW_PORTAL_REQUEST",
                "type=$type action=$action page=${extra["p"].orEmpty()} tookMs=$took")
        }
    }

    private suspend fun callInner(type:String,action:String,extra:Map<String,String> = emptyMap()): JSONObject {
        if(stale(activeSession))authMutex.withLock {
            if(stale(activeSession))authenticateLocked()
        }
        val originalToken=activeSession?.token.orEmpty()
        return try {
            requestCurrent(type,action,extra)
        } catch(first:Exception) {
            if(first is CancellationException)throw first
            // One retry for stale sessions, including HTML/empty replies from
            // portals that do not send a conventional HTTP authorization code.
            val malformed=first.message.orEmpty()
            val sessionFailure=first is ExpiredSessionResponse || authorizationError(first) ||
                malformed.contains("HTML page",true) ||
                malformed.contains("empty response",true) ||
                malformed.contains("non-JSON API response",true)
            if(type=="stb" || !sessionFailure) throw first
            try {
                // Concurrent 401s share a single refresh, and do not clobber
                // the freshly updated token with a second handshake.
                authMutex.withLock {if(activeSession?.token==originalToken)authenticateLocked()}
                requestCurrent(type,action,extra)
            } catch(second:Exception) {
                if(second is CancellationException)throw second
                if(second is UnsupportedAction) { unsupportedActions.add("$type/$action"); throw second }
                if(second is ProviderAuthException)throw second
                throw IOException("Stalker $action: request failed after a fresh portal login",second)
            }
        }
    }
    suspend fun authenticate() = authMutex.withLock {authenticateLocked()}
    /** Probe new candidates locally, publish endpoint + token together only after
     * the profile is accepted. Other requests can keep using the prior session. */
    private suspend fun authenticateLocked() {
        var authorizationRejected=false
        var handshakeTokenReceived=false
        var profileRejected=false
        // A new login goes straight to the address that worked last time; the portal address
        // probes (landing pages, other paths: 5-6 requests) run only when that fails.
        val known=activeSession?.endpoint
        for(pass in 0..1) {
        val order=if(pass==0) listOfNotNull(known) else candidates().filter { it!=known }
        for(api in order) {
            try {
                val reply=Network.json("$api?type=stb&action=handshake&token=&JsHttpRequest=1-xml",
                    headersFor(),"Stalker handshake",source.followRedirects,source.allowInsecureHttp)
                val js=reply.opt("js")
                if(js is String && listOf("authorization","unauthorized","access denied")
                    .any {js.contains(it,true)}) {authorizationRejected=true;continue}
                val key=reply.optJSONObject("js")?.optString("token").orEmpty()
                if(key.isBlank())continue
                handshakeTokenReceived=true
                try {
                    val params=mapOf("type" to "stb","action" to "get_profile",
                        "JsHttpRequest" to "1-xml","hd" to "1",
                        "ver" to "ImageDescription: 0.2.18-r23-250","num_banks" to "2")
                    val profile=Network.json("$api?${query(params)}",headersFor(key),"Stalker profile",source.followRedirects,source.allowInsecureHttp)
                    val response=profile.opt("js")
                    val error=when(response) {
                        is String -> response
                        is JSONObject -> response.optString("error")+" "+response.optString("message")
                        else -> ""
                    }
                    if(listOf("authorization","unauthorized","access denied","invalid token","not authorized")
                        .any {error.contains(it,true)})throw ProviderAuthException("Stalker authorization rejected")
                    if(response==false || response==JSONObject.NULL || response==null)
                        throw IOException("Stalker profile unavailable")
                    activeSession=Session(api,key)
                    return
                } catch(e:Exception) {
                    if(e is CancellationException)throw e
                    profileRejected=true
                    if(authorizationError(e))authorizationRejected=true
                }
            } catch(e:Exception) {
                if(e is CancellationException)throw e
                if(authorizationError(e))authorizationRejected=true
            }
        }
        }
        }
        if(authorizationRejected)
            throw ProviderAuthException("Stalker API reached, but authorization was rejected")
        if(handshakeTokenReceived && profileRejected)
            throw ProviderAuthException("Stalker handshake succeeded but the registered STB profile was rejected")
        throw IOException("No valid Stalker handshake found. Check the portal hostname and provider access")
    }
    private fun records(reply:JSONObject): JSONArray {
        fun fromObject(obj: JSONObject): JSONArray? {
            return obj.optJSONArray("data") ?: obj.optJSONArray("items") ?: obj.optJSONArray("results")
                ?: obj.optJSONArray("genres") ?: obj.optJSONArray("categories") ?: obj.optJSONArray("rows")
                ?: obj.optJSONObject("data")?.let { nested ->
                    nested.optJSONArray("data") ?: nested.optJSONArray("items") ?: nested.optJSONArray("genres") ?: nested.optJSONArray("categories")
                } ?: obj.optJSONObject("result")?.let { nested ->
                    nested.optJSONArray("data") ?: nested.optJSONArray("items") ?: nested.optJSONArray("genres")
                } ?: if (obj.optString("id").isNotBlank() || obj.optString("category_id").isNotBlank()) JSONArray().put(obj) else null
        }
        return when(val js=reply.opt("js")) {
            is JSONArray -> js
            is JSONObject -> fromObject(js) ?: JSONArray()
            is String -> runCatching {
                val trimmed=js.trim()
                if(trimmed.startsWith("[")) JSONArray(trimmed)
                else if(trimmed.startsWith("{")) fromObject(JSONObject(trimmed)) ?: JSONArray()
                else JSONArray()
            }.getOrDefault(JSONArray())
            else -> JSONArray()
        }
    }
    /** Ministra/Stalker short EPG. Provider may return no data or reject the action. */
    suspend fun shortEpg(channelId:String,limit:Int=12):List<EpgProgram> {
        val reply=call("itv","get_short_epg",mapOf("ch_id" to channelId,"size" to limit.coerceIn(1,24).toString()))
        return EpgParser.parse(channelId,reply)
    }
    suspend fun liveCategories(): List<Category> {
        var lastError: Exception? = null
        // get_genres is the normal Ministra route. Some portals expose the
        // same directory through get_categories instead, as older Aurea builds
        // tolerated. Only fall back when the first route has no usable rows.
        for (action in listOf("get_genres", "get_categories")) {
            try {
                val arr = records(call("itv", action))
                val parsed = (0 until arr.length()).mapNotNull { i ->
                    val c=arr.optJSONObject(i) ?: return@mapNotNull null
                    val id=listOf("id","genre_id","category_id","tv_genre_id","cat_id").firstNotNullOfOrNull { field ->
                        c.optString(field).trim().takeIf { it.isNotBlank() && it!="null" }
                    } ?: return@mapNotNull null
                    if(id=="*" || id=="0") return@mapNotNull null
                    val name=listOf("title","name","category_name","genre_name","description").firstNotNullOfOrNull { field ->
                        c.optString(field).trim().takeIf { it.isNotBlank() && it!="null" }
                    } ?: id
                    Category(id,name,Kind.LIVE)
                }.distinctBy { it.id }
                if (parsed.isNotEmpty()) return parsed
            } catch (error: Exception) {
                if(error is CancellationException) throw error
                lastError = error
            }
        }
        if (lastError != null) throw IOException("Stalker Live category directory was unavailable", lastError)
        return emptyList()
    }
    private fun liveGenre(row:JSONObject, fallback:String="0"):String {
        for(field in listOf("tv_genre_id","genre_id","genre","category_id","cat_id","category")) {
            val raw=row.opt(field)
            val value=when(raw) {
                is String, is Number -> raw.toString().trim()
                is JSONObject -> listOf("id","genre_id","category_id").firstNotNullOfOrNull { raw.optString(it).trim().takeIf(String::isNotBlank) }.orEmpty()
                else -> ""
            }
            if(value.isNotBlank() && value!="null" && value!="0" && value!="*")return value
        }
        return fallback
    }
    private fun parse(arr:JSONArray,categories:Map<String,String>,fallbackGenre:String="0"):List<MediaEntry> = (0 until arr.length()).mapNotNull { i ->
        val c=arr.optJSONObject(i) ?: return@mapNotNull null
        val id=c.optString("id").trim();if(id.isBlank() || id=="null") return@mapNotNull null
        val genre=liveGenre(c,fallbackGenre)
        val label=categories[genre] ?: c.optString("genre_name").takeIf { it.isNotBlank() }
            ?: if(genre=="0" || genre.isBlank()) "Other" else "Group $genre"
        MediaEntry(source.id,id,Kind.LIVE,genre,label,c.optString("name",c.optString("title","Channel $id")),c.optString("cmd",""),c.optString("logo",c.optString("icon","")),epgId=c.optString("xmltv_id",c.optString("epg_channel_id","")),
            // Only the portal's adult flag is kept for channels (Kids profiles hide them).
            stalkerMeta=if(c.optString("censored")=="1") "{\"censored\":\"1\"}" else "")
    }
    // An ordered-list response also tells us the server's total and page size.
    private data class Page(val entries: JSONArray, val total: Int, val perPage: Int)

    private suspend fun orderedPage(genre: String, page: Int): Page {
        // Both fields are required for compatibility with several Stalker variants.
        val result = call("itv", "get_ordered_list", mapOf(
            "genre" to genre, "category" to genre, "p" to page.toString()
        ))
        val obj = result.optJSONObject("js")
        return Page(records(result), obj?.optInt("total_items",0) ?: 0,
            obj?.optInt("max_page_items",0) ?: 0)
    }

    private suspend fun orderedChannels(genre: String, categoryNames: Map<String,String>): List<MediaEntry> {
        val first = orderedPage(genre, 1)
        val firstRows = parse(first.entries, categoryNames, genre)
        if (firstRows.isEmpty()) return emptyList()
        val result = LinkedHashMap<String,MediaEntry>()
        firstRows.forEach { result[it.id]=it }
        val pageSize = first.perPage.takeIf { it>0 } ?: first.entries.length()
        // A portal can report a large catalog. Only read enough pages to cover
        // the reported total, and stop if the server starts repeating old rows.
        val plannedPages = if (first.total>0 && pageSize>0) {
            ((first.total.toLong()+pageSize-1)/pageSize).coerceAtMost(3000L).toInt()
        } else 3000
        for (page in 2..plannedPages) {
            val next = try { orderedPage(genre,page) } catch (e:Exception) {
                if(e is CancellationException)throw e
                // A single late page error must not throw away the pages loaded.
                if (result.isNotEmpty()) break else throw e
            }
            val batch = parse(next.entries,categoryNames,genre)
            if(batch.isEmpty()) break
            val before=result.size
            batch.forEach {result[it.id]=it}
            if(result.size==before || (first.total>0 && result.size>=first.total)) break
            if(first.total<=0 && next.entries.length()<pageSize) break
        }
        return result.values.toList()
    }

    suspend fun channels(preloadedCategories:List<Category> = emptyList()):List<MediaEntry> {
        // Retrieve the genre directory independently from the channel list.
        // Several portals return a valid get_all_channels payload but omit its
        // tv_genre_id fields; category-scoped paging is then required to retain
        // the provider's real groups instead of showing one unclassified list.
        var genreError:Exception?=null
        val categoryRows=if(preloadedCategories.isNotEmpty()) preloadedCategories else try {
            liveCategories()
        } catch(error:Exception) {
            if(error is CancellationException)throw error
            genreError=error
            emptyList()
        }
        val categoryNames=categoryRows.associate {it.id to it.name}
        var allError: Exception? = null
        val all = try { records(call("itv","get_all_channels")) }
                  catch (e:Exception) { if(e is CancellationException)throw e;allError=e; JSONArray() }
        val allRows=parse(all,categoryNames).distinctBy {it.id}
        val allHasGroups=allRows.any {it.categoryId.isNotBlank() && it.categoryId!="0" && it.categoryId!="*"}
        if(allRows.isNotEmpty() && allHasGroups) return allRows

        // Wildcard paging is the broadest compatible Stalker route. Keep it
        // when it carries category IDs, otherwise use it only as a fallback
        // after trying the actual get_genres IDs below.
        var wildcardError:Exception?=null
        val wildcard=try { orderedChannels("*",categoryNames) }
                     catch(e:Exception) {if(e is CancellationException)throw e;wildcardError=e;emptyList()}
        val wildcardHasGroups=wildcard.any {it.categoryId.isNotBlank() && it.categoryId!="0" && it.categoryId!="*"}
        if(wildcard.isNotEmpty() && (wildcardHasGroups || categoryRows.isEmpty())) return wildcard

        val rows=LinkedHashMap<String,MediaEntry>()
        // Retain rows from global endpoints even if they were unclassified;
        // a category-page result with the same ID will replace the generic row.
        allRows.forEach {rows[it.id]=it}
        wildcard.forEach {rows[it.id]=it}
        for(category in categoryRows) {
            try {
                orderedChannels(category.id,categoryNames).forEach { row ->
                    // Some forks omit genre fields on category-scoped results;
                    // orderedChannels supplies the requested genre as a safe fallback.
                    rows[row.id]=row
                }
            } catch(error:Exception) {
                if(error is CancellationException)throw error
                // One unavailable genre must not hide other working categories.
            }
        }
        val hasCategorizedRows=rows.values.any {it.categoryId.isNotBlank() && it.categoryId!="0" && it.categoryId!="*"}
        if(rows.isNotEmpty() && (hasCategorizedRows || categoryRows.isEmpty())) return rows.values.toList()
        if(wildcard.isNotEmpty()) return wildcard
        if(allRows.isNotEmpty()) return allRows

        val cause=wildcardError ?: allError ?: genreError
        val detail=when {
            listOfNotNull(allError,wildcardError,genreError).any {authorizationError(it)} ->
                "Some Stalker catalog requests were rejected by the portal."
            categoryRows.isNotEmpty() -> "Stalker categories were returned, but no channels could be loaded from them."
            else -> "No channels were returned by the standard catalog endpoints."
        }
        val summary="get_all_channels=${safeStatus(allError)}; " +
            "get_ordered_list(*)=${safeStatus(wildcardError)}; " +
            "get_genres=${safeStatus(genreError)}"
        throw IOException("$detail Tried get_all_channels, wildcard get_ordered_list, then category paging. [$summary]",cause)
    }

    // VOD is deliberately independent of the proven Live TV adapter above.
    // Native catalog paging: fetch one provider page at a time, never the whole VOD library.
    data class VodBatch(
        val entries: List<MediaEntry>, val hasMore: Boolean,
        // Fingerprint the raw provider page, not only rows newly inserted in SQLite.
        // Existing cached rows are NOT evidence that the portal has reached its end.
        val serverPageSignature: String = "",
        val providerTotal: Int = 0,
        val providerPageSize: Int = 0,
        /** All media types present on the downloaded page; routing never discards
         * an opposite-kind title merely because the user opened Movies/Series. */
        val observed: List<MediaEntry> = entries
    )
    // A portal may expose a dedicated Series module AND mixed VOD series.
    // Never lock an entire section to the first module that returns a title.
    private val workingModules=object:LinkedHashMap<String,List<String>>(128,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,List<String>>?):Boolean = size>128
    }
    private fun isTrue(value: Any?): Boolean = value == true ||
        value?.toString()?.equals("true",true)==true || value?.toString()=="1"
    private fun arrayValue(raw:Any?):JSONArray? = when(raw) {
        is JSONArray -> raw
        is String -> raw.trim().takeIf {it.startsWith("[")}?.let {runCatching {JSONArray(it)}.getOrNull()}
        else -> null
    }
    private fun objectValue(raw:Any?):JSONObject? = when(raw) {
        is JSONObject -> raw
        is String -> raw.trim().takeIf {it.startsWith("{")}?.let {runCatching {JSONObject(it)}.getOrNull()}
        else -> null
    }
    private fun isSeriesRow(v:JSONObject, module:String):Boolean = module == "series" ||
        isTrue(v.opt("is_series")) || isTrue(v.opt("is_serial")) ||
        arrayValue(v.opt("series"))?.length()?.let {it>0} == true ||
        objectValue(v.opt("seasons"))?.keys()?.hasNext()==true ||
        listOf("type","media_type","stream_type","stalker_type").any { field ->
            val type=v.optString(field).lowercase()
            type.contains("series") || type.contains("serial") || type=="show"
        } || (v.optInt("series_number",0)>0 && v.optString("cmd").isBlank())

    // The primary format is the capture-style query. The v40 app also used
    // genre=id + category=id, and some older portals accept only that variant.
    // Learn per module so subsequent pages don't repeat failed probes.
    private val workingQueries=object:LinkedHashMap<String,String>(128,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,String>?):Boolean = size>128
    }
    /** A single VOD row can carry a primary and multiple secondary category IDs.
     * Some portals return a row for category N while
     * category_id refers to another category. Never reject those valid pages.
     */
    private fun rawCategoryIds(row:JSONObject):List<String> {
        val ids=LinkedHashSet<String>()
        for(field in listOf("category_id", "category_id_1", "category_id_2", "category_id_3", "category_id_4",
            "category", "cat_id", "genre_id", "genres", "genre_ids", "category_ids")) {
            val raw=row.opt(field)
            when(raw) {
                is JSONArray -> for(i in 0 until raw.length())raw.opt(i)?.toString().orEmpty().trim()
                    .takeIf {it.isNotBlank() && it!="null" && it!="0" && it!="*"}?.let(ids::add)
                is String -> raw.trim().let { value ->
                    if(value.startsWith("["))runCatching {JSONArray(value)}.getOrNull()?.let {arr ->
                        for(i in 0 until arr.length())arr.opt(i)?.toString().orEmpty().trim()
                            .takeIf {it.isNotBlank() && it!="null" && it!="0" && it!="*"}?.let(ids::add)
                    } else value.split(',', ';').map {it.trim()}
                        .filter {it.isNotBlank() && it!="null" && it!="0" && it!="*"}.forEach(ids::add)
                }
                is Number -> raw.toString().takeIf {it!="0"}?.let(ids::add)
            }
        }
        return ids.toList()
    }
    private fun pageMatchQuality(rows:JSONArray,category:String):Int {
        if(category=="0" || category=="*")return 2
        var explicit=0;var matches=0
        for(i in 0 until minOf(rows.length(),20)) {
            val row=rows.optJSONObject(i) ?: continue
            val ids=rawCategoryIds(row)
            if(ids.isNotEmpty()) {explicit++;if(category in ids)matches++}
        }
        return when {
            explicit==0 || matches==explicit -> 2
            matches>0 -> 1
            else -> 0
        }
    }

    private suspend fun vodOrdered(module:String,genre:String,page:Int,extra:Map<String,String> = emptyMap()):Page {
        val (_,category)=StalkerVodRoute.decode(genre)
        val searching=extra["search"]?.isNotBlank()==true
        // Search and category paging have different request contracts. Remember
        // the successful search variant separately so page 2+ does not replay
        // every probe (which caused duplicate requests and flaky paging).
        val key=if(searching) "search:$module:$category" else "$module:$category"
        val remembered=synchronized(workingQueries) {workingQueries[key]}
        val modes=if(searching) {
            if(page>1 && remembered in listOf("search","search-dual","search-wildcard")) listOf(remembered!!)
            else listOf("search","search-dual","search-wildcard")
        } else (listOfNotNull(remembered)+listOf("capture","dual","wildcard")).distinct()
        var lastError:Exception?=null
        var accepted:Page?=null
        var partial:Page?=null
        for(mode in modes) {
            if(mode=="wildcard" && category!="*" && category!="0")continue
            val params=when(mode) {
                "search" -> StalkerVodQuery.catalog(category,page,extra.getValue("search"))
                "search-dual" -> StalkerVodQuery.searchDual(category,page,extra.getValue("search"))
                "search-wildcard" -> StalkerVodQuery.searchDual("*",page,extra.getValue("search"))
                "dual" -> StalkerVodQuery.dual(category,page)
                "wildcard" -> StalkerVodQuery.wildcard(page)
                else -> StalkerVodQuery.catalog(category,page)
            }
            val result=try {call(module,"get_ordered_list",params)}catch(e:Exception) {
                if(e is CancellationException)throw e
                lastError=e;continue
            }
            val js=result.optJSONObject("js")
            val candidate=Page(records(result),js?.optInt("total_items",0) ?: 0,
                js?.optInt("max_page_items",0) ?: 0)
            val quality=pageMatchQuality(candidate.entries,category)
            if(candidate.entries.length()>0 && quality==2) {
                val queryMatches = if (!searching) true else {
                    val terms = extra.getValue("search").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    (0 until candidate.entries.length()).any { index ->
                        val name = candidate.entries.optJSONObject(index)?.optString("name")?.ifBlank {
                            candidate.entries.optJSONObject(index)?.optString("title").orEmpty()
                        }.orEmpty()
                        terms.all { name.contains(it, ignoreCase = true) }
                    }
                }
                if(queryMatches) {
                    synchronized(workingQueries) {workingQueries[key]=mode}
                    return candidate
                }
                // Some forks ignore search= and return a normal catalogue page.
                // Keep it as a bounded client-filter fallback, but probe the
                // other known parameter contracts before accepting it.
                if (partial == null) partial = candidate
            }
            // A few providers return an unfiltered page interspersed with
            // the requested category. Prefer an exact format if one works;
            // otherwise retain the matching rows but filter in vodEntries.
            if(quality==1 && partial==null)partial=candidate
            // An empty response is not necessarily terminal for a module that
            // supports a different request contract. Try at most the bounded
            // variants on page one; never probe across the entire library.
            if(candidate.entries.length()==0 && accepted==null)accepted=candidate
            if(page>1 && remembered==mode) return candidate
        }
        if(partial!=null)return partial
        if(accepted!=null)return accepted
        // Several portals answer invalid category filters with the global VOD
        // page. Never persist that page under the selected category.
        if(lastError!=null)throw lastError
        return Page(JSONArray(),0,0)
    }
    private fun metadata(v:JSONObject,module:String):String {
        val meta=JSONObject()
        meta.put("module",module)
        for (field in listOf("id","movie_id","video_id","file_id","episode_id","season_id","series_id","cmd","path","is_series","is_serial","has_files","series_count","series_number","episode_number","number",
            "description","descr","plot","plot_outline","overview","year","release_date","released",
            "rating","rating_imdb","imdb_rating","genres_str","genres","genre",
            "actors","cast","director","directors","language","lang","original_language",
            "tmdb_id","tmdb","tmdbid","imdb_id","imdb","imdbid","original_title","original_name",
            "duration","time","runtime","backdrop","backdrop_path",
            "added","added_at","created_at","date_added","created",
            "fanart","background","screenshot_uri","censored","is_adult")) {
            v.opt(field)?.let { meta.put(field,it) }
        }
        arrayValue(v.opt("series"))?.let { meta.put("series",it) }
        objectValue(v.opt("seasons"))?.let { meta.put("seasons",it) }
        // Copy selected detail fields only. Full nested provider payloads can
        // contain large objects and should not inflate every cached poster.
        objectValue(v.opt("info"))?.let {info ->
            for (field in listOf("description","descr","plot","plot_outline","overview","year","release_date","released","rating","rating_imdb",
                "actors","cast","director","directors","genres_str","genres","genre","language","lang","original_language",
                "tmdb_id","tmdb","tmdbid","imdb_id","imdb","imdbid","original_title","original_name",
                "backdrop","backdrop_path","duration","time","runtime")) {
                if(meta.opt(field)==null) info.opt(field)?.let {meta.put(field,it)}
            }
        }
        return meta.toString()
    }
    private fun artworkUrl(raw:String):String {
        if(raw.isBlank())return ""
        if(raw.startsWith("https://") || raw.startsWith("http://"))return raw
        val base=runCatching {URI(activeSession?.endpoint ?: Network.normalize(source.server))}.getOrNull() ?: return ""
        return try {
            val resolved=if(raw.startsWith("//")) "${base.scheme}:$raw" else base.resolve(raw).toString()
            if(resolved.startsWith("http://") || resolved.startsWith("https://"))resolved else ""
        } catch (_:Exception) {""}
    }
    private fun providerRowId(row:JSONObject):String? = listOf(
        "id","movie_id","video_id","file_id","episode_id"
    ).firstNotNullOfOrNull { field ->
        row.optString(field).trim().takeIf { it.isNotBlank() && it!="null" && it!="0" }
    }

    private fun vodEntries(module:String, rows:JSONArray, names:Map<String,String>, filter:Kind, requestedCategory:String="*"):List<MediaEntry> {
        val results=ArrayList<MediaEntry>(rows.length())
        val (_,rawRequested)=StalkerVodRoute.decode(requestedCategory)
        for(i in 0 until rows.length()) {
            val v=rows.optJSONObject(i) ?: continue
            // Some Stalker forks expose a playable file_id but omit id/movie_id.
            // Diagnostics and playback already recognize file_id; catalogue parsing
            // must use the same identity fallback or it silently drops valid rows.
            val id=providerRowId(v) ?: continue
            val kind=if(isSeriesRow(v,module))Kind.SERIES else Kind.MOVIE
            if(kind!=filter)continue
            val reportedIds=rawCategoryIds(v)
            val scoped=rawRequested!="*" && rawRequested!="0"
            // Only claim the requested category when the row explicitly belongs
            // to it, or when the portal omits category metadata altogether.
            if(scoped && reportedIds.isNotEmpty() && rawRequested !in reportedIds)continue
            val selected=if(scoped)rawRequested else reportedIds.firstOrNull() ?: "0"
            val routes=(reportedIds+listOf(selected)).distinct()
                .filter {it!="0" && it!="*"}
                .map {StalkerVodRoute.key(module,it)}
            val primary=StalkerVodRoute.key(module,selected)
            val cover=v.optString("screenshot_uri",v.optString("cover",v.optString("logo","")))
            results.add(MediaEntry(source.id,id,kind,primary,
                names[primary] ?: names[selected] ?: if(selected=="0")"Other" else "Group $selected",
                v.optString("name",v.optString("title","Untitled")),v.optString("cmd",""),artworkUrl(cover),
                stalkerMeta=metadata(v,module),uid="$module::$id",
                extraCategoryIds=routes.filter {it!=primary},
                providerAddedAt=ProviderAddedDate.parse(listOf("added","added_at","date_added","created_at","created")
                    .firstNotNullOfOrNull { key -> v.optString(key).takeIf { it.isNotBlank() && it!="null" } })) )
        }
        return results
    }
    private suspend fun categoriesFromModule(module:String,kind:Kind):List<Category> {
        for(action in listOf("get_categories","get_genres")) {
            val array=try {records(call(module,action))}catch(e:Exception) {
                if(e is CancellationException)throw e
                continue
            }
            val result=(0 until array.length()).mapNotNull {i ->
                val c=array.optJSONObject(i) ?: return@mapNotNull null
                val rawId=c.optString("id",c.optString("category_id"))
                if(rawId.isBlank() || rawId=="*" || rawId=="0")null else {
                    val explicitType=listOf("stalker_type","media_type","content_type","type")
                        .map {field -> c.optString(field).lowercase()}
                        .firstOrNull {it.contains("series") || it.contains("serial") || it=="show"} 
                    // The first non-blank name field (some portals send an empty "title").
                    val name=listOf("title","name","category_name","genre_name","description").firstNotNullOfOrNull { field ->
                        c.optString(field).trim().takeIf { it.isNotBlank() && it!="null" }
                    } ?: "Group $rawId"
                    Category(StalkerVodRoute.key(module,rawId),name,
                        if(module=="series" || explicitType!=null)Kind.SERIES else kind)
                }
            }.distinctBy {it.id}
            if(result.isNotEmpty())return result
        }
        return emptyList()
    }
    suspend fun vodCategories(kind:Kind):List<Category> {
        require(kind!=Kind.LIVE)
        val modules=if(kind==Kind.MOVIE)listOf("vod","movie") else listOf("series","vod","movie")
        return modules.flatMap {categoriesFromModule(it,kind)}.distinctBy {it.id}
    }
    data class CategorySource(val module:String,val categories:List<Category>)
    suspend fun catalogCategorySources():List<CategorySource> =
        listOf("vod","movie","series").mapNotNull {module ->
            val kind=if(module=="series")Kind.SERIES else Kind.MOVIE
            val categories=categoriesFromModule(module,kind)
            if(categories.isEmpty())null else CategorySource(module,categories)
        }

    /** Read total_items without enumerating category pages. Some portals use
     * category=0 for All; others expect '*'. Only probe '*' if 0 has no total. */
    data class CatalogHeader(val totalReported:Int, val pageSize:Int = 0, val firstPageRows:Int = 0, val note:String = "")
    suspend fun catalogHeader(module:String):CatalogHeader {
        require(module in listOf("vod","movie","series"))
        // The portal's "All" list. Standard portals use category="*"; some answer
        // category=0 with only a small subset (or 0). Ask both and keep the larger
        // total: the real All list is never smaller than a part of it.
        suspend fun ask(params:Map<String,String>):CatalogHeader? = try {
            val reply=call(module,"get_ordered_list",params)
            val js=reply.optJSONObject("js")
            CatalogHeader(js?.optInt("total_items",0) ?: 0, js?.optInt("max_page_items",0) ?: 0, records(reply).length())
        } catch(e:Exception){if(e is CancellationException)throw e;null}
        val zero=ask(StalkerVodQuery.catalog("0",1))
        val star=ask(StalkerVodQuery.wildcard(1))
        var best=listOfNotNull(zero,star).maxByOrNull {it.totalReported}
        // Both requests failing means the portal has no such module: don't probe further.
        if(best!=null && best.totalReported<=0) {
            // Last resort: the same request formats browsing uses.
            val page=try {vodOrdered(module,"0",1)}
                catch(e:Exception){if(e is CancellationException)throw e;null}
            if(page!=null && page.total>0)best=CatalogHeader(page.total,page.perPage,page.entries.length())
        }
        val note="zero=${zero?.totalReported ?: "fail"} star=${star?.totalReported ?: "fail"}"
        return best?.copy(note=note) ?: throw IOException("Stalker $module: no All list ($note)")
    }

    /** Startup uses a single preferred-format request per discovered module.
     * Alternate dialect probing is reserved for the foreground browse path;
     * otherwise a portal with empty dedicated modules can trigger several
     * pointless retry requests during setup. */
    suspend fun quickAllSample(module:String,names:Map<String,String> = emptyMap()):CatalogSample {
        require(module in listOf("vod","movie","series"))
        val reply=call(module,"get_ordered_list",StalkerVodQuery.catalog("0",1))
        val page=records(reply)
        val js=reply.optJSONObject("js")
        val total=js?.optInt("total_items",0) ?: 0
        val size=js?.optInt("max_page_items",0)?.takeIf {it>0} ?: page.length()
        val entries=vodEntries(module,page,names,Kind.MOVIE,"0") +
            vodEntries(module,page,names,Kind.SERIES,"0")
        return CatalogSample(entries,total,size,
            com.techgorb.iptv.nativeapp.data.CatalogPagePolicy.hasMore(1,total,size,page.length()))
    }

    /** A single network request per category during source setup, not one for
     * Movies AND one for Series. The returned page may include both kinds. */
    data class CatalogSample(
        val entries:List<MediaEntry>, val totalReported:Int, val pageSize:Int, val hasMore:Boolean,
        /** Raw provider-row identity signature, compatible with VodBatch.serverPageSignature. */
        val signature:String = ""
    )
    suspend fun catalogSample(module:String,category:String,page:Int=1,names:Map<String,String> = emptyMap()):CatalogSample {
        require(module in listOf("vod","movie","series"))
        val batch=vodOrdered(module,category,page)
        val movies=vodEntries(module,batch.entries,names,Kind.MOVIE,category)
        val series=vodEntries(module,batch.entries,names,Kind.SERIES,category)
        val entries=movies+series
        val size=batch.perPage.takeIf {it>0} ?: batch.entries.length()
        val identities=(0 until batch.entries.length()).joinToString(",") { index ->
            batch.entries.optJSONObject(index)?.let(::providerRowId) ?: "index:$index"
        }
        val totalSaysMore = CatalogPagePolicy.hasMore(page,batch.total,size,batch.entries.length())
        val fullPage = batch.entries.length() > 0 && batch.entries.length() >= size
        return CatalogSample(entries,batch.total,size,fullPage || totalSaysMore,"$module:$identities")
    }

    /** One remote search page. It retains the raw-page signature so a portal
     * ignoring page numbers cannot trap the UI in endless duplicate results.
     * Whether remote search is exhaustive depends on the provider contract. */
    data class SearchPage(
        val entries:List<MediaEntry>, val hasMore:Boolean, val signature:String,
        val rawCount:Int, val reportedTotal:Int
    )
    suspend fun searchVodPage(module:String,query:String,page:Int,category:String="0"):SearchPage {
        require(module in listOf("vod","series","movie") && page>0)
        val terms=query.trim().split(Regex("\\s+")).filter {it.isNotBlank()}.take(8)
        if(terms.isEmpty())return SearchPage(emptyList(),false,"",0,0)
        val response=vodOrdered(module,category,page,mapOf("search" to query))
        val ids=(0 until response.entries.length()).map {i ->
            response.entries.optJSONObject(i)?.let(::providerRowId).orEmpty()
        }
        val all=vodEntries(module,response.entries,emptyMap(),Kind.MOVIE)+
            vodEntries(module,response.entries,emptyMap(),Kind.SERIES)
        val matching=all.filter {row->terms.all {row.name.contains(it,ignoreCase=true)} }
        val n=response.entries.length()
        val size=response.perPage.takeIf {it>0} ?: n
        val more=n>0 && (if(response.total>0 && size>0)page.toLong()*size<response.total else n>=size)
        return SearchPage(matching,more,ids.joinToString("|"),n,response.total)
    }

    suspend fun vodPage(kind:Kind, category:String="*", page:Int=1, names:Map<String,String> = emptyMap()):VodBatch {
        require(kind != Kind.LIVE && page>0)
        val (routedModule,rawCategory)=StalkerVodRoute.decode(category)
        val key="${kind.name}:$category"
        val options=if(routedModule!=null)listOf(routedModule) else
            if(kind==Kind.MOVIE)listOf("vod","movie") else listOf("series","vod","movie")
        // A raw but opposite-kind first page must not freeze a category onto
        // nonproductive modules forever. Probe all modules if this kind was empty.
        val types=if(routedModule!=null)options else
            synchronized(workingModules) {workingModules[key]} ?: options
        val merged=LinkedHashMap<String,MediaEntry>()
        val observed=LinkedHashMap<String,MediaEntry>()
        val responsive=ArrayList<String>()
        var sawSuccessfulResponse=false
        var hasNextPage=false
        var lastError:Exception?=null
        val pageFingerprints=ArrayList<String>()
        var largestTotal=0
        var largestPageSize=0
        for(type in types) {
            val batch=try {vodOrdered(type,rawCategory,page)}catch(e:Exception) {
                if(e is CancellationException)throw e
                lastError=e;continue
            }
            sawSuccessfulResponse=true
            largestTotal=maxOf(largestTotal,batch.total)
            val pageSize=batch.perPage.takeIf{it>0} ?: batch.entries.length()
            largestPageSize=maxOf(largestPageSize,pageSize)
            val totalSaysMore=com.techgorb.iptv.nativeapp.data.CatalogPagePolicy.hasMore(
                page,batch.total,pageSize,batch.entries.length())
            // Continue for a full page even if total_items is stale or under-reported.
            // When the page is empty, the known total/page-size pair still tells us
            // whether the empty response arrived before the advertised end.
            val fullPage=batch.entries.length()>0 && batch.entries.length()>=pageSize
            if(fullPage || totalSaysMore)hasNextPage=true
            if(batch.entries.length()==0)continue
            val identities=(0 until batch.entries.length()).joinToString(",") { index ->
                val row=batch.entries.optJSONObject(index)
                row?.let(::providerRowId) ?: "index:$index"
            }
            pageFingerprints.add("$type:$identities")
            // The tracker halts if a provider repeats a raw page; the crawler
            // also has a hard page ceiling and retries premature empty pages.
            responsive.add(type)
            // A single page can mix movies and series; the modules can also
            // contain non-overlapping titles. Combine, then deduplicate.
            // A Stalker VOD module is a transport, not a media type. A page
            // requested while browsing Movies can also contain Series. Preserve
            // the other type and its category identity for later browsing.
            listOf(Kind.MOVIE,Kind.SERIES).forEach {actualKind ->
                vodEntries(type,batch.entries,names,actualKind,category).forEach {item ->
                    observed.putIfAbsent("${item.kind}:${item.uid}",item)
                    if(actualKind==kind)merged.putIfAbsent(item.uid,item)
                }
            }
            // Do not stop at the first populated module: portals can split
            // series between dedicated and mixed VOD modules. Merge IDs.
        }
        if(!sawSuccessfulResponse && lastError!=null)
            throw IOException("Stalker ${kind.name.lowercase()} catalog request failed",lastError)
        // A previously cached category may resume at page 50+, not page 1.
        // Learn its working modules from the first successful page of this
        // session, otherwise every subsequent page retries dead fallbacks.
        synchronized(workingModules) {
            if(key !in workingModules && merged.isNotEmpty())
                workingModules[key]=responsive.ifEmpty {options}
        }
        // Portal totals are inconsistent; one extra page probe is cheap and
        // avoids losing most of the library after a misleading total_items.
        return VodBatch(merged.values.toList(),hasNextPage,
            pageFingerprints.joinToString("|"),largestTotal,largestPageSize,observed.values.toList())
    }

    /** Per series and season: the module that answered, page 1's row ids and its page size. */
    private val knownFirstPages=java.util.concurrent.ConcurrentHashMap<String,Triple<String,Set<String>,Int>>()
    private fun details(item:MediaEntry):JSONObject = runCatching {JSONObject(item.stalkerMeta)}.getOrDefault(JSONObject())
    private fun episodeList(series:MediaEntry, module:String, rows:JSONArray, season:StalkerSeason):List<MediaEntry> {
        val out=ArrayList<MediaEntry>(rows.length())
        for(i in 0 until rows.length()) {
            val row=rows.optJSONObject(i) ?: continue
            if(isTrue(row.opt("is_season")))continue
            val episode=row.optInt("series_number",row.optInt("episode_number",row.optInt("number",i+1))).coerceAtLeast(1)
            // Keep a local deterministic row key when the portal omits one, but
            // never send that generated value back as a provider episode ID.
            val localId=providerRowId(row) ?: "episode-$episode"
            val explicitEpisodeId=listOf("episode_id","id","video_id","file_id").firstNotNullOfOrNull {key ->
                row.optString(key).trim().takeIf {it.isNotBlank() && it!="null" && it!="0"}
            } ?: row.optString("movie_id").takeIf {it.isNotBlank() && it!=series.id}.orEmpty()
            val cmd=row.optString("cmd",season.cmd.ifBlank {series.url})
            val meta=JSONObject(metadata(row,module))
            meta.put("module",module);meta.put("series_id",series.id)
            meta.put("season_id",season.id.takeUnless {it.startsWith("__")} ?: "")
            meta.put("episode_number",episode)
            meta.put("episode_id",explicitEpisodeId)
            meta.put("shared_cmd",row.optString("cmd").isBlank())
            out.add(MediaEntry(series.sourceId,"${series.id}:${season.id}:$localId",Kind.SERIES,series.categoryId,
                series.categoryName,row.optString("name","Episode $episode"),cmd,series.artwork,parentId=series.id,
                subtitle="${season.title} · Episode $episode",stalkerMeta=meta.toString(),
                uid="$module::${series.id}:${season.id}:$localId"))
        }
        return out
    }
    // Short-lived session cache avoids re-fetching the same series/season
    // while changing season focus or reopening a show. No artwork or streams
    // are retained here and unsuccessful requests are never cached.
    private data class CachedSeriesPage(val at:Long,val page:Page)
    private val seriesPageCache=object:LinkedHashMap<String,CachedSeriesPage>(24,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,CachedSeriesPage>?)=size>48
    }
    // Keep a small independent first-page cache. Long-series warm-up can request
    // 100 pages; page 1 must not be evicted and re-downloaded for every later page
    // just to validate that the provider did not ignore its page cursor.
    private val seriesFirstPageCache=object:LinkedHashMap<String,CachedSeriesPage>(12,0.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,CachedSeriesPage>?)=size>24
    }
    private fun cachedSeriesPage(key:String):Page? {
        val now=System.currentTimeMillis()
        synchronized(seriesFirstPageCache) {
            seriesFirstPageCache[key]?.takeIf {now-it.at<180_000L}?.let {return it.page}
        }
        return synchronized(seriesPageCache) {
            seriesPageCache[key]?.takeIf {now-it.at<180_000L}?.page
        }
    }
    private fun keepSeriesPage(key:String,page:Page) {
        if(page.entries.length()>0) {
            val cached=CachedSeriesPage(System.currentTimeMillis(),page)
            synchronized(seriesPageCache) {seriesPageCache[key]=cached}
            if(key.substringAfterLast("::")=="1")
                synchronized(seriesFirstPageCache) {seriesFirstPageCache[key]=cached}
        }
    }
    private suspend fun seriesPage(module:String,seriesId:String,seasonId:String?=null,pageNumber:Int=1):Page {
        require(pageNumber>0)
        val cacheKey="$module::$seriesId::${seasonId.orEmpty()}::$pageNumber"
        cachedSeriesPage(cacheKey)?.let {return it}
        val extra=mutableMapOf("movie_id" to seriesId,"p" to pageNumber.toString())
        if(seasonId!=null)extra["season_id"]=seasonId
        // Deliberately no category/genre: portals can interpret those as a normal catalog request.
        // The provider total and page size are metadata. The phone UI exposes all
        // virtual episode slots immediately and warms the known page range in the
        // background, reserving network capacity for active scrolling/selection.
        val result=call(module,"get_ordered_list",extra)
        val obj=result.optJSONObject("js")
        return Page(records(result),obj?.optInt("total_items",0) ?: 0,obj?.optInt("max_page_items",0) ?: 0)
            .also {keepSeriesPage(cacheKey,it)}
    }
    /** Fetch additional episode pages, not unrelated catalog pages.
     * The first page is obtained using the existing series resolver. Follow-up
     * requests use the same module/series/season key, changing only page p.
     * A bounded scan prevents malformed provider totals from running forever.
     */
    /** Publish initial episode entries before requesting more pages. */
    private suspend fun episodePages(module:String,seriesId:String,seasonId:String?,onPage:suspend (Page,Int)->Unit) {
        val first=seriesPage(module,seriesId,seasonId)
        if(first.entries.length()==0 || !isDetailResponse(first.entries,seriesId))return
        onPage(first,1)
        // total_items is advisory: some portals return a stale or under-reported
        // number for long-running series. Do not let it truncate a 1,000+ episode
        // season. Probe sequential pages until an empty/repeated page, with a hard
        // safety ceiling. The phone series browser uses episodePage() instead so
        // it can expose every virtual slot and request pages concurrently.
        val signatures=HashSet<String>()
        fun fingerprint(rows:JSONArray):String = buildString {
            append(rows.length()).append(':')
            for(index in 0 until rows.length()) {
                val row=rows.optJSONObject(index)
                append(row?.let { providerRowId(it) ?: it.toString() }.orEmpty()).append('|')
            }
        }
        signatures.add(fingerprint(first.entries))
        val maxPages=500
        for(pageNo in 2..maxPages) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val result=try { seriesPage(module,seriesId,seasonId,pageNo) }
                catch(e:CancellationException){throw e}
                catch(_:Exception){break}
            val rows=result.entries
            if(rows.length()==0 || !signatures.add(fingerprint(rows)))break
            onPage(result,pageNo)
            // A short page can still precede more content on inconsistent portals;
            // the next request must confirm end-of-list with an empty/repeated page.
        }
    }
    private fun isDetailResponse(rows:JSONArray,seriesId:String):Boolean {
        if(rows.length()==0)return false
        var related=0
        for(i in 0 until minOf(8,rows.length())) {
            val r=rows.optJSONObject(i) ?: continue
            if(isTrue(r.opt("is_episode")) || isTrue(r.opt("is_season")) ||
                r.opt("season_id")!=null || r.opt("series_number")!=null ||
                r.opt("episode_number")!=null || r.opt("episode_id")!=null || r.optString("video_id")==seriesId ||
                r.optString("movie_id")==seriesId ||
                Regex("(?i)^(season|episode)\\s*\\d+|^s\\d+e\\d+").containsMatchIn(r.optString("name"))) related++
        }
        // An unrelated, multi-title catalog is NOT an episode list.
        return related>0
    }
    suspend fun seasons(series:MediaEntry):List<StalkerSeason> {
        val meta=details(series)
        // A series can supply the full season map in the catalogue row.
        // Show seasons instantly and fetch an actual episode command on demand.
        meta.optJSONObject("seasons")?.let {map ->
            val numbers=map.keys().asSequence().mapNotNull {it.toIntOrNull()}.sorted().toList()
            if(numbers.isNotEmpty())return numbers.map {StalkerSeason("__classic:$it","Season $it",it)}
        }
        if(meta.optJSONArray("series")?.length()?.let {it>0}==true)
            return listOf(StalkerSeason("__classic","Season 1",1))
        val order=if(meta.optString("module")=="series")listOf("series","vod") else listOf("vod","series")
        for(module in order) {
            val p=try {seriesPage(module,series.id)}catch (e:Exception){if(e is CancellationException)throw e;continue}
            if(!isDetailResponse(p.entries,series.id))continue
            val seasons=ArrayList<StalkerSeason>()
            for(i in 0 until p.entries.length()) {
                val row=p.entries.optJSONObject(i) ?: continue
                val seasonLike=isTrue(row.opt("is_season")) || (row.optString("cmd").isBlank() && row.opt("series_number")==null && row.opt("episode_number")==null)
                if(!seasonLike)continue
                val number=row.optInt("season_number",i+1).coerceAtLeast(1)
                val seasonId=listOf("id","season_id","series_id").firstNotNullOfOrNull {field ->
                    row.optString(field).takeIf {it.isNotBlank() && it!="null"}
                } ?: number.toString()
                seasons.add(StalkerSeason(seasonId,row.optString("name","Season $number"),number,row.optString("cmd")))
            }
            if(seasons.isNotEmpty())return seasons.distinctBy {it.id}
            return listOf(StalkerSeason("__flat","Episodes",1))
        }
        // Classic Stalker series may advertise a season-number -> episode array map.
        meta.optJSONObject("seasons")?.let { map ->
            val keys=map.keys().asSequence().mapNotNull {it.toIntOrNull()}.sorted().toList()
            if(keys.isNotEmpty())return keys.map {StalkerSeason("__classic:$it","Season $it",it)}
        }
        if(meta.optJSONArray("series")?.length()?.let{it>0}==true || isTrue(meta.opt("is_series")))
            return listOf(StalkerSeason("__classic","Season 1",1))
        return emptyList()
    }
    /** One provider page and its original slots, before UI sorting or merging.
     * A total_items value is only a provider hint; callers must handle missing
     * or inaccurate totals without fabricating playable episode identifiers.
     */
    data class EpisodePageBatch(
        val entries:List<MediaEntry>, val pageNumber:Int,
        val totalItems:Int, val pageSize:Int, val module:String=""
    )

    /** Persist the provider's exact page/slot coordinates with each episode.
     * This lets the phone restore a complete virtual list instantly after the
     * series has been opened once, without relying on SQLite insertion order.
     */
    private fun annotateEpisodePage(
        entries:List<MediaEntry>, pageNumber:Int, totalItems:Int, pageSize:Int, module:String
    ):List<MediaEntry> = entries.mapIndexed { slot, entry ->
        val meta=runCatching { JSONObject(entry.stalkerMeta) }.getOrDefault(JSONObject())
        meta.put("provider_page",pageNumber)
        meta.put("provider_slot",slot)
        meta.put("provider_total",totalItems)
        meta.put("provider_page_size",pageSize)
        meta.put("provider_module",module)
        entry.copy(stalkerMeta=meta.toString())
    }

    /** Fetch exactly one provider episode page. This is the provider-compatible path:
     * page 1 supplies the provider total immediately, while later pages are
     * requested only when their virtual list slots are approached or selected.
     * No fabricated episode URL/ID is created for a not-yet-fetched slot.
     */
    suspend fun episodePage(series:MediaEntry,season:StalkerSeason,pageNumber:Int,moduleHint:String=""):EpisodePageBatch? {
        require(pageNumber>0)
        val meta=details(series)
        if(season.id=="__classic" || season.id.startsWith("__classic:")) {
            val seasonNumber=season.number
            val seriesArray=meta.optJSONObject("seasons")?.optJSONArray(seasonNumber.toString())
                ?: if(seasonNumber==1)meta.optJSONArray("series") else null
            val numbers=if(seriesArray!=null && seriesArray.length()>0)
                (0 until seriesArray.length()).mapNotNull {i->seriesArray.opt(i)?.toString()?.toIntOrNull()}
                else (1..meta.optInt("has_files",1).coerceIn(1,10000)).toList()
            val pageSize=50
            val from=(pageNumber-1)*pageSize
            if(from>=numbers.size)return EpisodePageBatch(emptyList(),pageNumber,numbers.size,pageSize,meta.optString("module","vod"))
            val page=numbers.drop(from).take(pageSize).map { n ->
                val e=JSONObject().put("module",meta.optString("module","vod"))
                    .put("series_id",series.id).put("episode_number",n).put("shared_cmd",true)
                    .put("season_id",seasonNumber.toString())
                MediaEntry(series.sourceId,"${series.id}:$seasonNumber:$n",Kind.SERIES,series.categoryId,series.categoryName,
                    "Episode $n",series.url,series.artwork,parentId=series.id,
                    subtitle="Season $seasonNumber · Episode $n",stalkerMeta=e.toString())
            }
            val module=meta.optString("module","vod")
            val annotated=annotateEpisodePage(page,pageNumber,numbers.size,pageSize,module)
            return EpisodePageBatch(annotated,pageNumber,numbers.size,pageSize,module)
        }
        val hinted=moduleHint.takeIf {it in listOf("vod","series","movie") }
        val metadataModule=meta.optString("module").takeIf {it in listOf("vod","series","movie") }
        // Portal implementations are inconsistent about which module owns
        // episode paging. Try the observed module first, but fall back to the
        // other Stalker module dialects when it returns an empty/unrelated page
        // or repeats page 1 for a later page. Never accept a normal catalogue
        // page as an episode page.
        val seasonId=season.id.takeUnless {it=="__flat" || it=="all" || it=="__all__"}
        val pageKey="${series.sourceId}|${series.id}|${seasonId.orEmpty()}"
        // Page 1 already told us which module works and what its rows are: later pages are
        // checked against that instead of downloading page 1 again for every page (which
        // doubled the requests for a 1000+ episode show).
        val known=knownFirstPages[pageKey]
        if(pageNumber>1 && known!=null) {
            val page=try {seriesPage(known.first,series.id,seasonId,pageNumber)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){null}
            val rows=page?.entries
            if(page!=null && rows!=null && rows.length()>0 && isDetailResponse(rows,series.id)) {
                val parsed=episodeList(series,known.first,rows,season)
                val pageIds=parsed.map {episode -> episode.id.substringAfterLast(':')}.toSet()
                if(parsed.isNotEmpty() && !(pageIds.isNotEmpty() && pageIds.all {it in known.second})) {
                    val pageSize=page.perPage.takeIf {it>0} ?: known.third.takeIf {it>0} ?: parsed.size
                    val total=page.total.takeIf {it>0} ?: 0
                    return EpisodePageBatch(annotateEpisodePage(parsed,pageNumber,total,pageSize,known.first),pageNumber,total,pageSize,known.first)
                }
            }
            // Unexpected answer: fall through to the careful check below.
        }
        val modules=(listOfNotNull(known?.first,hinted,metadataModule)+listOf("vod","series","movie")).distinct()
        for(module in modules) {
            val first=if(pageNumber>1) {
                try {seriesPage(module,series.id,seasonId,1)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){continue}
            } else null
            if(first!=null && (first.entries.length()==0 || !isDetailResponse(first.entries,series.id)))continue
            val page=try {seriesPage(module,series.id,seasonId,pageNumber)}
                catch(e:CancellationException){throw e}
                catch(_:Exception){continue}
            val rows=page.entries
            if(rows.length()==0 || !isDetailResponse(rows,series.id))continue
            val parsed=episodeList(series,module,rows,season)
            if(parsed.isEmpty())continue
            // A portal that ignores p= sometimes returns page one for every
            // request. Check its identities against page one, then try another
            // module rather than permanently truncating the visible episode list.
            if(first!=null) {
                val firstIds=(0 until first.entries.length()).mapNotNull {idx ->
                    first.entries.optJSONObject(idx)?.let {providerRowId(it) ?: it.toString()}
                }.toSet()
                val pageIds=parsed.map {episode -> episode.id.substringAfterLast(':')}.toSet()
                val overlap=pageIds.count {it in firstIds}
                if(pageIds.isNotEmpty() && overlap==pageIds.size)continue
            }
            // Prefer page-local totals, but some portals only return them on p=1.
            val total=page.total.takeIf {it>0} ?: first?.total ?: 0
            val pageSize=page.perPage.takeIf {it>0} ?: first?.perPage?.takeIf {it>0} ?: parsed.size
            val annotated=annotateEpisodePage(parsed,pageNumber,total,pageSize,module)
            // Remember page 1 (from this answer or the check above) for the following pages.
            val firstIds=if(pageNumber==1) rows.let { r -> (0 until r.length()).mapNotNull {idx -> r.optJSONObject(idx)?.let {providerRowId(it) ?: it.toString()}}.toSet() }
                else first?.entries?.let { r -> (0 until r.length()).mapNotNull {idx -> r.optJSONObject(idx)?.let {providerRowId(it) ?: it.toString()}}.toSet() }
            if(firstIds!=null && firstIds.isNotEmpty()) {
                if(knownFirstPages.size>200) knownFirstPages.clear()
                knownFirstPages[pageKey]=Triple(module,firstIds,pageSize)
            }
            return EpisodePageBatch(annotated,pageNumber,total,pageSize,module)
        }
        return null
    }

    suspend fun episodes(series:MediaEntry,season:StalkerSeason):List<MediaEntry> =
        episodesWithPages(series,season) { }

    /** Pages are published individually so RecyclerView can populate stable
     * positions instead of submitting, sorting and moving 1,000+ rows per page.
     */
    suspend fun episodesWithPages(series:MediaEntry,season:StalkerSeason,
        onPage:suspend (EpisodePageBatch)->Unit):List<MediaEntry> {
        val meta=details(series)
        if(season.id=="__classic" || season.id.startsWith("__classic:")) {
            val seasonNumber=season.number
            val seriesArray=meta.optJSONObject("seasons")?.optJSONArray(seasonNumber.toString())
                ?: if(seasonNumber==1)meta.optJSONArray("series") else null
            val numbers=if(seriesArray!=null && seriesArray.length()>0)
                (0 until seriesArray.length()).mapNotNull {i->seriesArray.opt(i)?.toString()?.toIntOrNull()}
                else (1..meta.optInt("has_files",1).coerceIn(1,10000)).toList()
            val classic=numbers.map { n ->
                val e=JSONObject().put("module",meta.optString("module","vod"))
                    .put("series_id",series.id).put("episode_number",n).put("shared_cmd",true)
                    .put("season_id",seasonNumber.toString())
                MediaEntry(series.sourceId,"${series.id}:$seasonNumber:$n",Kind.SERIES,series.categoryId,series.categoryName,
                    "Episode $n",series.url,series.artwork,parentId=series.id,
                    subtitle="Season $seasonNumber · Episode $n",stalkerMeta=e.toString())
            }
            onPage(EpisodePageBatch(classic,1,classic.size,classic.size))
            return classic
        }
        val modules=if(meta.optString("module")=="series")listOf("series","vod") else listOf("vod","series")
        for(module in modules) {
            val merged=LinkedHashMap<String,MediaEntry>()
            try {
                episodePages(module,series.id,season.id.takeUnless {it=="__flat"}) { page,pageNo ->
                    val fresh=episodeList(series,module,page.entries,season)
                    for(entry in fresh) merged.putIfAbsent(entry.id,entry)
                    if(fresh.isNotEmpty())onPage(EpisodePageBatch(fresh,pageNo,page.total,page.perPage))
                }
            } catch(e:CancellationException){throw e}
              catch(_:Exception) { /* Existing fallback to the other provider module. */ }
            if(merged.isNotEmpty())return merged.values.toList()
        }
        return emptyList()
    }
    suspend fun vodPlayUrl(item:MediaEntry):String {
        val meta=details(item)
        val isEpisode=item.parentId.isNotBlank()
        val cmd=meta.optString("cmd",item.url).ifBlank {item.url}
        val shared=isTrue(meta.opt("shared_cmd"))
        val module=meta.optString("module","vod")
        val modules=when(module) {
            "series" -> listOf("series","vod","movie")
            "movie" -> listOf("movie","vod","series")
            else -> listOf("vod","series","movie")
        }
        if((cmd.startsWith("https://") || cmd.startsWith("http://")) && !(isEpisode && shared))return StalkerMediaRequestPolicy.apply(cmd, agent)
        val fileId=meta.optString("file_id")
        val candidates=linkedSetOf<String>()
        if(fileId.matches(Regex("[0-9]+")))candidates.add("/media/file_$fileId.mpg")
        // Some portals expose an episode row first, then its actual FILE rows.
        // Discover only on playback, never during catalog scanning or scrolling.
        val seasonId=meta.optString("season_id")
        val episodeId=meta.optString("episode_id")
        if(isEpisode && shared && seasonId.isNotBlank() && episodeId.isNotBlank()) {
            val parentSeriesId=meta.optString("series_id",item.parentId)
            for(detailModule in modules) {
                try {
                    val detail=call(detailModule,"get_ordered_list",mapOf(
                        "movie_id" to parentSeriesId,
                        "season_id" to seasonId,"episode_id" to episodeId,"p" to "1"))
                    val files=records(detail)
                    var foundFile=false
                    for(i in 0 until minOf(files.length(),8)) {
                        val f=files.optJSONObject(i) ?: continue
                        val fileCmd=f.optString("cmd")
                        val returnedSeries=f.optString("series_id")
                        val related=returnedSeries.isBlank() || returnedSeries==episodeId || returnedSeries==parentSeriesId
                        if(related && fileCmd.isNotBlank() &&
                            (isTrue(f.opt("is_file")) || Regex("/media/file_[0-9]+").containsMatchIn(fileCmd))) {
                            candidates.add(fileCmd)
                            foundFile=true
                        }
                    }
                    if(foundFile)break
                } catch (e:Exception) {
                    if(e is CancellationException)throw e
                    // Try the next supported Stalker module dialect.
                }
            }
        }
        if(cmd.isNotBlank())candidates.add(cmd)
        if(candidates.isEmpty())throw IOException("No playback command was returned for this title")
        val episodeNumber=meta.optInt("episode_number",0)
        // Episode file commands must be tried as-is; shared series commands need series=<episode>.
        var attempts=0
        for(candidate in candidates) for(type in modules) {
            val fileStyle=candidate.startsWith("/media/file_")
            val variants=if(isEpisode && episodeNumber>0) {
                if(fileStyle) listOf(false,true) else if(shared) listOf(true,false) else listOf(false,true)
            } else listOf(false)
            for(withNumber in variants) {
                // A bounded set of requests avoids long waits on unresponsive portals.
                if(++attempts>8)break
                val extras=mutableMapOf("cmd" to candidate)
                if(isEpisode) {
                    extras["movie_id"]=meta.optString("series_id",item.parentId)
                    meta.optString("season_id").takeIf {it.isNotBlank()}?.let {extras["season_id"]=it}
                    meta.optString("episode_id").takeIf {it.isNotBlank()}?.let {extras["episode_id"]=it}
                } else extras["movie_id"]=item.id
                if(withNumber)extras["series"]=episodeNumber.toString()
                val reply=try {call(type,"create_link",extras)}catch (e:Exception){if(e is CancellationException)throw e;continue}
                val raw=reply.optJSONObject("js")?.optString("cmd").orEmpty()
                val result=Regex("https?://\\S+").find(raw)?.value ?: raw
                if(result.startsWith("http://") || result.startsWith("https://"))return StalkerMediaRequestPolicy.apply(result, agent)
            }
        }
        throw IOException("Provider did not return a playable ${if(isEpisode)"episode" else "movie"} URL")
    }

    suspend fun playUrl(channel:MediaEntry):String {
        val reply=call("itv","create_link",mapOf("cmd" to channel.url))
        val raw=reply.optJSONObject("js")?.optString("cmd").orEmpty()
        val resolved = Regex("https?://\\S+").find(raw)?.value ?: raw
        return StalkerMediaRequestPolicy.apply(resolved, agent)
    }
}
