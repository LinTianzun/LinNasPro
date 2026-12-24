# 构建与发布

## 组件版本

服务端、Android 客户端与 Web 管理端分别维护版本号：

| 组件 | 当前版本 | 版本号维护位置 |
|---|---:|---|
| Windows 服务端 | 2.0.81 | `server/config.go`（`Version`） |
| Android 客户端 | 2.4.161，`versionCode` 为 372 | `android/app/build.gradle.kts` |
| Web 管理端 | 2.5.136（Vue 3 版，已切换为内嵌 UI） | `web/package.json` |

发布前先更新对应组件的版本号。每次发布新的 Android APK 时，`versionCode` 必须递增。请同步更新对应组件的 README 和 `PLAN.md`；各组件版本号互不关联，不要根据其中一个推算另一个。

## Web 管理端构建(Vue 3)

Web UI 源码在 `web/`(Vue 3 + Vite + TS),构建产物直接输出到 `server/ui/dist` 供 `go:embed`。**改了 `web/` 之后必须先构建再编译服务端 exe**:

```powershell
cd web
npm install        # 首次
npm run build:embed   # 输出到 ../server/ui/dist(自动清空重建)
cd ../server
go build -o linNasPro-server.exe .   # 内嵌新 UI
```

日常 UI 开发用 `npm run dev`(代理对接运行中的服务端,免重建)。e2e 冒烟:`node scripts/e2e/smoke.mjs --base=http://localhost:5173/`(dev)或 `--base=http://127.0.0.1:52780/ui/`(部署后)。

## 重要：Git Commit ≠ 构建产物

`git commit` 和 `git push` **只提交源代码，不会自动生成 EXE 或 APK**。发布产物生成是独立的构建步骤，需要手动执行或由 GitHub Actions CI 在打 tag 时自动触发。

**每次改完代码想拿到可执行文件**，任选其一：

| 场景 | 命令 | 产物位置 |
|------|------|---------|
| **本地快速构建（推荐开发阶段）** | 见下方「快速构建」 | `release/` 或自定义路径 |
| **一键完整发布（含 SHA256、版本号校验、自动生成 android-version.json）** | `scripts\release.ps1` | `release/` |
| **GitHub Release（打 tag 触发）** | `git tag vX.Y.Z && git push origin vX.Y.Z` | GitHub Releases 页面 |

**改了 Web 前端（`web/`）再 build EXE 时，必须先跑 `npm run build:embed`**，否则 EXE 里还是旧的内嵌 UI（见下节）。

## 快速构建（本地手动）

只需要构建服务端 EXE 做本地测试时，跑这三步：

```powershell
# 1. 先把 Web UI 编译到 server/ui/dist（如果改了 web/ 才需要）
cd web
npm install              # 首次
npm run build:embed      # 输出到 ../server/ui/dist,自动清空重建

# 2. 编译 Go 服务端
cd ../server
go build -trimpath -ldflags "-s -w -H windowsgui" -o ..\release\linNasPro-server-1.15.7-windows-amd64.exe .
```

产物直接落到 `release/`，跟 `release.ps1` 产出的命名格式一致，方便替换旧文件。

> **`-H windowsgui` 的作用**：让 exe 使用 GUI 子系统，双击 / 托盘启动时不再弹出 CMD 黑窗。
> 代价是进程没有控制台，stdout/stderr 不可见，因此服务端始终把日志写进数据目录的
> `linnas.log`（10MB 轮转、保留 3 个备份）。本地排障时可用 `linNasPro-server.exe -console`
> （或设 `LINNAS_CONSOLE=1`）接管父终端；没有父控制台时安静回退，不影响启动。

## Windows 构建与打包

请先安装与 `server/go.mod` 兼容的 Go、JDK 17 或更高版本，以及 Android SDK 34。默认使用 Gradle Wrapper 构建 Android 客户端。

在项目根目录执行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1
```

脚本会依次：

1. 运行 `go test ./...` 和 `go vet ./...`。
2. 构建 Windows amd64 服务端程序。
3. 使用 Gradle 构建 Android release 签名 APK。
4. 将带版本号的产物复制到 `release/`，并为每个产物生成 SHA-256 校验和文件。

`-ExecutionPolicy Bypass` 只对本次 PowerShell 进程生效，不会更改系统执行策略。默认同时构建两个组件；如需单独发布，可使用 `-ServerOnly` 或 `-AndroidOnly`。脚本默认不会覆盖同版本产物：请递增对应组件的版本号；只有确实要替换该版本的构建时，才使用 `-Overwrite`。

产物命名格式：

- 服务端：`linNasPro-server-<服务端版本>-windows-amd64.exe`
- Android：`linNasPro-<Android版本>-release.apk`
- 两种产物都会附带同名的 `.sha256` 校验和文件。

### 发布包内置用户反馈配置（构建时注入）

`scripts/release.ps1 -ServerOnly` 在构建服务端 exe 时会自动寻找本机运行期 `config.json` 中同时存在的 `feedbackRepo` 与 `feedbackToken`，优先顺序：

1. 环境变量 `LINNAS_FEEDBACK_BUILD_CONFIG` 指向的配置文件；
2. `server/linnaspro-data/config.json`、`server/linnas-data/config.json`、`release/linnaspro-data/config.json`、`release/linnas-data/config.json`；
3. 环境变量 `LINNAS_FEEDBACK_REPO` + `LINNAS_FEEDBACK_TOKEN`（两者均非空时）。

找到后通过 `-ldflags -X main.feedbackBuiltinRepo=... -X main.feedbackBuiltinSecretHex=...` 注入 exe（Token 以 XOR+hex 形式存储，避免明文出现在 `strings` / 日志中；脚本只打印仓库名，不打印 Token）。源码与普通 `go build` / `go test` 不含任何内置值，运行期优先级为 **环境变量 > config.json > 发布包内置**。未找到配置时构建出普通服务端，用户仍需自行配置反馈通道。

> 安全边界：随安装包分发的凭据无法做到绝对不可提取，XOR+hex 只防明文泄露，不能抵御逆向。请只使用限制到单个仓库、仅 `Issues: Read and write` 的 fine-grained token，并准备随时吊销轮换。不要提交 `config.json` 或任何 Token 到仓库。

如果 Gradle Wrapper 无法下载所需版本，可指定本机已安装的 Gradle：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -GradleCommand "C:\path\to\gradle.bat"
```

`scripts/release.ps1` 默认产出 **release 签名 APK**（R8 混淆 + release keystore），这是唯一用于分发的形态；本地调试需要可 attach 的 debug 包时显式加 `-DebugBuild`（产物名 `linNasPro-<Android版本>-debug.apk`，不可分发）。

## 本地一键出签名包

先配置签名（环境变量或 `android/keystore.properties`，见下节），然后：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -Release
```

- 产物：`release/linNasPro-<Android版本>-release.apk`（R8 混淆 + release 签名）+ `.sha256`。
- `-Release` 是向后兼容的冗余开关（release 已是默认），加不加都一样。
- 只出 Android：加 `-AndroidOnly`；只出服务端：`-ServerOnly`（`-Release` / `-DebugBuild` 不能与 `-ServerOnly` 同用）。
- 未配置签名时脚本会直接报错并提示两种配置方式；只做本地混淆验证可加 `-AllowDebugSigning`（产物**不可**用于正式分发）。

### 更新包签名与灰度发布（可选）

- 首次生成更新签名私钥（已加入 `.gitignore`，**不要提交或上传**）：

  ```powershell
  cd server
  go run ./tools/signupdate -key ..\release\update-signing.key -genkey -out ..\release\update-signing.key
  ```

- 之后 `scripts/release.ps1` 构建服务端时会自动：从私钥推导公钥并内置进 exe（`main.updateBuiltinPubkey`，`LINNAS_UPDATE_PUBKEY` 可覆盖）→ 对产物生成 `<exe>.sig`。发布 GitHub Release 时把 `.sig` 一并上传，客户端验证时才为 `verified`。
- 灰度分批：在 GitHub Release 正文加入 `<!-- rollout: 30 -->`，正式通道仅向约 30% 的设备（按主机名稳定分桶）提示更新；`channel=beta` 始终全量，本地设置 `LINNAS_UPDATE_ROLLOUT_FORCE=1` 可强制命中。未写标记默认 100%。
- 自更新失败自动回滚：应用更新重启后助手轮询 `http://127.0.0.1:<端口>/api/health` 与期望版本，45 秒内不健康则恢复 `.bak` 并重启旧版，日志在数据目录 `update/apply.log`。

## 便携版自包含打包(可选)

默认的 `linNasPro-server-*.exe` 是纯静态单文件,但**视频转码 / 缩略图依赖外部 ffmpeg**。
服务端查找 ffmpeg 的顺序是(`server/media.go` 的 `findFFmpeg`):

1. exe 同目录的 `bin\ffmpeg.exe`(随包自带,优先);
2. 系统 `PATH`;
3. 常见安装位置(`%LOCALAPPDATA%\Programs\ffmpeg`、`C:\ffmpeg`、`C:\Program Files\ffmpeg`)。

要让**其它设备零依赖运行**,用便携打包脚本把服务端 exe 和 ffmpeg 打成一个 zip:

```powershell
# 先构建服务端(可只构建服务端)
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\release.ps1 -ServerOnly

# 打便携包:默认取 release\ 下最新的服务端 exe,ffmpeg 取本机 %LOCALAPPDATA% 那份
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\bundle-portable.ps1

# 也可显式指定路径 / 输出名 / 覆盖
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\bundle-portable.ps1 `
  -ServerExe .\release\linNasPro-server-1.15.0-windows-amd64.exe `
  -FfmpegPath "C:\path\to\ffmpeg.exe" `
  -OutZip .\release\linNasPro-portable.zip -Overwrite
```

产物 `linNasPro-portable-<版本>-windows-amd64.zip`(附 `.sha256`)解压后结构:

```
linNasPro-server.exe   服务端主程序
bin\ffmpeg.exe      随包携带的 ffmpeg,服务端会优先加载
README.txt          面向最终用户的使用说明
```

把整个文件夹拷到任何 Windows 10/11 x64 上都能直接运行,**目标设备无需安装 ffmpeg**。

> **Tailscale 不随包分发**。它是需要后台服务 + 登录的组网工具,只作为「远程访问」的可选依赖。
> 服务端会探测本机 Tailscale(`server/tailscale.go`),未安装时「远程访问」页会提示安装,不影响局域网内的核心功能。

## Android release 签名

release 构建启用 R8 混淆（`isMinifyEnabled = true`，`isShrinkResources = false`），签名密钥从**环境变量**或 `android/keystore.properties`（已加入 `.gitignore`）读取：

| 变量 / 键 | 说明 |
|---|---|
| `LINNAS_KEYSTORE_FILE` / `storeFile` | keystore 文件路径 |
| `LINNAS_KEYSTORE_PASSWORD` / `storePassword` | keystore 口令 |
| `LINNAS_KEY_ALIAS` / `keyAlias` | 密钥别名 |
| `LINNAS_KEY_PASSWORD` / `keyPassword` | 密钥口令 |

本地构建：

```powershell
$env:LINNAS_KEYSTORE_FILE = "C:\keys\linnas-release.jks"
$env:LINNAS_KEYSTORE_PASSWORD = "..."
$env:LINNAS_KEY_ALIAS = "linnas"
$env:LINNAS_KEY_PASSWORD = "..."
cd android
.\gradlew.bat --no-daemon :app:assembleRelease
```

产物：`android/app/build/outputs/apk/release/app-release.apk`。

> 未配置密钥时，release 构建会回退 **debug 签名**，仅用于本地验证 R8 / 可构建性，**不可作为正式发布包**。

## 标签发布（GitHub Actions）

推送 `v*` 标签会触发 [.github/workflows/release.yml](.github/workflows/release.yml)：

1. 读取服务端 / Android 版本号；
2. `go test` / `go vet` 并构建服务端 exe；
3. 用 `LINNAS_KEYSTORE_BASE64` 还原 keystore，跑 Android 单测与 `assembleRelease`；
4. 生成 `.sha256`（如配置了更新签名则同时生成 `.sig`），创建 GitHub Release 并附产物。

需要在仓库 Secrets 配置：`LINNAS_KEYSTORE_BASE64`（keystore 的 Base64）、`LINNAS_KEYSTORE_PASSWORD`、`LINNAS_KEY_ALIAS`、`LINNAS_KEY_PASSWORD`。缺任意一个都会失败，避免误发未签名包。可选 Secrets：`UPDATE_SIGNING_KEY`（更新签名私钥 base64 内容，配置后 CI 构建的 exe 同样内置公钥并上传 `.sig`，临时私钥在打包前删除）、`LINNAS_FEEDBACK_REPO` 与 `LINNAS_FEEDBACK_TOKEN`（把反馈通道内置进 CI 构建的服务端）。

```powershell
# 生成 keystore 的 Base64
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\keys\linnas-release.jks")) | Set-Clipboard

git tag v1.15.0
git push origin v1.15.0
```

## 验证与分发

- 确认服务端启动信息或 `/api/health` 返回预期版本。
- 在测试设备上安装 APK，确认能连接服务端并完成登录。
- GitHub Actions 会运行 Go 测试、`go test -race`、`go vet`、Windows 服务端构建、Android 单测 / 构建及 Web 构建；发布前仍需在目标 Windows 环境做一次手动启动与 WebDAV 客户端验证。
- 对照产物与校验和文件，例如：

  ```powershell
  Get-FileHash .\release\linNasPro-server-1.15.0-windows-amd64.exe -Algorithm SHA256
  Get-Content .\release\linNasPro-server-1.15.0-windows-amd64.exe.sha256
  ```

- 替换现有服务端前，先停止服务并备份 `linnas-data`。保留历史版本产物；不同内容不要复用同一个版本号。
- 在对应 README 和 `PLAN.md` 中记录用户可见的改动，以及兼容性或迁移说明。

服务端与 Android 客户端可以分别发布。因此，`release/` 中某个组件的最新产物不一定与另一组件同时发布。
