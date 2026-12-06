$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

function Invoke-Step {
    param([string]$Name, [scriptblock]$Command)
    Write-Host "==> $Name"
    & $Command
    if ($LASTEXITCODE -ne 0) {
        throw "$Name failed with exit code $LASTEXITCODE"
    }
}

function Write-BuiltFile {
    param([string]$Label, [System.IO.FileInfo]$File)
    $sizeMb = [math]::Round($File.Length / 1MB, 2)
    Write-Host ("{0,-10} {1,8:N2} MB  {2}" -f $Label, $sizeMb, $File.FullName)
}

$running = Get-Process -Name 'nida' -ErrorAction SilentlyContinue
if ($running) {
    Write-Host "==> Stopping running nida ($($running.Count) process)"
    $running | Stop-Process -Force
    $running | Wait-Process -Timeout 10 -ErrorAction SilentlyContinue
}

Invoke-Step 'pnpm build' { pnpm build }
Invoke-Step 'pnpm tauri build' { pnpm tauri build }

$release = Join-Path $PSScriptRoot 'src-tauri\target\release'
$exe = Get-Item (Join-Path $release 'nida.exe')
$installers = @(
    Get-ChildItem (Join-Path $release 'bundle\nsis') -Filter '*.exe' -ErrorAction SilentlyContinue
    Get-ChildItem (Join-Path $release 'bundle\msi') -Filter '*.msi' -ErrorAction SilentlyContinue
)

if ($installers.Count -eq 0) {
    throw "No installer found under $release\bundle"
}

Write-Host ''
Write-Host 'Built files:'
Write-BuiltFile 'App' $exe
foreach ($installer in $installers) {
    Write-BuiltFile 'Installer' $installer
}
