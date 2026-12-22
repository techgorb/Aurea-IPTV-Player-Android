package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.provider.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** A portal's refusal, with [message] in words for the viewer. */
class PortalRefused(message: String, cause: Throwable) : IOException(message, cause)

/**
 * After a portal refused the login: finds out at which step. A portal can say no to the MAC address, but
 * also to the internet connection, or just to one of the usual places a login is looked for.
 */
internal object PortalCheck {
    /** [words] for the viewer; [details] for the log: only usual paths and answers, no server or MAC address. */
    class Result(val words: String, val details: String)

    private const val AGENT = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
    private val PATHS = listOf("/portal.php", "/server/load.php", "/stalker_portal/server/load.php", "/c/portal.php", "/load.php")
    private val REFUSALS = listOf("authorization", "unauthorized", "access denied", "invalid token", "not authorized")

    suspend fun of(source: Source): Result = withContext(Dispatchers.IO) {
        val seen = mutableListOf<String>()
        var token = false; var profile = ""; var forbidden = 0; var reached = 0; var shield = false
        withTimeoutOrNull(25_000) {
            for ((name, base) in bases(source)) for (path in PATHS) {
                ensureActive()
                val hello = ask(source, "$base$path?type=stb&action=handshake&token=&JsHttpRequest=1-xml", "")
                seen += "$name$path=${hello.kind}"
                if (hello.code > 0) reached++
                if (hello.code == 401 || hello.code == 403 || hello.kind.endsWith("refused")) forbidden++
                shield = shield || hello.shield
                val key = hello.js?.let { (it as? JSONObject)?.optString("token") }.orEmpty()
                if (key.isBlank()) continue
                token = true
                val answer = ask(source, "$base$path?type=stb&action=get_profile&JsHttpRequest=1-xml&hd=1&ver=ImageDescription%3A%200.2.18-r23-250&num_banks=2", key)
                val js = answer.js as? JSONObject
                profile = answer.kind + (js?.let { " status=${it.optInt("status", -1)} blocked=${it.optString("block_msg").let { m -> m.isNotBlank() && m != "null" }}" } ?: "")
                seen += "profile=$profile"
                break
            }
        }
        val words = when {
            token -> "The portal was found, but it doesn't accept this MAC address. Check that it's exactly the one your provider registered, and that your subscription is active."
            shield && forbidden > 0 -> "The provider's website protection blocked this PC before the MAC address was checked. Turn off a VPN if you use one, or ask your provider."
            forbidden > 0 && forbidden == reached -> "The server refused the connection before the MAC address was checked. It may block this internet connection or a VPN, or the address isn't complete."
            forbidden > 0 -> "No portal login was found at this address. Copy the portal address exactly as your provider gave it, including any part after the server name such as /c/ or /stalker_portal/c/."
            else -> "The portal didn't accept the login. Check the address and the MAC address."
        }
        Result(words, seen.joinToString(" "))
    }

    private suspend fun bases(source: Source): List<Pair<String, String>> {
        val typed = Network.normalize(source.server)
        fun base(address: String): String {
            var now = address.substringBefore('?').substringBefore('#').trimEnd('/')
            while (true) now = now.replace(Regex("/(c|portal\\.php|server/load\\.php|load\\.php)$", RegexOption.IGNORE_CASE), "").also { if (it == now) return it }
        }
        val moved = try { Network.portalRedirectTargets(typed, headers(source, ""), true, true) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { emptyList() }
        val uri = URI(typed)
        return (moved.map { "moved:" to base(it) } + ("typed:" to base(typed)) + ("server:" to "${uri.scheme}://${uri.rawAuthority}")).distinctBy { it.second }
    }

    private fun headers(source: Source, token: String) = buildMap {
        put("User-Agent", AGENT); put("X-User-Agent", "Model: MAG250; Link: WiFi")
        put("Cookie", "mac=${source.mac}; stb_lang=en; timezone=${java.util.TimeZone.getDefault().id}")
        if (token.isNotBlank()) put("Authorization", "Bearer $token")
    }

    private class Answer(val code: Int, val kind: String, val js: Any? = null, val shield: Boolean = false)
    private fun ask(source: Source, address: String, token: String): Answer = try {
        val connection = URI(address).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000; connection.readTimeout = 8000; connection.instanceFollowRedirects = false
            headers(source, token).forEach(connection::setRequestProperty)
            val code = connection.responseCode
            val shield = code in listOf(403, 429, 503) && connection.getHeaderField("Server").orEmpty().contains("cloudflare", true)
            val text = (if (code < 400) connection.inputStream else connection.errorStream)?.use { String(it.readNBytes(200_000)) }.orEmpty()
            val js = runCatching { JSONObject(text).opt("js") }.getOrNull()
            val says = when (js) { is String -> js; is JSONObject -> js.optString("error") + " " + js.optString("message"); else -> "" }
            val kind = when {
                REFUSALS.any { says.contains(it, true) } -> "refused"
                js is JSONObject && js.optString("token").isNotBlank() -> "token"
                js is JSONObject -> "answer"
                js != null -> "no"
                text.isBlank() -> "empty"
                text.trimStart().startsWith("<") -> "page"
                else -> if (REFUSALS.any { text.contains(it, true) }) "text-refused" else "text"
            }
            Answer(code, "$code/$kind${if (shield) "/cloudflare" else ""}", js, shield)
        } finally { connection.disconnect() }
    } catch (error: Exception) { Answer(0, error.javaClass.simpleName) }
}
