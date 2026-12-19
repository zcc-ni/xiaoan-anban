param(
    [string]$BindHost = "0.0.0.0",
    [int]$Port = 8000,
    [string]$DataDir = "",
    [switch]$Quiet
)

$ErrorActionPreference = "Stop"
# 本机演示：运行后端的这台电脑上的浏览器打开 /family/ 时自动以家庭身份连接（不再要求输入 Token）。
# 只对“从本机访问本机地址”生效；其他设备访问仍需 Token，或显式设为 0 关闭本机免 Token。
if (-not $env:XIAOAN_LOCAL_FAMILY_DEMO) { $env:XIAOAN_LOCAL_FAMILY_DEMO = "1" }
$kitDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$backendDir = Split-Path -Parent $kitDir
$serverPath = Join-Path $backendDir "server.py"

function Find-AnbanPython {
    if ($env:ANBAN_PYTHON -and (Test-Path -LiteralPath $env:ANBAN_PYTHON)) {
        return $env:ANBAN_PYTHON
    }
    $cmd = Get-Command python -ErrorAction SilentlyContinue
    if ($cmd) {
        & $cmd.Source -c "import sys; raise SystemExit(0 if sys.version_info >= (3, 11) else 1)" 2>$null
        if ($LASTEXITCODE -eq 0) { return $cmd.Source }
    }
    $homeDir = [Environment]::GetFolderPath("UserProfile")
    $candidates = @(
        (Join-Path $homeDir ".cache\acode-runtimes\acode-primary-runtime\dependencies\python\python.exe"),
        (Join-Path $homeDir ".cache\acode-runtimes\acode-primary-runtime\dependencies\python\bin\python.exe")
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    throw "Python 3.11+ not found. Set ANBAN_PYTHON to a Python executable."
}

function Resolve-DataDirectory([string]$rawDir) {
    if ([string]::IsNullOrWhiteSpace($rawDir)) {
        $target = Join-Path ([System.IO.Path]::GetTempPath()) "anban-v2"
    } elseif ([System.IO.Path]::IsPathRooted($rawDir)) {
        $target = $rawDir
    } else {
        $target = Join-Path (Get-Location).ProviderPath $rawDir
    }
    New-Item -ItemType Directory -Force -Path $target | Out-Null
    return (Resolve-Path -LiteralPath $target).ProviderPath
}

function Test-Health([string]$url) {
    try {
        $response = Invoke-WebRequest -UseBasicParsing -Uri $url -TimeoutSec 1
        return ($response.StatusCode -eq 200 -and $response.Content.Trim() -eq '{"ok":true}')
    } catch {
        return $false
    }
}

if ($Port -lt 0 -or $Port -gt 65535) { throw "Port must be between 0 and 65535." }
$resolvedDataDir = Resolve-DataDirectory $DataDir
$statePath = Join-Path $resolvedDataDir "service.json"

$probeHost = $BindHost
if ([string]::IsNullOrWhiteSpace($probeHost) -or $probeHost -eq "0.0.0.0" -or $probeHost -eq "::" -or $probeHost -eq "localhost") {
    $probeHost = "127.0.0.1"
}
$healthUrl = "http://${probeHost}:${Port}/api/v1/health"
$familyUrl = "http://${probeHost}:${Port}/family"

if (Test-Path -LiteralPath $statePath) {
    $existing = $null
    try { $existing = Get-Content -LiteralPath $statePath -Raw -Encoding UTF8 | ConvertFrom-Json } catch { $existing = $null }
    if ($existing -and $existing.pid) {
        $existingProc = Get-Process -Id ([int]$existing.pid) -ErrorAction SilentlyContinue
        if ($existingProc) {
            if (Test-Health ([string]$existing.healthUrl)) {
                Write-Output "status=already_running"
                Write-Output "pid=$($existing.pid)"
                Write-Output "family_url=$($existing.familyUrl)"
                Write-Output "health_url=$($existing.healthUrl)"
                Write-Output "data_dir=$($existing.dataDir)"
                Write-Output "config_path=$(Join-Path ([string]$existing.dataDir) 'config.json')"
                Write-Output "state_file=$statePath"
                Write-Output "log_file=$($existing.logFile)"
                exit 0
            }
            throw "Managed PID $($existing.pid) is alive but health check failed. Run stop-local.ps1 before starting again."
        }
        Remove-Item -LiteralPath $statePath -Force -ErrorAction SilentlyContinue
    }
}

$pythonExe = Find-AnbanPython
$launcherPath = Join-Path $kitDir "launch_local.py"
$outLog = Join-Path $resolvedDataDir "server.out.log"
$errLog = Join-Path $resolvedDataDir "server.err.log"
$launchArgs = @(
    "-B", $launcherPath,
    "--server", $serverPath,
    "--host", $BindHost,
    "--port", $Port.ToString(),
    "--data-dir", $resolvedDataDir,
    "--out-log", $outLog,
    "--err-log", $errLog
)
if ($Quiet) { $launchArgs += "--quiet" }

$launchOutput = & $pythonExe @launchArgs
if ($LASTEXITCODE -ne 0 -or -not $launchOutput) {
    throw "Failed to launch detached server process (exit $LASTEXITCODE)."
}
$launchInfo = $launchOutput | ConvertFrom-Json
$serverPid = [int]$launchInfo.pid
$healthy = $false
for ($i = 0; $i -lt 60; $i++) {
    $alive = Get-Process -Id $serverPid -ErrorAction SilentlyContinue
    if (-not $alive) { break }
    if (Test-Health $healthUrl) { $healthy = $true; break }
    Start-Sleep -Milliseconds 150
}

if (-not $healthy) {
    $logTail = ""
    if (Test-Path -LiteralPath $errLog) {
        $logTail = ((Get-Content -LiteralPath $errLog -Tail 6 -Encoding UTF8) -join " | ")
    }
    $alive = Get-Process -Id $serverPid -ErrorAction SilentlyContinue
    if ($alive) {
        Stop-Process -Id $serverPid -Force -ErrorAction SilentlyContinue
    }
    throw "Server did not pass health check. See local log: $errLog. $logTail"
}

$state = [ordered]@{
    pid = $serverPid
    bindHost = $BindHost
    port = $Port
    dataDir = $resolvedDataDir
    healthUrl = $healthUrl
    familyUrl = $familyUrl
    startedAt = (Get-Date).ToString("o")
    logFile = $errLog
}
$state | ConvertTo-Json | Set-Content -LiteralPath $statePath -Encoding UTF8

Write-Output "status=running"
Write-Output "pid=$serverPid"
Write-Output "family_url=$familyUrl"
Write-Output "health_url=$healthUrl"
Write-Output "data_dir=$resolvedDataDir"
Write-Output "config_path=$(Join-Path $resolvedDataDir 'config.json')"
Write-Output "state_file=$statePath"
Write-Output "log_file=$errLog"
if ($BindHost -eq "0.0.0.0") {
    Write-Output "lan_url_hint=http://<this-pc-lan-ip>:${Port}/family"
}
exit 0
