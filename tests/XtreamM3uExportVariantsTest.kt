import com.techgorb.iptv.nativeapp.provider.XtreamM3uExportVariants

fun main() {
    val original = "https://iptv.example:8080/get.php?username=alice&password=p%2B%26w&type=m3u_plus&output=TS&token=a%2Fb#playlist"
    val sameProviderExport = "http://provider.example/get.php?username=sample-user&password=sample-pass&type=m3u_plus&output=ts"
    val sameProviderVariants = XtreamM3uExportVariants.candidates(sameProviderExport)
    check(sameProviderVariants.isNotEmpty())
    check(sameProviderVariants.all { it.contains("username=sample-user") && it.contains("password=sample-pass") })
    check(sameProviderVariants.none { it.contains("password=sample-pass&type=") && !it.contains("output=") })

    val candidates = XtreamM3uExportVariants.candidates(original)
    check(candidates.isNotEmpty()) { "Expected authenticated get.php export alternatives" }
    check(candidates.first().contains("username=alice&password=p%2B%26w&token=a%2Fb&type=m3u_plus&output=ts#playlist"))
    check(candidates.any { it.contains("type=m3u&") && it.endsWith("output=ts#playlist") })
    check(candidates.all { it.contains("username=alice") && it.contains("password=p%2B%26w") && it.contains("token=a%2Fb") })
    check(candidates.size <= 6)
    check(XtreamM3uExportVariants.candidates("https://iptv.example/get.php?username=alice&type=m3u_plus&output=ts").isEmpty())
    check(XtreamM3uExportVariants.candidates("https://iptv.example/player_api.php?username=alice&password=secret").isEmpty())
    check(XtreamM3uExportVariants.candidates("https://iptv.example/get.php?username=&password=secret&type=m3u_plus").isEmpty())
    check(XtreamM3uExportVariants.candidates("https://iptv.example/GET.PHP?username=a&password=b&type=m3u_plus&output=ts").isNotEmpty())
    println("PASS: Xtream M3U export variants preserve encoded credentials/signatures/fragments, normalize TS, test m3u_plus/m3u, and reject incomplete or non-get.php URLs")
}
