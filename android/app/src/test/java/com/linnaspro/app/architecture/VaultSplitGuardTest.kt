package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保险箱页拆分护栏（2.4.52）：`VaultActivity.kt` 原来 1593 行，拆成主文件 + 四个扩展文件后，
 * 1. 主文件不得再胀回去（上限 520 行）；
 * 2. 拆出去的关键函数必须还在对应文件；
 * 3. 主文件不得再定义这些函数。
 */
class VaultSplitGuardTest {

    private val dir = File("src/main/java/com/linnaspro/app")

    private fun read(name: String): String {
        val f = File(dir, name)
        assertTrue("找不到 $name", f.isFile)
        return f.readText()
    }

    @Test
    fun 主文件不得超过上限() {
        val n = read("VaultActivity.kt").lines().count { it.isNotBlank() }
        assertTrue("VaultActivity.kt 又长到 $n 行了（上限 520），请继续按职责拆分", n <= 520)
    }

    @Test
    fun 拆出去的函数必须仍在对应文件() {
        val expect = mapOf(
            "VaultLockPrompt.kt" to listOf(
                "fun VaultActivity.promptSetup(",
                "fun VaultActivity.withVaultToken(",
                "fun VaultActivity.showPasswordSheet(",
                "fun VaultActivity.unlockWithPassword(",
                "fun VaultActivity.lockNow(",
            ),
            "VaultListCore.kt" to listOf(
                "fun VaultActivity.loadList(",
                "fun VaultActivity.showBatchActions(",
                "fun VaultActivity.showMkdir(",
                "fun VaultActivity.showChangePassword(",
            ),
            "VaultOpeners.kt" to listOf(
                "fun VaultActivity.openEntry(",
                "fun VaultActivity.startVaultPlayer(",
                "fun VaultActivity.showVaultFavorites(",
                "fun VaultActivity.showEntryMenu(",
                "fun VaultActivity.showVaultInfo(",
            ),
            "VaultTransferOps.kt" to listOf(
                "fun VaultActivity.zipEntry(",
                "fun VaultActivity.batchZip(",
                "fun VaultActivity.showVaultDirPicker(",
                "fun VaultActivity.startVaultImport(",
                "suspend fun VaultActivity.watchVaultTask(",
                "fun VaultActivity.pickLibrary(",
            ),
        )
        for ((file, keys) in expect) {
            val src = read(file)
            for (k in keys) assertTrue("$file 缺少 $k", src.contains(k))
        }
    }

    @Test
    fun 主文件不得重复定义已拆出的函数() {
        val main = read("VaultActivity.kt")
        val moved = listOf(
            "fun VaultActivity.loadList(",
            "fun VaultActivity.lockNow(",
            "fun VaultActivity.openEntry(",
            "fun VaultActivity.zipEntry(",
        )
        val offenders = moved.filter { main.contains(it) }
        assertTrue("主文件又定义了已拆出的函数: $offenders", offenders.isEmpty())
    }
}
