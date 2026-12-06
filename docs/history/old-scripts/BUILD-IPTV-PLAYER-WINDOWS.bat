@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title AUREA IPTV Player - Phone Alpha 0.10.86 APK Builder
set "LOG=%~dp0build-output.txt"
set "APK=%~dp0app\build\outputs\apk\debug\app-debug.apk"

rem A previous APK must never be mistaken for this build's output.
if exist "%APK%" del /q "%APK%"

rem Prefer Android Studio's bundled JDK when JAVA_HOME is not configured.
if not defined JAVA_HOME (
  if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%ProgramFiles%\Android\Android Studio\jbr"
  if not defined JAVA_HOME if exist "%LOCALAPPDATA%\Programs\Android Studio\jbr\bin\java.exe" set "JAVA_HOME=%LOCALAPPDATA%\Programs\Android Studio\jbr"
)
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"

rem Detect the standard Android SDK location when environment variables are absent.
if not defined ANDROID_HOME if defined ANDROID_SDK_ROOT set "ANDROID_HOME=%ANDROID_SDK_ROOT%"
if not defined ANDROID_HOME if exist "%LOCALAPPDATA%\Android\Sdk\platforms" set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
if not defined ANDROID_SDK_ROOT if defined ANDROID_HOME set "ANDROID_SDK_ROOT=%ANDROID_HOME%"

echo ============================================================
echo AUREA IPTV PLAYER 0.10.86 - DIRECT DEBUG APK BUILD
echo ============================================================
echo.

if not exist "gradlew.bat" (
  echo ERROR: Missing gradlew.bat. Extract the complete ZIP first.
  goto FAILED
)
if not exist "gradle\wrapper\gradle-wrapper.jar" (
  echo ERROR: Missing Gradle wrapper JAR.
  goto FAILED
)

echo [1/5] Java environment:
where java >nul 2>nul
if errorlevel 1 (
  echo ERROR: Java not found. Install JDK 17 or Android Studio with its bundled JBR and configure JAVA_HOME.
  goto FAILED
)
java -version
if errorlevel 1 (
  echo ERROR: Java could not be started.
  goto FAILED
)
echo.

echo [2/5] Android SDK:
if not defined ANDROID_HOME (
  echo ERROR: Android SDK not found. Install Android Studio and set ANDROID_HOME.
  goto FAILED
)
if not exist "%ANDROID_HOME%\platforms\android-36\android.jar" (
  echo ERROR: Android SDK Platform 36 is missing from "%ANDROID_HOME%".
  echo Install Android 16 / API 36 from Android Studio SDK Manager.
  goto FAILED
)
if not exist "%ANDROID_HOME%\build-tools\35.0.0\aapt.exe" (
  echo ERROR: Android SDK Build Tools 35.0.0 are missing from "%ANDROID_HOME%".
  echo Install Android SDK Build-Tools 35.0.0 from Android Studio SDK Manager.
  goto FAILED
)
if not exist "%ANDROID_HOME%\build-tools\35.0.0\apksigner.bat" (
  echo ERROR: apksigner.bat is missing from Android SDK Build Tools 35.0.0.
  goto FAILED
)
echo SDK: %ANDROID_HOME%
echo.

echo [3/5] Gradle wrapper:
echo Gradle 8.11.1 will be resolved by the wrapper. No source-text or historical regression preflights are run.
echo.

echo [4/5] Building the APK directly with Gradle:
echo Command: clean :app:assembleDebug
echo Output log: %LOG%
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File ".\scripts\build-phone-release.ps1"
set "RESULT=%ERRORLEVEL%"
if not "%RESULT%"=="0" goto FAILED

echo.
echo [5/5] Verifying the newly generated APK:
if not exist "%APK%" (
  echo ERROR: Gradle returned success but the expected APK was not created.
  goto FAILED
)
set "APK_SIZE="
for %%A in ("%APK%") do set "APK_SIZE=%%~zA"
if not defined APK_SIZE (
  echo ERROR: Could not determine APK size.
  goto FAILED
)
if "%APK_SIZE%"=="0" (
  echo ERROR: Generated APK is empty.
  goto FAILED
)
echo APK size: %APK_SIZE% bytes
echo Verifying APK signature...
"%ANDROID_HOME%\build-tools\35.0.0\apksigner.bat" verify --verbose "%APK%"
if errorlevel 1 (
  echo ERROR: APK signature verification failed.
  goto FAILED
)

echo.
echo ============================================================
echo BUILD SUCCESSFUL
echo APK: "%APK%"
echo Log: "%LOG%"
echo ============================================================
echo.
pause
exit /b 0

:FAILED
if exist "%APK%" del /q "%APK%"
echo.
echo ============================================================
echo BUILD FAILED. See the Gradle error above and full log below:
if exist "%LOG%" echo %LOG%
echo ============================================================
echo.
pause
exit /b 1
