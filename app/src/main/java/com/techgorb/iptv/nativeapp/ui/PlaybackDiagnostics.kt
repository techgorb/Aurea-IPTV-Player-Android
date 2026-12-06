package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import java.io.File

/** Local, credential-safe playback diagnostics. Never records URLs, headers or provider credentials. */
object PlaybackDiagnostics {
    private const val FILE_NAME = "playback-diagnostics.log"
    private const val MAX_BYTES = 256 * 1024L
    private val URL_PATTERN = Regex("""(?i)\b(?:https?|rtsps?|rtmp|ftp)://[^\s|]+""")
    private val CREDENTIAL_PATTERN = Regex(
        """(?i)\b(password|passwd|token|api[_-]?key|authorization|cookie|username)\s*[:=]\s*[^,\s|]+"""
    )

    /** Returns only the bounded, redacted local diagnostic file for user-assisted support. */
    fun read(context: Context): String = com.techgorb.iptv.nativeapp.data.AppLog.read(context)

    fun record(
        context: Context,
        event: String,
        sourceType: String,
        kind: String,
        positionMs: Long,
        bufferedMs: Long,
        attempt: Int = 0,
        error: Throwable? = null,
        note: String = ""
    ) {
        val status = error?.let(::httpStatus)
        val root = error?.let(::rootCause)
        val appVersion = runCatching {
            val info = context.applicationContext.packageManager.getPackageInfo(context.applicationContext.packageName, 0)
            "${info.versionName.orEmpty()}(${info.longVersionCode})"
        }.getOrDefault("unknown")
        val safeNote = sanitizeNote(note)
        val line = buildString {
            append(System.currentTimeMillis()).append('|').append(event)
            append("|appVersion=").append(appVersion.filter { it.isLetterOrDigit() || it in "._()-" }.take(48))
            append("|sourceType=").append(sourceType)
            append("|kind=").append(kind)
            append("|positionMs=").append(positionMs.coerceAtLeast(0L))
            append("|bufferedMs=").append(bufferedMs.coerceAtLeast(0L))
            append("|attempt=").append(attempt)
            if (error != null) {
                if (error is PlaybackException) {
                    append("|errorCode=").append(error.errorCodeName.take(80))
                }
                append("|httpStatus=").append(status ?: 0)
                append("|cause=").append(root?.javaClass?.simpleName ?: error.javaClass.simpleName)
                val codec = generateSequence<Throwable>(error) { it.cause }
                    .firstOrNull { it.javaClass.simpleName.contains("CodecException", true) }
                if (codec != null) {
                    val diagnostic = reflectedString(codec, "getDiagnosticInfo")
                    val code = reflectedInt(codec, "getErrorCode")
                    val recoverable = reflectedBoolean(codec, "isRecoverable")
                    val transient = reflectedBoolean(codec, "isTransient")
                    if (code != null) {
                        append("|codecErrorCode=").append(code)
                        append("|codecErrorHex=0x").append(java.lang.Integer.toHexString(code).uppercase(java.util.Locale.ROOT))
                    }
                    if (recoverable != null) append("|codecRecoverable=").append(recoverable)
                    if (transient != null) append("|codecTransient=").append(transient)
                    val safeDiagnostic = sanitizeNote(diagnostic).take(100)
                    if (safeDiagnostic.isNotBlank()) append("|codecDiagnostic=").append(safeDiagnostic)
                }
            }
            if (safeNote.isNotBlank()) append("|note=").append(safeNote)
            append('\n')
        }
        // Single app-wide log (Settings > App log); the line is redacted again there.
        com.techgorb.iptv.nativeapp.data.AppLog.record(context, "PLAYBACK", event,
            ("source=" + line.substringAfter("|sourceType=")).trimEnd('\n').replace('|', ' '))
    }

    private fun redactSensitiveValues(value: String): String {
        val withoutUrls = URL_PATTERN.replace(value, "URL_REDACTED")
        return CREDENTIAL_PATTERN.replace(withoutUrls) { match ->
            "${match.groupValues[1]}=REDACTED"
        }
    }

    /** Preserve diagnostic fields while redacting older report lines copied from Settings. */
    private fun sanitizeReport(value: String): String = redactSensitiveValues(value)

    /** Remove URLs and credential-like values before a note reaches disk or Logcat. */
    private fun sanitizeNote(value: String): String = redactSensitiveValues(value)
        .filter { it.isLetterOrDigit() || it in " .,_-:/()=" }
        .take(320)

    /** Safe codec details used to choose/verify a genuine decoder fallback path. */
    fun codecDetails(error: PlaybackException): String {
        val codec = generateSequence<Throwable>(error) { it.cause }
            .firstOrNull { it.javaClass.simpleName.contains("CodecException", true) } ?: return "codec=unknown"
        val code = reflectedInt(codec, "getErrorCode")
        val diagnostic = reflectedString(codec, "getDiagnosticInfo")
        val recoverable = reflectedBoolean(codec, "isRecoverable")
        val transient = reflectedBoolean(codec, "isTransient")
        val unsupportedSetting = code == -2147479527 || diagnostic.contains("error_neg_2147479527", true) ||
            diagnostic.contains("80001019", true)
        return buildString {
            append("codec=MediaCodecException")
            if (code != null) {
                append(" errorCode=").append(code)
                append(" errorHex=0x").append(java.lang.Integer.toHexString(code).uppercase(java.util.Locale.ROOT))
            }
            if (recoverable != null) append(" recoverable=").append(recoverable)
            if (transient != null) append(" transient=").append(transient)
            if (unsupportedSetting) append(" classification=unsupported_setting")
        }
    }

    private fun reflectedString(target: Any, method: String): String = runCatching {
        target.javaClass.getMethod(method).invoke(target)?.toString().orEmpty()
    }.getOrDefault("")

    private fun reflectedInt(target: Any, method: String): Int? = runCatching {
        (target.javaClass.getMethod(method).invoke(target) as? Number)?.toInt()
    }.getOrNull()

    private fun reflectedBoolean(target: Any, method: String): Boolean? = runCatching {
        target.javaClass.getMethod(method).invoke(target) as? Boolean
    }.getOrNull()

    fun httpStatus(error: Throwable): Int? = generateSequence<Throwable>(error) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()?.responseCode

    private fun rootCause(error: Throwable): Throwable = generateSequence<Throwable>(error) { it.cause }.last()
}
