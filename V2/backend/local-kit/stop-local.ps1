param(
    [string]$DataDir = ""
)

$ErrorActionPreference = "Stop"

function Resolve-DataDirectory([string]$rawDir) {
    if ([string]::IsNullOrWhiteSpace($rawDir)) {
        $target = Join-Path ([System.IO.Path]::GetTempPath()) "anban-v2"
    } elseif ([System.IO.Path]::IsPathRooted($rawDir)) {
        $target = $rawDir
    } else {
        $target = Join-Path (Get-Location).ProviderPath $rawDir
    }
    return $target
}

$resolvedDataDir = Resolve-DataDirectory $DataDir
$statePath = Join-Path $resolvedDataDir "service.json"

if (-not (Test-Path -LiteralPath $statePath)) {
    Write-Output "status=not_running"
    Write-Output "state_file=$statePath"
    exit 0
}

$state = $null
try {
    $state = Get-Content -LiteralPath $statePath -Raw -Encoding UTF8 | ConvertFrom-Json
} catch {
    $state = $null
}
if (-not $state -or -not $state.pid) {
    Remove-Item -LiteralPath $statePath -Force -ErrorAction SilentlyContinue
    Write-Output "status=not_running"
    Write-Output "detail=removed_invalid_state_file"
    exit 0
}

$pidValue = [int]$state.pid
$proc = Get-Process -Id $pidValue -ErrorAction SilentlyContinue
if (-not $proc) {
    Remove-Item -LiteralPath $statePath -Force -ErrorAction SilentlyContinue
    Write-Output "status=not_running"
    Write-Output "detail=process_already_exited"
    exit 0
}

$commandLine = ""
try {
    $cim = Get-CimInstance Win32_Process -Filter "ProcessId = $pidValue" -ErrorAction Stop
    if ($cim) { $commandLine = [string]$cim.CommandLine }
} catch {
    $commandLine = ""
}
$expectedDataDir = [string]$state.dataDir
$matchesManagedServer = $false
if ($commandLine -and $commandLine -match "server\.py" -and $expectedDataDir) {
    $matchesManagedServer = $commandLine.IndexOf($expectedDataDir, [System.StringComparison]::OrdinalIgnoreCase) -ge 0
}
if (-not $matchesManagedServer) {
    throw "Refusing to stop PID $pidValue because its command line does not match the managed Anban server. State file kept at $statePath."
}

Stop-Process -Id $pidValue -Force -ErrorAction SilentlyContinue
try { Wait-Process -Id $pidValue -Timeout 5 -ErrorAction SilentlyContinue } catch { }
Remove-Item -LiteralPath $statePath -Force -ErrorAction SilentlyContinue

Write-Output "status=stopped"
Write-Output "pid=$pidValue"
Write-Output "data_dir=$expectedDataDir"
Write-Output "log_file=$($state.logFile)"
exit 0
