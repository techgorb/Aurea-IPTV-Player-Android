import com.techgorb.iptv.nativeapp.provider.Network
import com.techgorb.iptv.nativeapp.provider.StalkerProvider
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import kotlin.coroutines.*

private fun <T> runSuspend(block:suspend ()->T):T {
    var result:Result<T>?=null
    block.startCoroutine(object:Continuation<T>{
        override val context:CoroutineContext=EmptyCoroutineContext
        override fun resumeWith(value:Result<T>){result=value}
    })
    return result!!.getOrThrow()
}
fun main() {
    val portal=Source(1,"Test",SourceType.STALKER,"http://iptv.test/stalker_portal/c",mac="00:11:22:33:44:55")
    runSuspend {StalkerProvider(portal).authenticate()}
    val handshake=Network.calls.filter{it.url.contains("action=handshake")}
    check(handshake.isNotEmpty())
    check(handshake.all{!it.headers.containsKey("Authorization")}){"Bearer token was sent before authentication"}
    check(handshake.any{it.url.contains("/stalker_portal/portal.php")})
    val profile=Network.calls.firstOrNull{it.url.contains("action=get_profile")}?:error("No profile")
    check(profile.headers["Authorization"]=="Bearer test-token")
    Network.calls.clear()
    Network.rejectFirstProfile=true
    runSuspend {StalkerProvider(portal).authenticate()}
    check(Network.calls.any { it.url.contains("/stalker_portal/server/load.php") && it.url.contains("action=get_profile") }) {
        "Did not retry a second portal endpoint when the first profile was unauthorized"
    }
    Network.rejectFirstProfile=false
    Network.reset()
    Network.redirectTo="http://iptv.test/stalker_portal/c/"
    runSuspend {StalkerProvider(Source(2,"Redirect",SourceType.STALKER,"http://iptv.test",mac="00:11:22:33:44:55")).authenticate()}
    val firstRequest=Network.calls.firstOrNull{it.url.contains("action=handshake")}
    check(firstRequest?.url?.contains("/stalker_portal/portal.php")==true) {
        "Follow the portal redirect before guessing API endpoints"
    }
    Network.rejectFirstProfile=false
    Network.calls.clear()
    Network.rejectAuth=true
    val failure=runCatching {runSuspend {StalkerProvider(portal).authenticate()}}.exceptionOrNull()
    check(failure!=null && failure.message.orEmpty().contains("authorization",true))
    check(!failure.message.orEmpty().contains("test-token"))
    println("PASS: Stalker portal path probe, handshake headers, authorized profile, rejected profile fallback, authorization rejection")
}
