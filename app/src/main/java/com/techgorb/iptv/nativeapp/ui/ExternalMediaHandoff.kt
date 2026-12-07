package com.techgorb.iptv.nativeapp.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.techgorb.iptv.nativeapp.data.CatalogRepository
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hands a provider-resolved VOD/episode URL to another installed Android app.
 * The receiving app owns the subsequent stream/download request and redirect handling.
 * Never log the URL: Xtream/Stalker links may contain provider access credentials.
 */
object ExternalMediaHandoff {
    fun offer(activity: AppCompatActivity, database: CatalogDatabase, item: MediaEntry) {
        if (item.kind == Kind.LIVE) {
            Toast.makeText(activity, "External downloads are available for movies and episodes, not live channels.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Open with another app?")
            .setMessage(
                "AUREA will share the provider's playback link with the app you choose. " +
                    "Some IPTV links contain account access details. The external app may stream or download the media independently. " +
                    "Continue only if you trust that app."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ ->
                activity.lifecycleScope.launch {
                    try {
                        val viewIntent = withContext(Dispatchers.IO) {
                            val source = database.source(item.sourceId)
                                ?: throw ExternalHandoffException("The IPTV source is no longer available.")
                            val resolvedUrl = CatalogRepository(database).resolve(source, item)
                            createViewIntent(source, item, resolvedUrl)
                        }
                        if (activity.isFinishing || activity.isDestroyed) return@launch
                        activity.startActivity(Intent.createChooser(viewIntent, "Open media with"))
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (missing: ActivityNotFoundException) {
                        Toast.makeText(activity, "No installed app can open this media link.", Toast.LENGTH_LONG).show()
                    } catch (error: ExternalHandoffException) {
                        Toast.makeText(activity, error.safeMessage, Toast.LENGTH_LONG).show()
                    } catch (_: Exception) {
                        // Do not surface or log provider URLs, tokens or embedded credentials.
                        Toast.makeText(activity, "Could not prepare the external link. Check the source and try again.", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    internal fun createViewIntent(source: Source, item: MediaEntry, resolvedUrl: String): Intent {
        val url = resolvedUrl.trim()
        val uri = runCatching { Uri.parse(url) }.getOrNull()
            ?: throw ExternalHandoffException("The provider did not return a valid media link.")
        val scheme = uri.scheme?.lowercase().orEmpty()
        if ((scheme != "http" && scheme != "https") || uri.host.isNullOrBlank() || url.any(Char::isWhitespace)) {
            throw ExternalHandoffException("The provider did not return a shareable HTTP or HTTPS media link.")
        }
        if (scheme == "http" && !source.allowInsecureHttp) {
            throw ExternalHandoffException("This source uses unencrypted HTTP. Enable Allow insecure HTTP in that source's settings before sharing its link.")
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType(item, uri))
            putExtra(Intent.EXTRA_TITLE, item.name.take(180))
        }
    }

    private fun mimeType(item: MediaEntry, uri: Uri): String {
        val extension = item.extension.ifBlank { uri.lastPathSegment.orEmpty().substringAfterLast('.', "") }
            .trimStart('.').lowercase()
        return when (extension) {
            "mkv" -> "video/x-matroska"
            "mp4", "m4v", "m4a" -> "video/mp4"
            "mov", "qt" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "webm" -> "video/webm"
            "ts", "m2ts", "mts" -> "video/mp2t"
            "mpg", "mpeg", "vob" -> "video/mpeg"
            "m3u8" -> "application/vnd.apple.mpegurl"
            "mpd" -> "application/dash+xml"
            else -> "video/*"
        }
    }

    internal class ExternalHandoffException(val safeMessage: String) : Exception(safeMessage)
}
