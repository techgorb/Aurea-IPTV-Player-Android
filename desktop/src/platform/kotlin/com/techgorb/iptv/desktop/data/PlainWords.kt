package com.techgorb.iptv.desktop.data

import com.techgorb.iptv.nativeapp.provider.ProviderFailurePolicy
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Loading messages and errors in words a viewer understands. The details are in the app log. */
internal object PlainWords {
    private val PORTAL = listOf("Loading channels", "Loading the movie", "Looking through", "The portal said")

    fun error(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.take(6).toList()
        fun says(vararg words: String) = chain.any { e -> words.any { e.message.orEmpty().contains(it, true) } }
        return when {
            error is PortalRefused -> error.message.orEmpty()
            // 403 is also how providers turn away a VPN, a country or too many attempts; the login can be right.
            says("HTTP 403") -> "The provider refused the connection (403). If you use a VPN, switch it off, or on if you normally need it, and try again in a few minutes. If it stays, ask your provider whether your account is active and your internet address is blocked."
            ProviderFailurePolicy.isPermanent(error) -> "The provider didn't accept the login. Check the details and that your subscription is active."
            chain.any { it is UnknownHostException } -> "That address wasn't found. Check the spelling and your internet connection."
            chain.any { it is ConnectException || it is NoRouteToHostException } -> "The provider isn't answering. It may be down, or the address or port is wrong."
            chain.any { it is SocketTimeoutException } || says("timed out", "timeout") -> "The provider took too long to answer. Try again in a few minutes."
            says("Live TV could not be refreshed") -> "Live TV couldn't be refreshed."
            chain.any { it is SSLException } -> "A secure connection couldn't be made. If your provider's address starts with http://, use that."
            says("HTTP 404") -> "There is nothing at that address. Check the link."
            says("HTTP 5") -> "The provider has a problem right now. Try again later."
            says("The portal has no") -> "The portal has no channels, movies or series for this MAC address."
            says("no playable", "no usable", "contained no", "HTML", "web page", "login page") -> "No channels or movies were found at that address. Check that it's a playlist link."
            says("Stalker handshake", "Stalker portal URL") -> "No portal answered at that address. Check the address, and that your provider has registered this MAC address."
            says("could not be opened") -> "The playlist file can't be read. Choose it again."
            says("were incomplete", "malformed", "interrupted", "complete selected") -> "The provider sent only part of the list. Try again later."
            else -> "The provider's answer couldn't be read. Try again later."
        }
    }

    fun progress(message: String): String = when {
        message.startsWith("Authenticating") || message.startsWith("Verifying") -> "Signing in…"
        message.endsWith("…") && PORTAL.any(message::startsWith) -> message
        message.startsWith("Downloading") -> "Downloading the playlist…"
        message.startsWith("Loading the Xtream") -> "Getting the categories…"
        message.startsWith("Indexing") -> "Loading channels, movies and series…"
        message.startsWith("Indexed") && message.endsWith("…") -> message.replace("Indexed", "Loaded").replace("playlist entries", "titles")
        else -> "Saving…"
    }
}
