package com.techgorb.iptv.nativeapp.data

import android.app.Activity
import android.app.Application
import android.os.Bundle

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
}
