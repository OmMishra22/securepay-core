@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\securepay.ps1" rebuild %*
set RC=%ERRORLEVEL%
if not "%RC%"=="0" echo. & echo Failed with exit code %RC%.
pause
exit /b %RC%
