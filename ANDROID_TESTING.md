# Android 测试与验收

## 自动化测试

在 Windows 开发环境运行：

```powershell
cd android
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

使用已连接的 Android 设备或模拟器运行下载集成测试：

```powershell
cd android
.\gradlew.bat --no-daemon :app:connectedDebugAndroidTest
```

GitHub Actions 会运行单元测试和 Android debug 构建，并在 API 34 模拟器上执行离线下载集成测试。集成测试通过本地 HTTP 测试服务覆盖完整下载和 Range 断点续传；它不替代连接真实 LinNasPro 服务端的发布验收。

## 发布前真机验收

至少使用 Android 7（API 24）及 Android 14（API 34）设备各一台；另选一台小屏或低内存设备检查适配。

### 离线下载

- 下载大文件，暂停后恢复；核对文件长度与服务端源文件一致，并抽样校验 SHA-256。
- 下载过程中切换 Wi-Fi/移动网络，再恢复；验证任务状态和进度可继续。
- 将应用切到后台并重新打开；确认任务能继续运行，通知和传输页状态一致。
- 测试服务端拒绝 Range（返回 200）的场景，确认客户端重新下载而不是把完整文件追加到残缺文件后。
- 取消下载并重启应用，确认记录和临时文件均已清理；下载失败后确认“重试”可用。

### 播放器

- 分别播放 MP4 和需要服务端转码的格式，验证播放、暂停、拖动、续播和错误重试。
- 测试字幕、播放列表自动连播、耳机拔出、音频焦点切换、锁屏/回前台及画中画。
- 在网络中断和服务端停止时确认显示可理解的错误，并可重试或交给外部播放器。

### 主题与适配

- 逐一检查六套主题下的文件、传输、设置、保险箱、登录及播放器页面。
- 切换主题后确认当前底部导航页保持；检查状态栏、导航栏、选中状态和弹窗文字对比度。
- 将系统字体放大到 200%，并检查窄屏、横屏、TalkBack 下的主要操作、焦点顺序及按钮描述。

### 手机到真实服务端

- 配对并登录后浏览存储库，上传/下载文件，检查只读账号限制。
- 缓存一个视频后断开网络，确认可从离线缓存播放；恢复网络后验证服务端播放和断点续传。
- 记录设备型号、Android 版本、服务端版本、测试结果及失败日志，作为发布验收记录。

## 验收记录

- 2026-11-26：用户在真机 **realme GT7 Pro（Android 16）** 完成基本回归，未发现阻断问题（单设备）；配对真实服务端版本 1.7.0。完整 Android 7 / 14 多机型矩阵列为可选补测。

## 截图回归（Roborazzi）

界面快照存在 `android/app/src/test/snapshots/`（Windows）/ `snapshots-linux/`（CI）。

```powershell
cd android
.\gradlew.bat --no-daemon :app:recordRoborazziDebug   # 改完界面后重录基线
.\gradlew.bat --no-daemon :app:verifyRoborazziDebug   # 比对（CI 同款）
```

- **基线按操作系统分目录**：像素比对受字体栅格化影响，Windows 与 ubuntu 的结果必然不同，
  所以 `app/build.gradle.kts` 里按 `os.name` 选目录，CI 用 `snapshots-linux/`。
- 第一次在 Linux 上跑 CI 时 `snapshots-linux/` 还不存在，工作流会把录制结果作为
  artifact `roborazzi-linux-baselines` 上传，下载后提交到该目录即可。
- 比对失败时先看 `android/app/build/outputs/roborazzi/*_compare.png`（左=基线/中=差异/右=当前），
  确认改动是有意的再重录，不要盲目 `record` 掩盖回归。
- `ScreenshotBaselineGuardTest` 会盯住「基线数量 ≥ 40、关键页面在、CI 真的跑 verify」。

## Compose 页面级测试底座

`android/app/src/test/java/com/linnaspro/app/ui/testkit/ComposeTestKit.kt`：

```kotlin
@get:Rule val compose = createComposeRule()
@get:Rule val main = MainDispatcherRule()          // Dispatchers.Main -> 测试调度器,用例后复位

compose.setContentThemed {                          // 真实主题 + 主题底色(默认第一个主题)
    TrashScreen(state = state, ...)
}
val rows = Fixtures.rows()                          // 固定 mtime/尺寸,断言稳定
```

- 不要再用裸 `setContent { }`：没套主题时 `LocalLinNasColors` 取 fallback，颜色断言与真机不一致。
- 主题要切换就传 key：`setContentThemed("dark-blue") { … }`（key 见 `ThemeStore.all`）。
- 涉及协程的页面务必挂 `MainDispatcherRule`，比每个用例手写 `setMain/resetMain` 可靠。
