import com.techgorb.iptv.nativeapp.provider.XtreamPathSegmentEncoder

fun main() {
    check(XtreamPathSegmentEncoder.encode("user-name_~.01") == "user-name_~.01")
    check(XtreamPathSegmentEncoder.encode("user name") == "user%20name")
    check(XtreamPathSegmentEncoder.encode("a+b/c?d") == "a%2Bb%2Fc%3Fd")
    check(XtreamPathSegmentEncoder.encode("päss") == "p%C3%A4ss")
    check(XtreamPathSegmentEncoder.encode("100%") == "100%25")
    println("PASS: Xtream RFC 3986 path segment encoding")
}
