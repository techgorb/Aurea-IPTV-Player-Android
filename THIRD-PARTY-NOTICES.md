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
