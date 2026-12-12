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

    /**
     * Compose 弹窗必须走主题化包装 `LinAlertDialog`。
     *
     * 直接用 Material3 `AlertDialog` 时容器/文字色取 MaterialTheme 默认色板,深色主题下会出现
     * 「浅底白字」看不清(用户反馈「提示框里的字看不见」)。唯一允许 import 原生 AlertDialog 的
     * 是包装本身 `ui/compose/LinNasComponents.kt`。
     */
    @Test
    fun composeDialogsUseThemedWrapper() {
        val root = mainRoot().resolve("com/linnaspro/app/ui")
        val offenders = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            if (f.name == "LinNasComponents.kt") return@forEach
            if (f.readText().contains("import androidx.compose.material3.AlertDialog")) {
                offenders += f.relativeTo(mainRoot()).invariantSeparatorsPath
            }
        }
        assertTrue("以下 Compose 页面直接用了 Material3 AlertDialog,请改用 LinAlertDialog: $offenders", offenders.isEmpty())
    }

    /** 退出保险箱时取消导入不能被当成失败(否则会弹「导入失败」)。 */
    @Test
    fun vaultImportCancellationIsNotReportedAsFailure() {
        val txt = source("src/main/java/com/linnaspro/app/VaultTransferOps.kt")
        assertTrue("VaultTransferOps 必须显式重抛 CancellationException", txt.contains("CancellationException"))
        val cancelAt = txt.indexOf("CancellationException")
        val failAt = txt.indexOf("R.string.vault_import_failed")
        assertTrue("vault_import_failed 提示必须出现在 CancellationException 分支之后", failAt > cancelAt)
    }
}
