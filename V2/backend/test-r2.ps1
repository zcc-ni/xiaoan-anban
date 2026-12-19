param(
    [string]$ReportDir = ""
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$v2Dir = Split-Path -Parent $scriptDir
$env:PYTHONDONTWRITEBYTECODE = "1"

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

function Find-AnbanNode {
    if ($env:ANBAN_NODE -and (Test-Path -LiteralPath $env:ANBAN_NODE)) {
        return $env:ANBAN_NODE
    }
    $cmd = Get-Command node -ErrorAction SilentlyContinue
    if ($cmd) {
        & $cmd.Source -e "process.exit(Number(process.versions.node.split('.')[0]) >= 18 ? 0 : 1)" 2>$null
        if ($LASTEXITCODE -eq 0) { return $cmd.Source }
    }
    $homeDir = [Environment]::GetFolderPath("UserProfile")
    $candidates = @(
        (Join-Path $homeDir ".cache\acode-runtimes\acode-primary-runtime\dependencies\node\bin\node.exe")
    )
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate) { return $candidate }
    }
    throw "Node.js 18+ not found. Set ANBAN_NODE to a node executable."
}

$pythonExe = Find-AnbanPython
$nodeExe = Find-AnbanNode

$contractTest = Join-Path $scriptDir "tests\test_contract.py"
$toolTest = Join-Path $scriptDir "tests\test_synthetic_events.py"
$webTest = Join-Path $v2Dir "web\tests\family-web.test.cjs"
$liveTest = Join-Path $v2Dir "web\tests\live-family-e2e.cjs"

$resolvedReportDir = ""
if ($ReportDir) {
    if ([System.IO.Path]::IsPathRooted($ReportDir)) {
        $reportTarget = $ReportDir
    } else {
        $reportTarget = Join-Path (Get-Location).ProviderPath $ReportDir
    }
    New-Item -ItemType Directory -Force -Path $reportTarget | Out-Null
    $resolvedReportDir = (Resolve-Path -LiteralPath $reportTarget).ProviderPath
}

$backendArgs = @("-B", $contractTest, "--version", "B-r2")
$webArgs = @($webTest, "--version", "B-r2")
$toolArgs = @("-B", $toolTest)
$liveArgs = @($liveTest)
if ($resolvedReportDir) {
    $backendArgs += @("--report", (Join-Path $resolvedReportDir "b-r2-g1-backend.json"))
    $webArgs += @("--report", (Join-Path $resolvedReportDir "b-r2-g1-web.json"))
    $toolArgs += @("--report", (Join-Path $resolvedReportDir "b-r2-b30-tool.json"))
    $liveArgs += @("--report", (Join-Path $resolvedReportDir "b-r2-live-e2e.json"))
}

Write-Output "stage=b-r2-backend-g1-regression"
& $pythonExe @backendArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output "stage=b-r2-family-web-behavior"
& $nodeExe @webArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output "stage=b-r2-b30-synthetic-tool"
& $pythonExe @toolArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output "stage=b-r2-b20-live-e2e"
& $nodeExe @liveArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Output "stage=complete"
exit 0
