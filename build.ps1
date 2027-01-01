# 构建 Ashell 调试包或发布包。
param(
    [ValidateSet('debug', 'release')]
    [string]$Variant = 'debug'
)
$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME -and (Test-Path 'C:\Program Files\Microsoft\jdk-21.0.8.9-hotspot')) {
    $env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-21.0.8.9-hotspot'
}
if (-not $env:ANDROID_HOME) {
    if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT }
    elseif (Test-Path 'E:\workspace\dev_soft\android-sdk') { $env:ANDROID_HOME = 'E:\workspace\dev_soft\android-sdk' }
    else { throw 'Set ANDROID_HOME / ANDROID_SDK_ROOT before building.' }
}
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
if (-not $env:GRADLE_USER_HOME -and (Test-Path 'E:\workspace\dev_soft\build-cache\gradle')) {
    $env:GRADLE_USER_HOME = 'E:\workspace\dev_soft\build-cache\gradle'
}

if ($Variant -eq 'release' -and -not (Test-Path -LiteralPath (Join-Path $PSScriptRoot 'keystore.properties'))) {
    & (Join-Path $PSScriptRoot 'keygen.ps1')
}

$task = if ($Variant -eq 'release') { ':app:assembleRelease' } else { ':app:assembleDebug' }
Push-Location $PSScriptRoot
try {
    & .\gradlew.bat --console=plain --no-daemon :app:testDebugUnitTest $task
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
} finally {
    Pop-Location
}
Write-Host "Output: app\build\outputs\apk\$Variant\app-$Variant.apk"
