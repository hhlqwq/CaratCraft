@echo off
rem 复用标准Build和既有私钥生成发行包, 保留真实退出码.
setlocal
chcp 65001 >nul

if not "%~1"=="" (
    echo Release无需参数, 请在release.json维护版本及发行说明。
    exit /b 1
)

set "CARATCRAFT_RELEASE_SCRIPT=%~dp0dev.ps1"
set "CARATCRAFT_RELEASE_DIRECTORY=%~dp0..\..\releases"

echo [发行] 检查既有签名私钥及输出目录...
if not exist "%~dp0..\..\.private\release-signing.pem" (
    echo 缺少.private/release-signing.pem, 请恢复既有发行私钥。
    exit /b 1
)
if not exist "%CARATCRAFT_RELEASE_DIRECTORY%\" (
    mkdir "%CARATCRAFT_RELEASE_DIRECTORY%"
    if errorlevel 1 exit /b 1
)

echo [发行] 执行标准增量构建及签名打包...
powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $watch=[Diagnostics.Stopwatch]::StartNew(); try { & $env:CARATCRAFT_RELEASE_SCRIPT -Action build -PackageOutput $env:CARATCRAFT_RELEASE_DIRECTORY } finally { Write-Host ('发行总耗时 {0:N2} 秒' -f $watch.Elapsed.TotalSeconds) }"
set "EXIT_CODE=%ERRORLEVEL%"

pause
exit /b %EXIT_CODE%
