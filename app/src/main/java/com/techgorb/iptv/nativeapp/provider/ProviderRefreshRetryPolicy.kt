package com.techgorb.iptv.nativeapp.provider

/**
 * Decides whether a provider refresh produced a genuinely new media request.
 * Xtream 404 recovery is a media-location repair: it must never retry the same
 * URL merely because a header map changed. Stalker/MAG sessions can rotate only
 * the authorization/header material while the portal returns the same link, so
 * a changed safe header set is also a valid fresh request for that provider.
 */
object ProviderRefreshRetryPolicy {
    fun shouldRetryXtream(previousUrl: String, refreshedUrl: String): Boolean =
        previousUrl.isNotBlank() && refreshedUrl.isNotBlank() && refreshedUrl != previousUrl

    fun shouldRetryStalker(
        previousUrl: String,
        refreshedUrl: String,
        previousHeaders: Map<String, String>,
        refreshedHeaders: Map<String, String>
    ): Boolean = refreshedUrl.isNotBlank() &&
        (refreshedUrl != previousUrl || refreshedHeaders != previousHeaders)
}
