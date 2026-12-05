<#
.SYNOPSIS
  LinNasPro coexistence self-check: automates the checkable parts of
  docs/COEXISTENCE.md section 8 (acceptance checklist).

.DESCRIPTION
  Three groups of checks:
    1) Static isolation - port / discovery port / data dir / icons constants
       must not collide with upstream LinNAS (52700 / 52701 / linnas-data).
       Grepped straight from source and resource files.
    2) Go coexistence unit tests - server/coexistence_test.go regression.
    3) Port probe (-ProbePorts) - optional: on a machine running LinNAS,
       verify 52700/52701 (LinNAS) and 52780/52781 (LinNasPro) each listen on
       their own port, reporting owning PIDs via netstat. Probes open a TCP
       connection and close it immediately; no business data is sent.

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\check-coexistence.ps1
  powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\check-coexistence.ps1 -ProbePorts
#>
param([switch]$ProbePorts)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$fail = 0

function Assert-True($cond, $msg) {
    if ($cond) { Write-Host "  [ok] $msg" -ForegroundColor Green }
    else { Write-Host "  [FAIL] $msg" -ForegroundColor Red; $script:fail++ }
}

Write-Host '== 1) Static isolation ==' -ForegroundColor Cyan

# HTTP port 52780 (upstream 52700) and discovery port 52781 (upstream 52701)
$cfg = Get-Content -LiteralPath (Join-Path $root 'server/config.go') -Raw
Assert-True ($cfg -match 'const DefaultPort = 52780') 'server/config.go: DefaultPort = 52780 (upstream 52700)'
$pair = Get-Content -LiteralPath (Join-Path $root 'server/pair.go') -Raw
Assert-True ($pair -match 'const discoveryPort = 52781') 'server/pair.go: discoveryPort = 52781 (upstream 52701)'

# Data directory must not reuse the upstream name
$main = Get-Content -LiteralPath (Join-Path $root 'server/main.go') -Raw -ErrorAction SilentlyContinue
Assert-True ($main -match 'linnaspro-data') 'server/main.go: data dir linnaspro-data (upstream linnas-data)'

# Icon assets exist (tray + Android adaptive/legacy mipmap dirs)
Assert-True (Test-Path (Join-Path $root 'server/assets/linNasPro.ico')) 'server/assets/linNasPro.ico exists'
$mipmaps = Get-ChildItem -LiteralPath (Join-Path $root 'android/app/src/main/res') -Directory | Where-Object { $_.Name -like 'mipmap*' }
Assert-True ($mipmaps.Count -ge 1) 'android has at least one mipmap* icon dir'

# Android client references the same HTTP port as the server
$androidSrc = Get-ChildItem -LiteralPath (Join-Path $root 'android/app/src/main/java') -Recurse -Filter *.kt | ForEach-Object { Get-Content -LiteralPath $_.FullName -Raw }
$androidPorts = @($androidSrc) -join "`n"
Assert-True ($androidPorts -match '52780') 'Android client references 52780'

Write-Host ''
Write-Host '== 2) Go coexistence tests ==' -ForegroundColor Cyan
Push-Location (Join-Path $root 'server')
try {
    $out = go test . -run 'TestCoexistence' -count=1 2>&1
    if ($LASTEXITCODE -eq 0) { Write-Host '  [ok] coexistence_test.go green' -ForegroundColor Green }
    else { Write-Host '  [FAIL] coexistence_test.go:' -ForegroundColor Red; $out | ForEach-Object { Write-Host "    $_" }; $script:fail++ }
}
finally { Pop-Location }

if ($ProbePorts) {
    Write-Host ''
    Write-Host '== 3) Port probe ==' -ForegroundColor Cyan
    foreach ($p in @(52700, 52701, 52780, 52781)) {
        $client = New-Object System.Net.Sockets.TcpClient
        $connected = $false
        try {
            $async = $client.BeginConnect('127.0.0.1', $p, $null, $null)
            if ($async.AsyncWaitHandle.WaitOne(1500, $false)) { $connected = $client.Connected }
        }
        catch { }
        if ($connected) {
            $owner = netstat -ano | Select-String ":$p\s" | Select-Object -First 1
            if ($owner) { Write-Host "  [up] port $p listening: $($owner.ToString().Trim())" -ForegroundColor Yellow }
            else { Write-Host "  [up] port $p listening (PID not located via netstat)" -ForegroundColor Yellow }
        }
        else { Write-Host "  [down] port $p not listening on this machine" -ForegroundColor DarkGray }
        $client.Close()
    }
    Write-Host '  Hint: 52700/52701 should belong to LinNAS, 52780/52781 to LinNasPro; map netstat PIDs via Get-Process.' -ForegroundColor DarkGray
}

Write-Host ''
if ($fail -gt 0) {
    Write-Host "Coexistence self-check FAILED: $fail item(s) (see [FAIL] above)" -ForegroundColor Red
    exit 1
}
Write-Host 'Coexistence self-check passed.' -ForegroundColor Green
exit 0
