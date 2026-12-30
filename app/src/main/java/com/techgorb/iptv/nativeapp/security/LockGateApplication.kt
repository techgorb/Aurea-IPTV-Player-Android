package com.techgorb.iptv.nativeapp.security

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import okhttp3.OkHttpClient
import com.techgorb.iptv.nativeapp.ui.AppLockActivity
import java.util.concurrent.TimeUnit

/** Locks the whole phone app after the configured idle period, not just one screen. */
class LockGateApplication : Application(), Application.ActivityLifecycleCallbacks, ImageLoaderFactory {
    private var startedActivities = 0
    private var launchingLock = false

    override fun onCreate() {
        super.onCreate()
        com.techgorb.iptv.nativeapp.data.AppLog.appContext = this
        com.techgorb.iptv.nativeapp.data.CatalogDatabase.warmUp(this)
        com.techgorb.iptv.nativeapp.data.StorageReport.runInBackground(this)
        // Finish clearing a deleted source's data if the app was closed during it (background).
        com.techgorb.iptv.nativeapp.data.CatalogDatabase.resumeSourceCleanup(this)
        if (com.techgorb.iptv.nativeapp.BuildConfig.EMULATOR_TEST) {
            android.os.StrictMode.setThreadPolicy(android.os.StrictMode.ThreadPolicy.Builder()
                .detectDiskReads().detectDiskWrites().detectNetwork().detectCustomSlowCalls().penaltyLog().build())
            com.techgorb.iptv.nativeapp.debug.TestUiDump.install(this)
            com.techgorb.iptv.nativeapp.debug.UiAudit.install(this)
            com.techgorb.iptv.nativeapp.debug.TestSeed.install(this)
        }
        registerActivityLifecycleCallbacks(this)
        // First launch after an update: repair saved data so fixes apply without
        // clearing data (keeps sources, favourites, history, downloads, settings).
        com.techgorb.iptv.nativeapp.data.UpdateRepair.runIfUpdated(this)
        com.techgorb.iptv.nativeapp.data.CrashLog.install(this)
        // Re-queue downloads that were auto-paused for playback if the app was killed.
        com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.recover(this)
        // "Open when the TV wakes up" listener, if switched on (TVs only).
        runCatching { com.techgorb.iptv.nativeapp.data.AutoStart.syncWakeService(this) }
        val app = this
        // Background jobs are scheduled off the main thread, so the first screen opens sooner.
        Thread({
            runCatching { com.techgorb.iptv.nativeapp.data.AccountExpiry.schedule(app) }
            runCatching { com.techgorb.iptv.nativeapp.data.FollowedSeries.schedule(app) }
            runCatching { com.techgorb.iptv.nativeapp.data.OfflineAutoClean.sweep(app) }
        }, "aurea-auto-clean").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /** Players that hold a provider connection (offline playback is excluded). */
    private fun isStreamingScreen(a: Activity): Boolean {
        val name = a.javaClass.simpleName
        if (a.intent?.getBooleanExtra("offlineOnly", false) == true) return false
        return name == "MobilePlayerActivity" || name == "VlcFallbackActivity" || name == "MobileLiveActivity"
    }
    private fun gateOwner(a: Activity) = "activity:" + System.identityHashCode(a)

    /** Shared bounded artwork cache plus consistent headers for provider image hosts. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache {
            MemoryCache.Builder(this)
                // TV boxes have little memory: a smaller artwork cache there.
                .maxSizePercent(if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) 0.12 else 0.18)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("artwork_cache"))
                // TV boxes often have 8 GB of storage: keep the artwork cache smaller there.
                .maxSizeBytes(if (com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP) 128L * 1024L * 1024L else 256L * 1024L * 1024L)
                .build()
        }
        // TV: posters in 16-bit colour (half the memory; no visible difference on posters).
        .allowRgb565(com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP)
        .okHttpClient {
            OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .addInterceptor { chain ->
                    // Low data mode: ask TMDB for small artwork instead of large/original.
                    var original = chain.request()
                    if (com.techgorb.iptv.nativeapp.data.FeaturePreferences.lowDataActive(this@LockGateApplication) &&
                        original.url.host.equals("image.tmdb.org", true)) {
                        val path = original.url.encodedPath.replace(Regex("/t/p/(original|w1280|w780|w500)/"), "/t/p/w342/")
                        original = original.newBuilder().url(original.url.newBuilder().encodedPath(path).build()).build()
                    }
                    val request = original.newBuilder()
                        .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; Mobile) AppleWebKit/537.36 Chrome/122.0.0.0 Mobile Safari/537.36")
                        .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                        .build()
                    chain.proceed(request)
                }
                .build()
        }
        .crossfade(!com.techgorb.iptv.nativeapp.BuildConfig.IS_TV_APP)   // TV: no fade, less work per poster
        .build()

    override fun onActivityStarted(activity: Activity) {
        if (activity is AppLockActivity) return
        if (startedActivities == 0 && !launchingLock && SecurityPrefs.isPinEnabled(this)) {
            val prefs = getSharedPreferences("iptv_app_security", MODE_PRIVATE)
            val backgroundAt = prefs.getLong("last_background_wall_ms", 0L)
            val timeout = SecurityPrefs.timeoutMillis(this)
            val elapsed = if (backgroundAt == 0L) 0L else (System.currentTimeMillis() - backgroundAt).coerceAtLeast(0L)
            if (backgroundAt > 0L && (timeout == 0L || elapsed >= timeout)) {
                launchingLock = true
                activity.startActivity(Intent(activity, AppLockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }
        }
        startedActivities++
        com.techgorb.iptv.nativeapp.ui.AppVisibility.inForeground = true
        if (activity.javaClass.simpleName == "MobileLiveActivity")
            com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.acquire(this, gateOwner(activity))
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity is AppLockActivity) return
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        com.techgorb.iptv.nativeapp.ui.AppVisibility.inForeground = startedActivities > 0
        if (activity.javaClass.simpleName == "MobileLiveActivity")
            com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.release(this, gateOwner(activity))
        if (startedActivities == 0 && !launchingLock && SecurityPrefs.isPinEnabled(this)) {
            getSharedPreferences("iptv_app_security", MODE_PRIVATE).edit()
                .putLong("last_background_wall_ms", System.currentTimeMillis()).apply()
        }
    }

    fun lockCompleted() {
        launchingLock = false
        getSharedPreferences("iptv_app_security", MODE_PRIVATE).edit().remove("last_background_wall_ms").apply()
    }

    override fun onActivityCreated(a: Activity, b: Bundle?) {
        if (isStreamingScreen(a) && a.javaClass.simpleName != "MobileLiveActivity")
            com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.acquire(this, gateOwner(a))
    }
    override fun onActivityResumed(a: Activity) {
        if (SecurityPrefs.hideRecentPreviews(this)) a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else if (a !is AppLockActivity) a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        // TVs and boxes: visible remote focus on every screen.
        runCatching { com.techgorb.iptv.nativeapp.ui.TvFocus.attach(a) }
    }
    override fun onActivityPaused(a: Activity) = Unit
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
    override fun onActivityDestroyed(a: Activity) {
        com.techgorb.iptv.nativeapp.data.DownloadPlaybackGate.release(this, gateOwner(a))
    }
}
