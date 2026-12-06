@echo off
setlocal EnableExtensions EnableDelayedExpansion
title AUREA IPTV Player - One-click APK builder
cd /d "%~dp0"

rem =====================================================================
rem  AUREA IPTV Player - ONE-CLICK APK BUILDER
rem  Double-click this file. It downloads everything it needs the first
rem  time (Java 17 + Android SDK + Gradle, about 1.5 GB), builds the app
rem  and puts the finished APK next to this file as AUREA-IPTV.apk
rem  Nothing is installed system-wide; tools go to %LOCALAPPDATA%\AureaBuildTools
rem =====================================================================

set "PROJECT=%~dp0"
if "%PROJECT:~-1%"=="\" set "PROJECT=%PROJECT:~0,-1%"
set "TOOLS=%LOCALAPPDATA%\AureaBuildTools"
set "DL=%TOOLS%\downloads"
set "LOG=%PROJECT%\build-log.txt"
set "OUTAPK=%PROJECT%\AUREA-IPTV.apk"
if not exist "%TOOLS%" mkdir "%TOOLS%"
if not exist "%DL%" mkdir "%DL%"

echo.
echo  ============================================================
echo    AUREA IPTV Player - building your APK
echo  ============================================================
echo    Project : %PROJECT%
echo    Tools   : %TOOLS%
echo    Log     : %LOG%
echo.
echo  The first build downloads about 1.5 GB and can take 10-30 minutes.
echo  Later builds take 1-3 minutes. Keep this window open.
echo.

if not exist "%PROJECT%\gradlew.bat" goto ERR_INCOMPLETE
if not exist "%PROJECT%\gradle\wrapper\gradle-wrapper.jar" goto ERR_INCOMPLETE
if not exist "%PROJECT%\app\build.gradle.kts" goto ERR_INCOMPLETE

rem ---------------------------------------------------------------------
rem  Pick a downloader: curl.exe (Windows 10+) or PowerShell
rem ---------------------------------------------------------------------
set "HAVE_CURL=0"
where curl.exe >nul 2>nul && set "HAVE_CURL=1"
set "HAVE_TAR=0"
where tar.exe >nul 2>nul && set "HAVE_TAR=1"

rem =====================================================================
rem  STEP 1 - Java 17
rem =====================================================================
echo [1/5] Checking Java...
set "JAVA_OK=0"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" call :CHECK_JAVA "%JAVA_HOME%"
if "%JAVA_OK%"=="0" if exist "%ProgramFiles%\Android\Android Studio\jbr\bin\java.exe" call :CHECK_JAVA "%ProgramFiles%\Android\Android Studio\jbr"
if "%JAVA_OK%"=="0" if exist "%LOCALAPPDATA%\Programs\Android Studio\jbr\bin\java.exe" call :CHECK_JAVA "%LOCALAPPDATA%\Programs\Android Studio\jbr"
if "%JAVA_OK%"=="0" (
  for /d %%D in ("%TOOLS%\jdk-17*") do if "!JAVA_OK!"=="0" if exist "%%~fD\bin\java.exe" call :CHECK_JAVA "%%~fD"
)
if "%JAVA_OK%"=="0" (
  echo       Java 17 not found - downloading a private copy, about 190 MB...
  call :DOWNLOAD "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse" "%DL%\jdk17.zip"
  if errorlevel 1 goto ERR_JAVA_DL
  call :UNZIP "%DL%\jdk17.zip" "%TOOLS%"
  if errorlevel 1 goto ERR_JAVA_DL
  for /d %%D in ("%TOOLS%\jdk-17*") do if "!JAVA_OK!"=="0" if exist "%%~fD\bin\java.exe" call :CHECK_JAVA "%%~fD"
)
if "%JAVA_OK%"=="0" goto ERR_JAVA_DL
set "PATH=%JAVA_HOME%\bin;%PATH%"
echo       Using Java: %JAVA_HOME%
echo.

rem =====================================================================
rem  STEP 2 - Android SDK (command-line tools, platform 36, build-tools 35)
rem =====================================================================
echo [2/5] Checking Android SDK...
set "SDK="
if defined ANDROID_HOME if exist "%ANDROID_HOME%\platforms" set "SDK=%ANDROID_HOME%"
if not defined SDK if defined ANDROID_SDK_ROOT if exist "%ANDROID_SDK_ROOT%\platforms" set "SDK=%ANDROID_SDK_ROOT%"
if not defined SDK if exist "%LOCALAPPDATA%\Android\Sdk\platforms" set "SDK=%LOCALAPPDATA%\Android\Sdk"
if not defined SDK set "SDK=%TOOLS%\android-sdk"
if not exist "%SDK%" mkdir "%SDK%"

set "SDKMANAGER="
for %%P in ("%SDK%\cmdline-tools\latest\bin\sdkmanager.bat") do if exist "%%~fP" set "SDKMANAGER=%%~fP"
if not defined SDKMANAGER (
  for /d %%D in ("%SDK%\cmdline-tools\*") do if exist "%%~fD\bin\sdkmanager.bat" set "SDKMANAGER=%%~fD\bin\sdkmanager.bat"
)
if not defined SDKMANAGER (
  echo       Android command-line tools not found - downloading, about 150 MB...
  set "CLT_OK=0"
  for %%V in (14742923 13114758 11076708) do (
    if "!CLT_OK!"=="0" (
      call :DOWNLOAD "https://dl.google.com/android/repository/commandlinetools-win-%%V_latest.zip" "%DL%\cmdline-tools.zip"
      if not errorlevel 1 set "CLT_OK=1"
    )
  )
  if "!CLT_OK!"=="0" goto ERR_SDK_DL
  if exist "%TOOLS%\clt-tmp" rmdir /s /q "%TOOLS%\clt-tmp"
  mkdir "%TOOLS%\clt-tmp"
  call :UNZIP "%DL%\cmdline-tools.zip" "%TOOLS%\clt-tmp"
  if errorlevel 1 goto ERR_SDK_DL
  if not exist "%SDK%\cmdline-tools" mkdir "%SDK%\cmdline-tools"
  if exist "%SDK%\cmdline-tools\latest" rmdir /s /q "%SDK%\cmdline-tools\latest"
  move "%TOOLS%\clt-tmp\cmdline-tools" "%SDK%\cmdline-tools\latest" >nul
  rmdir /s /q "%TOOLS%\clt-tmp" 2>nul
  set "SDKMANAGER=%SDK%\cmdline-tools\latest\bin\sdkmanager.bat"
)
if not exist "%SDKMANAGER%" goto ERR_SDK_DL

set "NEED_SDK=0"
if not exist "%SDK%\platforms\android-36\android.jar" set "NEED_SDK=1"
if not exist "%SDK%\build-tools\35.0.0\aapt.exe" set "NEED_SDK=1"
if not exist "%SDK%\platform-tools\adb.exe" set "NEED_SDK=1"
if "%NEED_SDK%"=="1" (
  echo       Accepting Android SDK licenses...
  (for /l %%i in (1,1,40) do @echo y) | call "%SDKMANAGER%" --sdk_root="%SDK%" --licenses >>"%LOG%" 2>&1
  echo       Installing Android 16 platform, build tools and platform tools, about 250 MB...
  call "%SDKMANAGER%" --sdk_root="%SDK%" "platform-tools" "platforms;android-36" "build-tools;35.0.0" >>"%LOG%" 2>&1
)
if not exist "%SDK%\platforms\android-36\android.jar" goto ERR_SDK_PKG
if not exist "%SDK%\build-tools\35.0.0\aapt.exe" goto ERR_SDK_PKG
rem Make sure licenses are accepted even for an existing Android Studio SDK.
(for /l %%i in (1,1,40) do @echo y) | call "%SDKMANAGER%" --sdk_root="%SDK%" --licenses >nul 2>&1
set "ANDROID_HOME=%SDK%"
set "ANDROID_SDK_ROOT=%SDK%"
echo       Using SDK: %SDK%
echo.

rem local.properties tells Gradle where the SDK is (backslashes must be escaped).
set "SDK_ESC=%SDK:\=\\%"
set "SDK_ESC=%SDK_ESC::=\:%"
> "%PROJECT%\local.properties" echo sdk.dir=%SDK_ESC%

rem =====================================================================
rem  STEP 3 - Short build path (avoids Windows 260-character path errors)
rem =====================================================================
echo [3/5] Preparing build folder...
set "BUILD_DIR=%PROJECT%"
set "SUBST_DRIVE="
for %%L in (W V U T S R Q P O N) do (
  if not defined SUBST_DRIVE if not exist %%L:\ (
    subst %%L: "%PROJECT%" >nul 2>nul
    if exist %%L:\gradlew.bat set "SUBST_DRIVE=%%L:"
  )
)
if defined SUBST_DRIVE set "BUILD_DIR=%SUBST_DRIVE%\"
echo       Building from: %BUILD_DIR%
echo.

rem =====================================================================
rem  STEP 4 - Gradle build
rem =====================================================================
echo [4/5] Building the APK - this is the long step...
if exist "%OUTAPK%" del /q "%OUTAPK%"
pushd "%BUILD_DIR%"
echo ===== Gradle build %DATE% %TIME% ===== >>"%LOG%"
call gradlew.bat --no-daemon --console=plain --stacktrace :app:assembleDebug >>"%LOG%" 2>&1
set "GRADLE_RESULT=%ERRORLEVEL%"
popd
if defined SUBST_DRIVE subst %SUBST_DRIVE% /d >nul 2>nul
if not "%GRADLE_RESULT%"=="0" goto ERR_BUILD

set "APK=%PROJECT%\app\build\outputs\apk\debug\app-debug.apk"
if not exist "%APK%" goto ERR_BUILD
copy /y "%APK%" "%OUTAPK%" >nul
echo.

rem =====================================================================
rem  STEP 5 - Done (optional: install to a USB-connected phone)
rem =====================================================================
echo [5/5] Done.
echo.
echo  ============================================================
echo    BUILD SUCCESSFUL
echo    Your APK: %OUTAPK%
echo  ============================================================
echo.
echo  Copy AUREA-IPTV.apk to your phone and open it to install
echo  (allow "Install unknown apps" for your file manager when asked).
echo.
set "ADB=%SDK%\platform-tools\adb.exe"
if exist "%ADB%" (
  "%ADB%" start-server >nul 2>nul
  set "DEVICE="
  for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices 2^>nul') do if "%%b"=="device" set "DEVICE=%%a"
  if defined DEVICE (
    choice /c YN /t 20 /d N /m "A phone with USB debugging is connected. Install the APK on it now"
    if !errorlevel! equ 1 (
      "%ADB%" install -r "%OUTAPK%"
      if errorlevel 1 (
        echo  Install failed. If an older AUREA build signed on another PC is installed,
        echo  uninstall it from the phone first, then run this again.
      )
    )
  )
)
start "" explorer.exe /select,"%OUTAPK%"
echo.
pause
exit /b 0

rem =====================================================================
rem  Helpers
rem =====================================================================
:CHECK_JAVA
set "CAND=%~1"
"%CAND%\bin\java.exe" -version 2>&1 | findstr /r /c:"version .1[7-9]\." /c:"version .2[0-9]" >nul
if not errorlevel 1 (
  set "JAVA_HOME=%CAND%"
  set "JAVA_OK=1"
)
exit /b 0

:DOWNLOAD
rem %1 = url, %2 = output file
if exist "%~2" del /q "%~2"
if "%HAVE_CURL%"=="1" (
  curl.exe -L --fail --retry 3 --retry-delay 3 -o "%~2" "%~1"
) else (
  powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -Command "$ProgressPreference='SilentlyContinue'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing -Uri '%~1' -OutFile '%~2'"
)
if not exist "%~2" exit /b 1
for %%F in ("%~2") do if %%~zF LSS 1000000 exit /b 1
exit /b 0

:UNZIP
rem %1 = zip, %2 = destination folder
if not exist "%~2" mkdir "%~2"
if "%HAVE_TAR%"=="1" (
  tar.exe -xf "%~1" -C "%~2"
  if not errorlevel 1 exit /b 0
)
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -Command "Expand-Archive -Force -LiteralPath '%~1' -DestinationPath '%~2'"
exit /b %ERRORLEVEL%

rem =====================================================================
rem  Error messages
rem =====================================================================
:ERR_INCOMPLETE
echo.
echo  ERROR: Some project files are missing.
echo  Extract the WHOLE zip into a new empty folder, then run BUILD-APK.bat again.
goto FAIL

:ERR_JAVA_DL
echo.
echo  ERROR: Could not download or unpack Java 17.
echo  Check your internet connection and run BUILD-APK.bat again.
goto FAIL

:ERR_SDK_DL
echo.
echo  ERROR: Could not download or unpack the Android command-line tools.
echo  Check your internet connection and run BUILD-APK.bat again.
goto FAIL

:ERR_SDK_PKG
echo.
echo  ERROR: Android SDK packages could not be installed.
echo  Details are in: %LOG%
echo  Usually this is a temporary network problem - run BUILD-APK.bat again.
goto FAIL

:ERR_BUILD
echo.
echo  ERROR: The Gradle build failed. The last lines of the log are below.
echo  Full log: %LOG%
echo  ------------------------------------------------------------
powershell -NoLogo -NoProfile -Command "Get-Content -LiteralPath '%LOG%' -Tail 40"
echo  ------------------------------------------------------------
echo  If the error mentions a download or timeout, just run BUILD-APK.bat again.
goto FAIL

:FAIL
if defined SUBST_DRIVE subst %SUBST_DRIVE% /d >nul 2>nul
echo.
pause
exit /b 1
