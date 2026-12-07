package com.techgorb.iptv.nativeapp.data

import android.content.Context

/**
 * Device-local download diagnostics. Stream URLs, credentials, cookies and header values
 * are redacted before writing. The log is bounded and can be copied from Downloads.
 */
object DownloadDebugLog {

    /** Now part of the single app-wide log (Settings > App log). */
    fun record(context: Context, event: String, details: String = "") {
        AppLog.record(context, "DOWNLOAD", event, details)
    }

    fun recordFailure(context: Context, stage: String, error: Throwable) {
        val details = buildString {
            append("stage=").append(stage)
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 5) {
                append("; cause[").append(depth).append("]=")
                    .append(current.javaClass.name)
                current.message?.takeIf { it.isNotBlank() }?.let {
                    append(": ").append(it)
                }
                current = current.cause
                depth++
            }
        }
        record(context, "DOWNLOAD_FAILURE", details)
    }

    fun read(context: Context): String = AppLog.read(context).ifBlank { emptyLogMessage() }

    fun clear(context: Context) = AppLog.clear(context)

    fun emptyLogMessage(): String =
        "Nothing has been logged yet.\n"

    /** Summarises common network failures without exposing request URLs or secrets. */
    fun userFacingError(error: Throwable): String {
        val chain = generateSequence(error) { it.cause }.joinToString(" | ") {
            "${it.javaClass.simpleName}: ${it.message.orEmpty()}"
        }
        val status = Regex("(?i)HTTP\\s+(\\d{3})").find(chain)?.groupValues?.getOrNull(1)
        return when {
            chain.contains("DRM", true) || chain.contains("ContentProtection", true) || chain.contains("SAMPLE-AES", true) ->
                "This item is protected by DRM or provider encryption and cannot be saved without a provider-authorized offline licence."
            chain.contains("live/dynamic", true) || chain.contains("event playlist", true) ->
                "This provider returned a live or expanding stream, not a finite movie/episode download."
            chain.contains("HLS", true) || chain.contains("DASH", true) || chain.contains("segmented", true) ->
                "The adaptive stream could not be saved. See Settings › App log for details."
            status != null -> "The provider returned HTTP $status. See Settings › App log for details."
            chain.contains("UnknownHostException", true) -> "Could not resolve the provider host. Check the connection or source address."
            chain.contains("SocketTimeoutException", true) || chain.contains("timeout", true) ->
                "The provider timed out. Check the connection and retry."
            chain.contains("SSLHandshakeException", true) || chain.contains("CertPathValidatorException", true) ->
                "The provider's secure connection could not be verified. See Settings › App log for details."
            chain.contains("offline library storage limit", true) ->
                "The offline library has reached its storage limit. Remove downloaded items and retry."
            chain.contains("free device storage", true) || chain.contains("device storage is running low", true) ||
                chain.contains("ENOSPC", true) || chain.contains("No space left", true) ->
                "There is not enough free storage for this download. Keep at least 1 GB free and retry."
            chain.contains("Permission denied", true) ->
                "Android denied access to the app's download storage. See Settings › App log for details."
            chain.contains("HLS", true) || chain.contains("manifest", true) ->
                "The provider returned a stream format that this download method cannot save."
            else -> "Download failed (${error.javaClass.simpleName}). See Settings › App log for details."
        }
    }

}
