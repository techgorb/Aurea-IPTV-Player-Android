package com.techgorb.iptv.nativeapp.provider
import java.io.ByteArrayInputStream
import java.io.InputStream
object Network {
    var lastFollowRedirects:Boolean?=null
    var lastAllowInsecureHttp:Boolean?=null
    var responseBody:String=""
    suspend fun <T> stream(
        url:String,
        followRedirects:Boolean=true,
        allowInsecureHttp:Boolean=false,
        reader:(InputStream)->T
    ):T {
        lastFollowRedirects=followRedirects
        lastAllowInsecureHttp=allowInsecureHttp
        return reader(ByteArrayInputStream(responseBody.toByteArray(Charsets.UTF_8)))
    }
}
