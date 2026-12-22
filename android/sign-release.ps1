param([string]$BuildWorkspace)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $BuildWorkspace) { $BuildWorkspace = $root }
$toolRoot = Join-Path $BuildWorkspace 'work\toolchain'
New-Item -ItemType Directory -Path (Join-Path $root 'outputs') -Force | Out-Null
$jdk = (Get-ChildItem -LiteralPath (Join-Path $toolRoot 'jdk') -Directory | Select-Object -First 1).FullName
$sdk = Join-Path $toolRoot 'android-sdk'
$gradle = Join-Path $toolRoot 'gradle\gradle-9.6.0\bin\gradle.bat'
$signingDir = Join-Path $BuildWorkspace 'work\sofa-signing'
$keyStore = Join-Path $signingDir 'sofa-release.p12'
$passwordFile = Join-Path $signingDir 'password.txt'
New-Item -ItemType Directory -Path $signingDir -Force | Out-Null

if (-not (Test-Path -LiteralPath $passwordFile)) {
    if (Test-Path -LiteralPath $keyStore) { throw 'The release keystore exists but its password file is missing.' }
    $random = New-Object byte[] 48
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try { $generator.GetBytes($random) } finally { $generator.Dispose() }
    [Convert]::ToBase64String($random) | Set-Content -LiteralPath $passwordFile -Encoding ASCII -NoNewline
}
$env:SOFA_KEYSTORE_PASSWORD = (Get-Content -LiteralPath $passwordFile -Raw).Trim()
try {
    if (-not (Test-Path -LiteralPath $keyStore)) {
        & (Join-Path $jdk 'bin\keytool.exe') -genkeypair -alias sofa -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Sofa' -storetype PKCS12 -keystore $keyStore -storepass:env SOFA_KEYSTORE_PASSWORD -keypass:env SOFA_KEYSTORE_PASSWORD -noprompt
        if ($LASTEXITCODE -ne 0) { throw 'Could not create the release keystore.' }
    }
    $env:JAVA_HOME = $jdk
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_USER_HOME = Join-Path $toolRoot 'android-user'
    $env:GRADLE_USER_HOME = Join-Path $toolRoot 'gradle-home'
    $javaUser = Join-Path $toolRoot 'java-user'
    New-Item -ItemType Directory -Path $javaUser -Force | Out-Null
    $env:JAVA_TOOL_OPTIONS = "-Duser.home=$($javaUser.Replace('\', '/'))"
    & $gradle -p $PSScriptRoot assembleRelease --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'The release build failed.' }
    $buildTools = Join-Path $sdk 'build-tools\36.0.0'
    $unsigned = Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release-unsigned.apk'
    $aligned = Join-Path $signingDir 'sofa-aligned.apk'
    $output = Join-Path $root 'outputs\Sofa-Android.apk'
    & (Join-Path $buildTools 'zipalign.exe') -P 16 -f 4 $unsigned $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }
    & (Join-Path $buildTools 'apksigner.bat') sign --ks $keyStore --ks-key-alias sofa --ks-pass env:SOFA_KEYSTORE_PASSWORD --key-pass env:SOFA_KEYSTORE_PASSWORD --out $output $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
    & (Join-Path $buildTools 'apksigner.bat') verify --verbose $output
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    Write-Host "Signed APK: $output"
} finally {
    Remove-Item Env:SOFA_KEYSTORE_PASSWORD -ErrorAction SilentlyContinue
}
