@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
if not "%~1"=="" exit /b 1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\tools\dev.ps1" -Action install
set "EXIT_CODE=%ERRORLEVEL%"
if not "%EXIT_CODE%"=="0" echo 安装未完成，请查看上方提示。下载中断时可稍后再次双击安装。
pause
exit /b %EXIT_CODE%
