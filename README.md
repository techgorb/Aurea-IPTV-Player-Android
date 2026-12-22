# Aurea IPTV Player for Android phone

A fast, modern IPTV player for Android phones. Bring your own **M3U playlist**, **Xtream Codes** account
or **Stalker / MAG portal**. Aurea organises it into a clean, Netflix-style library with movie info,
subtitles, offline downloads and casting to your TV.

**[⬇ Download the latest APK](../../releases/latest)** · Android 10 or newer · phones and tablets

> **Disclaimer:** Aurea IPTV Player is a media player only. It does not include, host, sell or link to
> any channels, playlists, streams or IPTV services, and it is not affiliated with any IPTV provider.
> You add your own sources and are responsible for having the legal right to watch, download and cast
> the content you use with it. See [Disclaimer](#disclaimer).

---

## What makes it different

Most IPTV players stop at "play the stream". Aurea also does the things you'd expect from a
streaming app:

- **📥 Offline downloads of movies and episodes.** Download from your own IPTV source and watch
  without internet. It resumes after interruptions, can wait for Wi-Fi or a time slot you choose, pauses
  while you're watching (most accounts allow one stream) and resumes when you stop. Downloads are
  stored encrypted.
- **🎬 TMDB movie info.** Posters, ratings, plots, cast and trailers for titles in your own library, plus
  home rows like *Trending*, *New releases*, *Top rated*, *Because you watched* and *Top picks*,
  showing only titles your sources actually have.
- **💬 OpenSubtitles built in.** Search and download subtitles inside the player. *Auto subtitles*
  turns on the stream's own subtitles and fetches one in your language if there are none.
  Adjustable sync, size, colour and background.
- **📺 Google Cast.** Send live channels and movies to a Chromecast or Google TV, including files
  you've downloaded for offline viewing.
- **✨ Smart search.** Type what you want in plain words: *"shahrukh khan movies"*, *"90s hindi
  comedy"*, *"best tom hanks movies"*, *"movies like Drishyam"*, *"harry potter in order"*. Aurea
  understands actors, directors, genres, languages, years, studios and franchises, and shows the
  matching titles from **your** sources.
- **🤖 AI search and "What should I watch?"** (optional, with your own Google Gemini key). Describe a
  mood or idea and get picks from your library. **Voice search** included.

## All features

**Sources and library**
- M3U / M3U8 playlists, Xtream Codes and Stalker (MAG) portals. Use several at once, and switch each on or off.
- Movies, Series and Live TV in one library, with categories, search and sorting.
- Spelling-tolerant search ("pathan" finds "Pathaan").
- Favourites, Watch later, Continue watching, watched marks, recent searches.

**Live TV**
- TV guide (EPG / XMLTV) with what's on now and next.
- Catch-up / timeshift on channels that support it.
- Live preview while browsing channels.

**Player**
- Two playback engines: **LibVLC** for wide format support, with **AndroidX Media3 (ExoPlayer)** as
  an automatic fallback. Hardware decoding by default.
- Audio and subtitle track selection, playback speed, aspect ratio, double-tap to seek.
- Background play, a floating mini player, and notification, lock-screen and Bluetooth controls.
- Skip intro and automatic next episode for series.
- Save a frame as a picture.
- Low data mode (about 480p) that can switch itself off on Wi-Fi.

**Downloads**
- Movies and episodes, resumable, encrypted on the device.
- Wi-Fi-only and time-slot scheduling, data usage limits, storage overview.

**Privacy and family**
- App lock (PIN / biometric), profiles including a Kids profile, parental controls per category.
- Hide titles or categories you never want to see.
- Your passwords and API keys stay on the phone, encrypted. The app log never records them.

**Backup**
- Full backup and restore of sources, settings, favourites and history. Portable backups are
  password-encrypted (AES-256) and can be restored on another phone.

**Updates**
- The app tells you when a new version is out on GitHub and downloads and installs it with one tap.
  You can also use **Settings › Check for updates**.

## Getting started

1. Download the latest APK from [Releases](../../releases/latest) on your phone and install it
   (allow "install unknown apps" for your browser when asked).
2. Open the app, go to **Settings › Add source**, and enter your M3U link, Xtream login or Stalker portal.
3. Optional extras in Settings:
   - **TMDB API key** (free at themoviedb.org) for movie info, artwork, home rows and smart search.
   - **OpenSubtitles API key** (free at opensubtitles.com) for subtitle downloads.
   - **Google Gemini API key** for AI search and "What should I watch?".

Updates install over the previous version and keep your data. The app offers each new version itself.

## Building

Every push to `master` is built by GitHub Actions
([workflow](.github/workflows/android-phone-build.yml)), and the signed APK is published under
[Releases](../../releases).

To build locally you need JDK 17 and the Android SDK (platform 36, build-tools 35.0.0):

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Toolchain: Gradle 8.11.1,
Android Gradle Plugin 8.10.1, Kotlin 2.2.21, `minSdk 29`, `targetSdk 34`.

Release notes for each version are in [CHANGELOG.md](CHANGELOG.md).

## Aurea for Windows (in progress)

A Windows version is being built on the `windows` branch. It's **portable**: unzip the folder, open it
and double-click `Aurea.exe`. There is no installer, and it doesn't need admin rights.

So far you can add M3U, Xtream and Stalker sources, look through their channels, movies and series, and play them.
There is a TV guide and a search through everything. The other features arrive in stages. Windows may show "Windows
protected your PC" the first time, because the app isn't signed with a paid certificate. If you
downloaded it from this repository, select **More info**, then **Run anyway**.

Every push to `windows` is built and started once on a Windows machine
([workflow](.github/workflows/windows-build.yml)). Each new version is a pre-release called
"Aurea for Windows" under [Releases](https://github.com/techgorb/Aurea-IPTV-Player-Android/releases),
and the app updates itself from there.

To build it yourself on Windows with JDK 17 (no Android SDK needed):

```bash
./gradlew -PaureaWindows :desktop:createDistributable
```

The app folder is written to `desktop/build/compose/binaries/main/app/Aurea`.

## Disclaimer

- Aurea IPTV Player is a **media player only**. It does not provide, include, host, sell or link to
  any channels, playlists, streams, subscriptions or IPTV services.
- The developer is **not affiliated** with any IPTV provider and does not endorse any.
- Users add their own sources and are **solely responsible** for making sure they have the legal right
  to access, watch, download and cast that content in their country.
- Do not use this app with content you do not have permission to use. Please don't open issues
  asking where to get playlists or providers.
- This product uses the TMDB API but is not endorsed or certified by TMDB. Subtitles are provided by
  OpenSubtitles. Google Cast is a trademark of Google LLC.
- The software is provided "as is", without warranty of any kind.

## Third-party software

Video playback uses [LibVLC](https://code.videolan.org/videolan/vlc-android) (LGPL-2.1) and
[AndroidX Media3](https://developer.android.com/media/media3). See
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) and [licenses/](licenses/).
