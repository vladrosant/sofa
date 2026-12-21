param([switch]$InstallStartup)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$launchers = Join-Path $root 'launchers'
$startScript = Join-Path $launchers 'Start-Sofa.ps1'
$showScript = Join-Path $launchers 'Show-Sofa.ps1'
$stopScript = Join-Path $launchers 'Stop-Sofa.ps1'
$restartScript = Join-Path $launchers 'Restart-Sofa.ps1'
$python = Get-Command 'python.exe' -ErrorAction SilentlyContinue
if (-not $python) { throw 'Python 3 is required. Install Python, then run this setup again.' }

$desktop = Join-Path ([Environment]::GetFolderPath('Desktop')) 'Sofa'
New-Item -ItemType Directory -Path $desktop -Force | Out-Null
$shell = New-Object -ComObject WScript.Shell
$powerShell = Join-Path $PSHOME 'powershell.exe'

function Add-SofaShortcut([string]$Path, [string]$Name, [string]$Script, [string]$ExtraArguments = '') {
    $shortcut = $shell.CreateShortcut((Join-Path $Path "$Name.lnk"))
    $shortcut.TargetPath = $powerShell
    $shortcut.Arguments = "-NoProfile -ExecutionPolicy Bypass -File `"$Script`" $ExtraArguments"
    $shortcut.WorkingDirectory = $root
    $shortcut.WindowStyle = 7
    $shortcut.Description = "Sofa: $Name"
    $shortcut.Save()
}

Add-SofaShortcut $desktop 'Start Sofa' $startScript '-OpenInfo'
Add-SofaShortcut $desktop 'Show Pairing Info' $showScript
Add-SofaShortcut $desktop 'Stop Sofa' $stopScript
Add-SofaShortcut $desktop 'Restart Sofa' $restartScript
Add-SofaShortcut $desktop 'Enable Start at Sign-in' $MyInvocation.MyCommand.Path '-InstallStartup'

if ($InstallStartup) {
    $startup = [Environment]::GetFolderPath('Startup')
    Add-SofaShortcut $startup 'Sofa' $startScript
}

Start-Process $powerShell -WindowStyle Hidden -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$startScript`"")
Write-Host "Sofa controls are on your Desktop in the Sofa folder. Sign-in launch installed: $InstallStartup"
