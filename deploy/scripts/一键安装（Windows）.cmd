@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
if not "%~1"=="" exit /b 1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\tools\dev.ps1" -Action install
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" echo 操作未完成，请查看上方提示。
pause
exit /b %EXIT_CODE%
