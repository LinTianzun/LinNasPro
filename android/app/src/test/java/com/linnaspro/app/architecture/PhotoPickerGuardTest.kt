package com.linnaspro.app.architecture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 照片选择器守卫(2.4.37 起):
 *
 * 上传相册内容必须走系统 Photo Picker(`PickMultipleVisualMedia`),它不需要 `READ_MEDIA_*`
 * 全库权限;`READ_MEDIA_*` 只允许出现在「相册备份」这条路径上(备份要全库扫描,绕不开)。
 * 一旦有人在上传路径重新引入全库权限,或者把备份的部分授权(Android 14)弄丢,这里会红。
 */
class PhotoPickerGuardTest {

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

    @Test
    fun 上传入口必须用系统照片选择器() {
        val main = read("app/src/main/java/com/linnaspro/app/MainActivity.kt")
        assertTrue("上传入口应使用 PickMultipleVisualMedia", main.contains("PickMultipleVisualMedia"))
        assertTrue("FAB 应通过 showUploadChooser 让用户选来源", main.contains("showUploadChooser"))
        assertTrue("应发起 ImageAndVideo 类型的选择", main.contains("PickVisualMedia.ImageAndVideo"))
    }

    @Test
    fun 上传路径不得申请全库媒体权限() {
        val main = read("app/src/main/java/com/linnaspro/app/MainActivity.kt")
        listOf("READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_EXTERNAL_STORAGE").forEach {
            assertTrue("MainActivity 不应出现 $it(上传路径必须免权限)", !main.contains(it))
        }
    }

    @Test
    fun 只有相册备份可以申请全库媒体权限() {
        val root = androidRoot() ?: return
        val src = File(root, "app/src/main/java")
        val hits = src.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("READ_MEDIA_IMAGES") }
            .map { it.name }
            .toSet()
        assertEquals(setOf("BackupActivity.kt"), hits)
    }

    @Test
    fun 备份在Android14要申请部分照片授权() {
        val backup = read("app/src/main/java/com/linnaspro/app/ui/backup/BackupActivity.kt")
        assertTrue(backup.contains("READ_MEDIA_VISUAL_USER_SELECTED"))
        val manifest = read("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("READ_MEDIA_VISUAL_USER_SELECTED"))
        assertTrue("旧权限必须带 maxSdkVersion=32", manifest.contains("maxSdkVersion=\"32\""))
    }
}
