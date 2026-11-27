// Top-level build file
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    // Phase B:Compose 编译器(Kotlin 2.0 起内置为编译器插件)
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
}
