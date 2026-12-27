package com.techgorb.iptv.nativeapp.ui

/**
 * What an error says to the viewer: plain words, never raw technical text, and never a
 * provider's address (a host, an IP, a link with a login in it).
 */
object UserError {
    private val link = Regex("""(?i)\b[a-z][a-z0-9+.-]*://\S+""")
    private val hostPort = Regex("""(?i)\b(?:\d{1,3}(?:\.\d{1,3}){3}|(?:[a-z0-9-]+\.)+[a-z]{2,})(?::\d{2,5})?(?:/\S*)?""")
    private val technical = Regex("""(?i)(exception|java\.|kotlin\.|okhttp|errno|\bat [a-z]+\.|cleartext|eaddr|econn|\bnull\b)""")

    fun text(error: Throwable?, fallback: String): String {
        if (error == null) return fallback
        var cause: Throwable? = error
        while (cause != null) {
            when (cause) {
                is java.net.UnknownHostException -> return "Couldn't reach the provider. Check the internet connection."
                is java.net.SocketTimeoutException -> return "The provider took too long to answer. Try again."
                is java.net.ConnectException, is java.net.NoRouteToHostException -> return "Couldn't connect to the provider. Try again later."
                is javax.net.ssl.SSLException -> return "The secure connection to the provider failed."
            }
            cause = cause.cause?.takeIf { it !== cause }
        }
        val raw = error.message?.trim().orEmpty()
        if (raw.isEmpty()) return fallback
        Regex("""(?i)\bHTTP\s*(\d{3})\b""").find(raw)?.let { m ->
            val code = m.groupValues[1]
            if (link.containsMatchIn(raw) || hostPort.containsMatchIn(raw) || technical.containsMatchIn(raw)) return when (code) {
                "401", "403" -> "The provider refused access ($code). Check the account or try again later."
                "404" -> "The provider doesn't have this any more (404)."
                "429", "458", "509" -> "The provider is limiting connections ($code). Try again in a moment."
                else -> "The provider answered with an error ($code). Try again later."
            }
        }
        if (technical.containsMatchIn(raw)) return fallback
        val cleaned = hostPort.replace(link.replace(raw, "the provider"), "the provider")
        return cleaned.take(160)
    }
}
