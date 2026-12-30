package com.techgorb.iptv.nativeapp.data

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Records any crash in Settings > App log (screen, exception, top of the stack) before
 * Android's normal crash handling runs. No URLs, logins or user data are written:
 * AppLog redacts as usual and only class/method names are kept from the stack.
 */
object CrashLog {
    @Volatile private var currentScreen = "-"

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { currentScreen = a.javaClass.simpleName }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
        recordLastExit(app)
        watchMainThread(app)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val root = generateSequence(error) { it.cause }.last()
                val frames = (error.stackTrace.take(8) + root.stackTrace.take(4))
                    .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                AppLog.record(app, "CRASH", "APP_CRASHED",
                    "screen=$currentScreen thread=${thread.name} error=${error.javaClass.simpleName} root=${root.javaClass.simpleName} at=$frames")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun frames(trace: Array<StackTraceElement>, count: Int) = trace.take(count)
        .joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }

    /**
     * Freezes: a low-priority thread checks that the main thread answers. If it is stuck for
     * 2.5 s, what it is doing is logged once (FREEZE), and how long it took when it answers
     * again (FREEZE_ENDED). One tiny message a second: no cost while the app is idle.
     */
    private fun watchMainThread(app: Application) {
        val main = Handler(Looper.getMainLooper())
        Thread({
            while (true) {
                val answered = java.util.concurrent.atomic.AtomicBoolean(false)
                val asked = SystemClock.uptimeMillis()
                main.post { answered.set(true) }
                var reported = false
                while (!answered.get()) {
                    Thread.sleep(250)
                    val stuck = SystemClock.uptimeMillis() - asked
                    if (!reported && stuck >= 2_500) {
                        reported = true
                        AppLog.record(app, "FREEZE", "MAIN_THREAD_STUCK",
                            "screen=$currentScreen stuckMs=$stuck at=${frames(Looper.getMainLooper().thread.stackTrace, 8)} " +
                                "app=${frames(Looper.getMainLooper().thread.stackTrace.filter { it.className.startsWith("com.techgorb") }.toTypedArray(), 6)}")
                    }
                }
                if (reported) AppLog.record(app, "FREEZE", "FREEZE_ENDED",
                    "screen=$currentScreen totalMs=${SystemClock.uptimeMillis() - asked}")
                Thread.sleep(1_000)
            }
        }, "aurea-freeze-watch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** Why Android ended the app last time (out of memory, not responding, a crash in the
     *  video engine...): those leave no line of their own, so read them at the next start. */
    private fun recordLastExit(app: Application) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        Thread({
            runCatching {
                val prefs = app.getSharedPreferences("aurea_app_log", Context.MODE_PRIVATE)
                val seen = prefs.getLong("last_exit_seen", 0L)
                val am = app.getSystemService(ActivityManager::class.java) ?: return@runCatching
                val exits = am.getHistoricalProcessExitReasons(app.packageName, 0, 5).filter { it.timestamp > seen }
                exits.sortedBy { it.timestamp }.forEach { e ->
                    val reason = when (e.reason) {
                        ApplicationExitInfo.REASON_ANR -> "not_responding"
                        ApplicationExitInfo.REASON_CRASH -> "crash"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
                        ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
                        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resources"
                        ApplicationExitInfo.REASON_SIGNALED -> "signaled"
                        ApplicationExitInfo.REASON_USER_REQUESTED -> "user_closed"
                        ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
                        ApplicationExitInfo.REASON_EXIT_SELF -> "exit_self"
                        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init_failure"
                        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
                        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
                        ApplicationExitInfo.REASON_OTHER -> "other"
                        else -> "unknown_${e.reason}"
                    }
                    if (reason == "user_closed" || reason == "exit_self") return@forEach
                    val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(e.timestamp))
                    AppLog.record(app, "EXIT", "LAST_RUN_ENDED",
                        "when=$stamp reason=$reason status=${e.status} importance=${e.importance} " +
                            "pssMb=${e.pss / 1024} rssMb=${e.rss / 1024} note=${e.description.orEmpty().take(160)}")
                    if (e.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                        e.traceInputStream?.bufferedReader()?.use { r ->
                            val main = r.lineSequence().dropWhile { !it.startsWith("\"main\"") }.take(40)
                                .filter { it.trim().startsWith("at ") }.take(14)
                                .joinToString(" <- ") { it.trim().removePrefix("at ").substringBefore('(').split('.').takeLast(2).joinToString(".") }
                            if (main.isNotBlank()) AppLog.record(app, "EXIT", "NOT_RESPONDING_AT", "at=$main")
                        }
                    }
                }
                exits.maxOfOrNull { it.timestamp }?.let { prefs.edit().putLong("last_exit_seen", it).apply() }
            }
        }, "aurea-exit-reason").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
}
