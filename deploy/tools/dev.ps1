[CmdletBinding()]
param(
    [ValidateSet('install', 'configure', 'build', 'init-db', 'upgrade-db', 'reset-db', 'start', 'stop', 'restart', 'status', 'logs', 'miniapp', 'diagnose', 'check-config', 'repair-config')]
    [string]$Action = 'start',
    [ValidateSet('staff-password', 'admin-jobs')]
    [string]$Upgrade,
    [string]$PackageOutput,
    [string]$RecoverFailedTask,
    [ValidateSet('lan','loopback')]
    [string]$MiniappNetwork,
    [string]$MiniappIp,
    [switch]$WatchMiniappNetwork,
    [switch]$ManagedNetworkSession,
    [switch]$NoBuild
)

$ErrorActionPreference = 'Stop'
$WorkspaceRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$ProjectRoot = $WorkspaceRoot
$ComposeFile = Join-Path $ProjectRoot 'deploy/docker-compose.yml'
# 旧环境沿用原路径, 新环境只在当前用户目录创建私有运行文件.
$LocalData = if ($env:LOCALAPPDATA) { $env:LOCALAPPDATA } else { $HOME }
$RuntimeDir = Join-Path $LocalData 'CaratCraft/runtime'
$ExtraCompose = @('-f', (Join-Path $ProjectRoot 'deploy/runtime.yml'))
if (!(Test-Path -LiteralPath (Join-Path $RuntimeDir '.env')) -and ((Test-Path -LiteralPath (Join-Path $ProjectRoot 'deploy/.env')) -or
    (Test-Path -LiteralPath (Join-Path $ProjectRoot 'deploy/private/installed.json')))) {
    $RuntimeDir = Join-Path $ProjectRoot 'deploy'
    $ExtraCompose = @()
}
$env:CARATCRAFT_RUNTIME_DIR = $RuntimeDir.Replace('\', '/')
$EnvFile = Join-Path $RuntimeDir '.env'
$EnvExample = Join-Path $ProjectRoot 'deploy\.env.example'

$script:LocalOperation = ''
$script:OperationProcess = $null

# 使用Docker中持续持有的文件锁覆盖整个标准入口, 不按固定超时释放活跃操作.
function Begin-LocalOperation {
    if ($script:LocalOperation) { return }
    $Image = Resolve-PublicImage -Name 'python:3.13.11-slim-bookworm' -HubFirst
    $script:PythonMirror = $Image.StartsWith('m.daocloud.io/')
    foreach ($Kind in @('maintenance-data', 'maintenance-control')) {
        $Name = "platform-wxshop_$Kind"
        $Volume = Invoke-DockerMetadata -Arguments @('volume', 'inspect', $Name)
        if ($Volume.ExitCode -eq 0) {
            $Metadata = ($Volume.Output -join [char]10) | ConvertFrom-Json
            if ($Metadata[0].Labels.'com.docker.compose.project' -cne 'platform-wxshop') { throw "维护卷 $Kind 归属异常。" }
        } else {
            & docker volume create --label 'com.docker.compose.project=platform-wxshop' --label "com.docker.compose.volume=$Kind" $Name | Out-Null
            if ($LASTEXITCODE -ne 0) { throw "无法准备维护卷 $Kind。" }
        }
    }
    $script:LocalOperation = [guid]::NewGuid().ToString()
    $Arguments = @('run', '--rm', '--interactive', '--network', 'none',
        '--mount', 'type=volume,source=platform-wxshop_maintenance-data,target=/state',
        '--mount', 'type=volume,source=platform-wxshop_maintenance-control,target=/control',
        '--mount', "type=bind,source=$ProjectRoot/deploy/maintenance/operation_lock.py,target=/operation_lock.py,readonly",
        $Image, 'python', '/operation_lock.py', $script:LocalOperation, $Action)
    $Start = [Diagnostics.ProcessStartInfo]::new()
    $Start.FileName = (Get-Command docker).Source
    $Start.UseShellExecute = $false
    $Start.RedirectStandardInput = $true
    # 使用无签名的纯英文协议, 避免 Windows 将字节顺序标记写入首行.
    if ($Start.PSObject.Properties['StandardInputEncoding']) {
        $Start.StandardInputEncoding = [Text.Encoding]::ASCII
    }
    $Start.RedirectStandardOutput = $true
    $Start.RedirectStandardError = $true
    $Start.Arguments = ($Arguments | ForEach-Object { '"' + ($_ -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"' }) -join ' '
    $Process = [Diagnostics.Process]::new()
    $Process.StartInfo = $Start
    [void]$Process.Start()
    $script:OperationProcess = $Process
    $Ready = $Process.StandardOutput.ReadLineAsync()
    if (!$Ready.Wait(20000) -or $Ready.Result -cne 'READY') {
        if ($Process.HasExited) { throw ('无法取得维护锁: ' + $Process.StandardError.ReadToEnd()) }
        throw '等待完整维护锁超时, 标准操作已停止。'
    }
    Write-Host '已取得完整构建/启动事务维护锁。'
}

# 主进程结束时关闭输入管道, 中断启动保留停写状态, 下次标准Start再核对恢复.
function End-LocalOperation {
    param([bool]$Succeeded)
    $Process = $script:OperationProcess
    if (!$Process) { return }
    try {
        if (!$Process.HasExited) {
            $Process.StandardInput.WriteLine($(if ($Succeeded) { 'SUCCESS' } else { 'FAILED' }))
            $Process.StandardInput.Close()
            if (!$Process.WaitForExit(10000)) { throw '维护状态尚未确认，请等待安装进程结束后检查。' }
        }
        if ($Succeeded -and ($Process.ExitCode -ne 0 -or $Process.StandardOutput.ReadLine() -cne 'COMPLETED')) {
            throw '系统尚未完成维护收尾，请运行 deploy/tools 下的「启动系统（Windows）」恢复服务。'
        }
    } finally {
        $Process.Dispose()
        $script:OperationProcess = $null
        $script:LocalOperation = ''
    }
}

# 校验 Docker Desktop 和 Compose / Validates Docker Desktop and Compose.
function Assert-DockerReady {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw '未检测到 Docker。Windows/macOS 请安装 Docker Desktop，Ubuntu 请安装 Docker Engine 和 Compose Plugin。'
    }
    & docker compose version | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw '未检测到 docker compose，请安装 Compose V2。'
    }
    & docker info | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw 'Docker 服务未运行，请先启动 Docker Desktop。'
    }
}

# 创建本地环境变量文件 / Creates the local environment file.
function Initialize-Environment {
    Invoke-EnvironmentTool -Command 'configure'
}

# 优先复用本机已有基础镜像, 两个下载地址保持同一官方仓库名和版本.
function Resolve-PublicImage {
    param([string]$Name, [switch]$HubFirst)
    $Mirror = "m.daocloud.io/docker.io/library/$Name"
    $Sources = if ($HubFirst -or $script:PreferHub) { @($Name, $Mirror) } else { @($Mirror, $Name) }
    foreach ($Image in $Sources) {
        if ((Invoke-DockerMetadata -Arguments @('image', 'inspect', $Image)).ExitCode -eq 0) {
            return $Image
        }
    }
    foreach ($Image in $Sources) {
        Write-Host "正在下载 $Image ..."
        & docker pull $Image | Out-Host
        if ($LASTEXITCODE -eq 0) { return $Image }
        if ($Image -eq $Sources[0]) { Write-Warning "下载未成功, 自动改用 $($Sources[1]) 重试。" }
    }
    throw "无法从 Docker Hub 和 DaoCloud 下载 $Name, 请检查 Docker Desktop 网络或代理后重试。"
}

# 准备本机运行目录, 拒绝链接目录.
function Initialize-RuntimeDirectory {
    [void][IO.Directory]::CreateDirectory($RuntimeDir)
    if ((Get-Item -LiteralPath $RuntimeDir -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) {
        throw '运行目录不能使用链接。'
    }
}

# 通过容器读写独立的本机运行配置.
function Invoke-EnvironmentTool {
    param([string]$Command, [string[]]$ToolArguments = @())
    Initialize-RuntimeDirectory
    $Image = Resolve-PublicImage -Name 'node:24-alpine'
    if ($Image -eq 'node:24-alpine') { $script:PreferHub = $true }
    & docker run --rm --network none --mount "type=bind,source=$ProjectRoot,target=/workspace" --mount "type=bind,source=$RuntimeDir,target=/runtime" --env CARATCRAFT_TOOL_RUNTIME=/runtime --workdir /workspace `
        --env CARATCRAFT_CONTAINER_TOOL=1 $Image node tools/maintenance/dev-env.cjs $Command @ToolArguments
    if ($LASTEXITCODE -ne 0) { throw "配置工具执行失败: $Command" }
}

# 只从宿主默认路由网卡选择地址, VPN 等场景可显式指定 IPv4.
function Get-DeveloperLan {
    param([switch]$Quiet)
    $Routes = Get-NetRoute -AddressFamily IPv4 -DestinationPrefix '0.0.0.0/0' |
        Where-Object { $_.InterfaceAlias -notmatch 'VPN|Tunnel|WireGuard|Wintun|WSL|Docker|Loopback' } |
        Sort-Object RouteMetric
    foreach ($Route in $Routes) {
        $Address = Get-NetIPAddress -InterfaceIndex $Route.InterfaceIndex -AddressFamily IPv4 |
            Where-Object { $_.AddressState -eq 'Preferred' -and $_.IPAddress -match '^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[01])\.)' } |
            Select-Object -First 1
        if ($Address) {
            if (!$Quiet) { Write-Host "开发网卡：$($Route.InterfaceAlias) ($($Address.IPAddress))" }
            return $Address.IPAddress
        }
    }
    throw '未找到直连的局域网网卡。可用 -MiniappIp 显式指定手机同网的 IPv4。'
}

# 仅向当前项目写入短效网卡快照, 不调用 Docker 或配置生成工具.
function Watch-DeveloperNetwork {
    param([switch]$Managed)
    $Directory = Join-Path $ProjectRoot 'deploy'
    $Output = Join-Path $Directory '.miniapp-host-network.json'
    foreach ($Path in @($Directory, $Output)) {
        if ((Test-Path -LiteralPath $Path) -and
            ((Get-Item -LiteralPath $Path -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw '本机网络快照路径异常，已停止。'
        }
    }
    Write-Host '正在识别开发电脑网卡。保持此窗口打开，超级管理员可在后台切换小程序调试地址。按 Ctrl+C 结束。'
    $Until = [DateTimeOffset]::UtcNow.AddHours(12)
    $Unavailable = 0
    while ($true) {
        if ($Managed) {
            if ([DateTimeOffset]::UtcNow -ge $Until) { break }
            try {
                $Result = Invoke-DockerMetadata -Arguments @('inspect', '--format',
                    '{{.State.Running}} {{index .Config.Labels "com.docker.compose.project"}}', 'platform-nginx')
                $Running = $Result.ExitCode -eq 0 -and $Result.Output -contains 'true platform-wxshop'
            } catch { $Running = $false }
            if (!$Running) {
                $Unavailable++
                if ($Unavailable -ge 3) { break }
                Start-Sleep -Seconds 8
                continue
            }
            $Unavailable = 0
        }
        $Address = ''
        try { $Address = Get-DeveloperLan -Quiet } catch {}
        $Snapshot = @{address = $Address; observedAt = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()}
        $Temporary = $Output + '.' + [Guid]::NewGuid().ToString('N')
        try {
            [IO.File]::WriteAllText($Temporary, ($Snapshot | ConvertTo-Json -Compress))
            if ([IO.File]::Exists($Output)) { [IO.File]::Replace($Temporary, $Output, $null) }
            else { [IO.File]::Move($Temporary, $Output) }
        } finally {
            if ([IO.File]::Exists($Temporary)) { [IO.File]::Delete($Temporary) }
        }
        Start-Sleep -Seconds 8
    }
}

# 只在成功运行本地开发服务后开启检测, 不监听端口.
function Start-DeveloperNetwork {
    param($Values)
    if ($Values['CARATCRAFT_ENV'] -cnotin @('local', 'lan')) { return }
    $Snapshot = Join-Path $ProjectRoot 'deploy/.miniapp-host-network.json'
    try {
        if (Test-Path -LiteralPath $Snapshot) {
            $Info = Get-Item -LiteralPath $Snapshot -Force
            if ($Info.Attributes -band [IO.FileAttributes]::ReparsePoint) { return }
            if ([DateTime]::UtcNow - $Info.LastWriteTimeUtc -le [TimeSpan]::FromSeconds(12)) { return }
        }
        $Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $PSCommandPath +
            '" -Action miniapp -WatchMiniappNetwork -ManagedNetworkSession'
        $Executable = if ($PSVersionTable.PSEdition -eq 'Desktop') { 'powershell.exe' } else { 'pwsh.exe' }
        Start-Process -FilePath (Join-Path $PSHOME $Executable) -ArgumentList $Arguments -WindowStyle Hidden
    } catch { Write-Warning '暂未启动局域网识别，仍可在后台选用已配置地址。' }
}

# 全无数据才允许自动初始化, 已有配置和卷必须完整且归属正确.
function Prepare-LocalStart {
    $Volumes = Invoke-DockerMetadata -Arguments @('volume', 'ls', '--format', '{{.Name}}')
    $Containers = Invoke-DockerMetadata -Arguments @('container', 'ls', '-a', '--format', '{{.Names}}')
    $Owned = Invoke-DockerMetadata -Arguments @('container', 'ls', '-aq', '--filter', 'label=com.docker.compose.project=platform-wxshop')
    if ($Volumes.ExitCode -ne 0 -or $Containers.ExitCode -ne 0 -or $Owned.ExitCode -ne 0) { throw '无法核对Docker数据状态。' }
    if (Test-Path -LiteralPath (Join-Path $RuntimeDir '.initializing')) {
        throw '检测到未完成的首次初始化 运行目录的 .initializing, 请核对日志和数据后人工恢复。'
    }
    $Found = 0
    foreach ($Kind in @('mysql-data', 'redis-data', 'upload-data')) {
        $Name = "platform-wxshop_$Kind"
        if ($Name -cnotin $Volumes.Output) { continue }
        $Result = Invoke-DockerMetadata -Arguments @('volume', 'inspect', $Name)
        if ($Result.ExitCode -ne 0) { throw "无法读取数据卷 $Name。" }
        $Volume = ($Result.Output -join [char]10) | ConvertFrom-Json
        if ($Volume[0].Labels.'com.docker.compose.project' -cne 'platform-wxshop') { throw "数据卷 $Name 归属异常。" }
        $Found++
    }
    if ((Test-Path -LiteralPath (Join-Path $RuntimeDir '.initialized')) -and $Found -ne 3) {
        throw '检测到已初始化记录但持久卷缺失, 请恢复数据卷, 不会自动重新建库。'
    }
    if ($Found -eq 0 -and !$Owned.Output -and !($Containers.Output -cmatch '^platform-(mysql|redis|admin|api|nginx)$')) {
        if ((Test-Path -LiteralPath $EnvFile) -and
            (!(Test-Path -LiteralPath (Join-Path $RuntimeDir 'secrets/platform-bootstrap.txt') -PathType Leaf) -or
             !(Test-Path -LiteralPath (Join-Path $RuntimeDir 'secrets/platform-bootstrap.runtime.txt') -PathType Leaf))) {
            throw '已有配置但无持久卷且缺少首次引导文件, 请核对是否丢失数据, 停止自动建库。'
        }
        $script:FreshEnvironment = $true
        Initialize-Environment
    } elseif ($Found -eq 3 -and (Test-Path -LiteralPath $EnvFile)) {
        $script:FreshEnvironment = $false
    } else {
        throw '配置丢失、数据卷不完整或存在残留容器, 已停止自动初始化。请恢复原配置并核对三只持久卷。'
    }
}

# 汇总公开启动规则与配置错误. 仅打印键名及操作建议.
function Assert-StartupConfiguration {
    $Values = @{}
    foreach ($Line in (Get-Content -LiteralPath $EnvFile -Encoding UTF8)) {
        if (-not $Line.Trim() -or $Line.TrimStart().StartsWith('#')) { continue }
        if ($Line -cnotmatch '^([A-Z][A-Z0-9_]*)=(.*)$') { throw "$EnvFile 存在无效配置行。" }
        if ($Values.ContainsKey($Matches[1])) { throw "重复配置项 $($Matches[1])。" }
        $Values[$Matches[1]] = $Matches[2].Trim()
    }
    $Failures = @()
    $Ports = @{}
    $Rule = ''
    foreach ($Line in (Get-Content -LiteralPath $EnvExample -Encoding UTF8)) {
        if ($Line -cmatch '^# @startup (default|port|required|secret)$') {
            $Rule = $Matches[1]
            continue
        }
        if ($Rule -and $Line -cmatch '^([A-Z][A-Z0-9_]*)=') {
            $Key = $Matches[1]
            $Value = $Values[$Key]
            if (-not $Value) {
                $Hint = if (-not $Values.ContainsKey($Key) -and $Rule -in @('default','port')) {
                    '可执行 -Action repair-config 补齐安全默认值'
                } else {
                    "请在 $EnvFile 手工填写，沿用现有环境配置"
                }
                $Failures += "$Key 缺失。$Hint。"
            } elseif ($Rule -eq 'secret' -and $Value.Length -lt 24) {
                $Failures += "$Key 不足24个字符。请核对原有凭据。"
            } elseif ($Rule -eq 'port') {
                $Number = 0
                if ($Value -cnotmatch '^[0-9]{1,5}$' -or -not [int]::TryParse($Value, [ref]$Number) -or
                        $Number -lt 1 -or $Number -gt 65535) {
                    $Failures += "$Key 端口无效。"
                } elseif ($Ports.ContainsKey($Number)) {
                    $Failures += "$Key 与 $($Ports[$Number]) 端口重复。"
                } else {
                    $Ports[$Number] = $Key
                }
            }
        }
        $Rule = ''
    }
    if ($Values['JWT_SECRET'] -and $Values['JWT_SECRET'].Length -ge 24) {
        try {
            $JwtKey = [Convert]::FromBase64String($Values['JWT_SECRET'])
            if ($JwtKey.Length -lt 32 -or [Convert]::ToBase64String($JwtKey) -cne $Values['JWT_SECRET']) {
                throw 'JWT_SECRET 格式无效'
            }
        } catch { $Failures += 'JWT_SECRET 应为至少32字节随机数的标准 Base64 编码。' }
    }
    if ($Values['MYSQL_APP_USER'] -eq 'root') { $Failures += 'MYSQL_APP_USER 不得使用 root。' }
    if ($Values['CARATCRAFT_ENV'] -and $Values['CARATCRAFT_ENV'] -cnotin @('local', 'lan')) {
        $Failures += 'CARATCRAFT_ENV 必须是 local 或 lan。'
    }
    if ($Values['CARATCRAFT_ENV'] -ceq 'lan' -and -not $Values['MINIAPP_LAN_ORIGIN']) {
        $Failures += 'MINIAPP_LAN_ORIGIN 缺失。请填写手机可访问的局域网地址。'
    }
    if ($Failures.Count) { throw ($Failures -join [Environment]::NewLine) }
    return $Values
}

# 清除同名宿主环境变量, Compose 统一使用显式指定的配置文件.
function Clear-ComposeOverrides {
    $env:CARATCRAFT_DB_INIT = 'false'
    foreach ($Line in (Get-Content -LiteralPath $EnvExample -Encoding UTF8)) {
        if ($Line -match '^([A-Z][A-Z0-9_]*)=') {
            [Environment]::SetEnvironmentVariable($Matches[1], $null, 'Process')
        }
    }
}

# 检查仓库磁盘和端口, 允许本项目现有容器继续使用其端口.
function Assert-HostResources {
    param([hashtable]$Values)
    $Drive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($ProjectRoot))
    if ($Drive.AvailableFreeSpace -lt 2GB) { throw '仓库所在磁盘剩余空间不足 2 GiB。' }
    if (-not $Values) { return }
    $Bound = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port
    $Targets = @{ NGINX_PORT = 'nginx:80'; MYSQL_PORT = 'mysql:3306'; REDIS_PORT = 'redis:6379' }
    foreach ($Key in $Targets.Keys) {
        $PortNumber = [int]$Values[$Key]
        if ($PortNumber -notin $Bound) { continue }
        $Service, $Target = $Targets[$Key].Split(':')
        $Result = Invoke-DockerMetadata -Arguments (@('compose', '-p', 'platform-wxshop', '--env-file', $EnvFile, '-f', $ComposeFile) + $ExtraCompose + @('port', $Service, $Target))
        if ($Result.ExitCode -ne 0 -or ($Result.Output -join ' ') -notmatch ":$PortNumber(?:\\s|$)") {
            throw "端口 $PortNumber 已被占用, 请检查 $Key。"
        }
    }
}

# 读取真实 Git 提交, 没有 Git 元数据的离线源码包明确标记 archive.
function Set-GitRevision {
    $env:BUILD_GIT_SHA = 'archive'
    if ((Test-Path -LiteralPath (Join-Path $ProjectRoot '.git')) -and (Get-Command git -ErrorAction SilentlyContinue)) {
        $Sha = & git -C $ProjectRoot rev-parse --verify HEAD
        if ($LASTEXITCODE -eq 0 -and $Sha -match '^[0-9a-f]{40}$') { $env:BUILD_GIT_SHA = $Sha }
    }
    Write-Host "Git: $env:BUILD_GIT_SHA"
}

# 根据交付源码计算稳定摘要, ZIP解压环境无需安装Git且修改源码后必须重新构建.
function Get-BuildRevision {
    param([string]$Scope)
    $Prefix = "$Scope "
    $Inputs = [IO.File]::ReadAllLines((Join-Path $ProjectRoot 'deploy/build-inputs.txt')) |
        Where-Object { $_.StartsWith($Prefix, [StringComparison]::Ordinal) } |
        ForEach-Object { $_.Substring($Prefix.Length) }
    if (-not $Inputs) { throw "构建输入清单为空: $Scope" }
    $Files = foreach ($Relative in $Inputs) {
        Get-BuildSourceFiles -Path (Join-Path $ProjectRoot $Relative)
    }
    $Manifest = New-Object Text.StringBuilder
    $Hasher = [Security.Cryptography.SHA256]::Create()
    $BuildFiles = @($Files | Sort-Object FullName -Unique)
    [Array]::Sort($BuildFiles, [System.Comparison[object]]{ param($Left, $Right) [StringComparer]::Ordinal.Compare($Left.FullName, $Right.FullName) })
    $Processed = 0
    try {
        foreach ($File in $BuildFiles) {
            $Stream = [IO.File]::OpenRead($File.FullName)
            try { $Digest = [BitConverter]::ToString($Hasher.ComputeHash($Stream)).Replace('-', '') }
            finally { $Stream.Dispose() }
            $Relative = $File.FullName.Substring($WorkspaceRoot.Length + 1).Replace('\', '/')
            [void]$Manifest.Append($Relative).Append(':').Append($Digest).Append("`n")
            $Processed++
            if ($Processed % 250 -eq 0 -or $Processed -eq $BuildFiles.Count) {
                Write-Host "$Scope 构建输入: $Processed/$($BuildFiles.Count)"
            }
        }
        $Bytes = [Text.Encoding]::UTF8.GetBytes($Manifest.ToString())
        return [BitConverter]::ToString($Hasher.ComputeHash($Bytes)).Replace('-', '').ToLowerInvariant()
    } finally {
        $Hasher.Dispose()
    }
}

# Build和Release始终使用源码标签、发行版本及各镜像的构建输入摘要.
function Set-BuildRevisions {
    $script:OfflineInstall = $false
    $env:CARATCRAFT_BACKEND_IMAGE = 'carat-craft-backend:local'
    $env:CARATCRAFT_ADMIN_UI_IMAGE = 'carat-craft-admin-ui:local'
    $env:CARATCRAFT_MAINTENANCE_IMAGE = 'carat-craft-maintenance:local'
    $env:BUILD_RELEASE_VERSION = Invoke-EnvironmentTool -Command 'release-version'
    $env:MAINTENANCE_BUILD_REVISION = Get-BuildRevision -Scope 'maintenance'
    $env:BACKEND_BUILD_REVISION = Get-BuildRevision -Scope 'backend'
    $env:ADMIN_UI_BUILD_REVISION = Get-BuildRevision -Scope 'admin-ui'
}

# Start及恢复后的启动优先使用经过验证的离线镜像ID, 普通源码环境仍按需构建.
function Set-StartRevisions {
    if (!(Test-Path -LiteralPath (Join-Path $RuntimeDir 'private/installed.json'))) {
        Set-BuildRevisions
        return
    }
    $Rows = @(Invoke-EnvironmentTool -Command 'installed-deployment')
    if ($Rows.Count -ne 3) { throw '离线安装镜像记录无效。' }
    $Backend = $Rows[0] -split ' '
    $Ui = $Rows[1] -split ' '
    $Maintenance = $Rows[2] -split ' '
    $env:CARATCRAFT_BACKEND_IMAGE = $Backend[0]
    $env:BACKEND_BUILD_REVISION = $Backend[1]
    $env:CARATCRAFT_ADMIN_UI_IMAGE = $Ui[0]
    $env:ADMIN_UI_BUILD_REVISION = $Ui[1]
    $env:CARATCRAFT_MAINTENANCE_IMAGE = $Maintenance[0]
    $env:MAINTENANCE_BUILD_REVISION = $Maintenance[1]
    $env:BUILD_RELEASE_VERSION = $null
    $script:OfflineInstall = $true
}

# 枚举构建输入, 不逐文件调用PowerShell文件提供程序; 私有文件和工具缓存不参与摘要.
function Get-BuildSourceFiles {
    param([string]$Path)
    $Pending = [Collections.Generic.Stack[IO.FileSystemInfo]]::new()
    $Pending.Push((Get-Item -LiteralPath $Path -Force))
    while ($Pending.Count) {
        $Item = $Pending.Pop()
        $Directory = $Item -is [IO.DirectoryInfo]
        if ($Directory -and $Item.Name -in @('node_modules', 'target', 'dist', '.git', '.idea', '.vscode', '.vite', '.cache', 'coverage', '.tools', '.pnpm-store', '__pycache__')) {
            continue
        }
        if ($Item.Attributes -band [IO.FileAttributes]::ReparsePoint) {
            throw "构建输入不允许使用链接文件或目录: $($Item.FullName)"
        }
        if ($Directory) {
            foreach ($Child in $Item.EnumerateFileSystemInfos()) { $Pending.Push($Child) }
        } elseif ($Item.Name -notmatch '^(application-local.*|environment\.local\.js|project(\.private)?\.config\.json|\.env(\..*)?|.*\.(log|tmp|key|pem|p12))$' -or
            $Item.FullName -eq $EnvExample -or $Item.FullName -eq (Join-Path $ProjectRoot 'deploy/maintenance/trust/release.pem')) {
            $Item
        }
    }
}

# 仅重建本项目数据库和Redis卷, 人工确认后才执行.
function Reset-TestDataVolumes {
    $ConfigText = & docker compose -p platform-wxshop --env-file $EnvFile -f $ComposeFile @ExtraCompose config --format json
    if ($LASTEXITCODE -ne 0) { throw '无法解析Compose数据卷。' }
    $Config = ($ConfigText -join "`n") | ConvertFrom-Json
    $Volumes = @($Config.volumes.'mysql-data'.name, $Config.volumes.'redis-data'.name)
    foreach ($Volume in $Volumes) {
        if (-not $Volume -or $Volume -notmatch '^[a-zA-Z0-9][a-zA-Z0-9_.-]*$') { throw '数据卷名称不合法。' }
        # 完整JSON避免Windows PowerShell5.1剥离Go模板中的双引号, 读取失败不得继续删除.
        $Metadata = & docker volume inspect $Volume
        if ($LASTEXITCODE -ne 0) { throw "无法核对数据卷归属: $Volume" }
        $Details = ($Metadata -join "`n") | ConvertFrom-Json
        $Owner = $Details[0].Labels.'com.docker.compose.project'
        if ($Owner -cne $Config.name) { throw '拒绝操作其他项目的数据卷。' }
    }
    Write-Warning "将删除数据库和缓存卷: $($Volumes -join ', '), 上传图片卷保留。此入口仅用于当前可丢弃的本地开发数据。"
    if ((Read-Host '输入 RESET_DATA 确认删除数据库和缓存') -cne 'RESET_DATA') { throw '已取消数据重置。' }
    Invoke-Compose -Arguments @('down', '--remove-orphans')
    foreach ($Volume in $Volumes) {
        & docker volume inspect $Volume 2>$null | Out-Null
        if ($LASTEXITCODE -eq 0) {
            & docker volume rm $Volume
            if ($LASTEXITCODE -ne 0) { throw "数据卷删除失败: $Volume" }
        }
    }
}

# 仅对缺失的公共数据库镜像补齐标准名称, 不覆盖本机镜像或变更发行镜像.
function Get-DataImage {
    param([string]$Service)
    $Target = Get-LocalImages | Where-Object { $_.Service -eq $Service }
    if ($Target.Name -cnotmatch '^m\.daocloud\.io/docker\.io/library/((mysql|redis):[a-zA-Z0-9._-]+)$') {
        throw '数据库镜像名称与预期不符, 已停止。'
    }
    $Name = $Matches[1]
    $Source = Resolve-PublicImage -Name $Name
    if ($Source -eq $Target.Name) { return }
    $script:PreferHub = $true
    if (Test-LocalImage $Target) { return }
    Write-Host "使用 Docker Hub 的 $Source 补齐本地名称 $($Target.Name)。"
    & docker image tag $Source $Target.Name
    if ($LASTEXITCODE -ne 0) { throw "无法准备 $Service 的本地基础镜像。" }
}

# 仅基础镜像解析失败时换源一次, 不重复执行编译或依赖安装失败的任务.
function Invoke-ImageBuild {
    param([string]$Service)
    $Sources = @('m.daocloud.io/docker.io/library', 'docker.io/library')
    if ($script:PreferHub) { [array]::Reverse($Sources) }
    for ($Attempt = 0; $Attempt -lt $Sources.Count; $Attempt++) {
        $Source = $Sources[$Attempt]
        $Options = @('build', '--build-arg', "BASE_LIBRARY=$Source")
        if ($Service -eq 'maintenance' -and $script:PythonMirror) {
            $Options += @('--build-arg', 'PYTHON_LIBRARY=m.daocloud.io/docker.io/library')
        }
        $BaseFailed = $false
        $PythonFailed = $false
        # Windows PowerShell 5.1 的原生标准错误流可能含正常进度, 单独检查进程退出码.
        $Previous = $ErrorActionPreference
        try {
            $ErrorActionPreference = 'Continue'
            & docker compose -p platform-wxshop --env-file $EnvFile -f $ComposeFile @ExtraCompose @Options $Service 2>&1 |
                ForEach-Object {
                    $Line = $_.ToString()
                    Write-Host $Line
                    if ($Line -match '(?i)(failed to (resolve (source metadata|reference)|load metadata|fetch anonymous token)|error.*load metadata for|unexpected status from HEAD)' -and
                        $Line -match '(?i)(m\.daocloud\.io|docker\.io|docker\.com)') {
                        $BaseFailed = $true
                        if ($Line -match '/python:') { $PythonFailed = $true }
                    }
                }
        } finally { $ErrorActionPreference = $Previous }
        if ($LASTEXITCODE -eq 0) {
            $script:PreferHub = $Source -eq 'docker.io/library'
            return
        }
        if (!$BaseFailed -or $Attempt -gt 0) { throw "构建 $Service 失败, 请查看上方错误。" }
        if ($PythonFailed) {
            $script:PythonMirror = !$script:PythonMirror
            $Sources[1] = $Source
        }
        Write-Warning '基础镜像下载失败, 将切换下载地址重试一次。'
    }
}

# 执行统一的 Compose 命令 / Runs a unified Compose command.
function Invoke-Compose {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)

    if ($Arguments[0] -eq 'pull' -and $Arguments[1] -in @('mysql', 'redis')) {
        Get-DataImage -Service $Arguments[1]
        return
    }
    if ($Arguments[0] -eq 'build') {
        Invoke-ImageBuild -Service $Arguments[1]
        return
    }
    if ($script:LocalOperation -and $Arguments[0] -in @('exec', 'run')) {
        $Arguments = @($Arguments[0], '--env', "CARATCRAFT_LOCAL_OPERATION=$($script:LocalOperation)") + $Arguments[1..($Arguments.Count - 1)]
    }
    & docker compose -p platform-wxshop --env-file $EnvFile -f $ComposeFile @ExtraCompose @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "Docker Compose 执行失败：$($Arguments -join ' ')"
    }
}

# 捕获短小的只读Docker元数据, 按退出码处理原生stderr而不是让5.1提前抛错.
function Invoke-DockerMetadata {
    param([Parameter(Mandatory = $true)][string[]]$Arguments)
    $ErrorActionPreference = 'Continue'
    $Text = @(& docker @Arguments 2>$null)
    return [pscustomobject]@{ ExitCode = $LASTEXITCODE; Output = $Text }
}

# 两个Java服务共用同一镜像, 只选一个服务构建.
function Get-LocalImages {
    [pscustomobject]@{ Service = 'mysql'; Name = 'm.daocloud.io/docker.io/library/mysql:8.0.36'; Digest = $null }
    [pscustomobject]@{ Service = 'redis'; Name = 'm.daocloud.io/docker.io/library/redis:7.2-alpine'; Digest = $null }
    [pscustomobject]@{ Service = 'platform-admin'; Name = $(if ($env:CARATCRAFT_BACKEND_IMAGE) { $env:CARATCRAFT_BACKEND_IMAGE } else { 'carat-craft-backend:local' }); Digest = $env:BACKEND_BUILD_REVISION }
    [pscustomobject]@{ Service = 'nginx'; Name = $(if ($env:CARATCRAFT_ADMIN_UI_IMAGE) { $env:CARATCRAFT_ADMIN_UI_IMAGE } else { 'carat-craft-admin-ui:local' }); Digest = $env:ADMIN_UI_BUILD_REVISION }
    [pscustomobject]@{ Service = 'maintenance'; Name = $(if ($env:CARATCRAFT_MAINTENANCE_IMAGE) { $env:CARATCRAFT_MAINTENANCE_IMAGE } else { 'carat-craft-maintenance:local' }); Digest = $env:MAINTENANCE_BUILD_REVISION }
}

# 源码镜像同时核对摘要和版本, 离线镜像按安装记录的ID及摘要校验.
function Test-LocalImage {
    param([pscustomobject]$Target)
    $Result = Invoke-DockerMetadata -Arguments @('image', 'inspect', $Target.Name)
    if ($Result.ExitCode -ne 0) { return $false }
    if ($Target.Service -in @('mysql', 'redis')) { return $true }
    $Image = ($Result.Output -join "`n") | ConvertFrom-Json
    $Labels = $Image[0].Config.Labels
    return ($Labels.'io.caratcraft.source-digest' -ceq $Target.Digest -and
        ($script:OfflineInstall -or $Labels.'org.opencontainers.image.version' -ceq $env:BUILD_RELEASE_VERSION))
}

# 校验待启动镜像, Git提交仅用于追溯.
function Assert-LocalImages {
    foreach ($Target in Get-LocalImages) {
        if (Test-LocalImage $Target) { continue }
        if ($script:OfflineInstall -and $Target.Service -notin @('mysql', 'redis')) {
            throw "离线安装镜像 $($Target.Name) 缺失或不符, 请恢复已签名发行包。"
        }
        throw "镜像 $($Target.Name) 缺失或与构建输入、版本不符, 请先执行 dev.ps1 -Action build。"
    }
}

# 检查卷的存在性和项目归属, 初始化与标准启动采取相反条件.
function Assert-DataVolumes {
    param([switch]$New)
    foreach ($Kind in @('mysql-data', 'redis-data')) {
        $Name = "platform-wxshop_$Kind"
        $Result = Invoke-DockerMetadata -Arguments @('volume', 'inspect', $Name)
        if ($New) {
            if ($Result.ExitCode -eq 0) { throw "数据卷 $Name 已存在, 初始化已停止。" }
            continue
        }
        if ($Result.ExitCode -ne 0) { throw "缺少数据卷 $Name, 新环境请先执行 init-db。" }
        $Volume = ($Result.Output -join "`n") | ConvertFrom-Json
        if ($Volume[0].Labels.'com.docker.compose.project' -cne 'platform-wxshop') { throw "数据卷归属不匹配: $Name" }
    }
}

# 仅为尚无数据库和缓存卷的环境初始化服务.
function Initialize-LocalDatabase {
    Assert-DataVolumes -New
    $env:CARATCRAFT_DB_INIT = 'true'
    try {
        Invoke-Compose -Arguments @('up', '--detach', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '300', 'mysql', 'redis')
        Assert-DatabaseReady
        Invoke-AutomaticMigrations -Baseline
    } finally {
        $env:CARATCRAFT_DB_INIT = 'false'
        # 只移除本次初始化容器, 保留数据库卷和初始化结果.
        Invoke-Compose -Arguments @('rm', '--stop', '--force', 'mysql')
    }
}

# 执行选定的独立增量脚本, 执行前明确确认目标库和备份.
function Invoke-LocalDatabaseUpgrade {
    if (-not $Upgrade) { throw '请选择 -Upgrade admin-jobs 或 staff-password。' }
    Assert-DataVolumes
    if ((Read-Host "确认已备份并核对目标库, 输入 UPGRADE_DB 执行 $Upgrade") -cne 'UPGRADE_DB') { throw '已取消数据库升级。' }
    $Sql = Get-Content -LiteralPath (Join-Path $ProjectRoot "database/upgrade/$Upgrade/apply.sql") -Raw -Encoding UTF8
    $OutputEncoding = [Text.UTF8Encoding]::new($false)
    $Sql | & docker compose -p platform-wxshop --env-file $EnvFile -f $ComposeFile @ExtraCompose exec -T mysql sh -c 'export MYSQL_PWD=$MYSQL_ROOT_PASSWORD; exec mysql --default-character-set=utf8mb4 -uroot --database=$MYSQL_DATABASE'
    if ($LASTEXITCODE -ne 0) { throw '升级失败, 请核对增量 SQL 输出。' }
}

# 经标准输入传递只读SQL, 错误时保留所有数据.
function Invoke-DatabaseQuery {
    param([string]$Query, [switch]$ApplicationUser)
    $ErrorActionPreference = 'Continue'
    $Command = if ($ApplicationUser) {
        'export MYSQL_PWD=$MYSQL_PASSWORD; exec mysql -u$MYSQL_USER --default-character-set=utf8mb4 --batch --skip-column-names --database=$MYSQL_DATABASE'
    } else {
        'export MYSQL_PWD=$MYSQL_ROOT_PASSWORD; exec mysql -uroot --default-character-set=utf8mb4 --batch --skip-column-names --database=$MYSQL_DATABASE'
    }
    $Text = @($Query | & docker compose -p platform-wxshop --env-file $EnvFile -f $ComposeFile @ExtraCompose exec -T mysql sh -c $Command 2>&1)
    if ($LASTEXITCODE -ne 0) {
        if (($Text -join "`n") -match 'ERROR\s+(1044|1045|1049)\b') {
            throw '本地数据库凭据或库名不匹配, 请检查原配置。'
        }
        $Detail = ($Text -join ' ')
        if ($Detail.Length -gt 500) { $Detail = $Detail.Substring(0, 500) }
        throw "无法检查MySQL开发库: $Detail。本次不自动重建, 请检查连接或SQL执行错误。"
    }
    return $Text
}

# 核对唯一完整初始化版本, 遇到旧结构时停止.
function Assert-DatabaseSchema {
    $Rows = @(Invoke-DatabaseQuery -Query 'SELECT version FROM CC_SCHEMA_VERSION WHERE id=1;')
    if ($Rows.Count -eq 0 -or ($Rows.Count -eq 1 -and $Rows[0] -eq '0')) {
        throw '本地开发库尚未完成当前完整初始化。'
    }
    if ($Rows.Count -ne 1 -or $Rows[0] -cne '1') { throw '未知数据库结构版本, 停止启动。' }
}

# 在启动应用前检查基础表和完整初始化标识, 不以MySQL可连接代替初始化完成.
function Assert-DatabaseReady {
    $Query = "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('sys_region','mall_order','mall_user','mall_goods','CC_SCHEMA_VERSION');"
    $Tables = Invoke-DatabaseQuery -Query $Query
    if ($LASTEXITCODE -ne 0) { throw '无法检查数据库结构, 请检查MySQL认证和日志。' }
    $Missing = @('sys_region', 'mall_order', 'mall_user', 'mall_goods', 'CC_SCHEMA_VERSION') |
        Where-Object { $_ -cnotin $Tables }
    if ($Missing) {
        throw "本地开发库结构不是当前版本, 缺少: $($Missing -join ', ')。"
    }
    Assert-DatabaseSchema
    $RequiredColumns = Get-Content -LiteralPath (Join-Path $ProjectRoot 'deploy/schema-preflight.sql') -Raw -Encoding UTF8
    $MissingColumns = @(Invoke-DatabaseQuery -Query $RequiredColumns)
    if ($MissingColumns.Count) {
        if ($MissingColumns -contains 'sys_user.account_type') {
            Write-Warning '检测到旧版账号库。保留数据需先备份并按维护文档迁移账号。仅需清空内测数据时，请使用「一键安装（Windows）」。'
        }
        throw "本地库缺少必需字段: $($MissingColumns -join ', ')。请参照项目维护文档备份并执行对应增量, 数据卷已保留。"
    }
    $AccountTiers = Invoke-DatabaseQuery -Query "SELECT IF(EXISTS(SELECT 1 FROM SYS_USER WHERE USER_ID='1' AND ACCOUNT_TYPE='PLATFORM_ADMIN') AND NOT EXISTS(SELECT 1 FROM SYS_USER WHERE ACCOUNT_TYPE IS NULL OR (USER_ID<>'1' AND ACCOUNT_TYPE NOT IN ('MERCHANT_ADMIN','EMPLOYEE'))),1,0);"
    if (($AccountTiers -join '').Trim() -ne '1') { throw '本地库的账号层级尚未完成迁移, 停止应用启动。' }
    $Application = Invoke-DatabaseQuery -Query 'SELECT 1;' -ApplicationUser
    if (($Application -join '').Trim() -ne '1') {
        throw 'MySQL应用账号连通性检查未返回预期结果。'
    }
}

# 编排显式清单中的SQL和指纹, 没有目标库副作用.
function New-AutomaticMigrationBatch {
    param([string[]]$Completed = @(), [switch]$Baseline)
    $Root = Join-Path $ProjectRoot 'database/upgrade'
    $Registry = Join-Path $Root 'local'
    $Entries = @([IO.File]::ReadAllLines((Join-Path $Registry 'manifest.txt')))
    $Ids = @()
    $Previous = 0
    foreach ($Entry in $Entries) {
        if ($Entry -cnotmatch '^([0-9]{4}) ([a-z][a-z0-9-]{0,48})$' -or [int]$Matches[1] -le $Previous) {
            throw "本机迁移清单条目无效或顺序错误: $Entry"
        }
        $Previous = [int]$Matches[1]
        $Ids += "$($Matches[1])-$($Matches[2])"
    }
    if (!$Ids) { throw '本机迁移清单不能为空。' }
    $IdList = ($Ids | ForEach-Object { "'$_'" }) -join ','
    $Sql = [Collections.Generic.List[string]]::new()
    $Pending = [Collections.Generic.List[string]]::new()
    $Before = [IO.File]::ReadAllText((Join-Path $Registry "before.sql"))
    $Sql.Add([IO.File]::ReadAllText((Join-Path $Registry 'begin.sql')).Replace('__IDS__', $IdList))
    for ($Index = 0; $Index -lt $Entries.Count; $Index++) {
        $Id = $Ids[$Index]
        $Directory = Join-Path $Root ($Entries[$Index] -split ' ', 2)[1]
        $Check = Join-Path $Directory 'check.sql'
        $Apply = Join-Path $Directory 'apply.sql'
        $Hasher = [Security.Cryptography.SHA256]::Create()
        try {
            $Hashes = foreach ($Source in @($Check, $Apply)) {
                [BitConverter]::ToString($Hasher.ComputeHash([IO.File]::ReadAllBytes($Source))).Replace('-', '')
            }
            $Digest = [BitConverter]::ToString($Hasher.ComputeHash([Text.Encoding]::ASCII.GetBytes(($Hashes -join '')))).Replace('-', '')
        } finally { $Hasher.Dispose() }
        $IsComplete = $Id -cin $Completed
        $Sql.Add($Before.Replace('__ID__', $Id).Replace('__SHA256__', $Digest).Replace('__COMPLETED__', [string][int]$IsComplete))
        if ($IsComplete) {
            $Sql.Add("SELECT '${Id}: verified';")
            continue
        }
        if ($Baseline) {
            $Pending.Add("INSERT INTO CC_SCHEMA_MIGRATION VALUES ('$Id', '$Digest', CURRENT_TIMESTAMP);")
            $Pending.Add("SELECT '${Id}: baseline';")
            continue
        }
        $Pending.Add('SET @cc_compatible = NULL, @cc_complete = NULL;')
        foreach ($File in @($Check, 'apply.sql', $Apply, $Check, 'after.sql')) {
            $Source = if ([IO.Path]::IsPathRooted($File)) { $File } else { Join-Path $Registry $File }
            $Pending.Add([IO.File]::ReadAllText($Source).Replace('__ID__', $Id).Replace('__SHA256__', $Digest))
        }
    }
    $Contract = [IO.File]::ReadAllText((Join-Path $Registry 'current-schema.sql'))
    if ($Baseline) {
        $Sql.Add($Contract)
        $Sql.Add('START TRANSACTION;')
        $Sql.AddRange($Pending)
        $Sql.Add('COMMIT;')
    } else {
        $Sql.AddRange($Pending)
        $Sql.Add($Contract)
    }
    return ($Sql -join [char]10)
}

# 用同一MySQL会话校验、执行并登记安全结构增量, 断开连接时释放锁.
function Invoke-AutomaticMigrations {
    param([switch]$Baseline)
    $Encoding = $OutputEncoding
    try {
        $OutputEncoding = [Text.UTF8Encoding]::new($false)
        $Snapshot = [IO.File]::ReadAllText((Join-Path $ProjectRoot 'database/upgrade/local/snapshot.sql'))
        $Completed = @(Invoke-DatabaseQuery -Query $Snapshot)
        if (!$Baseline) {
            $Pending = @([IO.File]::ReadAllLines((Join-Path $ProjectRoot 'database/upgrade/local/manifest.txt')) | Where-Object { ($_ -replace ' ', '-') -cnotin $Completed })
            if ($Pending.Count -gt 0) { Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'backup-startup') }
        }
        $Rows = @(Invoke-DatabaseQuery -Query (New-AutomaticMigrationBatch -Completed $Completed -Baseline:$Baseline))
        foreach ($Row in $Rows) {
            if ($Row -match '^([0-9]{4}-[a-z0-9-]+): (verified|baseline|applying)$') {
                $Message = @{ verified = '已应用，指纹核对通过'; baseline = '结构已齐全，已登记'; applying = '增量已执行并核对结构' }[$Matches[2]]
                Write-Host "数据库迁移 $($Matches[1])：$Message"
            }
        }
    } finally { $OutputEncoding = $Encoding }
}

# 汇总有限的状态与健康探针错误, 保留原始启动异常供调用者判断失败.
function Show-StartupDiagnostics {
    try {
        $Result = Invoke-DockerMetadata -Arguments (@('compose', '-p', 'platform-wxshop', '--env-file', $EnvFile, '-f', $ComposeFile) + $ExtraCompose + @('ps', '--all'))
        if ($Result.ExitCode -eq 0) { $Result.Output | Write-Host }
        else { Write-Warning '暂时无法读取Compose状态, 原始启动错误仍保留。' }
    } catch { Write-Warning 'Compose诊断不可用, 原始启动错误仍保留。' }
    foreach ($Name in @('platform-mysql', 'platform-redis', 'platform-admin', 'platform-api', 'platform-nginx')) {
        try {
            $Result = Invoke-DockerMetadata -Arguments @('container', 'inspect', $Name)
            if ($Result.ExitCode -ne 0) {
                Write-Host "$Name 尚未创建或状态暂不可读, 跳过健康检查。"
                continue
            }
            $Metadata = ($Result.Output -join "`n") | ConvertFrom-Json
            $State = $Metadata[0].State
            $Health = if ($State.Health) { $State.Health.Status } else { '未配置健康检查' }
            Write-Host "$Name 状态: $($State.Status), 健康: $Health"
        } catch { Write-Warning "$Name 状态诊断不可用, 原始启动错误仍保留。" }
    }
    Write-Warning '后端日志: .\dev.ps1 -Action logs. 按原始失败阶段排查, 详见docs/项目维护文档.md。'
}

# 只构建镜像, 保留原始构建错误, 不操作运行中的容器或数据库.
function Build-LocalEnvironment {
    try {
        foreach ($Target in Get-LocalImages) {
            if (Test-LocalImage $Target) {
                if ($Target.Service -notin @('mysql', 'redis')) {
                    Write-Host "复用镜像 $($Target.Name), 构建输入未变更。"
                }
                continue
            }
            if ($Target.Service -in @('mysql', 'redis')) {
                Invoke-Compose -Arguments @('pull', $Target.Service)
                continue
            }
            if ($script:OfflineInstall) { throw '离线发行镜像缺失或不符, 请恢复签名发行包, 不会编译旧源码。' }
            Write-Host "正在构建 $($Target.Name)..."
            Invoke-Compose -Arguments @('build', $Target.Service)
        }
        Write-Host '镜像检查和按需构建完成。'
    } catch {
        Write-Warning '构建失败, 已停止后续步骤。请根据上方错误检查 Docker Hub、DaoCloud 或依赖源连接, 然后重试。'
        throw
    }
}

# 启动已验证镜像, 保留数据容器和数据卷, 逐项核对运行镜像.
function Start-LocalEnvironment {
    param([switch]$RestartApps)
    $Stage = '检查构建输入和镜像'
    try {
        if ($script:FreshEnvironment) { Assert-DataVolumes -New } else { Assert-DataVolumes }
        if ($RecoverFailedTask) {
            Invoke-Compose -Arguments @('run', '--rm', '--no-deps', '--pull', 'never', 'maintenance', 'python', '/app/server.py', 'request-recovery', $RecoverFailedTask)
            Invoke-Compose -Arguments @('run', '--rm', '--no-deps', '--pull', 'never', 'maintenance', 'python', '/app/server.py', 'wait-recovery', $RecoverFailedTask)
            Set-StartRevisions
            Begin-LocalOperation
        }
        $ExistingMaintenance = Invoke-DockerMetadata -Arguments @('container', 'inspect', 'platform-maintenance')
        if ($ExistingMaintenance.ExitCode -eq 0) { Invoke-Compose -Arguments @('run', '--rm', '--no-deps', '--pull', 'never', 'maintenance', 'python', '/deployment/maintenance/server.py', 'guard') }
        if (!$NoBuild) { Build-LocalEnvironment }
        Assert-LocalImages
        Invoke-EnvironmentTool -Command 'provision-maintenance'
        if ($script:FreshEnvironment) {
            $Marker = Join-Path $RuntimeDir '.initializing'
            [void](New-Item -ItemType Directory -Path $Marker -ErrorAction Stop)
            Write-Host '首次初始化MySQL及Redis, 正在等待完整结构和种子...'
            Initialize-LocalDatabase
        }
        $Stage = 'MySQL和Redis'
        Invoke-Compose -Arguments @('up', '--detach', '--no-recreate', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '300', 'mysql', 'redis')
        $Stage = '数据库结构及账号检查'
        Assert-DatabaseReady
        $Stage = '维护服务及数据库安全结构增量'
        Invoke-Compose -Arguments @('up', '--detach', '--no-deps', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '120', 'maintenance')
        Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'guard')
        Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'repair-permissions')
        if ($script:OfflineInstall) { Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'verify-installed') }
        else { Invoke-AutomaticMigrations }
        $Stage = '后端和管理端'
        if ($RestartApps) { Invoke-Compose -Arguments @('restart', 'platform-admin', 'platform-api', 'nginx') }
        Invoke-Compose -Arguments @('up', '--detach', '--no-deps', '--no-build', '--pull', 'never', '--wait', '--wait-timeout', '300', 'platform-admin', 'platform-api', 'nginx')
        $Stage = '运行镜像、健康检查和 Nginx 代理'
        $Names = @('platform-admin', 'platform-api', 'platform-nginx')
        $ContainerResult = Invoke-DockerMetadata -Arguments (@('container', 'inspect') + $Names)
        if ($ContainerResult.ExitCode -ne 0) { throw '无法核对应用容器。' }
        $Containers = ($ContainerResult.Output -join "`n") | ConvertFrom-Json
        $AppImages = @(Get-LocalImages | Where-Object { $_.Service -in @('platform-admin', 'nginx') } | ForEach-Object { $_.Name })
        $ImageResult = Invoke-DockerMetadata -Arguments (@('image', 'inspect') + $AppImages)
        if ($ImageResult.ExitCode -ne 0) { throw '无法核对构建后的本地镜像。' }
        $Images = ($ImageResult.Output -join "`n") | ConvertFrom-Json
        foreach ($Container in $Containers) {
            $Ui = $Container.Name -eq '/platform-nginx'
            $Expected = if ($Ui) { $Images[1] } else { $Images[0] }
            $Digest = if ($Ui) { $env:ADMIN_UI_BUILD_REVISION } else { $env:BACKEND_BUILD_REVISION }
            if ($Container.Image -cne $Expected.Id -or $Container.Config.Labels.'io.caratcraft.source-digest' -cne $Digest -or
                $Container.State.Health.Status -cne 'healthy') {
                throw "$($Container.Name) 的运行镜像或健康状态不符合预期。"
            }
            Write-Host "$($Container.Name.TrimStart('/'))：镜像一致，健康"
        }
        $Probe = Invoke-DockerMetadata -Arguments @('exec', 'platform-nginx', 'sh', '-ec',
            'wget -q -T 5 -t 1 -O /dev/null http://127.0.0.1/; status=$(wget -S -T 5 -t 1 -O /dev/null http://127.0.0.1/platform-framework/ 2>&1) || :; case $status in *401\ Unauthorized*) ;; *) exit 1;; esac; api=$(wget -q -T 5 -t 1 -O - http://127.0.0.1/platform-framework-api/); case $api in *platform-framework-api/doc.html) ;; *) exit 1;; esac')
        if ($Probe.ExitCode -ne 0) {
            throw 'Nginx 静态入口、后台根路径或 API 根路径探测失败。'
        }
        Write-Host '代理验证通过：管理台、后台与 API 根路径。'
        Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'record-install')
        [void][IO.Directory]::CreateDirectory((Join-Path $RuntimeDir '.initialized'))
        if ($script:FreshEnvironment) {
            [IO.Directory]::Delete($Marker)
            Write-Host "超管账号 admin 的临时密码位于 $RuntimeDir/secrets/platform-bootstrap.txt, 请在30分钟内登录并设置新密码。"
        }
        Show-AccessInfo
    } catch {
        if ($Action -eq 'install') { Write-Warning "安装启动失败阶段: $Stage。请先核对现场，勿重复清空数据。" }
        else { Write-Warning "启动失败阶段: $Stage。数据卷已保留。" }
        try { Show-StartupDiagnostics }
        catch { Write-Warning '附加诊断失败, 以下仍返回原始启动错误。' }
        throw
    }
}

# 只读Docker诊断与容器内配置诊断分离, 不给配置工具挂载Docker套接字.
function Invoke-SystemDiagnostics {
    foreach ($Name in @('platform-admin', 'platform-api', 'platform-nginx', 'platform-maintenance')) {
        & docker inspect --format '{{.Name}} 镜像={{.Image}} 健康={{if .State.Health}}{{.State.Health.Status}}{{end}} 来源={{index .Config.Labels "io.caratcraft.source-digest"}}' $Name
        if ($LASTEXITCODE -ne 0) { throw "无法诊断 $Name。" }
    }
    Invoke-Compose -Arguments @('exec', '-T', 'mysql', 'sh', '-ec', 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -Nse "SELECT VERSION FROM CC_SCHEMA_VERSION WHERE ID=1"')
    Invoke-Compose -Arguments @('exec', '-T', 'redis', 'sh', '-ec', 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli ping')
    Invoke-Compose -Arguments @('exec', '-T', 'maintenance', 'python', '/app/server.py', 'diagnose')
}

# 输出本地访问地址 / Prints local access URLs.
function Show-AccessInfo {
    $PortLine = Get-Content -LiteralPath $EnvFile -Encoding UTF8 |
        Where-Object { $_ -match '^NGINX_PORT=' } |
        Select-Object -Last 1
    $Port = if ($PortLine) { ($PortLine -split '=', 2)[1] } else { '8888' }
    Write-Host ''
    Write-Host 'CaratCraft 已启动：'
    Write-Host "  管理台：http://localhost:$Port"
    if ($Action -eq 'install') {
        if ($Port -match '^[0-9]{1,5}$') { $script:InstalledUrl = "http://localhost:$Port" }
        return
    }
    Write-Host "  后台接口：http://localhost:$Port/platform-framework"
    Write-Host "  商城接口：http://localhost:$Port/platform-framework-api"
    Write-Host '  小程序配置：执行 dev.ps1 -Action miniapp 生成。'
}

if ($Action -eq 'install' -and ($PackageOutput -or $RecoverFailedTask -or $NoBuild)) {
    throw '全新安装不能同时打包、恢复任务或跳过构建。'
}

if ($WatchMiniappNetwork) {
    if ($Action -ne 'miniapp' -or $MiniappNetwork -or $MiniappIp) {
        throw '-WatchMiniappNetwork 只可与 -Action miniapp 一起使用。'
    }
    Watch-DeveloperNetwork -Managed:$ManagedNetworkSession
    return
}

if ($Action -eq 'build' -and $NoBuild) { throw 'build 不能与 -NoBuild 同时使用。' }
if ($Action -eq 'configure') {
    Assert-DockerReady
    Initialize-Environment
    return
}
if ($Action -in @('miniapp', 'diagnose', 'check-config', 'repair-config')) {
    Assert-DockerReady
    if ($Action -eq 'diagnose' -and (Test-Path -LiteralPath $EnvFile)) { Invoke-Compose -Arguments @('ps', '--all') }
    if ($Action -eq 'miniapp' -and ($MiniappIp -or $MiniappNetwork -eq 'lan')) {
        if (-not $MiniappIp) { $MiniappIp = Get-DeveloperLan }
        Invoke-EnvironmentTool -Command 'miniapp' -ToolArguments @('lan', $MiniappIp)
    } elseif ($Action -eq 'miniapp' -and $MiniappNetwork -eq 'loopback') {
        Invoke-EnvironmentTool -Command 'miniapp' -ToolArguments @('loopback')
    } else {
        Invoke-EnvironmentTool -Command $Action
    }
    if ($Action -eq 'diagnose') { Invoke-SystemDiagnostics }
    return
}

Assert-DockerReady
# 先盘点 Docker, 查询失败时不能把已有环境当成空环境.
$env:CARATCRAFT_EMPTY_INSTALL = $null
if ($Action -eq 'install') {
    $Ids = Invoke-DockerMetadata -Arguments @('ps', '-aq', '--filter', 'label=com.docker.compose.project=platform-wxshop')
    $Volumes = Invoke-DockerMetadata -Arguments @('volume', 'ls', '--format', '{{.Name}}')
    if ($Ids.ExitCode -ne 0 -or $Volumes.ExitCode -ne 0) { throw '无法读取 Docker 资源，请检查 Docker Desktop。' }
    if (!$Ids.Output -and !($Volumes.Output -match '^platform-wxshop_(mysql-data|redis-data|upload-data|maintenance-data|maintenance-control)$')) {
        $RuntimeDir = Join-Path $LocalData 'CaratCraft/runtime'
        $env:CARATCRAFT_RUNTIME_DIR = $RuntimeDir.Replace('\', '/')
        $ExtraCompose = @('-f', (Join-Path $ProjectRoot 'deploy/runtime.yml'))
        $env:CARATCRAFT_EMPTY_INSTALL = '1'
        Write-Host 'Docker 中没有旧环境，将全新安装。'
    } elseif (Test-Path -LiteralPath (Join-Path $RuntimeDir 'private/installed.json')) {
        throw 'Docker 中仍有本项目资源，已保护旧发行版。升级请打开平台「版本与更新」。'
    }
    Write-Host "本机配置目录：$RuntimeDir"
}
Clear-ComposeOverrides
$OperationSucceeded = $false
try {
if ($Action -in @('build', 'install') -or ($Action -in @('start', 'restart') -and !$RecoverFailedTask)) { Begin-LocalOperation }
if ($Action -in @('build', 'install')) {
    $EnvFile = $EnvExample
    $Watch = [Diagnostics.Stopwatch]::StartNew()
    try {
        Assert-HostResources
        Set-BuildRevisions
        Set-GitRevision
        Build-LocalEnvironment
        if ($PackageOutput) {
            $Key = Join-Path $ProjectRoot '.private/release-signing.pem'
            if (!(Test-Path -LiteralPath $Key -PathType Leaf)) { throw '缺少本机发行签名私钥, 请恢复安全备份。' }
            $OutputPath = [IO.Path]::GetFullPath($PackageOutput)
            if (Test-Path -LiteralPath $OutputPath -PathType Container) {
                $OutputDirectory = $OutputPath
                $ContainerOutput = '/output'
            } else {
                $OutputDirectory = [IO.Path]::GetDirectoryName($OutputPath)
                $ContainerOutput = "/output/$([IO.Path]::GetFileName($OutputPath))"
            }
            & docker run --rm --network none --mount 'type=bind,source=/var/run/docker.sock,target=/var/run/docker.sock' `
                --mount "type=bind,source=$ProjectRoot,target=/source,readonly" --mount "type=bind,source=$OutputDirectory,target=/output" `
                carat-craft-maintenance:local python /source/tools/delivery/package-release.py --output $ContainerOutput --display-output $OutputPath --key /source/.private/release-signing.pem
            if ($LASTEXITCODE -ne 0) { throw '签名发行包生成失败。' }
            Write-Host '发行包生成成功。当前运行环境仍在使用原版本，请通过管理后台上传发行包完成升级。'
        }
        if ($Action -eq 'install') {
            Assert-LocalImages
            Initialize-RuntimeDirectory
            $Deploy = Join-Path $ProjectRoot 'deploy'
            & docker run --rm -it --network none --pull never `
                --mount 'type=bind,source=/var/run/docker.sock,target=/var/run/docker.sock' `
                --mount 'type=volume,source=platform-wxshop_maintenance-data,target=/state,readonly' `
                --mount 'type=volume,source=platform-wxshop_maintenance-control,target=/control' `
                --mount "type=bind,source=$Deploy,target=/deployment,readonly" `
                --mount "type=bind,source=$RuntimeDir,target=/runtime" --env CARATCRAFT_EMPTY_INSTALL `
                --env "CARATCRAFT_LOCAL_OPERATION=$($script:LocalOperation)" --env "INSTALL_DIR=$Deploy" `
                carat-craft-maintenance:local python -B /deployment/tools/reinstall.py
            if ($LASTEXITCODE -eq 2) { exit 0 }
            # 安装工具已显示具体原因, 保留失败退出码并执行外层维护锁释放逻辑.
            if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
            $EnvFile = Join-Path $RuntimeDir '.env'
            $script:FreshEnvironment = $true
            Initialize-Environment
            $StartupValues = Assert-StartupConfiguration
            Assert-HostResources -Values $StartupValues
            $NoBuild = $true
            Start-LocalEnvironment
            Start-DeveloperNetwork $StartupValues
        } elseif (!$PackageOutput) { Write-Host '构建完成。' }
        $OperationSucceeded = $true
    } finally { Write-Host ('操作耗时：{0:N2} 秒' -f $Watch.Elapsed.TotalSeconds) }
    return
}
if ($Action -in @('start', 'restart')) { Prepare-LocalStart }
if (-not (Test-Path -LiteralPath $EnvFile)) { throw "缺少运行配置 $EnvFile, 请恢复原配置或运行标准启动入口。" }
switch ($Action) {
    'stop' { Invoke-Compose -Arguments @('down', '--remove-orphans') }
    'status' { Invoke-Compose -Arguments @('ps') }
    'logs' { Invoke-Compose -Arguments @('logs', '--follow', '--tail=200') }
    'upgrade-db' { [void](Assert-StartupConfiguration); Invoke-LocalDatabaseUpgrade }
    'reset-db' { [void](Assert-StartupConfiguration); Reset-TestDataVolumes }
    'init-db' { Assert-HostResources -Values (Assert-StartupConfiguration); Initialize-LocalDatabase }
    default {
        $Watch = [Diagnostics.Stopwatch]::StartNew()
        try {
            $StartupValues = Assert-StartupConfiguration
            Assert-HostResources -Values $StartupValues
            Set-StartRevisions
            Set-GitRevision
            Start-LocalEnvironment -RestartApps:($Action -eq 'restart')
            Start-DeveloperNetwork $StartupValues
        } finally { Write-Host ('启动及验收耗时：{0:N2} 秒' -f $Watch.Elapsed.TotalSeconds) }
    }
}

$OperationSucceeded = $true
} finally {
    End-LocalOperation -Succeeded $OperationSucceeded
    if ($OperationSucceeded -and $Action -eq 'install' -and $script:InstalledUrl) {
        try { Start-Process explorer.exe -ArgumentList ('/select,"' + (Join-Path $RuntimeDir 'secrets/platform-bootstrap.txt') + '"') }
        catch { Write-Warning "临时密码在 $RuntimeDir/secrets/platform-bootstrap.txt" }
        try { Start-Process -FilePath $script:InstalledUrl }
        catch { Write-Warning "请在浏览器打开 $script:InstalledUrl" }
    }
}
