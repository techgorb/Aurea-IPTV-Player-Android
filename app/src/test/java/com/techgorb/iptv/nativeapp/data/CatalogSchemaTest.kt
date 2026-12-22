package com.techgorb.iptv.nativeapp.data

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Windows app's tables (core's CatalogSchema) must stay the same as the Android database's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, application = android.app.Application::class)
class CatalogSchemaTest {
    private fun tables(db: SQLiteDatabase) =
        db.rawQuery("SELECT name,sql FROM sqlite_master WHERE sql IS NOT NULL AND name<>'android_metadata' ORDER BY name", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1).replace(Regex("\\s"), "")) }
        }

    @Test fun windowsUsesTheSameTables() {
        CatalogDatabase(RuntimeEnvironment.getApplication()).use { android ->
            val windows = SQLiteDatabase.create(null).apply { CatalogSchema.CREATE.forEach(::execSQL) }
            assertEquals(tables(android.readableDatabase), tables(windows))
            assertEquals(android.readableDatabase.version, CatalogSchema.VERSION)
            windows.close()
        }
    }
}
