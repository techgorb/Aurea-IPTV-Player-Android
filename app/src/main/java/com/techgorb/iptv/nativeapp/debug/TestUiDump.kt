package com.techgorb.iptv.nativeapp.debug

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.lang.ref.WeakReference

/**
 * Emulator test builds only (BuildConfig.EMULATOR_TEST): writes the visible screen's
 * views (text, description, position) to files/ui.xml on a broadcast, in the same
 * shape as Android's uiautomator dump. uiautomator cannot read a screen while video
 * plays, so the phone test uses this for the players. Never active in released APKs.
 */
object TestUiDump {
    const val ACTION = "com.techgorb.aurea.TEST_DUMP_UI"
    private var resumed: WeakReference<Activity>? = null

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed = WeakReference(activity) }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val activity = resumed?.get() ?: return
                val out = StringBuilder("<?xml version='1.0' encoding='UTF-8'?><hierarchy rotation=\"0\">")
                // Every window of the app (dialogs and sheets too), else the activity's own window.
                val roots = runCatching {
                    val global = Class.forName("android.view.WindowManagerGlobal")
                    val instance = global.getMethod("getInstance").invoke(null)
                    val field = global.getDeclaredField("mViews").apply { isAccessible = true }
                    @Suppress("UNCHECKED_CAST")
                    (field.get(instance) as List<View>).toList()
                }.getOrNull()?.filter { it.isShown }?.takeIf { it.isNotEmpty() } ?: listOf(activity.window.decorView)
                roots.forEach { root -> runCatching { write(root, activity.packageName, out) } }
                out.append("</hierarchy>")
                runCatching { File(context.filesDir, "ui.xml").writeText(out.toString()) }
            }
        }
        val filter = IntentFilter(ACTION)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, filter)
    }

    private fun esc(s: CharSequence?) = (s ?: "").toString()
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("\n", "&#10;")

    private fun write(view: View, pkg: String, out: StringBuilder) {
        if (view.visibility != View.VISIBLE || !view.isShown) return
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val text = (view as? TextView)?.text
        out.append("<node text=\"").append(esc(text))
            .append("\" resource-id=\"\" class=\"").append(view.javaClass.name)
            .append("\" package=\"").append(pkg)
            .append("\" content-desc=\"").append(esc(view.contentDescription))
            .append("\" clickable=\"").append(view.isClickable)
            .append("\" focusable=\"").append(view.isFocusable).append("\" focused=\"").append(view.isFocused)
            .append("\" enabled=\"").append(view.isEnabled)
            .append("\" bounds=\"[").append(loc[0]).append(',').append(loc[1]).append("][")
            .append(loc[0] + view.width).append(',').append(loc[1] + view.height).append("]\">")
        if (view is ViewGroup) for (i in 0 until view.childCount) write(view.getChildAt(i), pkg, out)
        out.append("</node>")
    }
}
