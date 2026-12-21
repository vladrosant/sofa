$ErrorActionPreference = 'Stop'
$toolRoot = Join-Path (Split-Path -Parent $PSScriptRoot) 'work\toolchain'
$jdk = Get-ChildItem -LiteralPath (Join-Path $toolRoot 'jdk') -Directory | Select-Object -First 1
$sdk = Join-Path $toolRoot 'android-sdk'
$gradle = Join-Path $toolRoot 'gradle\gradle-9.6.0\bin\gradle.bat'
if (-not $jdk -or -not (Test-Path -LiteralPath $gradle) -or -not (Test-Path -LiteralPath (Join-Path $sdk 'platforms'))) {
    throw 'The workspace build tools are incomplete. Install Android SDK Platform 37 and accept its license, or build with Android Studio.'
}
$env:JAVA_HOME = $jdk.FullName
$env:ANDROID_HOME = $sdk
$env:ANDROID_USER_HOME = Join-Path $toolRoot 'android-user'
$env:GRADLE_USER_HOME = Join-Path $toolRoot 'gradle-home'
$javaUser = Join-Path $toolRoot 'java-user'
New-Item -ItemType Directory -Path $javaUser -Force | Out-Null
$env:JAVA_TOOL_OPTIONS = "-Duser.home=$($javaUser.Replace('\', '/'))"
& $gradle -p $PSScriptRoot assembleDebug --no-daemon --console=plain
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host (Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk')
