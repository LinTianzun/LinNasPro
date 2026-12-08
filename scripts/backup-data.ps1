[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Destination,
    [string]$DataDir,
    # 支持 -snapshot-data 的服务端 exe。传入后用 SQLite VACUUM INTO 生成一致快照,
    # 服务正在运行也可以安全备份(不需要停服)。
    [string]$SnapshotExe,
    # 明确接受风险:服务运行中仍直接复制 index.db + -wal + -shm。
    [switch]$Force
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot "linnas-state.ps1")
$DataDir = Resolve-LinnasDataDir -RepoRoot $repoRoot -Override $DataDir

if (-not (Test-Path -LiteralPath $DataDir -PathType Container)) {
    throw "Data directory does not exist: $DataDir"
}
$sourceDir = [System.IO.Path]::GetFullPath((Resolve-Path -LiteralPath $DataDir).Path)
$sourceCanonical = $sourceDir.TrimEnd('\')
$sourceRoot = [System.IO.Path]::GetPathRoot($sourceDir).TrimEnd('\')
if ($sourceCanonical.Equals($sourceRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "The filesystem root cannot be used as the LinNasPro data directory."
}
$destinationRoot = [System.IO.Path]::GetFullPath($Destination)
$destinationCanonical = $destinationRoot.TrimEnd('\')
if ($destinationCanonical.Equals($sourceCanonical, [System.StringComparison]::OrdinalIgnoreCase) -or
    $destinationCanonical.StartsWith($sourceCanonical + '\', [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "The backup destination cannot be inside the data directory."
}

# ---- 一致性保护 ----------------------------------------------------------
# 直接复制 index.db + index.db-wal + index.db-shm 时,三个文件是在不同瞬间读的。
# 服务正在写入时可能拼出一个撕裂的数据库(WAL 里有一半页、主库里没有),
# 恢复后表现为索引损坏 / 校验失败 —— 这是备份最不该出的错。
#
# 安全路径只有两条:
#   1) -SnapshotExe <exe>  → 服务端用 VACUUM INTO 导出单文件快照,在线也能用(推荐)
#   2) 先停掉 LinNasPro      → 没有写入者,普通复制本身就是一致的
$running = @(Get-Process -Name "linNasPro*" -ErrorAction SilentlyContinue)
if ($running.Count -gt 0 -and [string]::IsNullOrWhiteSpace($SnapshotExe) -and -not $Force) {
    $names = ($running | Select-Object -ExpandProperty ProcessName -Unique) -join ', '
    throw ("LinNasPro 正在运行(进程: $names)。运行中直接复制 SQLite 可能得到撕裂的备份。" +
        "请改用 -SnapshotExe <服务端 exe> 做在线快照,或先停止服务再备份;" +
        "确认接受风险后可加 -Force 强制复制。")
}

$snapshotDir = $null
if (-not [string]::IsNullOrWhiteSpace($SnapshotExe)) {
    $exePath = [System.IO.Path]::GetFullPath($SnapshotExe)
    if (-not (Test-Path -LiteralPath $exePath -PathType Leaf)) {
        throw "SnapshotExe not found: $exePath"
    }
    # 旧版 exe 不认识 -snapshot-data,会当成普通启动而挂住(还会抢端口)。
    # 先确认这个二进制里带该开关,再调用。
    $exeText = [System.Text.Encoding]::ASCII.GetString([System.IO.File]::ReadAllBytes($exePath))
    if ($exeText.IndexOf("-snapshot-data", [System.StringComparison]::Ordinal) -lt 0) {
        throw "该 exe 不支持 -snapshot-data(请用包含 snapshot.go 的构建): $exePath"
    }
    $snapshotDir = Join-Path ([System.IO.Path]::GetTempPath()) ("linnas-snap-" + [guid]::NewGuid().ToString("N"))
    New-Item -ItemType Directory -Path $snapshotDir | Out-Null
    $snapshotArgs = @("-snapshot-data", ('"' + $sourceDir + '"'), ('"' + $snapshotDir + '"'))
    $proc = Start-Process -FilePath $exePath -ArgumentList $snapshotArgs -Wait -PassThru -WindowStyle Hidden
    if ($proc.ExitCode -ne 0) {
        Remove-Item -LiteralPath $snapshotDir -Recurse -Force -ErrorAction SilentlyContinue
        throw "数据库快照失败(exit $($proc.ExitCode)),已中止备份。"
    }
}

$backupName = "linNas-data-" + (Get-Date -Format "yyyyMMdd-HHmmss")
$backupPath = Join-Path $destinationRoot $backupName
if (Test-Path -LiteralPath $backupPath) {
    $backupPath += "-" + [guid]::NewGuid().ToString("N")
}
$payloadDir = Join-Path $backupPath "data"
$stateFiles = Get-LinnasStateFiles -DataDir $sourceDir

New-Item -ItemType Directory -Force -Path $destinationRoot | Out-Null
New-Item -ItemType Directory -Path $payloadDir | Out-Null
$completed = $false
try {
    $copiedFiles = @()
    $snapshotted = @()
    foreach ($name in $stateFiles) {
        # 快照优先:VACUUM INTO 的产物是独立单文件,直接用它,不再复制原始库。
        $snapFile = $null
        if ($snapshotDir) {
            $candidate = Join-Path $snapshotDir $name
            if (Test-Path -LiteralPath $candidate -PathType Leaf) {
                $snapFile = $candidate
            }
        }
        if ($snapFile) {
            $destinationFile = Join-Path $payloadDir $name
            $destinationParent = Split-Path -Parent $destinationFile
            if (-not (Test-Path -LiteralPath $destinationParent -PathType Container)) {
                New-Item -ItemType Directory -Force -Path $destinationParent | Out-Null
            }
            Copy-Item -LiteralPath $snapFile -Destination $destinationFile
            $copiedFiles += $name
            $snapshotted += $name
            continue
        }
        # 已经由快照覆盖的库,它的 -wal / -shm 不再复制(快照已把 WAL 内容合并进去)。
        if ($snapshotDir -and $name -match '^(index|space)\.db-(wal|shm)$') {
            $base = $name -replace '-(wal|shm)$', ''
            if (Test-Path -LiteralPath (Join-Path $snapshotDir $base) -PathType Leaf) {
                continue
            }
        }
        $sourceFile = Join-Path $sourceDir $name
        $destinationFile = Join-Path $payloadDir $name
        $destinationParent = Split-Path -Parent $destinationFile
        if (-not (Test-Path -LiteralPath $destinationParent -PathType Container)) {
            New-Item -ItemType Directory -Force -Path $destinationParent | Out-Null
        }
        Copy-Item -LiteralPath $sourceFile -Destination $destinationFile
        $copiedFiles += $name
    }

    $fileEntries = @(
        foreach ($name in $copiedFiles) {
            $file = Join-Path $payloadDir $name
            [ordered]@{
                path   = $name
                size   = (Get-Item -LiteralPath $file).Length
                sha256 = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant()
            }
        }
    )
    $manifest = [ordered]@{
        formatVersion   = 2
        createdAtUtc    = [DateTime]::UtcNow.ToString("o")
        sourceDataDir   = $sourceDir
        snapshotMethod  = if ($snapshotDir) { "vacuum-into" } else { "direct-copy" }
        snapshotDBNames = @($snapshotted)
        files           = $fileEntries
    }
    $manifestJson = ConvertTo-Json -InputObject $manifest -Depth 5
    [System.IO.File]::WriteAllText(
        (Join-Path $backupPath "manifest.json"),
        $manifestJson,
        ([System.Text.UTF8Encoding]::new($false))
    )
    $completed = $true
    Write-Host "Backup completed: $backupPath"
    Write-Host "Backed up $($copiedFiles.Count) file(s); database snapshot: $($manifest.snapshotMethod)."
}
finally {
    if ($snapshotDir -and (Test-Path -LiteralPath $snapshotDir)) {
        Remove-Item -LiteralPath $snapshotDir -Recurse -Force -ErrorAction SilentlyContinue
    }
    if (-not $completed -and (Test-Path -LiteralPath $backupPath)) {
        Remove-Item -LiteralPath $backupPath -Recurse -Force
    }
}
