$ErrorActionPreference = 'Stop'
$stopScript = Join-Path $PSScriptRoot 'Stop-Sofa.ps1'
$startScript = Join-Path $PSScriptRoot 'Start-Sofa.ps1'
& $stopScript -Quiet
Start-Sleep -Milliseconds 500
& $startScript -OpenInfo
