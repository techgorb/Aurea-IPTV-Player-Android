package com.techgorb.iptv.nativeapp.provider
import android.content.Context
import com.techgorb.iptv.nativeapp.data.*
import android.net.Uri
import java.io.InputStream

object M3uProvider {
    suspend fun import(source:Source,emit:suspend (List<MediaEntry>)->Unit):Int=0
    suspend fun importStream(source:Source,input:InputStream,emit:suspend (List<MediaEntry>)->Unit):Int=0
}
class XtreamProvider(source:Source) {
    suspend fun authenticate(){}
    suspend fun categories(kind:Kind):List<Category> = emptyList()
    suspend fun items(kind:Kind,category:Category?=null):List<MediaEntry> = emptyList()
    suspend fun episodes(series:MediaEntry):List<MediaEntry> = emptyList()
    suspend fun refreshMediaExtension(item:MediaEntry):MediaEntry? = item
    suspend fun streamItems(kind:Kind,category:Category?=null,emit:suspend (List<MediaEntry>)->Unit):Int=0
    fun playbackUrl(item:MediaEntry):String=item.url
    suspend fun resolvePlaybackUrl(item:MediaEntry):String=playbackUrl(item)
}
/** Narrow test-double for CatalogRepository's shared resolution boundary. */
object SourceMediaResolver {
    suspend fun resolve(context:Context, source:Source, item:MediaEntry):String = when(source.type) {
        SourceType.M3U -> item.url
        SourceType.XTREAM -> XtreamProvider(source).resolvePlaybackUrl(item)
        SourceType.STALKER -> if(item.kind==Kind.LIVE) StalkerProvider(source).playUrl(item) else StalkerProvider(source).vodPlayUrl(item)
    }
}
class FakeApplicationContext : Context() {
    val contentResolver=FakeContentResolver()
}
class FakeContentResolver { fun openInputStream(uri:Uri):InputStream?=null }
