param(
    [string]$ReportDir = ""
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$v2Dir = Split-Path -Parent $scriptDir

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
$backendTest = Join-Path $scriptDir "tests\test_contract.py"
$webTest = Join-Path $v2Dir "web\tests\family-web.test.cjs"

$backendArgs = @($backendTest)
$webArgs = @($webTest)
if ($ReportDir) {
    if ([System.IO.Path]::IsPathRooted($ReportDir)) {
        $reportTarget = $ReportDir
    } else {
        $reportTarget = Join-Path (Get-Location).ProviderPath $ReportDir
    }
    New-Item -ItemType Directory -Force -Path $reportTarget | Out-Null
    $resolvedReportDir = (Resolve-Path -LiteralPath $reportTarget).ProviderPath
    $backendArgs += @("--report", (Join-Path $resolvedReportDir "g1-backend-report.json"))
    $webArgs += @("--report", (Join-Path $resolvedReportDir "g1-web-report.json"))
}

& $pythonExe @backendArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& $nodeExe @webArgs
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

exit 0
