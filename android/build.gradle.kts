// Top-level build file
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    // Phase B:Compose 编译器(Kotlin 2.0 起内置为编译器插件)
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
    // Phase C2:Room 注解处理器(KSP;Kotlin 2.0.20 配套版本)
    id("com.google.devtools.ksp") version "2.0.20-1.0.25" apply false
    // Phase C3:Hilt 依赖注入(Kotlin 2.0.20 配套)
    id("com.google.dagger.hilt.android") version "2.52" apply false
    // E2:截图回归(Roborazzi)。1.43.1 = 2025-03 最新稳定版;与 AGP 8.5.2 / Gradle 8.7 的兼容
    // 若报错,回退到 1.26.0(2024-09,与项目其它依赖同期)并同步 app 模块两处坐标。
    id("io.github.takahirom.roborazzi") version "1.43.1" apply false
}
