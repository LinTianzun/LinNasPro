package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 缩略图加载收口守卫(2.4.36 起):
 *
 * 缩略图必须走 `com.linnaspro.app.ui.loadThumb`(按控件尺寸 + INEXACT 精度解码),
 * 不能直接 `ImageView.load(url)` —— 后者按原图尺寸解码,几十张同屏就会把大图整张读进内存。
 * 同时全局 `ImageLoader` 必须显式设置内存缓存上限,避免不同机器上默认值差异导致 OOM。
 *
 * 棘轮式:只锁「热点列表页」这几处,新页面接入 loadThumb 时把它们加进下面的名单即可。
 */
class ThumbLoaderGuardTest {

    private fun mainSrcDir(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val d = File(dir, candidate)
                if (File(d, "java").isDirectory) return d
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private val hotFiles = listOf(
        "com/linnaspro/app/ui/media/MediaScreen.kt",
        "com/linnaspro/app/ui/files/FilesListRows.kt",
        "com/linnaspro/app/ui/files/FileDetailPane.kt",
        "com/linnaspro/app/ui/vault/VaultRows.kt",
        "com/linnaspro/app/ui/vault/SeriesCover.kt",
    )

    @Test
    fun 热点缩略图必须走统一入口() {
        val main = mainSrcDir() ?: return
        val missing = hotFiles.filter { rel ->
            val f = File(main, "java/$rel")
            !f.isFile || !f.readText().contains("loadThumb(")
        }
        assertTrue("这些文件没有走 loadThumb 统一入口: $missing", missing.isEmpty())
    }

    @Test
    fun 图片加载器必须设置内存缓存上限() {
        val main = mainSrcDir() ?: return
        val app = File(main, "java/com/linnaspro/app/LinNasApp.kt")
        if (!app.isFile) return
        val text = app.readText()
        assertTrue("ImageLoader 必须显式设置 memoryCache 上限", text.contains(".memoryCache("))
        assertTrue("内存缓存上限按可用内存百分比设置", text.contains("maxSizePercent("))
    }
}
