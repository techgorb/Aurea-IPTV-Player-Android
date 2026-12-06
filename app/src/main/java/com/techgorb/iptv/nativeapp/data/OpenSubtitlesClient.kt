package com.techgorb.iptv.nativeapp.data

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.nio.charset.StandardCharsets

/** OpenSubtitles.com REST v1 client. Requests occur only after an explicit viewer action. */
object OpenSubtitlesClient {
    data class Result(val fileId: Long, val release: String, val language: String, val downloads: Int)
    // Never forward the custom Api-Key header through an automatic redirect.
    // The API client fails closed on redirects; the unauthenticated file client
    // may follow HTTPS redirects but is forbidden from downgrading to HTTP.
    private val apiHttp = OkHttpClient.Builder()
        .callTimeout(35, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val fileHttp = OkHttpClient.Builder()
        .callTimeout(35, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val BASE = "https://api.opensubtitles.com/api/v1"
    private const val PREFS = "third_party_services"
    private const val API_KEY_PREF = "opensubtitles_api_key"
    private const val USERNAME_PREF = "opensubtitles_username"
    private const val PASSWORD_PREF = "opensubtitles_password"
    private const val ENABLED_PREF = "opensubtitles_enabled"
    private const val USER_AGENT = "PresyzIPTVPlayer v1.1"
    private const val LOGIN_CACHE_MS = 20L * 60L * 60L * 1000L
    private data class LoginSession(
        val username: String,
        val apiKeyFingerprint: String,
        val token: String,
        val apiHost: String,
        val createdAtMs: Long
    )
    @Volatile private var loginSession: LoginSession? = null
    // OpenSubtitles documents a standard API host and a separate VIP API host.
    // Both are official endpoints; no credentials are sent to any other origin.
    private val trustedApiHosts = setOf("api.opensubtitles.com", "vip-api.opensubtitles.com")

    private fun isTrustedApiUrl(url: okhttp3.HttpUrl): Boolean =
        url.isHttps && url.host.lowercase(Locale.ROOT) in trustedApiHosts && url.port == 443

    /**
     * Encrypt and synchronously commit the key, then read it back to verify the
     * Android Keystore round-trip. Call from Dispatchers.IO, never the UI thread.
     * A failed encryption/write is reported to the caller; plaintext is never
     * written as a fallback.
     */
    fun saveApiKey(context: Context, value: String): Boolean = runCatching {
        val normalized = value.trim()
        val stored = if (normalized.isBlank()) "" else CredentialVault.encrypt(normalized)
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val committed = preferences.edit()
            .putString(API_KEY_PREF, stored)
            .putBoolean(ENABLED_PREF, normalized.isNotBlank() && preferences.getBoolean(ENABLED_PREF, false))
            .commit()
        val saved = committed && apiKey(context) == normalized
        if (saved) loginSession = null
        saved
    }.getOrDefault(false)

    /** Canonical save path shared by the player and Settings screens. */
    fun saveAndEnableApiKey(context: Context, value: String): Boolean = runCatching {
        val normalized = value.trim()
        normalized.isNotBlank() && saveApiKey(context, normalized) &&
            setEnabled(context, true) && apiKey(context) == normalized && enabled(context)
    }.getOrDefault(false)

    fun apiKey(context: Context): String = runCatching {
        CredentialVault.decrypt(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(API_KEY_PREF, "").orEmpty()
        )
    }.getOrDefault("")

    fun hasApiKey(context: Context): Boolean = apiKey(context).isNotBlank()

    fun enabled(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(ENABLED_PREF, false) && hasApiKey(context)

    /** Enabling is refused until a decryptable key has been saved successfully. */
    fun setEnabled(context: Context, enabled: Boolean): Boolean {
        if (enabled && !hasApiKey(context)) return false
        val saved = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(ENABLED_PREF, enabled).commit()
        if (!enabled) loginSession = null
        return saved && this.enabled(context) == enabled
    }


    /** Save optional OpenSubtitles account credentials using Android Keystore encryption. */
    fun saveAccountCredentials(context: Context, username: String, password: String): Boolean = runCatching {
        val normalizedUser = username.trim()
        val normalizedPass = password
        require((normalizedUser.isBlank() && normalizedPass.isBlank()) ||
            (normalizedUser.isNotBlank() && normalizedPass.isNotBlank())) {
            "Enter both your OpenSubtitles username and password."
        }
        if (normalizedUser.isNotBlank()) require(hasApiKey(context)) {
            "Save your OpenSubtitles API key before saving account login details."
        }
        val preferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val committed = preferences.edit()
            .putString(USERNAME_PREF, if (normalizedUser.isBlank()) "" else CredentialVault.encrypt(normalizedUser))
            .putString(PASSWORD_PREF, if (normalizedPass.isBlank()) "" else CredentialVault.encrypt(normalizedPass))
            .commit()
        loginSession = null
        committed && accountUsername(context) == normalizedUser && accountPassword(context) == normalizedPass
    }.getOrDefault(false)

    fun accountUsername(context: Context): String = runCatching {
        CredentialVault.decrypt(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(USERNAME_PREF, "").orEmpty())
    }.getOrDefault("")

    private fun accountPassword(context: Context): String = runCatching {
        CredentialVault.decrypt(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(PASSWORD_PREF, "").orEmpty())
    }.getOrDefault("")

    fun hasAccountCredentials(context: Context): Boolean =
        accountUsername(context).isNotBlank() && accountPassword(context).isNotBlank()

    fun clearAccountCredentials(context: Context): Boolean = saveAccountCredentials(context, "", "")

    /** Test the optional account login and cache the short-lived bearer token in memory. */
    fun testLogin(context: Context): String {
        loginSession = null
        val session = getLoginSession(context, forceRefresh = true, requireEnabled = false)
        return "OpenSubtitles login successful for ${session.username}."
    }

    private fun apiKeyFingerprint(key: String): String = MessageDigest.getInstance("SHA-256")
        .digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

    private fun getLoginSession(
        context: Context,
        forceRefresh: Boolean = false,
        requireEnabled: Boolean = true
    ): LoginSession {
        val key = apiKey(context)
        require((if (requireEnabled) enabled(context) else hasApiKey(context)) && key.isNotBlank()) {
            if (requireEnabled) "Enable OpenSubtitles and save your API key in Settings first."
            else "Save your OpenSubtitles API key in Settings first."
        }
        val username = accountUsername(context)
        val password = accountPassword(context)
        require(username.isNotBlank() && password.isNotBlank()) {
            "Add your OpenSubtitles username and password in Settings to use account login."
        }
        val fingerprint = apiKeyFingerprint(key)
        val cached = loginSession
        if (!forceRefresh && cached != null && cached.username == username &&
            cached.apiKeyFingerprint == fingerprint && System.currentTimeMillis() - cached.createdAtMs < LOGIN_CACHE_MS) {
            return cached
        }
        val body = JSONObject().put("username", username).put("password", password).toString().toRequestBody(jsonType)
        val request = Request.Builder().url("$BASE/login").header("Api-Key", key)
            .header("User-Agent", USER_AGENT).header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .post(body).build()
        val root = executeApiSafely(request).use { response ->
            val json = readApiJson(response, "OpenSubtitles login")
            if (response.code == 401 || response.code == 403) {
                throw java.io.IOException("OpenSubtitles rejected the username or password.")
            }
            json
        }
        val token = root.optString("token").trim()
        require(token.isNotBlank()) { "OpenSubtitles login response did not contain a bearer token." }
        val rawHost = root.optString("base_url").trim().ifBlank { "api.opensubtitles.com" }
            .removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            .lowercase(Locale.ROOT)
        require(rawHost in trustedApiHosts) {
            "OpenSubtitles returned an untrusted API host; account credentials were not sent there."
        }
        return LoginSession(username, fingerprint, token, rawHost, System.currentTimeMillis()).also {
            loginSession = it
        }
    }

    /** Safe, bounded error text for the UI and local diagnostics; never expose secrets or signed URLs. */
    fun safeDiagnosticMessage(error: Throwable): String = sanitizeDiagnosticText(error.message ?: error.javaClass.simpleName)

    /** Stack frames only (no locals or raw URLs) help identify parser/runtime failures safely. */
    fun safeDiagnosticTrace(error: Throwable): String = generateSequence(error) { it.cause }
        .take(3)
        .flatMap { failure -> failure.stackTrace.asSequence().take(5).map { frame ->
            "${frame.className.substringAfterLast('.')}.${frame.methodName}:${frame.lineNumber}"
        } }
        .take(12)
        .joinToString(" <- ")
        .filter { it.isLetterOrDigit() || it in "._:-<> ()" }
        .take(600)

    /** Regex-free diagnostic sanitizer: avoid the same Android PatternNative failure
     * that previously prevented a subtitle file from being parsed or its error logged. */
    private fun sanitizeDiagnosticText(value: String): String {
        val keys = listOf("access_token", "api-key", "api_key", "apikey", "authorization", "password", "username", "token")
        val out = StringBuilder(minOf(value.length, 256))
        var index = 0
        while (index < value.length && out.length < 220) {
            if (value.regionMatches(index, "https://", 0, 8, true) ||
                value.regionMatches(index, "http://", 0, 7, true)) {
                out.append("[url]")
                while (index < value.length && !value[index].isWhitespace() && value[index] !in ",;)") index++
                continue
            }
            if (value.regionMatches(index, "Bearer ", 0, 7, true)) {
                out.append("Bearer [redacted]")
                index += 7
                while (index < value.length && !value[index].isWhitespace() && value[index] !in ",;&") index++
                continue
            }
            val key = keys.firstOrNull { candidate ->
                value.regionMatches(index, candidate, 0, candidate.length, true) &&
                    (index == 0 || !value[index - 1].isLetterOrDigit())
            }
            if (key != null) {
                var cursor = index + key.length
                while (cursor < value.length && value[cursor].isWhitespace()) cursor++
                if (cursor < value.length && value[cursor] in "=:") {
                    cursor++
                    while (cursor < value.length && value[cursor].isWhitespace()) cursor++
                    out.append(key).append("=[redacted]")
                    while (cursor < value.length && !value[cursor].isWhitespace() && value[cursor] !in ",;&") cursor++
                    index = cursor
                    continue
                }
            }
            val ch = value[index++]
            when {
                ch == '\r' || ch == '\n' || ch == '\t' -> out.append(' ')
                ch.isLetterOrDigit() || ch in " .,_:/()=-[]" -> out.append(ch)
            }
        }
        return out.toString().trim().take(220)
    }

    private fun responseRequestId(response: Response): String = listOf(
        "X-Request-ID", "X-Correlation-ID", "X-OpenSubtitles-Request-Id", "CF-Ray", "Traceparent"
    ).firstNotNullOfOrNull { header ->
        response.header(header)?.trim()?.takeIf { it.isNotBlank() }?.let { sanitizeDiagnosticText(it).take(80) }
    }.orEmpty()

    private fun readApiJson(response: Response, action: String): JSONObject {
        val raw = response.body?.string().orEmpty()
        val parsed = if (raw.isBlank()) null else runCatching { JSONObject(raw) }.getOrNull()
        val endpoint = "${response.request.url.host}${response.request.url.encodedPath}"
        val contentType = response.header("Content-Type")?.substringBefore(';')?.take(50) ?: "unknown"
        val requestId = responseRequestId(response)
        if (!response.isSuccessful) {
            val detail = parsed?.optString("message")?.takeIf { it.isNotBlank() }
                ?: parsed?.optString("error")?.takeIf { it.isNotBlank() }
                ?: parsed?.optJSONArray("errors")?.optJSONObject(0)?.let { first ->
                    first.optString("message").ifBlank { first.optString("title") }
                }?.takeIf { it.isNotBlank() }
            val statusMessage = when (response.code) {
                401, 403 -> "The API key or account credentials were rejected."
                406 -> "The OpenSubtitles download allowance has been reached. Log in with your account in Settings or retry after the limit resets."
                429 -> "OpenSubtitles rate limit reached. Wait before trying again."
                in 500..599 -> "OpenSubtitles server error; retry later."
                else -> detail?.take(160)
            }
            val requestPart = requestId.takeIf { it.isNotBlank() }?.let { " requestId=$it" }.orEmpty()
            throw java.io.IOException(sanitizeDiagnosticText("$action failed (HTTP ${response.code}, $endpoint, $contentType). ${detail?.take(160) ?: statusMessage.orEmpty()}$requestPart"))
        }
        if (parsed == null) {
            throw java.io.IOException(
                sanitizeDiagnosticText("$action returned an unreadable response (HTTP ${response.code}, $endpoint, $contentType), not valid JSON.")
            )
        }
        return parsed
    }

    /**
     * Turn an IPTV catalogue label into an OpenSubtitles query. Provider labels such
     * as "EN - Harry Potter 4 ... Extended (2005)", "|MULTI| NF - Title 4K" or
     * "Show S02E05 1080p" rarely match the subtitle index verbatim.
     * Returns the cleaned title and an optional release year.
     */
    fun suggestedQuery(rawTitle: String): Pair<String, Int?> {
        var text = rawTitle.replace('_', ' ').replace('.', ' ')
        val year = Regex("[\\(\\[]((19|20)\\d{2})[\\)\\]]").findAll(text).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("\\b((19|20)\\d{2})\\s*$").find(text.trim())?.groupValues?.get(1)?.toIntOrNull()
        text = text.replace(Regex("\\|[^|]{1,20}\\|"), " ")                 // |EN| |MULTI|
            .replace(Regex("\\[[^\\]]{0,30}\\]"), " ")                       // [4K] [EN]
            .replace(Regex("\\((19|20)\\d{2}\\)"), " ")                         // (2005)
            .replace(Regex("\\([^)]{0,12}\\)"), " ")                           // (GB) (MULTI-SUB)
        // Repeated leading provider/language tags: "EN - ", "NF - ", "4K-AR: "
        repeat(3) { text = text.replace(Regex("^\\s*[A-Z0-9+\\-]{2,8}\\s*[-:|]\\s+"), "") }
        text = text.replace(Regex("(?i)\\bS\\d{1,2}\\s*E\\d{1,3}\\b.*$"), " ")       // drop episode marker and tail
            .replace(Regex("(?i)\\b(2160p|1080p|720p|480p|4k|uhd|fhd|hd|sd|hevc|h\\.?26[45]|x26[45]|hdr10?|dv|web-?dl|webrip|bluray|brrip|multi|vostfr|dual|sub(bed|s)?|dub(bed)?|extended|remastered|unrated|director'?s cut|imax)\\b"), " ")
            .replace(Regex("\\s{2,}"), " ").trim().trim('-', ':', '|').trim()
        return (text.ifBlank { rawTitle.trim() }) to year
    }

    /** Device language first, English as a fallback (comma list accepted by the API). */
    fun defaultLanguages(): String {
        val device = Locale.getDefault().language.lowercase(Locale.ROOT).takeIf { it.length == 2 } ?: "en"
        return if (device == "en") "en" else "$device,en"
    }

    fun search(
        context: Context,
        query: String,
        language: String,
        isEpisode: Boolean = false,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        year: Int? = null
    ): List<Result> {
        val key = apiKey(context)
        require(enabled(context) && key.isNotBlank()) { "Enable OpenSubtitles and add your API key in Settings." }
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val normalizedLanguage = language.trim().lowercase(Locale.ROOT).ifBlank { "en" }
        // OpenSubtitles' cache requires alphabetically ordered query parameters,
        // lowercase values, and '+' for spaces. A non-canonical URL is answered
        // with HTTP 301, which the earlier client incorrectly treated as failure.
        // Search URLs are built from an alphabetically sorted parameter map. Avoid
        // order_by/order_direction here: OpenSubtitles warns that server-side ordering
        // is expensive, and its default ordering is sufficient for a title search.
        val languageList = normalizedLanguage.split(',', ' ').map { it.trim() }.filter { it.isNotBlank() }
            .distinct().sorted().joinToString(",").ifBlank { "en" }
        val parameters = sortedMapOf("languages" to languageList, "query" to normalizedQuery)
        if (!isEpisode) year?.takeIf { it in 1900..2100 }?.let { parameters["year"] = it.toString() }
        if (isEpisode) {
            parameters["type"] = "episode"
            seasonNumber?.takeIf { it >= 0 }?.let { parameters["season_number"] = it.toString() }
            episodeNumber?.takeIf { it >= 0 }?.let { parameters["episode_number"] = it.toString() }
        }
        val queryString = parameters.entries.joinToString("&") { (name, value) ->
            "${java.net.URLEncoder.encode(name, "UTF-8")}=${java.net.URLEncoder.encode(value, "UTF-8")}"
        }
        // Match the older working app exactly: subtitle search is a public,
        // API-key-only request to the standard host. Do not trigger account login
        // during search. Optional account credentials are used only by /download,
        // which receives the token and base_url returned by /login.
        val url = "https://api.opensubtitles.com/api/v1/subtitles?$queryString"
        val request = Request.Builder().url(url).header("Api-Key", key)
            .header("User-Agent", USER_AGENT).header("Content-Type", "application/json")
            .header("Accept", "application/json").get().build()
        return executeSearchGetWithRetry(request).use { response ->
            val root = readApiJson(response, "OpenSubtitles search")
            val data = root.optJSONArray("data") ?: return emptyList()
            buildList {
                for (i in 0 until data.length()) {
                    val attr = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
                    val files = attr.optJSONArray("files") ?: continue
                    for (j in 0 until files.length()) {
                        val file = files.optJSONObject(j) ?: continue
                        val id = file.optLong("file_id", -1L)
                        if (id > 0) add(Result(id, attr.optString("release").ifBlank { "Subtitle result ${i + 1}" },
                            attr.optString("language", normalizedLanguage), attr.optInt("download_count", 0)))
                    }
                }
            }.take(20)
        }
    }

    /** Retry only safe search GETs on transient server/rate-limit responses. */
    private fun executeSearchGetWithRetry(request: Request): Response {
        for (attempt in 1..3) {
            val response = executeApiSafely(request)
            if (response.isSuccessful || response.code !in setOf(408, 429, 500, 502, 503, 504) || attempt == 3) {
                return response
            }
            response.close()
            Thread.sleep(300L * attempt)
        }
        throw java.io.IOException("OpenSubtitles search failed after 3 attempts.")
    }

    /** Follow only bounded HTTPS redirects between OpenSubtitles' documented
     * standard and VIP API hosts. The custom Api-Key is never sent elsewhere. */
    private fun executeApiSafely(initial: Request): Response {
        var request = initial
        val visited = linkedSetOf<String>()
        repeat(3) {
            val url = request.url
            require(isTrustedApiUrl(url)) {
                "OpenSubtitles API request or redirect left the trusted HTTPS API hosts."
            }
            if (!visited.add(url.toString())) error("OpenSubtitles returned a redirect loop.")
            val response = apiHttp.newCall(request).execute()
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val location = response.header("Location")
            if (location.isNullOrBlank()) {
                response.close()
                error("OpenSubtitles returned HTTP ${response.code} without a redirect destination. Check the API host and canonical search URL.")
            }
            val target = url.resolve(location)
            // Only the two documented OpenSubtitles API hosts receive the Api-Key.
            // Do not forward it to arbitrary CDNs or hosts from a redirect response.
            val trustedRedirect = target != null && isTrustedApiUrl(target)
            if (!trustedRedirect) {
                response.close()
                error("OpenSubtitles redirected outside its official HTTPS API hosts; the API key was not forwarded.")
            }
            val method = request.method
            val body = request.body
            if (response.code in setOf(301, 302, 303) && method != "GET") {
                response.close()
                error("OpenSubtitles returned an unexpected redirect for the download request.")
            }
            response.close()
            request = request.newBuilder().url(target!!).method(method, body).build()
        }
        error("OpenSubtitles redirected too many times.")
    }

    /** The signed file GET is safe to retry; the quota-consuming POST /download is not repeated. */
    private fun fetchSubtitleFile(link: String): ByteArray {
        var lastFailure: java.io.IOException? = null
        for (attempt in 1..3) {
            try {
                val bytes = fileHttp.newCall(Request.Builder().url(link).get().build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val preview = response.body?.byteStream()?.use { stream ->
                            runCatching { String(readBounded(stream, 2 * 1024), StandardCharsets.UTF_8) }.getOrDefault("")
                        }.orEmpty()
                        val endpoint = "${response.request.url.host}${response.request.url.encodedPath}"
                        val contentType = response.header("Content-Type")?.substringBefore(';')?.take(50) ?: "unknown"
                        val requestId = responseRequestId(response).takeIf { it.isNotBlank() }?.let { " requestId=$it" }.orEmpty()
                        val detail = sanitizeDiagnosticText(preview.take(100))
                        val retryable = response.code in setOf(408, 429, 500, 502, 503, 504)
                        val message = sanitizeDiagnosticText("Subtitle file fetch failed (HTTP ${response.code}, $endpoint, $contentType). ${detail}$requestId")
                        if (retryable) throw RetryableSubtitleHttpException(message)
                        throw java.io.IOException(message)
                    }
                    val input = response.body?.byteStream() ?: throw java.io.IOException("Subtitle file fetch returned an empty response body.")
                    input.use { stream -> readBounded(stream, 8 * 1024 * 1024) }
                }
                if (bytes.isEmpty()) throw java.io.IOException("Subtitle file fetch returned an empty file.")
                return bytes
            } catch (failure: RetryableSubtitleHttpException) {
                lastFailure = java.io.IOException(failure.message ?: "Subtitle file server error.", failure)
                if (attempt < 3) Thread.sleep(350L * attempt)
            } catch (failure: java.io.IOException) {
                throw failure
            }
        }
        throw lastFailure ?: java.io.IOException("Subtitle file fetch failed after 3 attempts.")
    }

    private class RetryableSubtitleHttpException(message: String) : java.io.IOException(message)

    fun download(context: Context, fileId: Long, contentKey: String): File {
        val key = apiKey(context)
        require(enabled(context) && key.isNotBlank()) { "Enable OpenSubtitles and add your API key in Settings." }
        val session = if (hasAccountCredentials(context)) getLoginSession(context) else null
        val apiHost = session?.apiHost ?: "api.opensubtitles.com"
        val body = JSONObject().put("file_id", fileId).toString().toRequestBody(jsonType)
        val requestBuilder = Request.Builder().url("https://$apiHost/api/v1/download")
            .header("Api-Key", key).header("User-Agent", USER_AGENT)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json").post(body)
        // As in the older working app, the account bearer token is used for the
        // download-link request only. The API key remains mandatory for the app.
        session?.let { requestBuilder.header("Authorization", "Bearer ${it.token}") }
        val request = requestBuilder.build()
        val link = executeApiSafely(request).use { response ->
            val root = readApiJson(response, "OpenSubtitles download request")
            root.optString("link").takeIf { it.startsWith("https://", true) }
                ?: throw java.io.IOException("OpenSubtitles did not return a valid HTTPS download link.")
        }
        val bytes = fetchSubtitleFile(link)
        // OpenSubtitles and phone-picked files use the same import, ZIP extraction,
        // encoding detection and subtitle parser. This keeps the online and local
        // subtitle paths behaviorally identical.
        return SubtitleFileImporter.importBytes(context, bytes, contentKey, "OpenSubtitles").file
    }

    private fun readBounded(input: java.io.InputStream, maximum: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(maximum, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= maximum) { "Subtitle download exceeds the playback-safe size limit." }
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }
}
