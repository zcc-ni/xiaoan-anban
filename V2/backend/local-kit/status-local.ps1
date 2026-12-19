param(
    [string]$DataDir = ""
)

$ErrorActionPreference = "Stop"

function Resolve-DataDirectory([string]$rawDir) {
    if ([string]::IsNullOrWhiteSpace($rawDir)) {
        return (Join-Path ([System.IO.Path]::GetTempPath()) "anban-v2")
    }
    if ([System.IO.Path]::IsPathRooted($rawDir)) {
        return $rawDir
    }
    return (Join-Path (Get-Location).ProviderPath $rawDir)
}

$resolvedDataDir = Resolve-DataDirectory $DataDir
$statePath = Join-Path $resolvedDataDir "service.json"

if (-not (Test-Path -LiteralPath $statePath)) {
    Write-Output "status=not_running"
    Write-Output "state_file=$statePath"
    exit 1
}

$state = $null
try {
    $state = Get-Content -LiteralPath $statePath -Raw -Encoding UTF8 | ConvertFrom-Json
} catch {
    $state = $null
}
if (-not $state -or -not $state.pid) {
    Write-Output "status=not_running"
    Write-Output "detail=invalid_state_file"
    exit 1
}

$pidValue = [int]$state.pid
$proc = Get-Process -Id $pidValue -ErrorAction SilentlyContinue
$healthy = $false
$healthBody = ""
if ($proc) {
    try {
        $response = Invoke-WebRequest -UseBasicParsing -Uri ([string]$state.healthUrl) -TimeoutSec 2
        $healthBody = $response.Content.Trim()
        $healthy = ($response.StatusCode -eq 200 -and $healthBody -eq '{"ok":true}')
    } catch {
        $healthy = $false
    }
}

Write-Output "pid=$pidValue"
Write-Output "process_alive=$([bool]$proc)"
Write-Output "health_ok=$healthy"
Write-Output "family_url=$($state.familyUrl)"
Write-Output "health_url=$($state.healthUrl)"
Write-Output "data_dir=$($state.dataDir)"
Write-Output "config_path=$(Join-Path ([string]$state.dataDir) 'config.json')"
Write-Output "state_file=$statePath"
Write-Output "log_file=$($state.logFile)"
if ($healthy) {
    Write-Output "status=running"
    exit 0
}
Write-Output "status=unhealthy"
exit 1
