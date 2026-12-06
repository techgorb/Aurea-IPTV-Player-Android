#!/usr/bin/env python3
"""R4.14 Google Cast sender/receiver integration regression contract."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
UI = ROOT / "app/src/main/java/com/techgorb/iptv/nativeapp/ui"
chrome = (UI / "UnifiedPlayerChrome.kt").read_text(encoding="utf-8")
controller = (UI / "AureaCastController.kt").read_text(encoding="utf-8")
options = (UI / "AureaCastOptionsProvider.kt").read_text(encoding="utf-8")
vlc = (UI / "VlcFallbackActivity.kt").read_text(encoding="utf-8")
mobile = (UI / "MobilePlayerActivity.kt").read_text(encoding="utf-8")
manifest = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
gradle = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
receiver = (ROOT / "cast-receiver/receiver.js").read_text(encoding="utf-8")
receiver_html = (ROOT / "cast-receiver/index.html").read_text(encoding="utf-8")
receiver_readme = (ROOT / "cast-receiver/README.md").read_text(encoding="utf-8")

checks = {
    "Google Cast sender dependency is pinned to stable 22.3.1":
        'play-services-cast-framework:22.3.1' in gradle,
    "AndroidX MediaRouter is explicitly available at stable 1.8.0":
        'androidx.mediarouter:mediarouter:1.8.0' in gradle,
    "Cast OptionsProvider is registered in manifest":
        'com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME' in manifest and 'AureaCastOptionsProvider' in manifest,
    "MediaTransferReceiver is declared for system Cast transfer support":
        'androidx.mediarouter.media.MediaTransferReceiver' in manifest and 'android:exported="true"' in manifest,
    "Wi-Fi state permissions are present for local route discovery":
        'android.permission.ACCESS_WIFI_STATE' in manifest and 'android.permission.CHANGE_WIFI_STATE' in manifest,
    "Custom receiver ID defaults safely to Google Default Media Receiver":
        'DEFAULT_MEDIA_RECEIVER_APPLICATION_ID' in options and 'aurea_cast_receiver_app_id' in options,
    "Cast button is declared in shared player chrome":
        'val castButton: MediaRouteButton' in chrome and 'contentDescription = "Cast to a TV or speaker"' in chrome,
    "Cast button is placed in top toolbar beside other top-right controls":
        chrome.index('topControls.addView(castButton') < chrome.index('topControls.addView(rotationLockButton'),
    "Both Media3 and LibVLC player activities attach shared Cast controller":
        'AureaCastController(this, playerChrome.castButton' in mobile and 'AureaCastController(this, playerChrome.castButton' in vlc,
    "Sender uses Cast LOAD credentials only for custom receiver":
        'providerCredentials ?: ""' in controller and 'setCredentialsType(AUREA_CREDENTIALS_TYPE)' in controller,
    "Secrets are not placed in metadata or the custom contentId":
        'urn:aurea:cast:provider-media' in controller and 'KEY_TITLE, title.take(160)' in controller and 'putString(MediaMetadata.KEY_TITLE, username' not in controller,
    "Provider handoff payload is size-bounded on sender and receiver":
        "MAX_CAST_CREDENTIALS_CHARS = 16_384" in controller and "credentials.length > 16384" in receiver,
    "Xtream receiver builds its own stream URL from the handed-off provider login":
        '.put("type", "xtream")' in controller and "p.type === 'xtream'" in receiver and "encodePath(p.password)" in receiver,
    "M3U header forwarding is restricted to browser-settable auth/token headers":
        'x-api-key' in controller and 'authorization' in receiver and "'cookie'" not in receiver,
    "Receiver only applies custom headers to the original stream origin":
        'requestOrigin !== sourceOrigin' in receiver,
    "Receiver hides resolved stream URLs from Cast media status":
        'setMediaUrlResolver' in receiver,
    "Receiver does not persist provider credentials or write them to logs":
        'localStorage' not in receiver and 'console.log' not in receiver,
    "Google CAF receiver shell and framework are included":
        'cast_receiver_framework.js' in receiver_html and 'cast-media-player' in receiver_html,
    "Stalker limitation is explicit and does not claim independent MAG re-auth":
        'stalker-resolved' in receiver and 'independent MAG portal handshake' in receiver_readme,
    "Receiver waits for confirmed remote PLAYING state before successful handoff":
        'MediaStatus.PLAYER_STATE_PLAYING' in controller and 'remote.mediaInfo?.contentId == loadContentId' in controller,
    "Remote load has a bounded startup timeout":
        'mainHandler.postDelayed(it, 30_000L)' in controller and 'did not start playback' in controller,
    "Per-load non-secret content IDs prevent stale Live channel status matches":
        'UUID.randomUUID()' in controller and 'urn:aurea:cast:provider-media' in controller,
    "M3U browser-restricted headers cause an explicit receiver error":
        'unsupportedHeaders' in controller and 'browser-restricted headers' in receiver,
    "M3U header whitelist maps every allowed key to a valid header name":
        "'x-api-key': 'X-API-Key'" in receiver and 'result[canonical] = value' in receiver,
    "Default receiver rejects M3U URLs containing credential-like path routes":
        'pathHasCredentialRoute' in controller and 'encodedAuthority.orEmpty().contains' in controller,
    "Offline local VODs use a token-protected LAN HTTP bridge instead of exposing private file URIs":
        'AureaOfflineCastServer.start(this, saved)' in mobile and 'AureaCastPayloadFactory.localFile(localUrl, mime, saved.extension)' in mobile,
    "Mobile player transfers Xtream credentials for TV-side auth and releases only after TV starts":
        mobile.index('active.stop()') < mobile.index('controller.load(item.name') and 'releaseLocalPlayerForCast()' in mobile,
    "VLC player stops its provider request before the TV logs in and can restore on failure":
        vlc.index('active.stop() }.isSuccess') < vlc.index('controller.load(title') and 'restoreLocalAfterCast(position)' in vlc,
    "Xtream series episode ID follows the actual provider URL builder":
        'item.parentId.isNotBlank()' in controller and 'fun playbackUrl(item: MediaEntry)' in (ROOT / 'app/src/main/java/com/techgorb/iptv/nativeapp/provider/XtreamProvider.kt').read_text(encoding='utf-8'),
    "VOD position and Live channel changes are Cast-aware":
        'castController?.seekTo(target)' in mobile and 'castController?.load(nextItem.name, true' in mobile,
    "Cast connection end restores phone playback from saved position":
        'pendingPrimaryFallbackPositionMs = lastCastPositionMs' in mobile and 'Returned to phone playback' in vlc,
    "Custom receiver registration and HTTPS hosting are documented":
        'Google Cast SDK Developer Console' in receiver_readme and 'HTTPS' in receiver_readme,
    "Android Gradle build gates remain enabled":
        ':app:compileDebugKotlin' in (ROOT / 'scripts/build-phone-release.ps1').read_text(encoding='utf-8')
        and ':app:testDebugUnitTest' in (ROOT / 'scripts/build-phone-release.ps1').read_text(encoding='utf-8')
        and ':app:lintDebug' in (ROOT / 'scripts/build-phone-release.ps1').read_text(encoding='utf-8')
        and ':app:assembleDebug' in (ROOT / 'scripts/build-phone-release.ps1').read_text(encoding='utf-8'),
    "No project-wide Lint bypass was introduced":
        'abortOnError = false' not in gradle and 'lintOptions { disable' not in gradle,
}

for label, ok in checks.items():
    print(("PASS: " if ok else "FAIL: ") + label)
failed = [label for label, ok in checks.items() if not ok]
print(f"R4.14 Cast integration contract: {len(checks)-len(failed)}/{len(checks)} passed")
if failed:
    sys.exit(1)
