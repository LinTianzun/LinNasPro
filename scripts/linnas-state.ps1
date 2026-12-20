# LinNasPro 应用状态清单（备份 / 恢复的唯一来源）
# 相对路径统一使用正斜杠；通配符仅用于文件名或目录内容。

$script:LinnasStateFiles = @(
    "config.json",
    "users.json",
    "sessions.json",
    "shares.json",
    "audit.log",
    "vault.json",
    "alerts.json",
    "patrol.json",
    "playback.json",
    "organize.json",
    "organize/jobs.json",
    "inbox.json",
    "tools.json",
    "profiles.json",
    "index.db",
    "index.db-wal",
    "index.db-shm",
    "space.db",
    "space.db-wal",
    "space.db-shm",
    "linnas.log"
)

$script:LinnasStatePatterns = @(
    "organize/journal-*.jsonl",
    "vault/**",
    "space/files/**"
)

function Get-LinnasStateFiles {
    param([Parameter(Mandatory = $true)][string]$DataDir)

    $root = [System.IO.Path]::GetFullPath($DataDir).TrimEnd('\', '/') + [System.IO.Path]::DirectorySeparatorChar
    $found = @()

    foreach ($rel in $script:LinnasStateFiles) {
        $full = [System.IO.Path]::GetFullPath((Join-Path $root $rel))
        if (-not $full.StartsWith($root, [System.StringComparison]::OrdinalIgnoreCase)) {
            throw "State path escapes the data directory: $rel"
        }
        if (Test-Path -LiteralPath $full -PathType Leaf) {
            $found += $rel
        }
    }

    foreach ($pattern in $script:LinnasStatePatterns) {
        if ($pattern.EndsWith('/**')) {
            $base = $pattern.Substring(0, $pattern.Length - 3)
            $baseFull = [System.IO.Path]::GetFullPath((Join-Path $root $base))
            if (Test-Path -LiteralPath $baseFull -PathType Container) {
                foreach ($item in (Get-ChildItem -LiteralPath $baseFull -File -Recurse -Force)) {
                    $relPath = $item.FullName.Substring($root.Length).Replace('\', '/')
                    $found += $relPath
                }
            }
            continue
        }

        $dir = [System.IO.Path]::GetDirectoryName($pattern)
        $leaf = [System.IO.Path]::GetFileName($pattern)
        if ([string]::IsNullOrWhiteSpace($dir)) {
            $dirFull = $root
        } else {
            $dirFull = [System.IO.Path]::GetFullPath((Join-Path $root $dir))
        }
        if (Test-Path -LiteralPath $dirFull -PathType Container) {
            foreach ($item in (Get-ChildItem -LiteralPath $dirFull -File -Filter $leaf -Force)) {
                $relPath = $item.FullName.Substring($root.Length).Replace('\', '/')
                $found += $relPath
            }
        }
    }

    return @($found | Sort-Object -Unique)
}

function Test-LinnasStatePath {
    param([Parameter(Mandatory = $true)][string]$RelativePath)

    $rel = $RelativePath.Replace('\', '/')
    if ($script:LinnasStateFiles -contains $rel) {
        return $true
    }
    foreach ($pattern in $script:LinnasStatePatterns) {
        if ($rel -like $pattern) {
            return $true
        }
    }
    return $false
}

# ---- 数据目录解析 ----
# 必须与 server/datadir.go 的 resolveDataDir 保持一致，否则会出现「备份了空目录」。
# 规则见 docs/COEXISTENCE.md §5.1：
#   1. -DataDir 显式参数
#   2. LINNASPRO_DATA
#   3. LINNAS_DATA（旧变量兜底）
#   4. server/linnaspro-data（新默认）
#   5. server/linnas-data（仅当 4 不存在且 5 存在时沿用旧目录）
$script:LinnasDataDirName = "linnaspro-data"
$script:LinnasLegacyDataDirName = "linnas-data"

function Resolve-LinnasDataDir {
    param(
        [Parameter(Mandatory = $true)][string]$RepoRoot,
        [string]$Override
    )

    if (-not [string]::IsNullOrWhiteSpace($Override)) {
        return $Override
    }
    if (-not [string]::IsNullOrWhiteSpace($env:LINNASPRO_DATA)) {
        return $env:LINNASPRO_DATA
    }
    if (-not [string]::IsNullOrWhiteSpace($env:LINNAS_DATA)) {
        return $env:LINNAS_DATA
    }

    $next = Join-Path $RepoRoot ("server/" + $script:LinnasDataDirName)
    if (Test-Path -LiteralPath $next -PathType Container) {
        return $next
    }
    $legacy = Join-Path $RepoRoot ("server/" + $script:LinnasLegacyDataDirName)
    if (Test-Path -LiteralPath $legacy -PathType Container) {
        return $legacy
    }
    return $next
}
