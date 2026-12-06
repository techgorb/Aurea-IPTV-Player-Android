import android.content.Context
import com.techgorb.iptv.nativeapp.data.MediaEntry
import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.Source
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.XtreamM3uApiCapability

fun main() {
    val context = Context()
    val m3u = Source(
        id = 73L,
        name = "same provider account",
        type = SourceType.M3U,
        server = "http://provider.example/get.php?username=sample-user&password=sample-pass&type=m3u_plus&output=ts"
    )
    check(XtreamM3uApiCapability.providerSource(context, m3u) == null) {
        "A get.php link alone must not enable API playback before catalogue verification"
    }
    XtreamM3uApiCapability.setApiEnabled(context, m3u, true)
    val api = XtreamM3uApiCapability.providerSource(context, m3u)
        ?: error("Verified same-account M3U source should expose its Xtream API companion")
    check(api.type == SourceType.XTREAM)
    check(api.id == m3u.id)
    check(api.server == "http://provider.example")
    check(api.username == "sample-user" && api.password == "sample-pass")
    check(m3u.type == SourceType.M3U && m3u.username.isBlank() && m3u.password.isBlank()) {
        "The saved M3U source must remain unchanged; credentials are derived transiently"
    }
    val item = MediaEntry(
        sourceId = m3u.id, id = "123", kind = Kind.MOVIE, categoryId = "1",
        categoryName = "Movies", name = "Movie", url = "", artwork = "", extension = "mkv"
    )
    check(XtreamM3uApiCapability.playbackUrl(context, m3u, item) ==
        "http://provider.example/movie/sample-user/sample-pass/123.mkv")

    val signedPlaylistItem = item.copy(
        id = "playlist-entry-1",
        url = "https://edge.example.test/vod/movie.mkv?signature=opaque-value&expires=999999|User-Agent=PlaylistClient%2F1.0&Referer=https%3A%2F%2Fportal.example.test%2F"
    )
    check(XtreamM3uApiCapability.playbackUrl(context, m3u, signedPlaylistItem) == signedPlaylistItem.url) {
        "A verified companion API must never replace a direct signed M3U media URL or its per-entry headers"
    }
    val edited = m3u.copy(server = "http://provider.example/new.m3u?username=sample-user&password=sample-pass")
    check(XtreamM3uApiCapability.providerSource(context, edited) == null) {
        "Changing the source endpoint to non-get.php must invalidate capability even with an old preference"
    }
    XtreamM3uApiCapability.clearCapability(context, m3u.id)
    check(XtreamM3uApiCapability.providerSource(context, m3u) == null) {
        "Clearing capability must return the original source to normal M3U behaviour"
    }
    val xtream = Source(id=74L,name="native xtream",type=SourceType.XTREAM,server="http://provider.example",username="u",password="p")
    check(XtreamM3uApiCapability.providerSource(context, xtream) == xtream) {
        "Native Xtream sources must keep their existing behaviour"
    }
    val stalker = Source(id=75L,name="stalker",type=SourceType.STALKER,server="http://portal.example")
    check(XtreamM3uApiCapability.providerSource(context, stalker) == null)
    println("XtreamM3uApiCapabilityTest: PASS")
}
