param([switch]$OpenInfo)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Sofa-Control.ps1')
$root = Split-Path -Parent $PSScriptRoot
$scriptPath = (Resolve-Path (Join-Path $root 'supervisor.py')).Path
$python = (Get-Command 'python.exe' -ErrorAction Stop).Source
$stateDir = Join-Path $env:USERPROFILE 'Desktop\Sofa\Runtime'
$stateFile = Join-Path $stateDir 'session.json'
New-Item -ItemType Directory -Path $stateDir -Force | Out-Null

$alreadyRunning = $false
if (Test-Path -LiteralPath $stateFile) {
    try {
        $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        $alreadyRunning = Test-SofaHost $state
    } catch { $alreadyRunning = $false }
}

if (-not $alreadyRunning) {
    $stdout = Join-Path $stateDir 'host.log'
    $stderr = Join-Path $stateDir 'host-error.log'
    Start-Process -FilePath $python -ArgumentList @("`"$scriptPath`"") -WorkingDirectory $root -WindowStyle Hidden -RedirectStandardOutput $stdout -RedirectStandardError $stderr | Out-Null
}

if ($OpenInfo) {
    $infoScript = Join-Path $PSScriptRoot 'Show-Sofa.ps1'
    Start-Process powershell.exe -WindowStyle Hidden -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$infoScript`"", '-Wait')
}
