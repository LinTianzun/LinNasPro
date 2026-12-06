<#
  门禁:确认 Windows 服务端 exe 是 GUI 子系统(不弹 CMD 黑窗)。

  AGENTS.md 明确要求 release 产物用 `-ldflags "-H windowsgui"` 构建。
  手工 `go build` 很容易漏掉这个 flag,产物就会变成 console 子系统,
  双击启动时先弹一个黑窗 —— 这里做一次硬校验,漏了就报错。

  用法:
    pwsh scripts/check-exe-subsystem.ps1 release\linNasPro-server-x.y.z-windows-amd64.exe
    (不给参数时校验 release 目录下版本号最大的那个 exe)
#>
param(
    [Parameter(Position = 0)]
    [string]$Path
)

$ErrorActionPreference = 'Stop'

function Resolve-Target {
    param([string]$P)
    if ($P) {
        if (-not (Test-Path -LiteralPath $P)) { throw "找不到文件:$P" }
        return (Resolve-Path -LiteralPath $P).Path
    }
    $rel = Join-Path $PSScriptRoot '..\release'
    $cand = Get-ChildItem -LiteralPath $rel -Filter 'linNasPro-server-*-windows-amd64.exe' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $cand) { throw "release 目录下没有服务端 exe" }
    return $cand.FullName
}

function Get-PeSubsystem {
    param([string]$File)
    $fs = [System.IO.File]::OpenRead($File)
    try {
        $br = New-Object System.IO.BinaryReader($fs)
        $fs.Position = 0x3C
        $peOff = $br.ReadInt32()
        $fs.Position = $peOff
        $sig = $br.ReadBytes(4)
        if ($sig[0] -ne 0x50 -or $sig[1] -ne 0x45) { throw "不是 PE 文件:$File" }
        # 跳过 COFF 头(20 字节)后是可选头,Subsystem 在可选头 +0x44(PE32 / PE32+ 相同)
        $fs.Position = $peOff + 4 + 20 + 0x44
        return $br.ReadUInt16()
    }
    finally { $fs.Dispose() }
}

$target = Resolve-Target -P $Path
$sub = Get-PeSubsystem -File $target
$name = Split-Path -Leaf $target

if ($sub -eq 2) {
    Write-Host "[ok] $name 是 GUI 子系统(subsystem=2),双击 / 托盘启动不会弹 CMD 黑窗"
    exit 0
}

Write-Host "[fail] $name 的 subsystem=$sub,不是 GUI 子系统(2)" -ForegroundColor Red
Write-Host "       这个 exe 双击启动会先弹一个 CMD 黑窗。" -ForegroundColor Red
Write-Host "       请改用:go build -trimpath -ldflags '-s -w -H windowsgui' -o 输出路径 ." -ForegroundColor Yellow
exit 1
