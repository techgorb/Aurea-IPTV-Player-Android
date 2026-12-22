# Third-party notices

## VideoLAN LibVLC for Android

AUREA includes the Android LibVLC engine from VideoLAN through the Maven Central artifact:

- Group: `org.videolan.android`
- Artifact: `libvlc-all`
- Version: `3.7.7`
- License declared by the published artifact: GNU Lesser General Public License, version 2.1 (LGPL-2.1)
- Upstream project: https://code.videolan.org/videolan/libvlcjni
- Android integration project: https://github.com/videolan/vlc-android
- Maven Central coordinates: https://central.sonatype.com/artifact/org.videolan.android/libvlc-all/3.7.7

The unmodified LibVLC dependency is used as a separate playback engine. The complete LGPL-2.1 text is included at `licenses/LGPL-2.1.txt` and in the application assets at `app/src/main/assets/licenses/LGPL-2.1.txt`.

Before distributing AUREA, review the LGPL-2.1 requirements for the exact way the library is packaged and linked, including notices, access to the corresponding library source, and users' rights to replace or relink the library where required. This notice is not legal advice. VideoLAN's official Android project describes LibVLC itself as LGPLv2; the full VLC Android application has a different GPL licence.

## ZXing core

- Used for: the App log QR code and the "Receive from phone" code on the TV
- Licence: Apache License 2.0
- Maven Central coordinates: https://central.sonatype.com/artifact/com.google.zxing/core/3.5.3

The unmodified ZXing ("Zebra Crossing") core library is used to draw QR codes.

## ZXing Android Embedded (phone app only)

- Used for: scanning the TV's code with the phone camera ("Send sources to TV")
- Licence: Apache License 2.0
- Maven Central coordinates: https://central.sonatype.com/artifact/com.journeyapps/zxing-android-embedded/4.3.0

The unmodified library by JourneyApps is used; it is not part of the TV app.

# Windows app

The Windows app is built with the components below, all unmodified. Licence texts are in `licenses/`.

- **Kotlin** and **Compose Multiplatform for Desktop** (JetBrains) and the **Jetpack Compose** and
  other AndroidX libraries (The Android Open Source Project): Apache License 2.0.
  https://github.com/JetBrains/compose-multiplatform
- **Skiko** (JetBrains): Apache License 2.0. https://github.com/JetBrains/skiko
- **Skia** graphics library (Google), included in Skiko: BSD 3-Clause licence.
  https://skia.org
- **Java runtime** (Eclipse Temurin, OpenJDK): GNU General Public License, version 2, with the
  Classpath Exception. Its licence texts are in the app's `runtime/legal` folder.
  https://adoptium.net
- **OkHttp** and **Okio** (Square), **kotlinx.coroutines** (JetBrains) and **Gson** (Google): Apache
  License 2.0. https://github.com/square/okhttp, https://github.com/Kotlin/kotlinx.coroutines,
  https://github.com/google/gson
- **LibVLC** (VideoLAN and the VLC authors), version 3.0.24: GNU Lesser General Public License, version 2.1 or later
  (`licenses/LGPL-2.1.txt`). It plays the video and sound. These are VideoLAN's own unmodified files from
  https://www.nuget.org/packages/VideoLAN.LibVLC.Windows/3.0.24, with the parts Aurea doesn't use left out.
  They are in `app/resources/vlc` and you can replace them with your own build of the same version series. Source code:
  https://code.videolan.org/videolan/vlc (mirror: https://github.com/videolan/vlc) and https://download.videolan.org/pub/videolan/vlc/. LibVLC includes other libraries,
  among them **FFmpeg** (LGPL 2.1 or later, https://ffmpeg.org), **dav1d** (BSD 2-Clause), **libass** (ISC), **FreeType** (FreeType
  License), **FriBidi** (LGPL 2.1 or later), **HarfBuzz** (MIT), **libmatroska** and **libebml** (LGPL 2.1 or later), **Opus**,
  **Vorbis**, **Ogg**, **FLAC**, **Speex** and **Theora** (BSD), **libvpx** (BSD), **mpg123** (LGPL 2.1), **libxml2** (MIT),
  **Live555** (LGPL 3) and **zvbi** (LGPL 2 or later). The full list with sources is in VLC's `contrib` folder at the address above.
- **SQLite JDBC** (Taro L. Saito): Apache License 2.0, with parts under a BSD licence (`licenses/SQLite-JDBC-BSD.txt`).
  It includes **SQLite**, which is in the public domain. https://github.com/xerial/sqlite-jdbc
- **SLF4J API** (QOS.ch): MIT licence, `licenses/SLF4J-MIT.txt`. https://www.slf4j.org
- **JNA** (Java Native Access): used under the Apache License 2.0; it includes **libffi** (MIT licence,
  `licenses/libffi-MIT.txt`). https://github.com/java-native-access/jna
- **com.tdunning:json** (Android's org.json code): Apache License 2.0. https://github.com/tdunning/open-json
- **kXML 2** (Stefan Haustein): MIT-style licence, `licenses/kXML2-MIT.txt`. It includes the **XmlPull
  API**, which is in the public domain. https://kxml.sourceforge.net
