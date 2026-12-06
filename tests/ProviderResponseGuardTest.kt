import com.techgorb.iptv.nativeapp.provider.ProviderResponseGuard
import java.io.IOException

private fun reject(body:String,expected:Char,reason:String) {
    try {ProviderResponseGuard.requireJsonContainer(body,expected,"Test request");error("Accepted invalid response")}
    catch(e:IOException) {
        check(e.message.orEmpty().contains(reason,ignoreCase=true)) {"Missing '$reason': ${e.message}"}
        check(!e.message.orEmpty().contains("SECRET_TOKEN")) {"Leaked private response"}
    }
}
fun main() {
    check(ProviderResponseGuard.requireJsonContainer("  \uFEFF{\"js\": {\"token\":\"abc\"}} ",'{',"Handshake").startsWith("{"))
    check(ProviderResponseGuard.requireJsonContainer("[1,2]",'[',"Categories")=="[1,2]")
    reject("Authorization",'{',"authorization")
    reject("\"Authorization\"",'{',"authorization")
    reject("Unauthorized",'{',"authorization")
    reject("{\"error\":\"SECRET_TOKEN\"}",'[',"wrong JSON type")
    reject("<html>Sign in</html>",'{',"HTML")
    reject("#EXTM3U",'{',"non-JSON")
    reject("",'{',"empty")
    reject("null",'{',"non-JSON")
    reject("[1,2]",'{',"wrong JSON type")
    println("PASS: 11 provider response checks (plain Authorization, type mismatch, HTML, empty, secrets)")
}
