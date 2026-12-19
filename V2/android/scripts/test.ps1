$ErrorActionPreference = "Stop"
# Reuse build.ps1 staging sync and test execution; does not assemble the APK.
& (Join-Path $PSScriptRoot "build.ps1") -TestOnly
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
