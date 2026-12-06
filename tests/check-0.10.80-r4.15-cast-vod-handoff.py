#!/usr/bin/env python3
"""R4.15 Cast VOD handoff and downloaded-media bridge regression contract."""
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
UI = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui"
provider = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt").read_text(encoding="utf-8")
policy = (ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamVodExtensionPolicy.kt").read_text(encoding="utf-8")
controller = (UI / "AureaCastController.kt").read_text(encoding="utf-8")
details = (UI / "MobileVodDetailsActivity.kt").read_text(encoding="utf-8")
mobile = (UI / "MobilePlayerActivity.kt").read_text(encoding="utf-8")
vlc = (UI / "VlcFallbackActivity.kt").read_text(encoding="utf-8")
server = (UI / "AureaOfflineCastServer.kt").read_text(encoding="utf-8")
receiver = (ROOT / "cast-receiver/receiver.js").read_text(encoding="utf-8")
readme = (ROOT / "cast-receiver/README.md").read_text(encoding="utf-8")

checks = {
    "VOD details screen adds a Cast picker and Cast action":
        "val routeButton = MediaRouteButton(this)" in details and 'MobileUi.button(this, "Cast to TV")' in details,
    "VOD details Cast action creates an Xtream credential payload for the TV":
        "AureaCastPayloadFactory.fromSource(effectiveXtream, item, url)" in details,
    "In-player verified M3U Xtream companion also uses TV-side credentials":
        "XtreamM3uApiCapability.providerSource(this@MobilePlayerActivity, source)" in mobile and
        "AureaCastPayloadFactory.fromSource(companion, item, XtreamProvider(companion).playbackUrl(item))" in mobile,
    "VOD details Cast action uses saved watch-history position":
        "WatchHistory.resume(this@MobileVodDetailsActivity" in details and "controller.load(item.name, false, prepared.third, position" in details,
    "TV performs Xtream login directly":
        "async function resolveXtreamOnTv" in receiver and "fetchXtreamJson(apiUrl(base, credentials.user, credentials.pass))" in receiver,
    "TV reads server_info and VOD/series details itself":
        "auth.server_info" in receiver and "get_vod_info" in receiver and "get_series_info" in receiver,
    "TV prefers provider direct_source when supplied":
        "providerDirectUrl(movie.direct_source" in receiver and "providerDirectUrl(episode.direct_source" in receiver and "if (directUrl) return directUrl" in receiver,
    "Cast LOAD interceptor resolves URL before remote player load":
        "setMessageInterceptor(cast.framework.messages.MessageType.LOAD" in receiver and "await resolveXtreamOnTv(p)" in receiver,
    "Resolved provider URL is hidden behind synthetic Cast content ID":
        "resolvedMediaUrls[key] = actualUrl" in receiver and "setMediaUrlResolver" in receiver,
    "Provider credentials are not copied into media metadata or logs":
        "setCredentials(providerCredentials" in controller and "putString(MediaMetadata.KEY_TITLE, username" not in controller and "console.log" not in receiver and "localStorage" not in receiver,
    "In-player handoff pauses and stops phone request before TV resolves provider":
        mobile.index("player?.pause()", mobile.index("private fun startCastHandoff")) < mobile.index("active.stop()", mobile.index("private fun startCastHandoff")) < mobile.index("controller.load(item.name", mobile.index("private fun startCastHandoff")),
    "Phone player releases local player only after remote PLAYING confirmation callback succeeds":
        "MediaStatus.PLAYER_STATE_PLAYING" in controller and "releaseLocalPlayerForCast()" in mobile and mobile.index("releaseLocalPlayerForCast()", mobile.index("controller.load(item.name")) > mobile.index("controller.load(item.name"),
    "Failed TV start restores local VOD position and prior play state":
        "active.seekTo(position.coerceAtLeast(0L))" in mobile and "castPreviousLocalPlaying" in mobile,
    "VLC handoff supports saved offline VOD through LAN server":
        "AureaOfflineCastServer.start(this@VlcFallbackActivity, offline)" in vlc and "AureaCastPayloadFactory.localFile(localUrl, offline.mimeType, offline.extension)" in vlc,
    "VLC downloaded VOD casts without requiring a live source/catalogue row":
        vlc.index("OfflineContentStore.find(this@VlcFallbackActivity, sourceId, kind, itemUid)") <
        vlc.index("db.source(sourceId)", vlc.index("private fun startCastHandoff")),
    "Media3 player supports offline FILE and progressive CACHE records":
        "AureaOfflineCastServer.start(this, saved)" in mobile and "AureaCastPayloadFactory.localFile(localUrl, mime, saved.extension)" in mobile,
    "LAN bridge exposes only a random token path and binds on LAN interfaces":
        "SecureRandom()" in server and 'InetSocketAddress("0.0.0.0", 0)' in server and '"/media/${state.token}"' in server,
    "LAN bridge supports GET/HEAD and byte-range requests":
        'method != "GET" && method != "HEAD"' in server and 'headers["range"]' in server and 'Content-Range' in server and 'Accept-Ranges' in server,
    "Offline file and progressive cache are served without provider credentials":
        '"FILE" ->' in server and '"CACHE" ->' in server and 'progressiveCacheKey(record.cacheId)' in server,
    "Adaptive offline cache is explicitly rejected instead of exposing a broken manifest":
        'record.cacheKeyMode == "custom"' in server and "segmented HLS/DASH storage" in server,
    "Offline LAN server stops when Cast session ends":
        "AureaOfflineCastServer.stop()" in mobile and "AureaOfflineCastServer.stop()" in vlc and "AureaOfflineCastServer.stop()" in details,
    "Cast documentation states direct TV auth, CORS, same-LAN and adaptive limitation":
        "TV receiver performs the provider API login" in readme and "CORS" in readme and "same reachable LAN" in readme and "HLS/DASH/SmoothStreaming" in readme,
    "Stalker/MAG independent TV authentication is not misrepresented":
        "Stalker/MAG independent TV-side portal authentication is not implemented" in readme,
}
failed = [name for name, ok in checks.items() if not ok]
for name, ok in checks.items():
    print(("PASS: " if ok else "FAIL: ") + name)
print(f"R4.15 Cast VOD handoff contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
