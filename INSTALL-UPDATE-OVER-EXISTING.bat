@echo off
setlocal
cd /d "%~dp0"
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File ".\scripts\install-update-diagnostic.ps1"
set "RESULT=%ERRORLEVEL%"
echo.
if not "%RESULT%"=="0" echo Update diagnostic failed with exit code %RESULT%. No uninstall was performed.
pause
exit /b %RESULT%
