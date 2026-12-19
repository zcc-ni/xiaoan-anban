param(
    [string]$BindHost = "",
    [int]$Port = 0,
    [string]$DataDir = "",
    [switch]$Quiet
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path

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

$pythonExe = Find-AnbanPython
$serverPath = Join-Path $scriptDir "server.py"
$serverArgs = @($serverPath)
if ($BindHost) { $serverArgs += @("--host", $BindHost) }
if ($Port -gt 0) { $serverArgs += @("--port", $Port.ToString()) }
if ($DataDir) { $serverArgs += @("--data-dir", $DataDir) }
if ($Quiet) { $serverArgs += "--quiet" }

& $pythonExe @serverArgs
exit $LASTEXITCODE
