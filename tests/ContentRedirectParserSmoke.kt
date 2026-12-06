import com.techgorb.iptv.nativeapp.provider.ContentRedirectParser

fun main() {
    check(ContentRedirectParser.findTarget("<html><head><meta http-equiv=\"refresh\" content=\"0;url=/playlist.m3u\"></head></html>") == "/playlist.m3u")
    check(ContentRedirectParser.findTarget("<meta content='0; URL=https://cdn.example/list.m3u' http-equiv='refresh'>") == "https://cdn.example/list.m3u")
    check(ContentRedirectParser.findTarget("<meta http-equiv=refresh content=0;url=https://cdn.example/list.m3u?x=1&amp;y=2>") == "https://cdn.example/list.m3u?x=1&y=2")
    check(ContentRedirectParser.findTarget("<script>window.location.href = '../catalog.json';</script>") == "../catalog.json")
    check(ContentRedirectParser.findTarget("<script>location.replace('/next')</script>") == "/next")
    check(ContentRedirectParser.findTarget("<script>top.location.assign('https://cdn.example/portal.php')</script>") == "https://cdn.example/portal.php")
    check(ContentRedirectParser.findTarget("#EXTM3U\n#EXTINF:-1,Channel\nhttps://example.test/a.ts") == null)
    check(ContentRedirectParser.isAllowedSchemeTransition("http", "https", false))
    check(!ContentRedirectParser.isAllowedSchemeTransition("https", "http", false))
    check(ContentRedirectParser.isAllowedSchemeTransition("https", "http", true))
    println("PASS: meta-refresh, JavaScript, relative, HTTP downgrade and non-HTML parser cases")
}
