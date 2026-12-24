@echo off
setlocal
chcp 65001 >nul
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0dev.ps1" -Action diagnose
set "EXIT_CODE=%ERRORLEVEL%"
pause
exit /b %EXIT_CODE%
