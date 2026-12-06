import com.techgorb.iptv.nativeapp.provider.ProviderBasicAuthPolicy

fun main() {
    check(ProviderBasicAuthPolicy.authorizationHeader("user", "password") == "Basic dXNlcjpwYXNzd29yZA==")
    check(ProviderBasicAuthPolicy.authorizationHeader("user:name", "p@ss:word") == "Basic dXNlcjpuYW1lOnBAc3M6d29yZA==")
    check(ProviderBasicAuthPolicy.authorizationHeader("", "") == null)
    println("ProviderBasicAuthPolicyTest: PASS")
}
