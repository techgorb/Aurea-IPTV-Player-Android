@echo off
setlocal
cd /d "%~dp0"
set PKG=com.techgorb.iptvplayer.native
where adb >nul 2>nul
if errorlevel 1 (
 echo Android platform-tools adb.exe is not on PATH.
 echo Open Android Studio Platform Tools directory or add it to PATH.
 exit /b 1
)
echo Confirm that exactly one TV or emulator is connected:
adb devices
if errorlevel 1 exit /b 1
echo.
echo Resetting frame statistics for %PKG%...
adb shell dumpsys gfxinfo %PKG% reset >nul
if errorlevel 1 (
 echo Launch the IPTV app on your connected device and retry.
 exit /b 1
)
echo.
echo On the TV, browse Movies/Series categories and rapidly scroll posters for 30 seconds.
echo Also open Live TV, the category pane and the TV Guide.
echo Press any key here when you have finished the interactions.
pause >nul
echo Capturing Android frame and memory statistics...
adb shell dumpsys gfxinfo %PKG% > TV-PERF-GFXINFO.txt
adb shell dumpsys meminfo %PKG% > TV-PERF-MEMINFO.txt
echo.
echo Created TV-PERF-GFXINFO.txt and TV-PERF-MEMINFO.txt
 echo Review the reports before sharing. No stream URLs or credentials are intentionally collected.
endlocal
