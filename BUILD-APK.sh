#!/usr/bin/env bash
# AUREA IPTV Player - build the APK on Ubuntu / Linux (no Android Studio needed).
# Usage:  bash BUILD-APK.sh
# First run downloads Java 17 + Android SDK (~1.5 GB) into ~/.local/share/AureaBuildTools.
set -euo pipefail

PROJECT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLS="${AUREA_TOOLS:-$HOME/.local/share/AureaBuildTools}"
SDK="$TOOLS/android-sdk"
DL="$TOOLS/downloads"
LOG="$PROJECT/build-log.txt"
OUTAPK="$PROJECT/AUREA-IPTV.apk"
mkdir -p "$TOOLS" "$DL" "$SDK"
: > "$LOG"

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
fail() { printf '\n\033[31mBUILD FAILED:\033[0m %s\n' "$*"; [ -s "$LOG" ] && { echo "--- last 40 lines of build-log.txt ---"; tail -n 40 "$LOG"; }; exit 1; }

# --- 0. Basic tools --------------------------------------------------------
missing=()
for t in curl unzip tar; do command -v "$t" >/dev/null 2>&1 || missing+=("$t"); done
if [ ${#missing[@]} -gt 0 ]; then
  fail "missing: ${missing[*]}.  Install with:  sudo apt install ${missing[*]}"
fi
[ "$(uname -m)" = "x86_64" ] || fail "this script expects a 64-bit Intel/AMD PC (found $(uname -m))."
[ -f "$PROJECT/gradlew" ] || fail "gradlew not found - extract the WHOLE zip first."
chmod +x "$PROJECT/gradlew"

# --- 1. Java 17 -----------------------------------------------------------
JDK="$(find "$TOOLS" -maxdepth 1 -type d -name 'jdk-17*' | head -n1 || true)"
if [ -z "$JDK" ] || [ ! -x "$JDK/bin/java" ]; then
  say "Step 1/4  Downloading Java 17 (about 190 MB)..."
  curl -fL --retry 3 -o "$DL/jdk17.tar.gz" \
    "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse" || fail "Java download failed."
  tar -xzf "$DL/jdk17.tar.gz" -C "$TOOLS" || fail "Java unpack failed."
  JDK="$(find "$TOOLS" -maxdepth 1 -type d -name 'jdk-17*' | head -n1)"
else
  say "Step 1/4  Java 17 already present."
fi
export JAVA_HOME="$JDK"; export PATH="$JAVA_HOME/bin:$PATH"

# --- 2. Android command-line tools ---------------------------------------
SDKMANAGER="$SDK/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  say "Step 2/4  Downloading Android command-line tools (about 150 MB)..."
  ok=0
  for v in 14742923 13114758 11076708; do
    if curl -fL --retry 3 -o "$DL/cmdline-tools.zip" "https://dl.google.com/android/repository/commandlinetools-linux-${v}_latest.zip"; then ok=1; break; fi
  done
  [ $ok = 1 ] || fail "Android tools download failed."
  rm -rf "$TOOLS/clt-tmp"; mkdir -p "$TOOLS/clt-tmp" "$SDK/cmdline-tools"
  unzip -q "$DL/cmdline-tools.zip" -d "$TOOLS/clt-tmp" || fail "Android tools unpack failed."
  rm -rf "$SDK/cmdline-tools/latest"; mv "$TOOLS/clt-tmp/cmdline-tools" "$SDK/cmdline-tools/latest"
else
  say "Step 2/4  Android command-line tools already present."
fi

# --- 3. SDK packages -------------------------------------------------------
if [ ! -x "$SDK/build-tools/35.0.0/aapt" ] || [ ! -d "$SDK/platforms/android-36" ]; then
  say "Step 3/4  Installing Android platform 36 + build-tools 35 (about 1 GB)..."
  yes | "$SDKMANAGER" --sdk_root="$SDK" --licenses >>"$LOG" 2>&1 || true
  "$SDKMANAGER" --sdk_root="$SDK" "platform-tools" "platforms;android-36" "build-tools;35.0.0" >>"$LOG" 2>&1 || fail "SDK package install failed."
else
  say "Step 3/4  Android SDK packages already present."
fi
yes | "$SDKMANAGER" --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
export ANDROID_HOME="$SDK"; export ANDROID_SDK_ROOT="$SDK"
printf 'sdk.dir=%s\n' "$SDK" > "$PROJECT/local.properties"

# --- Signing key check ------------------------------------------------------
KEY="$HOME/.android/debug.keystore"
if [ ! -f "$KEY" ]; then
  printf '\n\033[33mNOTE:\033[0m no %s yet. A NEW signing key will be created.\n' "$KEY"
  echo "      An APK signed with a new key will NOT install over the app already on your phone"
  echo "      (built on Windows). To update without losing data, first copy your Windows file"
  echo "      C:\\Users\\<you>\\.android\\debug.keystore  to  $KEY"
  read -r -p "      Continue anyway? [y/N] " ans
  case "$ans" in y|Y) ;; *) echo "Stopped. Copy the keystore and run again."; exit 1;; esac
fi

# --- 4. Build -----------------------------------------------------------------
say "Step 4/4  Building the APK (first build 5-15 min, later 1-3 min)..."
cd "$PROJECT"
./gradlew --no-daemon --console=plain --stacktrace :app:assembleDebug >>"$LOG" 2>&1 || fail "Gradle build failed (see build-log.txt)."
APK="$PROJECT/app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || fail "APK not produced."
cp -f "$APK" "$OUTAPK"
say "BUILD SUCCESSFUL  ->  $OUTAPK"

# --- Optional: install over USB ----------------------------------------------
ADB="$SDK/platform-tools/adb"
if [ -x "$ADB" ] && "$ADB" devices 2>/dev/null | grep -q 'device$'; then
  read -r -p "A phone is connected with USB debugging. Install the update now? [y/N] " ans
  case "$ans" in y|Y) "$ADB" install -r "$OUTAPK" ;; esac
else
  echo "Copy AUREA-IPTV.apk to your phone and tap it to install."
fi
