param([switch]$Quiet)
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'Sofa-Control.ps1')
$stateFile = Join-Path $env:USERPROFILE 'Desktop\Sofa\Runtime\session.json'
$stopped = $false
if (Test-Path -LiteralPath $stateFile) {
    try {
        $state = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        if ($state.controlKey -and (Test-SofaHost $state)) {
            $null = Invoke-RestMethod -Method Post -Uri 'http://127.0.0.1:8765/api/stop' -Headers @{Authorization="Sofa-Control $($state.controlKey)"} -ContentType 'application/json' -Body '{}' -TimeoutSec 3
            for ($attempt = 0; $attempt -lt 20 -and (Test-SofaHost $state); $attempt++) { Start-Sleep -Milliseconds 250 }
            if (Test-SofaHost $state) { throw 'Sofa did not stop in time.' }
            $stopped = $true
        } elseif (Test-SofaHost $state) {
            $processInfo = Get-Process -Id ([int]$state.pid) -ErrorAction SilentlyContinue
            $expectedStart = [DateTimeOffset]::FromUnixTimeMilliseconds([long]($state.startedAt * 1000)).LocalDateTime
            $sameExecutable = $processInfo -and $processInfo.Path -and $processInfo.Path.Equals([string]$state.executable, [StringComparison]::OrdinalIgnoreCase)
            $sameStart = $processInfo -and [Math]::Abs(($processInfo.StartTime - $expectedStart).TotalSeconds) -lt 15
            if (-not ($sameExecutable -and $sameStart)) { throw 'Windows could not identify the older Sofa process. Sign out and back in to start the updated host.' }
            Stop-Process -Id ([int]$state.pid) -Force
            $stopped = $true
        }
    } catch {
        if ($Quiet) { throw }
        Add-Type -AssemblyName System.Windows.Forms
        [System.Windows.Forms.MessageBox]::Show($_.Exception.Message, 'Sofa', 'OK', 'Warning') | Out-Null
        exit 1
    }
}
if (-not $Quiet) {
    Add-Type -AssemblyName System.Windows.Forms
    $message = if ($stopped) { 'Sofa has stopped.' } else { 'Sofa was not running.' }
    [System.Windows.Forms.MessageBox]::Show($message, 'Sofa', 'OK', 'Information') | Out-Null
}
