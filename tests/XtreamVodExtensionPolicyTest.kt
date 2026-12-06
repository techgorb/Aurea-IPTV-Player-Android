import com.techgorb.iptv.nativeapp.data.Kind
import com.techgorb.iptv.nativeapp.data.SourceType
import com.techgorb.iptv.nativeapp.provider.XtreamVodExtensionPolicy

fun main() {
    check(XtreamVodExtensionPolicy.normalize("mkv") == "mkv")
    check(XtreamVodExtensionPolicy.normalize(".MKV") == "mkv")
    check(XtreamVodExtensionPolicy.normalize(" mp4 ") == "mp4")
    check(XtreamVodExtensionPolicy.normalize("../movie.mkv") == null)
    check(XtreamVodExtensionPolicy.normalize("video/x-matroska") == null)
    check(XtreamVodExtensionPolicy.normalize("") == null)
    check(XtreamVodExtensionPolicy.shouldPrefetch(SourceType.XTREAM, Kind.MOVIE))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(SourceType.M3U, Kind.MOVIE))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(SourceType.STALKER, Kind.MOVIE))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(SourceType.XTREAM, Kind.SERIES))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(SourceType.XTREAM, Kind.LIVE))
    check(XtreamVodExtensionPolicy.shouldPrefetch(true, Kind.MOVIE))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(false, Kind.MOVIE))
    check(!XtreamVodExtensionPolicy.shouldPrefetch(true, Kind.SERIES))
    println("PASS: Xtream VOD extension normalization and movie-detail prefetch policy")
}
