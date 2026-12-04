# 备份 Android 正式签名密钥(离线保管,勿入库)。
# Linux/macOS 等价命令:cp android/keystore/linnaspro-release.jks <U盘或私有目录>/
#
# 用法: powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-keystore.ps1 -Destination D:\backup\keys
param(
    [Parameter(Mandatory = $true)][string]$Destination
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$keystore = Join-Path $root "android/keystore/linnaspro-release.jks"
$props = Join-Path $root "android/keystore/keystore.properties"
if (-not (Test-Path $keystore)) { throw "找不到 keystore: $keystore" }
New-Item -ItemType Directory -Force -Path $Destination | Out-Null
Copy-Item $keystore (Join-Path $Destination "linnaspro-release.jks") -Force
if (Test-Path $props) { Copy-Item $props (Join-Path $Destination "keystore.properties") -Force }
$hash = (Get-FileHash $keystore -Algorithm SHA256).Hash
Write-Host "已备份到: $Destination"
Write-Host "keystore SHA256: $hash"
Write-Host "注意: 口令未写入脚本,请把 keystore.properties 中的口令另行离线保存(密码管理器/纸质铅封)。"
