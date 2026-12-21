param(
    [string]$Pattern = 'TestStressPlaybackTranscodeAndVaultExport'
)
# 真实 ffmpeg 并发压测(多路 /api/stream 转码 + 保险箱异步导出同时进行)。
# 需要本机 ffmpeg/ffprobe 在 PATH 或默认安装目录;结果以 `[stream]` `[export]` `[summary]` 打印。
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location (Join-Path $root 'server')
try {
    $env:LINNAS_STRESS = '1'
    go test -run $Pattern -count=1 -v .
} finally {
    Remove-Item Env:LINNAS_STRESS -ErrorAction SilentlyContinue
    Pop-Location
}