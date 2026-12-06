import com.techgorb.iptv.nativeapp.data.*
import com.techgorb.iptv.nativeapp.provider.*
import kotlin.coroutines.*
private fun <T> instant(block:suspend ()->T):T {
 var result:Result<T>?=null
 block.startCoroutine(object:Continuation<T> {
  override val context:CoroutineContext=EmptyCoroutineContext
  override fun resumeWith(r:Result<T>) {result=r}
 })
 return result!!.getOrThrow()
}
fun main() {
 Network.reset()
 val provider=StalkerProvider(Source(1,"Portal",SourceType.STALKER,"http://test.example/c",mac="00:11:22:33:44:55"))
 val item=MediaEntry(1,"912",Kind.SERIES,"vod::3","Shows","Example Series","/cmd","",stalkerMeta="""{"module":"vod","is_series":1,"seasons":{"1":[1,2],"2":[1,2,3]}}""")
 val seasons=instant {provider.seasons(item)}
 check(seasons.size==2)
 check(seasons.map{it.number}==listOf(1,2))
 check(Network.calls.isEmpty()) {"Season map should not cause authentication/network calls"}
 val episodes=instant {provider.episodes(item,seasons[1])}
 check(episodes.size==3 && episodes.all{it.parentId=="912"})
 check(Network.calls.isEmpty()) {"Episode metadata should not refetch known episodes"}
 println("PASS provider-supplied season maps and classic episode lists display without network calls")
}
