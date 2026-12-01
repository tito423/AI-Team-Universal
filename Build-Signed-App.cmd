@echo off
rem Builds and signs the Android app. The folder of the signing key is read from
rem signing-dir.local (one line, never committed). The key password stays with Windows (DPAPI).
setlocal
set /p KEYS=<"%~dp0signing-dir.local"
cd /d "%~dp0android"
powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1 -SigningDirectory "%KEYS%"
echo.
echo The app is in: %~dp0android\dist\Ai-team.apk
pause
