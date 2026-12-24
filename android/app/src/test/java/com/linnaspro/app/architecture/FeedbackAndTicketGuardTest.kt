package com.linnaspro.app.architecture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 「剩下的三件」守卫(2.4.38 起):
 *
 * 1. 直链下载必须走一次性票据(评审安全 #16):`/api/raw` 要 X-Token,浏览器打不开;
 *    复制直链先签 60 秒短票据,兑换免 token 且只能用一次。
 * 2. 字幕样式(字号 + 背景)必须持久化并作用到 `subtitleView`;
 * 3. 轻提示不得回退到系统 Toast,空态插画只能有一个实现。
 */
class FeedbackAndTicketGuardTest {

    private fun androidRoot(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("android", ".")) {
                val d = File(dir, candidate)
                if (File(d, "app/src/main").isDirectory) return d
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun read(path: String): String {
        val root = androidRoot() ?: error("找不到 android 根目录")
        return File(root, path).readText()
    }

    private fun mainKotlinFiles(): List<File> {
        val root = androidRoot() ?: error("找不到 android 根目录")
        return File(root, "app/src/main/java").walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
    }

    @Test
    fun 复制直链必须签一次性票据() {
        val client = read("app/src/main/java/com/linnaspro/app/ClientFiles.kt")
        assertTrue("客户端必须提供票据接口", client.contains("/api/downloads/ticket"))
        assertTrue("应返回可直接打开的 URL", client.contains("fun LinNasProClient.downloadTicketUrl"))

        val detail = read("app/src/main/java/com/linnaspro/app/FileDetailActivity.kt")
        assertTrue("文件详情复制直链要用票据", detail.contains("downloadTicketUrl"))
        assertTrue("不得再直接复制需要 X-Token 的 rawUrl", !detail.contains("copyText(client.rawUrl(vpath))"))

        val fav = read("app/src/main/java/com/linnaspro/app/FavColActivity.kt") +
            read("app/src/main/java/com/linnaspro/app/FavColActions.kt")
        assertTrue("收藏/合集复制直链要用票据", fav.contains("downloadTicketUrl"))
    }

    @Test
    fun 字幕背景必须持久化并生效() {
        val store = read("app/src/main/java/com/linnaspro/app/ui/player/PlayerSettingsStore.kt")
        assertTrue("字幕背景必须有独立存储键", store.contains("KEY_SUBTITLE_BG"))
        assertTrue("字幕背景必须走档位钳制", store.contains("setSubtitleBg"))

        val ctrl = read("app/src/main/java/com/linnaspro/app/PlayerController.kt") +
            read("app/src/main/java/com/linnaspro/app/ui/player/PlayerSheetsController.kt")
        assertTrue("字幕背景必须用 CaptionStyleCompat 应用", ctrl.contains("CaptionStyleCompat"))
        assertTrue("必须把样式交给 subtitleView", ctrl.contains(".setStyle("))
    }

    @Test
    fun 反馈页必须在清单中注册() {
        val manifest = read("app/src/main/AndroidManifest.xml")
        assertTrue("FeedbackActivity 未在 AndroidManifest 注册会抛 ActivityNotFoundException", manifest.contains("android:name=\".FeedbackActivity\""))
        val main = read("app/src/main/java/com/linnaspro/app/MainActivity.kt")
        assertTrue("我的页必须仍能进入反馈页", main.contains("MeItem.Feedback -> FeedbackActivity.start(this)"))
    }

    @Test
    fun 轻提示不得回退到系统Toast() {
        val offenders = mainKotlinFiles()
            .filter { it.name != "Snack.kt" }
            .filter { it.readText().contains("Toast.makeText") }
            .map { it.name }
        assertEquals("业务代码只能用 Snack.show,不得直接 Toast.makeText: $offenders", 0, offenders.size)
        val snack = read("app/src/main/java/com/linnaspro/app/Snack.kt")
        assertTrue("Snack 必须基于 Snackbar", snack.contains("Snackbar.make"))
    }

    @Test
    fun 空态插画只能有一个实现() {
        val files = mainKotlinFiles().filter { it.readText().contains("fun EmptyIllustration(") }
        assertEquals("空态插画只允许 ui/common/EmptyState.kt 一处: ${files.map { it.name }}", 1, files.size)
        assertEquals("EmptyState.kt", files[0].name)
    }
}
