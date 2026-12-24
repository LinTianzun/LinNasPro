import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
    // E2:截图回归(Roborazzi 插件,提供 recordRoborazziDebug / verifyRoborazziDebug 任务)
    id("io.github.takahirom.roborazzi")
}

// Robolectric 运行时要下载 android-all(约 160 MB)。默认走国内镜像,Maven Central 在本机只有 ~70 KB/s。
// 需要换源时:`-ProbolectricRepo=<url>` 或环境变量 ROBOLECTRIC_REPO。
val robolectricRepo = (project.findProperty("robolectricRepo") as String?)
    ?: System.getenv("ROBOLECTRIC_REPO")
    ?: "https://maven.aliyun.com/repository/public"

// release 签名：优先环境变量（CI secret），其次 android/keystore.properties（本地，已忽略）。
// 两者都没有时回退 debug 签名，只为让 assembleRelease 能在本地跑通；正式发布必须配置密钥。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
fun signingValue(envName: String, propName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(propName)?.takeIf { it.isNotBlank() }

val releaseStoreFile = signingValue("LINNAS_KEYSTORE_FILE", "storeFile")
val releaseStorePassword = signingValue("LINNAS_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingValue("LINNAS_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingValue("LINNAS_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(
    releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword
).all { it != null }

android {
    namespace = "com.linnaspro.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.linnaspro.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 362
        versionName = "2.4.151"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 只打包手机需要的 ABI,去掉 x86/x86_64 的 native 库,减小安装包体积。
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    signingConfigs {
        create("release") {
            if (hasReleaseSigning) {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 有正式密钥用 release 签名；否则回退 debug，保证本地可构建（不可用于正式分发）。
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }
    packaging {
        resources {
            excludes += setOf(
                "META-INF/*.kotlin_module",
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "DebugProbesKt.bin",
                "META-INF/*.md",
                "kotlin/**",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    // Phase A 渐进式现代化:ViewBinding(新代码用,旧 findViewById 页面按需迁移)
    buildFeatures {
        viewBinding = true
        compose = true
        buildConfig = true
    }
    // Compose UI 测试跑在 JVM 上（Robolectric），需要真正的资源与 debug 清单。
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    // E1（质量-工程侧）：lint 基线冻结，见 docs/ANDROID_QUALITY_BACKLOG.md 第 3 条。
    // 首次全量跑出 10 error / 461 warning。Error 级一律「就地修或单行抑制」（NewApi 用
    // PackageInfoCompat、media3 opt-in 用文件头 @file:Suppress、通知权限用调用点注解），
    // 因此 lint-baseline.xml 里只装 Warning 级（大头是 res/ 的 UnusedResources 326 条、
    // PluralsCandidate 64 条），基线只减不增。
    // abortOnError 保持 true：新引入的 Error 仍会让 lintDebug / CI 变红；存量 458 条告警
    // 已冻结在 lint-baseline.xml 里（只减不增）。
    // 没有开 warningsAsErrors（「新增 Warning 也变红」）：lint 基线按「文件 + 行号」匹配，
    // 多条线并发改动会让条目漂移，升级后极易出现假红。等代码稳定后再加这一行收紧。
    // 确有需要写入基线时跑 `:app:updateLintBaseline`（会重写整个 XML），并在 diff 里逐条 review。
    lint {
        baseline = file("lint-baseline.xml")
        abortOnError = true
    }
    sourceSets {
        // B0:Room 导出的 schema 快照要进 androidTest 的 assets，
        // 后面的 MigrationTestHelper 才能按历史版本重建旧库做迁移测试。
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }
}

// B0:导出 Room schema 快照(每个版本一份 json)，作为「数据库结构只增不减」的版本化证据。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

tasks.withType<Test>().configureEach {
    systemProperty("robolectric.dependency.repo.url", robolectricRepo)
    // Robolectric 在 Windows 上首次跑会解压 android-all,给够时间
    maxHeapSize = "2g"
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.4")
    // Phase B:Jetpack Compose(BOM 统一版本;试点 WolActivity,新页面一律 Compose)
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
    // 视频播放(M3 集成播放器时用,先引入避免二次编译等待)
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // 本地实时滤镜(播放器 GPU 色彩矩阵效果,不重新拉流/不黑屏)
    implementation("androidx.media3:media3-effect:1.4.1")
    // 播放器的数据源改走 OkHttp:302 跨主机重定向时能在每一跳剥掉 X-Token。
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    // 缩略图加载
    implementation("io.coil-kt:coil:2.6.0")
    // 相册自动备份(M4)
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // 分享链接二维码生成(M7)
    implementation("com.google.zxing:core:3.5.3")
    // Phase C2:Room 本地数据库(KSP 注解处理;跨端持久化收藏/播放进度/离线/传输)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    // Phase C3:Hilt 依赖注入(仓库层/ViewModel 装配;Java 8 默认语言特性已足够)
    implementation("com.google.dagger:hilt-android:2.52")
    ksp("com.google.dagger:hilt-android-compiler:2.52")

    testImplementation("junit:junit:4.13.2")
    // A-P2-12:提供 @TestInstallIn / Hilt 测试注解,供 TestAppModule 替换真实 AppModule。
    testImplementation("com.google.dagger:hilt-android-testing:2.52")
    // Compose UI 测试：Robolectric 在 JVM 上跑，无需真机/模拟器
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.09.03"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test:core:1.6.1")
    // E2:截图回归骨架。Roborazzi 在 Robolectric(NATIVE 图形)下把 Compose 语义树渲染成 PNG,
    // 录图 `:app:recordRoborazziDebug`,产物在 `app/build/snapshots/`,无需真机/模拟器。
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.1")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

// 截图回归基线:录图/比对落到 src/test/snapshots(Windows)或 snapshots-linux(CI)。
// 像素级比对与操作系统强相关——字体栅格化、抗锯齿、默认字体族都不同,同一张基线在
// Windows 和 ubuntu 上必然出现几十万像素的差异。所以按 OS 分目录各存一套,互不干扰:
//   Windows 开发机 -> src/test/snapshots/*.png        (已入库)
//   Linux CI      -> src/test/snapshots-linux/*.png   (已入库,与 Windows 同名)
val snapshotsDir = if (System.getProperty("os.name").lowercase().contains("linux")) {
    "src/test/snapshots-linux"
} else {
    "src/test/snapshots"
}
roborazzi {
    outputDir.set(file(snapshotsDir))
}
