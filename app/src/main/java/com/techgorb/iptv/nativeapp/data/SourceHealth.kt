package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.net.Uri
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.provider.XtreamProvider
import com.techgorb.iptv.nativeapp.provider.M3uProvider
import com.techgorb.iptv.nativeapp.provider.XtreamM3uCompanion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** User-triggered source test. No catalogue scan and no sensitive exception text in UI/logs. */
object SourceHealth {
    data class Report(val ok: Boolean, val lines: List<String>, val expiresAt: Long)

    /** "Check this source": login, expiry, connections and catalogue counts in plain words. */
    suspend fun fullCheck(context: Context, db: CatalogDatabase, source: Source): Report = withContext(Dispatchers.IO) {
        val lines = mutableListOf<String>()
        var expiresAt = 0L
        val login = test(source, context)
        val ok = !login.contains("failed", true) && !login.contains("expired", true) && !login.contains("rejected", true)
        lines += (if (ok) "✓ " else "✗ ") + login
        if (ok) {
            val fmt = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            runCatching {
                when (source.type) {
                    SourceType.XTREAM -> XtreamProvider(source).account()
                    SourceType.M3U -> XtreamM3uCompanion.asXtreamSource(source)?.let { XtreamProvider(it).account() }
                    SourceType.STALKER -> null
                }
            }.getOrNull()?.let { a ->
                expiresAt = a.expiresAt
                lines += if (a.expiresAt > 0) "Account expires ${fmt.format(java.util.Date(a.expiresAt))} (${daysLeft(a.expiresAt)})" else "Account: no expiry date"
                if (a.maxConnections > 0) lines += "Connections: ${a.activeConnections} in use of ${a.maxConnections}"
                if (a.status.isNotBlank() && !a.status.equals("Active", true)) lines += "Status: ${a.status}"
            }
            if (source.type == SourceType.STALKER) {
                expiresAt = runCatching { StalkerProvider.shared(source).accountExpiry() }.getOrDefault(0L)
                lines += if (expiresAt > 0) "Subscription ends ${fmt.format(java.util.Date(expiresAt))} (${daysLeft(expiresAt)})" else "Subscription end: not reported by portal"
            }
        }
        SourceCounts.summary(db, source).takeIf { it.isNotBlank() }?.let { lines += it }
        val guide = runCatching { db.epgProgramCount(source.id) }.getOrDefault(-1)
        if (guide >= 0) lines += if (guide > 0) "TV guide: $guide programmes loaded" else "TV guide: none loaded"
        if (expiresAt > 0) AccountExpiry.remember(context, source.id, expiresAt)
        AppLog.record(context, "SOURCE", "SOURCE_CHECK", "type=${source.type.name} ok=$ok expiresInDays=${if (expiresAt > 0) (expiresAt - System.currentTimeMillis()) / 86_400_000L else -1}")
        Report(ok, lines, expiresAt)
    }

    private fun daysLeft(at: Long): String {
        val d = (at - System.currentTimeMillis()) / 86_400_000L
        return when { d < 0 -> "expired"; d == 0L -> "today"; d == 1L -> "1 day left"; else -> "$d days left" }
    }

    suspend fun test(source: Source, context: Context? = null): String = withTimeoutOrNull(20_000L) {
        try {
            when (source.type) {
                SourceType.STALKER -> {
                    StalkerProvider.shared(source).authenticate()
                    "Portal authentication succeeded"
                }
                SourceType.XTREAM -> {
                    XtreamProvider(source).authenticate()
                    "Xtream account authenticated"
                }
                SourceType.M3U -> withContext(Dispatchers.IO) {
                    if (com.techgorb.iptv.nativeapp.provider.PlaylistUrls.isLocalFile(source.server)) {
                        val appContext = context?.applicationContext
                            ?: return@withContext "Local M3U selected; open this test from the source manager to validate its file contents"
                        val input = try {
                            appContext.contentResolver.openInputStream(Uri.parse(source.server))
                        } catch (_: SecurityException) {
                            return@withContext "Access to the selected M3U file has expired. Choose the file again."
                        } ?: return@withContext "The selected M3U file could not be opened. Choose it again."
                        input.use { M3uProvider.probeStream(it) }
                    } else if (!source.server.startsWith("http://", true) && !source.server.startsWith("https://", true)) {
                        "Enter an HTTP(S) M3U playlist URL or choose a local M3U file"
                    } else {
                        val companion = XtreamM3uCompanion.asXtreamSource(source)
                        val apiAuthenticated = if (companion != null) {
                            withTimeoutOrNull(15_000L) {
                                try {
                                    XtreamProvider(companion).authenticate()
                                    true
                                } catch (cancel: kotlinx.coroutines.CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    false
                                }
                            } == true
                        } else false
                        if (apiAuthenticated) "Xtream-compatible M3U account authenticated"
                        else M3uProvider.probe(source)
                    }
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            "Connection test failed · check source credentials or reachability"
        }
    } ?: "Connection test timed out · existing library unchanged"
}
