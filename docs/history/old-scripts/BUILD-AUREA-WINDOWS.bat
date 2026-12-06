@echo off
setlocal EnableExtensions
cd /d "%~dp0"
title Aurea TV - Android TV Build Verification
set "LOG=%~dp0build-output.txt"
echo ============================================================
echo AUREA TV v3.3.5 Live/M3U/Xtream Repair RC1 - Test APK
echo ============================================================
echo.
if not exist "gradlew.bat" (
  echo ERROR: Missing gradlew.bat. Extract the entire ZIP first.
  goto FAILED
)
if not exist "gradle\wrapper\gradle-wrapper.jar" (
  echo ERROR: Missing Gradle wrapper. Extract the entire ZIP first.
  goto FAILED
)
where java >nul 2>nul
if errorlevel 1 (
  echo ERROR: Java not found. Install/configure JDK 17 in PATH and JAVA_HOME.
  goto FAILED
)
echo Java version:
java -version
echo.
echo Building. Full output will be saved to "%LOG%".
echo.
call "gradlew.bat" --no-daemon --console=plain clean :app:assembleDebug --stacktrace > "%LOG%" 2>&1
set "RESULT=%ERRORLEVEL%"
type "%LOG%"
if not "%RESULT%"=="0" goto FAILED
if not exist "app\build\outputs\apk\debug\app-debug.apk" (
  echo ERROR: Gradle returned success but APK was not created.
  goto FAILED
)
echo.
echo ============================================================
echo SUCCESS: app\build\outputs\apk\debug\app-debug.apk
echo ============================================================
echo.
pause
exit /b 0
:FAILED
echo.
echo ============================================================
echo BUILD FAILED - THIS WINDOW STAYS OPEN
if exist "%LOG%" echo Full errors are saved in: "%LOG%"
echo ============================================================
echo.
pause
exit /b 1
