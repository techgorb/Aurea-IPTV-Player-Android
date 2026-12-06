import com.techgorb.iptv.nativeapp.provider.PlaybackNetworkPolicy
import com.techgorb.iptv.nativeapp.provider.PlaybackFormatPolicy

fun main() {
    check(PlaybackNetworkPolicy.isAllowedScheme("https", false))
    check(PlaybackNetworkPolicy.isAllowedScheme("HTTPS", false))
    check(!PlaybackNetworkPolicy.isAllowedScheme("http", false))
    check(PlaybackNetworkPolicy.isAllowedScheme("http", true))
    check(!PlaybackNetworkPolicy.isAllowedScheme("ftp", true))
    check(!PlaybackNetworkPolicy.isAllowedScheme(null, true))
    check(!PlaybackNetworkPolicy.isAllowedScheme("file", true))
    // RTSP is routed by DefaultMediaSourceFactory's RTSP module, not by the
    // generic HTTP DataSource policy also used by segmented downloads.
    check(!PlaybackNetworkPolicy.isAllowedScheme("rtsp", true))

    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.mp4?token=x") == "video/mp4")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.mkv") == "video/x-matroska")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.webm") == "video/webm")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.ts") == "video/mp2t")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.m2ts") == "video/mp2t")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/live.m3u8") == "application/x-mpegURL")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/manifest.mpd") == "application/dash+xml")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/manifest.ism/Manifest") == "application/vnd.ms-sstr+xml")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.flv") == "video/x-flv")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/audio.flac") == "audio/flac")
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/no-extension") == null)
    check(PlaybackFormatPolicy.mimeType("https://cdn.example/movie.unknown", "video/x-provider") == "video/x-provider")
    check(PlaybackFormatPolicy.isRtsp("rtsp://media.example/live/stream"))
    check(PlaybackFormatPolicy.isRtsp("RTSP://media.example/live/stream"))
    check(!PlaybackFormatPolicy.isRtsp("https://media.example/live/stream"))
    check(PlaybackFormatPolicy.mimeType("rtsp://media.example/live/stream") == null)
    println("PASS: HTTP resource policy, progressive/adaptive container hints and explicit RTSP routing")
}
