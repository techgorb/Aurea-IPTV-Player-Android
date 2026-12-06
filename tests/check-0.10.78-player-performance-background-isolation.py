from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
def read(path): return (ROOT / path).read_text(encoding="utf-8")

failures = []
checks_run = 0
def check(condition, message):
    global checks_run
    checks_run += 1
    if not condition: failures.append(message)

app = read("app/build.gradle.kts")
vlc = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/VlcFallbackActivity.kt")
runtime = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlayerBackgroundRuntime.kt")
service = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/PlaybackKeepAliveService.kt")
settings = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/MobileSettingsActivity.kt")
prefs = read("app/src/main/java/com/techgorb/iptv/nativeapp/data/BackgroundPlaybackPreferences.kt")
workflow = read(".github/workflows/android-phone-build.yml")
phone_gate = read("scripts/check-phone-regressions.ps1")

check('versionName = "0.10.86"' in app and 'versionCode = 181' in app, "Candidate must be 0.10.86 / code 181")
check('compileSdk = 36' in app, "LibVLC 3.7.7 API 36 compile SDK must remain")
check('player.attachViews(videoLayout, null, true, false)' in vlc, "VLC must use SurfaceView, not TextureView, for the hardware video output path")
chrome = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt")
check('overlay.addView(topShade' in chrome and 'overlay.addView(middleControls, LinearLayout.LayoutParams(-1, 0, 1f))' in chrome and 'overlay.addView(bottomControls' in chrome, "Shared player chrome must place transport/seek controls at the bottom for both engines")
check('Gravity.TOP or Gravity.FILL_HORIZONTAL' not in vlc, "VLC playback controls must not regress to top anchoring")
check(vlc.count('PlayerDecoderPreference.applyTo(media, this)') >= 2, "Both initial and alternate VLC media paths must apply the global decoder preference")
decoder_pref = read("app/src/main/java/com/techgorb/iptv/nativeapp/provider/PlayerDecoderPreference.kt")
check('getString(KEY, HARDWARE)' in decoder_pref and 'HARDWARE -> media.setHWDecoderEnabled(true, true)' in decoder_pref and 'SOFTWARE -> media.setHWDecoderEnabled(false, false)' in decoder_pref and 'AUTO -> Unit' in decoder_pref, "Hardware must be default; Software and Auto must be explicit selectable policies")
check('networkCachingMs(): Int = if (isLive) 1_200 else 3_000' in vlc and 'file-caching=1500' in vlc, "VLC must use the tuned live/VOD cache policy and retain file cache")
check('decoderPreference=${PlayerDecoderPreference.get(this)} surface=surface_view' in vlc, "VLC diagnostics must identify decoder preference and SurfaceView path")
check('fun releaseIf(player:' in runtime and 'fun releaseIfKind(kind: Kind)' in runtime, "Runtime must offer player- and kind-scoped teardown")
check('PlayerBackgroundRuntime.releaseIf(owner)' in service and 'stopForCategory(context: Context, sourceId: Long, kind: Kind, categoryId: String)' in service, "Service must stop only the exact owner or source/category session")
check('PlayerBackgroundRuntime.releaseIf(owner)' in service, "Service teardown must release only its own player")
check('private fun stopIfOwnerStillCurrent(owner: Player)' in service and 'val owner = observedPlayer' in service and 'stopIfOwnerStillCurrent(owner)' in service, "MediaSession callbacks must capture and release only their original player")
check('else PlayerBackgroundRuntime.release()' not in service and 'fun release()' not in runtime, "No unscoped global player release API may be used for delayed service teardown")
check('if (active != null && active !== owner)' in service and 'attachSession(active)' in service, "A delayed STOP must preserve and reattach a replacement session of another category")
check('stopIfOwnerStillCurrent(owner)' in service and 'stopIfOwnerStillCurrent(endedPlayer)' in service and 'if (active != null && active !== owner)' in service, "MediaSession Stop and ended-player callbacks must not stop a replacement session")
check('stopForKind(this, kind)' in settings, "Settings must use content-type-scoped service stop")
check('enabled_${kind.name.lowercase()}' in prefs, "Background preferences must remain independently keyed by Kind")
check('getBoolean("enabled_${kind.name.lowercase()}", false)' in prefs, "Background play must default OFF per category like GPTv50 while preserving saved settings")
check(all(f'addBackgroundSwitch(page, "{label} · default", Kind.{kind})' in settings for label, kind in (("Live TV","LIVE"),("Movies","MOVIE"),("Series","SERIES"))) and 'addBackgroundCategoryOverrides(page)' in settings, "Settings must expose content-type defaults and independent provider-category overrides")
check('tests/check-0.10.78-player-performance-background-isolation.py' in workflow, "New regression must run in CI")
check('tests\\check-0.10.78-player-performance-background-isolation.py' in phone_gate, "New regression must be required by Windows phone preflight")
check('attachViews\\(videoLayout, null, true, false\\)' in phone_gate, "Windows phone preflight must enforce VLC SurfaceView")
check('PlayerDecoderPreference\\.applyTo\\(media, this\\)' in phone_gate, "Windows phone preflight must enforce the shared decoder preference")
chrome = read("app/src/main/java/com/techgorb/iptv/nativeapp/ui/UnifiedPlayerChrome.kt")
check('networkCachingMs' in phone_gate and r'bottomControls\.addView\(bottomShade' in phone_gate and r'overlay\.addView\(bottomControls' in phone_gate and 'bottomControls.addView(bottomShade' in chrome and 'overlay.addView(bottomControls' in chrome, "Windows phone preflight must enforce the cache policy and shared bottom control hierarchy")
check('private fun stopIfOwnerStillCurrent\\(owner: Player\\)' in phone_gate and 'PlayerBackgroundRuntime\\.releaseIf\\(owner\\)' in phone_gate, "Windows phone preflight must enforce owner-safe background callbacks")

if failures:
    raise SystemExit("0.10.80 playback/background regression failures:\n- " + "\n- ".join(failures))
print(f"PASS: {checks_run}/{checks_run} 0.10.80 4K playback, bottom controls, per-kind background ownership, release identity and CI/Windows gate contracts")
