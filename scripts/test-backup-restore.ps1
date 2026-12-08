$ErrorActionPreference = "Stop"
$testRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("linnaspro-backup-test-" + [guid]::NewGuid().ToString("N"))
$dataDir = Join-Path $testRoot "source"
$backupRoot = Join-Path $testRoot "backups"
$restoreDir = Join-Path $testRoot "restore"
$backupScript = Join-Path $PSScriptRoot "backup-data.ps1"
$restoreScript = Join-Path $PSScriptRoot "restore-data.ps1"

$stateFiles = [ordered]@{
    "config.json"                 = '{"port":52700}'
    "users.json"                  = '{"users":[]}'
    "sessions.json"               = '{"sessions":[]}'
    "shares.json"                 = '{"shares":[]}'
    "alerts.json"                 = '{"alerts":[]}'
    "patrol.json"                 = '{"history":[]}'
    "playback.json"               = '{"users":{}}'
    "organize.json"               = '{"rules":[]}'
    "organize/jobs.json"          = '{"jobs":[]}'
    "organize/journal-test.jsonl" = '{"action":"move"}'
    "vault/secret.txt"            = "vault-content"
    "space.db"                    = "space-db-content"
    "space.db-wal"                = "space-wal-content"
    "space.db-shm"                = "space-shm-content"
    "space/files/nested/a.bin"    = "space-attachment-content"
}

try {
    New-Item -ItemType Directory -Force -Path $dataDir | Out-Null
    New-Item -ItemType Directory -Force -Path $backupRoot | Out-Null
    foreach ($rel in $stateFiles.Keys) {
        $full = Join-Path $dataDir $rel
        $parent = Split-Path -Parent $full
        if (-not (Test-Path -LiteralPath $parent -PathType Container)) {
            New-Item -ItemType Directory -Force -Path $parent | Out-Null
        }
        [System.IO.File]::WriteAllText($full, $stateFiles[$rel], ([System.Text.UTF8Encoding]::new($false)))
    }

    # -Force:本用例造的是假 space.db / 假 -wal,且开发机上可能正跑着 LinNasPro;
    # 这里只验证备份/恢复机制本身,一致性守卫的行为由 backup-data.ps1 自己保证。
    & $backupScript -DataDir $dataDir -Destination $backupRoot -Force | Out-Null
    $backupPath = Get-ChildItem -LiteralPath $backupRoot -Directory |
        Select-Object -ExpandProperty FullName
    if (@($backupPath).Count -ne 1) {
        throw "Backup script did not create exactly one backup directory."
    }
    $manifestPath = Join-Path $backupPath "manifest.json"
    if (-not (Test-Path -LiteralPath $manifestPath)) {
        throw "Backup manifest was not created."
    }
    $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    if ($manifest.formatVersion -ne 2) {
        throw "Backup manifest format version must be 2."
    }
    if (@($manifest.files).Count -ne $stateFiles.Count) {
        throw "Backup manifest does not cover every application state file."
    }

    New-Item -ItemType Directory -Force -Path $restoreDir | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $restoreDir "config.json"), '{"port":1}')
    $replaceRequired = $false
    try {
        & $restoreScript -BackupPath $backupPath -DataDir $restoreDir
    }
    catch {
        $replaceRequired = "$($_.Exception.Message)" -like "*ReplaceExisting*"
    }
    if (-not $replaceRequired) {
        throw "Restore did not require explicit confirmation before replacing an existing directory."
    }

    & $restoreScript -BackupPath $backupPath -DataDir $restoreDir -ReplaceExisting | Out-Null
    foreach ($rel in $stateFiles.Keys) {
        $restoredFile = Join-Path $restoreDir $rel
        if (-not (Test-Path -LiteralPath $restoredFile -PathType Leaf)) {
            throw "Restored file is missing: $rel"
        }
        $actual = Get-Content -LiteralPath $restoredFile -Raw
        if ($actual -ne $stateFiles[$rel]) {
            throw "Restored file content mismatch: $rel"
        }
    }
    if (@(Get-ChildItem -LiteralPath $testRoot -Directory -Filter "restore.pre-restore-*").Count -ne 1) {
        throw "Previous data directory was not preserved."
    }

    $usersFile = Join-Path $backupPath "data/users.json"
    $tamperedBytes = [System.IO.File]::ReadAllBytes($usersFile)
    $tamperedBytes[0] = [byte][char]'['
    [System.IO.File]::WriteAllBytes($usersFile, $tamperedBytes)
    $checksumRejected = $false
    $checksumError = ""
    try {
        & $restoreScript -BackupPath $backupPath -DataDir (Join-Path $testRoot "tampered-restore")
    }
    catch {
        $checksumError = "$($_.Exception.Message)"
        $checksumRejected = $checksumError -like "*SHA-256*"
    }
    if (-not $checksumRejected) {
        throw "Restore did not reject the checksum-mismatched backup. Error: $checksumError"
    }

    Write-Host "Backup/restore script tests passed."
}
finally {
    if (Test-Path -LiteralPath $testRoot) {
        Remove-Item -LiteralPath $testRoot -Recurse -Force
    }
}
