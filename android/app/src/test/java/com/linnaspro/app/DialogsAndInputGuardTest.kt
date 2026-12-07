package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 弹窗与输入框的源码护栏(评审「样式」残留 + 安全 #19/#23)。
 *
 * 锁三件事:
 * 1. 业务代码里不再出现 AppCompat 的 View 版 `AlertDialog`(深色主题下是灰底,且不走设计令牌);
 * 2. View 版 `Sheet` 体系已删除,不允许复活;
 * 3. 登录页密码框不进自动填充、不写输入法用户词典;相册备份不扫截图 / 下载目录。
 */
class DialogsAndInputGuardTest {

    private fun source(rel: String): String {
        val candidates = listOf(rel, "app/$rel", "../app/$rel")
        candidates.forEach { p -> File(p).takeIf { it.isFile }?.let { return it.readText() } }
        error("source not found: $rel")
    }

    private fun mainRoot(): File {
        val candidates = listOf("src/main/java", "app/src/main/java", "../app/src/main/java")
        candidates.forEach { p -> File(p).takeIf { it.isDirectory }?.let { return it } }
        error("main source root not found")
    }

    @Test
    fun noAppcompatAlertDialogLeft() {
        val offenders = mainRoot().walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { "androidx.appcompat.app.AlertDialog" in it.readText() }
            .map { it.name }
            .toList()
        assertTrue("仍有 AppCompat AlertDialog: $offenders", offenders.isEmpty())
    }

    @Test
    fun legacyViewSheetClassIsGone() {
        val scaffold = source("src/main/java/com/linnaspro/app/ScreenScaffold.kt")
        assertFalse(scaffold.contains("class Sheet(private val ctx"))
        assertFalse(scaffold.contains("SheetScrollView(ctx)"))
    }

    @Test
    fun loginPasswordFieldOptsOutOfAutofillAndImeLearning() {
        val login = source("src/main/java/com/linnaspro/app/LoginActivity.kt")
        assertTrue(login.contains("IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS"))
        assertTrue(login.contains("etPassword.isSaveEnabled = false"))
        assertTrue(login.contains("IME_FLAG_NO_PERSONALIZED_LEARNING"))
    }

    @Test
    fun photoBackupSkipsScreenshotsAndDownloads() {
        val backup = source("src/main/java/com/linnaspro/app/backup/PhotoBackup.kt")
        assertTrue(backup.contains("\"Screenshots%\""))
        assertTrue(backup.contains("\"Download%\""))
        assertTrue(backup.contains("MediaStore.MediaColumns.RELATIVE_PATH"))
    }
}
