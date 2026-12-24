[CmdletBinding()]
param(
    [string]$GradleCommand,
    [switch]$Overwrite,
    [switch]$ServerOnly,
    [switch]$AndroidOnly,
    # 向后兼容的冗余开关：release 签名包（R8 混淆 + release keystore）已经是默认产物，
    # 保留它只为让旧命令 / 旧文档不失效。
    [switch]$Release,
    # 显式出 debug 包（可调试、可接 logcat；仅供本地验证，正式分发一律用默认 release 包）。
    [switch]$DebugBuild,
    # 未配置签名密钥时，允许 release 构建回退成 debug 签名（仅本地验证用）。
    [switch]$AllowDebugSigning
)

$ErrorActionPreference = "Stop"
if ($ServerOnly -and $AndroidOnly) {
    throw "Choose at most one of -ServerOnly and -AndroidOnly."
}
if ($Release -and $ServerOnly) {
    throw "-Release only applies to the Android build; it cannot be combined with -ServerOnly."
}
if ($DebugBuild -and $ServerOnly) {
    throw "-DebugBuild only applies to the Android build; it cannot be combined with -ServerOnly."
}
if ($DebugBuild -and $AllowDebugSigning) {
    throw "-DebugBuild already builds a debug-signed APK; drop -AllowDebugSigning."
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$serverDir = Join-Path $repoRoot "server"
$androidDir = Join-Path $repoRoot "android"
$releaseDir = Join-Path $repoRoot "release"

$serverConfig = Get-Content (Join-Path $serverDir "config.go") -Raw
$serverVersionMatch = [regex]::Match($serverConfig, 'const\s+Version\s*=\s*"(?<version>[^"]+)"')
if (-not $serverVersionMatch.Success) {
    throw "Could not read the server version from server/config.go."
}
$serverVersion = $serverVersionMatch.Groups["version"].Value

$androidBuild = Get-Content (Join-Path $androidDir "app/build.gradle.kts") -Raw
$androidVersionMatch = [regex]::Match($androidBuild, 'versionName\s*=\s*"(?<version>[^"]+)"')
$androidCodeMatch = [regex]::Match($androidBuild, 'versionCode\s*=\s*(?<code>\d+)')
if (-not $androidVersionMatch.Success -or -not $androidCodeMatch.Success) {
    throw "Could not read the Android versionName/versionCode from app/build.gradle.kts."
}
$androidVersion = $androidVersionMatch.Groups["version"].Value
$androidVersionCode = [int]$androidCodeMatch.Groups["code"].Value

# release 签名：环境变量优先，其次 android/keystore.properties（已在 .gitignore）。
function Test-ReleaseSigningConfigured {
    $envKeys = @(
        "LINNAS_KEYSTORE_FILE", "LINNAS_KEYSTORE_PASSWORD",
        "LINNAS_KEY_ALIAS", "LINNAS_KEY_PASSWORD"
    )
    if (-not ($envKeys | Where-Object { [string]::IsNullOrWhiteSpace((Get-Item "env:$_" -ErrorAction SilentlyContinue).Value) })) {
        return $true
    }
    $propsPath = Join-Path $androidDir "keystore.properties"
    if (-not (Test-Path $propsPath)) { return $false }
    $props = @{}
    foreach ($line in Get-Content $propsPath) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith("#") -or -not $trimmed.Contains("=")) { continue }
        $idx = $trimmed.IndexOf("=")
        $props[$trimmed.Substring(0, $idx).Trim()] = $trimmed.Substring($idx + 1).Trim()
    }
    foreach ($key in @("storeFile", "storePassword", "keyAlias", "keyPassword")) {
        if ([string]::IsNullOrWhiteSpace($props[$key])) { return $false }
    }
    return $true
}

$androidBuildType = if ($DebugBuild) { "debug" } else { "release" }
if (-not $DebugBuild -and -not $AllowDebugSigning -and -not (Test-ReleaseSigningConfigured)) {
    throw @"
release 签名未配置。请任选一种方式后重试：
  1) 设置环境变量 LINNAS_KEYSTORE_FILE / LINNAS_KEYSTORE_PASSWORD / LINNAS_KEY_ALIAS / LINNAS_KEY_PASSWORD
  2) 复制 android/keystore.properties.example 为 android/keystore.properties 并填入真实值
如果只是想本地验证混淆构建，可加 -AllowDebugSigning（产物不可用于正式分发）。
"@
}

$serverArtifact = Join-Path $releaseDir "linNasPro-server-$serverVersion-windows-amd64.exe"
$androidArtifact = Join-Path $releaseDir "linNasPro-$androidVersion-$androidBuildType.apk"
$artifacts = @()
if (-not $AndroidOnly) {
    $artifacts += $serverArtifact
}
if (-not $ServerOnly) {
    $artifacts += $androidArtifact
}
$outputFiles = @()
foreach ($artifact in $artifacts) {
    $outputFiles += $artifact
    $outputFiles += "$artifact.sha256"
}

if (-not $Overwrite) {
    $existing = @($outputFiles | Where-Object { Test-Path $_ })
    if ($existing.Count -gt 0) {
        $names = ($existing | ForEach-Object { Split-Path -Leaf $_ }) -join ", "
        throw "Release artifact(s) already exist: $names. Bump the component version or pass -Overwrite intentionally."
    }
}

if (-not $AndroidOnly -and -not (Get-Command go -ErrorAction SilentlyContinue)) {
    throw "Go was not found on PATH. Install Go compatible with server/go.mod before building the server."
}
if (-not $ServerOnly) {
    if ([string]::IsNullOrWhiteSpace($GradleCommand)) {
        $GradleCommand = Join-Path $androidDir "gradlew.bat"
    }
    if (-not (Test-Path $GradleCommand) -and -not (Get-Command $GradleCommand -ErrorAction SilentlyContinue)) {
        throw "Gradle command not found: $GradleCommand"
    }
}

New-Item -ItemType Directory -Force -Path $releaseDir | Out-Null
$stageDir = Join-Path $releaseDir (".staging-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $stageDir | Out-Null
$stagedArtifacts = @($artifacts | ForEach-Object { Join-Path $stageDir (Split-Path -Leaf $_) })

try {
    if (-not $AndroidOnly) {
        Push-Location $serverDir
        try {
            & go test ./...
            if ($LASTEXITCODE -ne 0) {
                throw "go test failed."
            }

            & go vet ./...
            if ($LASTEXITCODE -ne 0) {
                throw "go vet failed."
            }

            # 反馈通道内置配置:从本机运行期 config.json 读取后经 ldflags 注入 exe
            # (不入库、不打印 Token)。本机未配置时回退到 LINNAS_FEEDBACK_REPO/TOKEN 环境变量;
            # 都没有则构建不带内置反馈配置的普通服务端。
            $fbRepo = ""
            $fbToken = ""
            $fbSource = ""
            $fbCandidates = @()
            if (-not [string]::IsNullOrWhiteSpace($env:LINNAS_FEEDBACK_BUILD_CONFIG)) {
                $fbCandidates += $env:LINNAS_FEEDBACK_BUILD_CONFIG
            }
            $fbCandidates += @(
                (Join-Path $serverDir "linnaspro-data\config.json"),
                (Join-Path $serverDir "linnas-data\config.json"),
                (Join-Path $releaseDir "linnaspro-data\config.json"),
                (Join-Path $releaseDir "linnas-data\config.json")
            )
            foreach ($cand in $fbCandidates) {
                if (-not (Test-Path -LiteralPath $cand)) { continue }
                try {
                    $cfgObj = [System.IO.File]::ReadAllText($cand, [System.Text.Encoding]::UTF8) | ConvertFrom-Json
                    $r = [string]$cfgObj.feedbackRepo
                    $t = [string]$cfgObj.feedbackToken
                    if (-not [string]::IsNullOrWhiteSpace($r) -and -not [string]::IsNullOrWhiteSpace($t)) {
                        $fbRepo = $r.Trim()
                        $fbToken = $t.Trim()
                        $fbSource = $cand
                        break
                    }
                } catch { }
            }
            if (-not $fbToken) {
                $er = [string]$env:LINNAS_FEEDBACK_REPO
                $et = [string]$env:LINNAS_FEEDBACK_TOKEN
                if (-not [string]::IsNullOrWhiteSpace($er) -and -not [string]::IsNullOrWhiteSpace($et)) {
                    $fbRepo = $er.Trim()
                    $fbToken = $et.Trim()
                    $fbSource = "environment"
                }
            }
            # 更新包验签公钥：存在签名私钥时从私钥推导公钥并内置进 exe（公钥可公开，私钥不打印/不入库）。
            $updateSignKey = $env:LINNAS_UPDATE_SIGNING_KEY
            if ([string]::IsNullOrWhiteSpace($updateSignKey)) { $updateSignKey = Join-Path $releaseDir "update-signing.key" }
            $updatePubkey = ""
            if (-not [string]::IsNullOrWhiteSpace($updateSignKey) -and (Test-Path -LiteralPath $updateSignKey)) {
                $prevPref = $ErrorActionPreference
                $ErrorActionPreference = "Continue"
                try {
                    $pubOut = (& go run ./tools/signupdate -key $updateSignKey -pubkey 2>$null)
                    $pubExit = $LASTEXITCODE
                    $updatePubkey = (($pubOut | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -First 1) -as [string])
                    if ($updatePubkey) { $updatePubkey = $updatePubkey.Trim() }
                } finally { $ErrorActionPreference = $prevPref }
                if ($pubExit -ne 0 -or -not $updatePubkey) { throw "failed to derive update public key from signing key." }
            }
            $serverLdflags = "-H windowsgui -s -w"
            if ($updatePubkey) {
                $serverLdflags = "$serverLdflags -X main.updateBuiltinPubkey=$updatePubkey"
                Write-Host "Update signature: builtin public key embedded (from signing key; private key hidden)"
            } else {
                Write-Host "Update signature: no signing key (updates unsigned)"
            }
            if ($fbRepo -and $fbToken) {
                $fbMask = [System.Text.Encoding]::UTF8.GetBytes("LinNasPro-Feedback-2026")
                $fbPlain = [System.Text.Encoding]::UTF8.GetBytes($fbToken)
                for ($i = 0; $i -lt $fbPlain.Length; $i++) {
                    $fbPlain[$i] = $fbPlain[$i] -bxor $fbMask[$i % $fbMask.Length]
                }
                $fbHex = ([System.BitConverter]::ToString($fbPlain) -replace '-', '').ToLowerInvariant()
                $serverLdflags = "$serverLdflags -X main.feedbackBuiltinRepo=$fbRepo -X main.feedbackBuiltinSecretHex=$fbHex"
                Write-Host "Feedback builtin config: repo=$fbRepo (embedded from $fbSource; token hidden)"
            } else {
                Write-Host "Feedback builtin config: none (configure in Settings / env)"
            }

            # -H windowsgui:双击启动时不弹 cmd 黑窗口(托盘/后台运行)。
            & go build -trimpath -ldflags $serverLdflags -o (Join-Path $stageDir (Split-Path -Leaf $serverArtifact)) .
            if ($LASTEXITCODE -ne 0) {
                throw "Server build failed."
            }

            # 硬门禁:产物必须是 GUI 子系统,否则双击会弹 CMD 黑窗。
            # 用子进程 + Bypass 调,避免调用方执行策略把校验本身拦掉。
            $serverExe = Join-Path $stageDir (Split-Path -Leaf $serverArtifact)
            & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'check-exe-subsystem.ps1') $serverExe
            if ($LASTEXITCODE -ne 0) {
                throw "Server exe is not a GUI-subsystem binary (double-clicking it would show a CMD window)."
            }
        }
        finally {
            Pop-Location
        }
    }

    if (-not $ServerOnly) {
        Push-Location $androidDir
        try {
            $gradleTask = if ($DebugBuild) { ":app:assembleDebug" } else { ":app:assembleRelease" }
            # javac/Hilt generated sources emit deprecation warnings on stderr; PS 5.1
            # with ErrorActionPreference=Stop treats native stderr as terminating and
            # aborts even on a successful gradle build. Relax it around the native
            # call and rely on LASTEXITCODE alone to decide success.
            $prevPref = $ErrorActionPreference
            $ErrorActionPreference = "Continue"
            try {
                & $GradleCommand --no-daemon $gradleTask
            } finally {
                $ErrorActionPreference = $prevPref
            }
            if ($LASTEXITCODE -ne 0) {
                throw "Android $gradleTask failed."
            }
        }
        finally {
            Pop-Location
        }

        $androidBuildArtifact = if ($DebugBuild) {
            Join-Path $androidDir "app/build/outputs/apk/debug/app-debug.apk"
        } else {
            Join-Path $androidDir "app/build/outputs/apk/release/app-release.apk"
        }
        if (-not (Test-Path $androidBuildArtifact)) {
            throw "Android APK was not produced at $androidBuildArtifact."
        }
        $stagedAndroidArtifact = Join-Path $stageDir (Split-Path -Leaf $androidArtifact)
        Copy-Item -LiteralPath $androidBuildArtifact -Destination $stagedAndroidArtifact
    }

    foreach ($artifact in $stagedArtifacts) {
        $hash = (Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant()
        # sha256sum(1) treats a trailing CR as part of the filename, so always emit LF.
        $checksumLine = "{0}  {1}`n" -f $hash, (Split-Path -Leaf $artifact)
        [System.IO.File]::WriteAllText(
            "$artifact.sha256",
            $checksumLine,
            [System.Text.Encoding]::ASCII
        )
    }

    foreach ($artifact in $stagedArtifacts) {
        # Copy + Remove instead of Move-Item: Move-Item -Force fails with
        # "Cannot create a file when that file already exists" on PS 5.1 when
        # the destination exists; Copy-Item -Force overwrites reliably.
        $dest = Join-Path $releaseDir (Split-Path -Leaf $artifact)
        if (Test-Path -LiteralPath $dest) {
            # 目标存在且被占用(服务正在运行)时 Copy-Item -Force 抛 IOException;
            # 先把它改名成 ~ 备份(同盘 rename 不受在用读锁影响),再落新文件。
            $bak = "$dest~"
            if (Test-Path -LiteralPath $bak) {
                # 上一次的 ~ 备份可能正是**正在运行**的服务端镜像(进程句柄占着,删不掉),
                # 这时换个带时间戳的名字,别让整次发布卡在 Remove-Item 上。
                try {
                    Remove-Item -LiteralPath $bak -Force -ErrorAction Stop
                } catch {
                    $bak = "$dest~" + (Get-Date -Format "yyyyMMddHHmmss")
                }
            }
            Move-Item -LiteralPath $dest -Destination $bak -Force
        }
        Copy-Item -LiteralPath $artifact -Destination $dest -Force
        Remove-Item -LiteralPath $artifact -Force
        $checksumDest = Join-Path $releaseDir ((Split-Path -Leaf $artifact) + ".sha256")
        Copy-Item -LiteralPath "$artifact.sha256" -Destination $checksumDest -Force
        Remove-Item -LiteralPath "$artifact.sha256" -Force
    }

    # 更新包签名（可选）：存在 release/update-signing.key 或环境变量 LINNAS_UPDATE_SIGNING_KEY 时，
    # 用 Ed25519 给 Windows 服务端 exe 生成 .sig；服务端配置同一公钥 LINNAS_UPDATE_PUBKEY 后强制验签。
    if (-not $AndroidOnly) {
        if (-not [string]::IsNullOrWhiteSpace($updateSignKey) -and (Test-Path -LiteralPath $updateSignKey)) {
            $signedExe = Join-Path $releaseDir (Split-Path -Leaf $serverArtifact)
            Push-Location $serverDir
            try {
                & go run ./tools/signupdate -key $updateSignKey -file $signedExe
                if ($LASTEXITCODE -ne 0) { throw "signupdate failed." }
            } finally { Pop-Location }
        }
    }

    # 生成 Android 在线更新清单:服务端 /api/app/version 读取它判断 versionCode。
    if (-not $ServerOnly) {
        # 从仓库根 CHANGELOG.md 提取「## 未发布（Android x.y.z …」段落的要点行作为更新日志;
        # history 取最近 8 个版本的段落,便于 App 内滚动查看历史。
        $changelogPath = Join-Path $PSScriptRoot "..\CHANGELOG.md"
        $androidNotes = "LinNasPro Android $androidVersion"
        $androidHistory = @()
        if (Test-Path $changelogPath) {
            # 用 .NET 显式按 UTF-8 解码:PS 5.1 的 Get-Content -Encoding UTF8 在文件没有 BOM 时
            # 会退回 ANSI 代码页,中文要点全变成乱码写进更新清单。
            $lines = [System.IO.File]::ReadAllLines($changelogPath, [System.Text.Encoding]::UTF8)
            $sections = @()
            $current = $null
            foreach ($line in $lines) {
                # 同时匹配「## 未发布（Android 1.9.83 …」与已发布的「## Android 1.9.83 …」,
                # 否则发布后该版段落再也抓不到,App 里的更新日志会越来越短。
                # 正则只用 ASCII:PS 5.1 读无 BOM 的 .ps1 会按 ANSI 解码,
                # 这里写中文前缀会变成乱码、`未发布（Android …` 的标题永远匹配不上。
                if ($line -match '^##\s+.*?Android\s+v?([\d.]+)') {
                    if ($null -ne $current) { $sections += $current }
                    $current = @{ ver = $Matches[1]; body = @() }
                } elseif ($null -ne $current) {
                    if ($line -match '^##\s') { $sections += $current; $current = $null }
                    else { $current.body += $line }
                }
            }
            if ($null -ne $current) { $sections += $current }
            foreach ($sec in $sections) {
                $points = @($sec.body | Where-Object { $_ -match '^-\s' } | ForEach-Object { ($_ -replace '^-\s+','').Trim() } | Where-Object { $_ })
                if ($sec.ver -eq $androidVersion) {
                    $androidNotes = ($points | Select-Object -First 8) -join "`n"
                    if (-not $androidNotes) { $androidNotes = "LinNasPro Android $androidVersion" }
                }
                if ($points.Count -gt 0) {
                    # PS 5.1 的 ConvertTo-Json 会把单元素数组压平成字符串,导致服务端
                    # []string 解析失败(整个清单被丢弃、versionCode 变 0、App 永远「已是最新版」)。
                    # 这里显式再包一层 @(...),双保险保证 notes 永远输出为数组。
                    $pts = @($points | Select-Object -First 10)
                    $androidHistory += [ordered]@{ version = $sec.ver; notes = @($pts) }
                }
            }
            # CHANGELOG 里同一版本可能有多段(如「## Android 1.9.81 转场与毛玻璃」+「## Android 1.9.81」),
            # 按版本号去重,只保留最先出现的一段,避免 App 里同一版重复列出。
            $seen = @{}
            $androidHistory = @($androidHistory | Where-Object {
                if ($seen.ContainsKey($_.version)) { $false } else { $seen[$_.version] = $true; $true }
            } | Select-Object -First 12)
        }
        # 清单里带上 APK 的 SHA-256:客户端下载后逐字节比对,防止拿到错误页 / 被替换的包。
        $androidHash = ""
        if (Test-Path -LiteralPath $androidArtifact) {
            $androidHash = (Get-FileHash -LiteralPath $androidArtifact -Algorithm SHA256).Hash.ToLowerInvariant()
        }
        $manifest = [ordered]@{
            versionName = $androidVersion
            versionCode = $androidVersionCode
            file        = (Split-Path -Leaf $androidArtifact)
            sha256      = $androidHash
            notes       = $androidNotes
            history     = $androidHistory
        } | ConvertTo-Json -Depth 5
        $manifestPath = Join-Path $releaseDir "android-version.json"
        [System.IO.File]::WriteAllText(
            $manifestPath,
            $manifest,
            (New-Object System.Text.UTF8Encoding($false))
        )
        Write-Host "Android version manifest: $manifestPath"
    }
}
finally {
    if (Test-Path $stageDir) {
        Remove-Item -LiteralPath $stageDir -Recurse -Force
    }
}

Write-Host "Release artifacts created:"
foreach ($artifact in $artifacts) {
    Write-Host "  $artifact"
    Write-Host "  $artifact.sha256"
}
Write-Host "Server version: $serverVersion"
Write-Host "Android version: $androidVersion (versionCode $androidVersionCode)"
