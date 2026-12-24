package com.techgorb.iptv.nativeapp.debug

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.techgorb.iptv.nativeapp.data.AppLog
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceRefreshWorker
import com.techgorb.iptv.nativeapp.data.SourceType
import java.io.File

/**
 * Emulator test builds only: adds a source from a broadcast (the same steps as receiving
 * sources from the phone), so the crawl tests never depend on typing into the Add source
 * form. Writes files/seed.txt with the new id. Never active in released APKs.
 *
 * adb shell am broadcast -a com.techgorb.aurea.TEST_ADD_SOURCE -p <pkg>
 *   --es type M3U --es name Test --es server https://…/sample.m3u [--es username … --es password … --es mac …]
 */
object TestSeed {
    const val ACTION = "com.techgorb.aurea.TEST_ADD_SOURCE"
    const val ACTION_OPEN = "com.techgorb.aurea.TEST_OPEN"

    fun install(app: Application) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val pending = goAsync()
                Thread {
                    runCatching {
                        val type = SourceType.valueOf(intent.getStringExtra("type") ?: "M3U")
                        val db = CatalogDatabase(app)
                        val id = db.use {
                            it.saveSource(Source(
                                name = intent.getStringExtra("name") ?: "Test", type = type,
                                server = intent.getStringExtra("server").orEmpty(),
                                username = intent.getStringExtra("username").orEmpty(),
                                password = intent.getStringExtra("password").orEmpty(),
                                mac = intent.getStringExtra("mac").orEmpty()
                            ))
                        }
                        val all = CatalogDatabase(app).use { it.sources() }
                        com.techgorb.iptv.nativeapp.ui.SourceSelection.setEnabled(app, all, id, true)
                        app.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE).edit().putLong("active_source_id", id).apply()
                        AppLog.refreshSecrets()
                        // Import right here (the worker waits for a "connected" network,
                        // which emulators don't always report), then let the screens reload.
                        val count = kotlinx.coroutines.runBlocking {
                            CatalogDatabase(app).use { db ->
                                val repo = com.techgorb.iptv.nativeapp.data.CatalogRepository(db)
                                val source = db.source(id) ?: error("source $id missing")
                                val n = repo.scan(source) { }
                                if (type == SourceType.STALKER) runCatching { repo.quickStalkerSetup(source) }
                                n
                            }
                        }
                        val prefs = app.getSharedPreferences("native_tv_sources", Context.MODE_PRIVATE)
                        prefs.edit().putLong("catalog_revision", prefs.getLong("catalog_revision", 0) + 1L).apply()
                        SourceRefreshWorker.markSuccessfulRefresh(app, id)
                        File(app.filesDir, "seed.txt").appendText("$id ${type.name} $count\n")
                    }.onFailure { File(app.filesDir, "seed.txt").appendText("error ${it.javaClass.simpleName}: ${it.message}\n") }
                    pending.finish()
                }.start()
            }
        }
        val filter = IntentFilter(ACTION)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, filter)
        // Opens one of the app's screens by class name (screens are not exported, so the
        // test can't start them itself): --es cls MobileUsageActivity [--es args "k=v;k2=v2"]
        val opener = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val cls = intent.getStringExtra("cls") ?: return
                val name = if (cls.contains('.')) cls else "com.techgorb.iptv.nativeapp.ui.$cls"
                runCatching {
                    val open = Intent(app, Class.forName(name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    intent.getStringExtra("args").orEmpty().split(';').filter { '=' in it }.forEach { pair ->
                        val (k, v) = pair.split('=', limit = 2)
                        v.toLongOrNull()?.let { open.putExtra(k, it) } ?: when (v) {
                            "true", "false" -> open.putExtra(k, v.toBoolean())
                            else -> open.putExtra(k, v)
                        }
                    }
                    app.startActivity(open)
                }
            }
        }
        val openFilter = IntentFilter(ACTION_OPEN)
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(opener, openFilter, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(opener, openFilter)
    }
}
