# 启动基准与 Baseline Profile（骨架）

本文件是 B1 的落地骨架：**规则与脚本已就位，实测数据必须在真机上跑**（本仓库开发机没有连接
Android 设备，`connectedAndroidTest` / `macrobenchmark` 无法执行，所以本批只提交可复用的
配置与测量方法，不提交任何“测出来的数字”）。

## 1. 现状

- 应用已启用 R8（release 构建），但没有 Baseline Profile / Startup Profile，冷启动要现场 JIT。
- `MainActivity` 之外还有 `HomeTabController` / `MediaScreen` / `TransferScreen` 等 Compose 入口，
  首帧路径上会加载 Compose + Media3，冷启动对低端机是主要观感瓶颈。

## 2. 生成 Baseline Profile（需真机，约 15 分钟）

1. 在 `android/settings.gradle.kts` 追加模块（模板见 `tools/baselineprofile-template/`）：

   ```kotlin
   include(":baselineprofile")
   ```

2. 把模板目录 `tools/baselineprofile-template/` 复制为 `android/baselineprofile/`，按其中
   `README.md` 补全 `build.gradle.kts` 的 `dependencies`（`androidx.benchmark:benchmark-macro-junit4`、
   `androidx.test.uiautomator:uiautomator`）。

3. 连接设备（API 33+，关闭锁屏），执行：

   ```powershell
   cd android
   .\gradlew.bat --no-daemon :app:generateBaselineProfile
   ```

   产物写入 `app/src/main/baseline-prof.txt` 与 `app/src/main/startup-prof.txt`。

4. 重新出包：`powershell -File ./scripts/release.ps1 -AndroidOnly`，profile 会被打进 APK。

## 3. 测量冷启动（需真机）

```powershell
adb shell am force-stop com.linnaspro.app
adb shell am start -W -n com.linnaspro.app/.MainActivity
# 关注输出：TotalTime / WaitTime（连续 5 次取中位数）
```

建议同时采集 `adb logcat -b events | Select-String "am_activity_launch_time"`。

## 4. 验收口径（写在这里，避免以后拍脑袋）

| 指标 | 目标 |
|---|---|
| 冷启动 TotalTime（中端机，Android 13） | ≤ 1200 ms |
| 带 profile 后相对无 profile 的降幅 | ≥ 15% |
| 首帧后 500ms 内的掉帧 | 0 次 > 32ms |

## 5. 未完成项（明确登记）

- [ ] 真机生成 `baseline-prof.txt` 并入库（本机无设备，无法完成）
- [ ] CI 增加 `:app:generateBaselineProfile` 的夜间任务（需要 self-hosted device runner）
- [ ] 用 macrobenchmark 记录 `StartupTimingMetric` 基线到 `docs/` 表格

## 6. 2026-12-21 检查点

- Baseline Profile 仍未生成：本机无 Android 设备，`baseline-prof.txt` / `startup-prof.txt` 未入库，冷启动数据仍待真机采集（口径不变）。
- 启动首帧相关的体积/触控改进已落地：`TouchTargetGuardTest` 基线清零（`touch-target-baseline.txt` 无违规条目，全部可点元素显式尺寸 ≥48dp 或 padding 撑高）；设置页分区胶囊横向滚动带两端渐隐遮罩。
- 错误文案统一走 `ErrorText`（`ErrorTextGuardTest` 护栏原始异常 `message` 不再直接上屏）。
- 截图回归：Roborazzi 基线 47 张（`src/test/snapshots` 与 `src/test/snapshots-linux` 同名同数，`ScreenshotBaselineGuardTest` 守卫）；Space 列表、登录页、搜索页的画面级基线待有 Linux CI 环境后统一录制补齐（当前由 `P2FlowsTest` 等 Compose 流程测试覆盖交互与可见性）。