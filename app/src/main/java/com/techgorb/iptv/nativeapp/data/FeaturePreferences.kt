package com.techgorb.iptv.nativeapp.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.util.Calendar

/**
 * User-facing switches for the 0.10.88 feature set. Stored in "aurea_features",
 * which is included in Backup & restore.
 */
object FeaturePreferences {
    const val STORE = "aurea_features"
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    private fun flag(c: Context, key: String, def: Boolean) = prefs(c).getBoolean(key, def)
    private fun setFlag(c: Context, key: String, v: Boolean) = prefs(c).edit().putBoolean(key, v).apply()

    // ---- Low data mode -------------------------------------------------------
    fun lowDataMode(c: Context) = flag(c, "low_data_mode", false)
    fun setLowDataMode(c: Context, v: Boolean) = setFlag(c, "low_data_mode", v)
    /** When true, low data mode only applies while on mobile/metered data. */
    fun lowDataOnlyOnMobile(c: Context) = flag(c, "low_data_only_mobile", true)
    fun setLowDataOnlyOnMobile(c: Context, v: Boolean) = setFlag(c, "low_data_only_mobile", v)

    /** True when low data limits should be applied right now. */
    fun lowDataActive(c: Context): Boolean {
        if (!lowDataMode(c)) return false
        if (!lowDataOnlyOnMobile(c)) return true
        return isMeteredNetwork(c)
    }

    fun isMeteredNetwork(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        cm.isActiveNetworkMetered
    }.getOrDefault(false)

    fun isOnWifiOrEthernet(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** Low data limits: max video height and bitrate for adaptive streams. */
    const val LOW_DATA_MAX_HEIGHT = 480
    const val LOW_DATA_MAX_WIDTH = 854
    const val LOW_DATA_MAX_BITRATE = 1_500_000

    // ---- Smart downloads -----------------------------------------------------
    fun downloadWifiOnly(c: Context) = flag(c, "dl_wifi_only", false)
    fun setDownloadWifiOnly(c: Context, v: Boolean) = setFlag(c, "dl_wifi_only", v)
    fun downloadChargingOnly(c: Context) = flag(c, "dl_charging_only", false)
    fun setDownloadChargingOnly(c: Context, v: Boolean) = setFlag(c, "dl_charging_only", v)
    fun downloadOvernightOnly(c: Context) = flag(c, "dl_overnight_only", false)
    fun setDownloadOvernightOnly(c: Context, v: Boolean) = setFlag(c, "dl_overnight_only", v)
    fun pauseDownloadsWhileWatching(c: Context) = flag(c, "dl_pause_while_watching", true)
    fun setPauseDownloadsWhileWatching(c: Context, v: Boolean) = setFlag(c, "dl_pause_while_watching", v)
    fun followedAutoDownload(c: Context) = flag(c, "follow_auto_download", true)
    fun setFollowedAutoDownload(c: Context, v: Boolean) = setFlag(c, "follow_auto_download", v)

    /** Download time slot chosen by the user, as minutes after midnight (may wrap past midnight). */
    fun downloadWindowStart(c: Context) = prefs(c).getInt("dl_window_start_min", 60)
    fun downloadWindowEnd(c: Context) = prefs(c).getInt("dl_window_end_min", 7 * 60)
    fun setDownloadWindow(c: Context, startMin: Int, endMin: Int) {
        prefs(c).edit().putInt("dl_window_start_min", startMin.coerceIn(0, 1439)).putInt("dl_window_end_min", endMin.coerceIn(0, 1439)).apply()
    }

    fun formatMinutes(c: Context, minutes: Int): String {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, minutes / 60); set(Calendar.MINUTE, minutes % 60) }
        return android.text.format.DateFormat.getTimeFormat(c).format(cal.time)
    }

    fun downloadWindowLabel(c: Context) = "${formatMinutes(c, downloadWindowStart(c))} – ${formatMinutes(c, downloadWindowEnd(c))}"

    /** Milliseconds until the user's download window opens (0 when already inside it). */
    fun millisUntilOvernightWindow(c: Context, now: Long = System.currentTimeMillis()): Long {
        val start = downloadWindowStart(c); val end = downloadWindowEnd(c)
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val inside = if (start == end) true else if (start < end) nowMin in start until end else nowMin >= start || nowMin < end
        if (inside) return 0L
        val next = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, start / 60); set(Calendar.MINUTE, start % 60)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
        }
        return (next.timeInMillis - now).coerceAtLeast(0L)
    }

    // ---- Player ---------------------------------------------------------------
    fun autoSubtitles(c: Context) = flag(c, "auto_subtitles", true)
    fun pictureInPicture(c: Context) = flag(c, "picture_in_picture", true)
    fun backupChannels(c: Context) = flag(c, "backup_channels", true)
    fun deleteWatchedDownloads(c: Context) = flag(c, "delete_watched_downloads", false)
    /** Stalker: look TMDB titles up with the portal's own search (catalogue isn't stored on the phone). */
    fun portalSearchForTmdb(c: Context) = flag(c, "portal_search_for_tmdb", true)
    fun setPortalSearchForTmdb(c: Context, v: Boolean) = setFlag(c, "portal_search_for_tmdb", v)
    fun setDeleteWatchedDownloads(c: Context, v: Boolean) = setFlag(c, "delete_watched_downloads", v)
    fun setBackupChannels(c: Context, v: Boolean) = setFlag(c, "backup_channels", v)
    fun setPictureInPicture(c: Context, v: Boolean) = setFlag(c, "picture_in_picture", v)
    fun setAutoSubtitles(c: Context, v: Boolean) = setFlag(c, "auto_subtitles", v)
    fun skipIntro(c: Context) = flag(c, "skip_intro", true)
    fun setSkipIntro(c: Context, v: Boolean) = setFlag(c, "skip_intro", v)
}
