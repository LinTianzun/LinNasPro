# baselineprofile 模块模板

复制到 `android/baselineprofile/` 后在 `android/settings.gradle.kts` 里 `include(":baselineprofile")`。
需要真机（API 33+）。文件：

- `build.gradle.kts`：`com.android.test` + `androidx.baselineprofile` 插件
- `src/main/AndroidManifest.xml`
- `src/main/kotlin/.../BaselineProfileGenerator.kt`：冷启动 + 首页/媒体/传输三页各滚动一次

跑：`cd android && ./gradlew.bat --no-daemon :app:generateBaselineProfile`
