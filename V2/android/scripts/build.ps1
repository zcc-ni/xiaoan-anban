param(
    [string]$Version = "A-r1",
    [switch]$SkipTests,
    [switch]$TestOnly
)
$ErrorActionPreference = "Stop"

$tools = if ($env:XIAOAN_TOOLS) {
    $env:XIAOAN_TOOLS
} else {
    Join-Path $env:USERPROFILE "Documents\deepseek-harness\default-workspace\.tools"
}
if (-not (Test-Path $tools)) { throw "Android tools directory not found: $tools (set XIAOAN_TOOLS)" }

$jdk = Join-Path $tools "jdk17"
$sdk = Join-Path $tools "android-sdk"
$tmp = Join-Path $tools "tmp"
$gradle = Join-Path $tools "gradle-8.9\bin\gradle.bat"
foreach ($p in @($jdk, $sdk, $gradle)) {
    if (-not (Test-Path $p)) { throw "Required build tool missing: $p" }
}
if (-not (Test-Path $tmp)) { New-Item -ItemType Directory -Path $tmp -Force | Out-Null }

$env:JAVA_HOME = $jdk
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_USER_HOME = Join-Path $tools "android-user"
$env:GRADLE_USER_HOME = Join-Path $tools "gradle-home"
$env:TEMP = $tmp
$env:TMP = $tmp
$env:JAVA_TOOL_OPTIONS = "-Djava.io.tmpdir=$tmp"
$env:Path = (Join-Path $jdk "bin") + ";" + $env:Path

$project = Split-Path -Parent $PSScriptRoot
# This DSH session only lets the JVM write under default-workspace\.tools.
# Shared V2/android keeps sources and deliverables; build runs in a local staging copy.
$localBuildDir = Join-Path $tools "v2-android-build"
$cache = Join-Path $tools "v2-project-cache"
if (Test-Path $localBuildDir) {
    $resolvedLocalBuild = (Resolve-Path $localBuildDir).Path
    if (-not $resolvedLocalBuild.StartsWith($tools, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Refusing to clean unexpected staging path: $resolvedLocalBuild"
    }
    Remove-Item -LiteralPath $resolvedLocalBuild -Recurse -Force
}
New-Item -ItemType Directory -Path $localBuildDir -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $localBuildDir "app") -Force | Out-Null

Copy-Item -LiteralPath (Join-Path $project "speech") -Destination $localBuildDir -Recurse -Force
foreach ($file in @("settings.gradle.kts", "build.gradle.kts", "gradle.properties")) {
    Copy-Item -LiteralPath (Join-Path $project $file) -Destination (Join-Path $localBuildDir $file) -Force
}
Copy-Item -LiteralPath (Join-Path $project "app\build.gradle.kts") -Destination (Join-Path $localBuildDir "app\build.gradle.kts") -Force
Copy-Item -LiteralPath (Join-Path $project "app\src") -Destination (Join-Path $localBuildDir "app\src") -Recurse -Force
Set-Content -Path (Join-Path $localBuildDir "local.properties") -Value ("sdk.dir=" + ($sdk -replace "\\", "/")) -Encoding ASCII

Push-Location $localBuildDir
try {
    if (-not $SkipTests) {
        & $gradle --no-watch-fs --no-daemon --console=plain --project-cache-dir $cache testDebugUnitTest
        if ($LASTEXITCODE -ne 0) { throw "Gradle testDebugUnitTest failed (exit $LASTEXITCODE)" }
        $results = Join-Path $localBuildDir "app\build\test-results\testDebugUnitTest"
        if (Test-Path $results) {
            $evidence = Join-Path $project "evidence"
            if (-not (Test-Path $evidence)) { New-Item -ItemType Directory -Path $evidence -Force | Out-Null }
            Get-ChildItem -LiteralPath $results -Filter "TEST-*.xml" | ForEach-Object {
                Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $evidence ("junit-" + $Version + "-" + $_.Name)) -Force
            }
        }
    }

    if ($TestOnly) {
        Write-Output "TEST_ONLY_OK"
        return
    }

    & $gradle --no-watch-fs --no-daemon --console=plain --project-cache-dir $cache assembleDebug
    if ($LASTEXITCODE -ne 0) { throw "Gradle assembleDebug failed (exit $LASTEXITCODE)" }

    $built = Join-Path $localBuildDir "app\build\outputs\apk\debug\app-debug.apk"
    if (-not (Test-Path $built)) { throw "APK not found: $built" }
    $artifactDir = Join-Path $project "artifacts"
    if (-not (Test-Path $artifactDir)) { New-Item -ItemType Directory -Path $artifactDir -Force | Out-Null }
    $artifact = Join-Path $artifactDir ("xiaoan-v2-" + $Version + ".apk")
    Copy-Item -LiteralPath $built -Destination $artifact -Force
    $hash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
    Set-Content -Path ($artifact + ".sha256") -Value ($hash + "  xiaoan-v2-" + $Version + ".apk") -Encoding ASCII

    Write-Output ("APK_PATH=" + $artifact)
    Write-Output ("APK_BYTES=" + (Get-Item -LiteralPath $artifact).Length)
    Write-Output ("SHA256=" + $hash)
} finally {
    Pop-Location
}
