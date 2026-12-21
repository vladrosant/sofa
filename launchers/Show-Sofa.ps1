param([switch]$Wait)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Sofa-Control.ps1')
$stateFile = Join-Path $env:USERPROFILE 'Desktop\Sofa\Runtime\session.json'
if ($Wait) {
    for ($attempt = 0; $attempt -lt 40 -and -not (Test-Path -LiteralPath $stateFile); $attempt++) { Start-Sleep -Milliseconds 250 }
}
Add-Type -AssemblyName System.Windows.Forms
if (Test-Path -LiteralPath $stateFile) {
    try {
        $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        if (Test-SofaHost $state) {
            $info = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8765/api/pairing' -Headers @{Authorization="Sofa-Control $($state.controlKey)"} -ContentType 'application/json' -Body '{}' -TimeoutSec 3
            [System.Windows.Forms.MessageBox]::Show($info.message, 'Sofa | Pair your phone', 'OK', 'Information') | Out-Null
            exit
        }
    } catch { }
}
[System.Windows.Forms.MessageBox]::Show('Open Start Sofa in the Desktop Sofa folder, then try again.', 'Sofa', 'OK', 'Information') | Out-Null
