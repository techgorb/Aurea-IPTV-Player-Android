package com.techgorb.iptv.nativeapp.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.techgorb.iptv.nativeapp.data.CatalogDatabase
import com.techgorb.iptv.nativeapp.data.Kind

/**
 * Opened from the TV home screen's Continue watching row: plays the title from where
 * it stopped, with Aurea's Home behind it so Back stays in the app. Only titles that
 * are still in this TV's library can be opened.
 */
class ContinueFromHomeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sourceId = intent.getLongExtra("sourceId", -1L)
        val itemId = intent.getStringExtra("itemId").orEmpty().take(512)
        val kind = runCatching { Kind.valueOf(intent.getStringExtra("kind").orEmpty()) }.getOrNull()
        val home = Intent(this, MobileHomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val known = kind != null && kind != Kind.LIVE && sourceId > 0 && itemId.isNotBlank() && runCatching {
            CatalogDatabase(applicationContext).use { it.mediaById(sourceId, kind, itemId) != null }
        }.getOrDefault(false)
        if (!known) {
            Toast.makeText(this, "This title isn't in your library any more", Toast.LENGTH_LONG).show()
            startActivity(home)
        } else {
            startActivities(arrayOf(home, Intent(this, MobilePlayerActivity::class.java)
                .putExtra("sourceId", sourceId).putExtra("itemId", itemId).putExtra("kind", kind!!.name)))
        }
        finish()
    }
}
