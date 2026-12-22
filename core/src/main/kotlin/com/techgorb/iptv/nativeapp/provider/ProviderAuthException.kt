package com.techgorb.iptv.nativeapp.provider

import java.io.IOException

/** Authentication is permanent until the viewer changes credentials. */
class ProviderAuthException(message:String, cause:Throwable?=null):IOException(message,cause)

/** Keep this independent of UI so WorkManager and source setup agree. */
object ProviderFailurePolicy {
    fun isPermanent(error:Throwable):Boolean {
        var current:Throwable?=error
        while(current!=null) {
            if(current is ProviderAuthException)return true
            val message=current.message.orEmpty()
            if(message.contains("HTTP 401",true) || message.contains("HTTP 403",true))return true
            current=current.cause
        }
        return false
    }
}
