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
}
