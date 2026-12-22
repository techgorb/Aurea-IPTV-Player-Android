package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings > App log > Send to developer: posts the newest part of the app log as an issue in
 * the user's own private GitHub repository (e.g. "owner/aurea-logs"). The repository and a
 * token limited to that repository's issues are entered once on each device and stored
 * encrypted there; nothing is built into the app.
 *
 * On top of the log's own redaction (credentials, tokens, MACs…), the copy that leaves the
 * device names each provider by its source name instead of its server, and hides any other
 * server address or IP.
 */
object LogUpload {
    private const val PREFS = "aurea_log_upload"
    /** GitHub's issue body limit is 65,536 characters; leave room for the header. */
    private const val MAX_LOG_CHARS = 60_000

    fun repo(context: Context): String = prefs(context).getString("repo", "").orEmpty()
    fun configured(context: Context): Boolean = repo(context).isNotBlank() && token(context).isNotBlank()
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun token(context: Context): String = runCatching {
        CredentialVault.decrypt(prefs(context).getString("token", "").orEmpty())
    }.getOrDefault("")

    fun save(context: Context, repo: String, token: String) {
        prefs(context).edit()
            .putString("repo", repo.trim().removePrefix("https://github.com/").trim('/'))
            .apply { if (token.isNotBlank()) putString("token", CredentialVault.encrypt(token.trim())) }
            .apply()
    }

    fun forget(context: Context) { prefs(context).edit().clear().apply() }

    fun validRepo(repo: String): Boolean =
        Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}$").matches(repo.trim().removePrefix("https://github.com/").trim('/'))

    private val safeHosts = setOf("api.themoviedb.org", "image.tmdb.org", "api.opensubtitles.com", "api.github.com",
        "github.com", "objects.githubusercontent.com", "generativelanguage.googleapis.com")
    private val anyUrl = Regex("""(?i)\b(https?|rtsps?|rtmp|udp|ftp)://([^/\s"'<>|?#]+)""")
    private val ipv4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?\b""")

    /** The log as it will be sent: provider servers replaced by source names, other servers hidden. */
    fun prepare(context: Context): String {
        var text = AppLog.read(context)
        val sources = runCatching { CatalogDatabase(context).sources() }.getOrDefault(emptyList())
        sources.forEach { s ->
            val host = runCatching { java.net.URI(s.server.trim().let { if ("://" in it) it else "http://$it" }).host }.getOrNull()
            if (!host.isNullOrBlank()) text = text.replace(host, "[source: ${s.name}]", ignoreCase = true)
        }
        text = anyUrl.replace(text) { m ->
            val host = m.groupValues[2].substringAfterLast('@').substringBefore(':').lowercase(Locale.ROOT)
            if (host in safeHosts || host.startsWith("[source:")) m.value else "${m.groupValues[1]}://[server hidden]"
        }
        return ipv4.replace(text, "[ip hidden]")
    }

    /**
     * A short report for a QR code (TV: scanned with a phone, then sent by WhatsApp etc.):
     * app and device, the last crash in full, then as many of the newest lines as fit.
     * Cleaned exactly like the GitHub upload (no passwords, tokens, MACs or server addresses).
     */
    fun qrText(context: Context, maxChars: Int = 1800): String {
        val log = prepare(context)
        val app = if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) "TV" else "Phone"
        val head = "AUREA $app ${com.techgorb.iptv.nativeapp.BuildConfig.VERSION_NAME} (${com.techgorb.iptv.nativeapp.BuildConfig.VERSION_CODE}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n"
        val crash = log.lineSequence().lastOrNull { it.contains("APP_CRASHED") }?.trim()?.take(900)
        val out = StringBuilder(head)
        if (crash != null) out.append("LAST CRASH: ").append(crash).append("\n")
        out.append("--- newest lines ---\n")
        // Shorten each line (dates to time only, runs of spaces to one) to fit more of them.
        val lines = log.lines().filter { it.isNotBlank() && !it.contains("APP_CRASHED") }
            .map { it.replace(Regex("^\\d{4}-\\d{2}-\\d{2} "), "").replace(Regex(" {2,}"), " ").take(160) }
        val tail = ArrayList<String>()
        var room = maxChars - out.length
        for (line in lines.asReversed()) {
            if (line.length + 1 > room) break
            tail.add(line); room -= line.length + 1
        }
        tail.asReversed().forEach { out.append(it).append('\n') }
        return out.toString().take(maxChars)
    }

    /** Sends the log; returns the issue's web address. Network: call from Dispatchers.IO. */
    fun send(context: Context, note: String): String {
        val repo = repo(context); val token = token(context)
        require(repo.isNotBlank() && token.isNotBlank()) { "Set the GitHub repository and token first" }
        val log = prepare(context).takeLast(MAX_LOG_CHARS)
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val app = if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) "TV" else "Phone"
        val version = com.techgorb.iptv.nativeapp.BuildConfig.VERSION_NAME
        val title = "$app $version · $stamp" + note.trim().take(60).let { if (it.isBlank()) "" else " · $it" }
        val body = buildString {
            if (note.isNotBlank()) append("**What happened:** ").append(note.trim().take(2000)).append("\n\n")
            append("App: AUREA $app $version (${com.techgorb.iptv.nativeapp.BuildConfig.VERSION_CODE})  \n")
            append("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}  \n")
            append("Sent: $stamp\n\n")
            append("```\n").append(log.replace("```", "'''")).append("\n```\n")
        }
        val connection = (URL("https://api.github.com/repos/$repo/issues").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "Aurea-IPTV-Player")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            connection.outputStream.use { it.write(JSONObject().put("title", title).put("body", body).toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val response = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            when (code) {
                201 -> return runCatching { JSONObject(response).optString("html_url") }.getOrDefault("")
                401 -> error("GitHub refused the token (expired or mistyped)")
                403 -> error("The token can't create issues in $repo (give it Issues: Read and write)")
                404 -> error("Repository $repo not found, or the token can't see it")
                422 -> error("GitHub didn't accept the log ($code)")
                else -> error("GitHub answered $code")
            }
        } finally { connection.disconnect() }
    }
}
