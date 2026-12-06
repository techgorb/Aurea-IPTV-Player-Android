package com.techgorb.iptv.nativeapp.ui

import android.content.Context
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionProvider

/** Google Cast framework configuration. An empty receiver ID uses Google's standard media receiver. */
class AureaCastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val configuredId = context.getString(com.techgorb.iptv.nativeapp.R.string.aurea_cast_receiver_app_id).trim()
        val receiverId = configuredId.takeIf { it.isNotBlank() && !it.startsWith("REPLACE_", true) }
            ?: CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
        return CastOptions.Builder()
            .setReceiverApplicationId(receiverId)
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}
