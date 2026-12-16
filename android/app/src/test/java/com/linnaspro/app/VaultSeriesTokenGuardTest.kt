package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保险箱「我的系列」接口的解锁令牌护栏。
 *
 * 根因:系列接口服务端 `seriesOwner` 先校验保险箱解锁会话(缺令牌一律 401「保险箱未解锁」),
 * 再按 `X-Series-User` 归属账号。早期 Android 客户端只带了 `X-Series-User`、没带解锁令牌,
 * 于是「我的系列」整页 401、看起来像功能坏掉。
 *
 * 这里钉住两件事:
 * 1. 客户端每个系列请求都带 `X-Vault-Token` 头(令牌走请求头,和 Web 端 `vtOpts` 口径一致,
 *    不进 URL / 日志——`TokenUrlTest` 也守这条);
 * 2. 调用点必须把当前保险箱令牌传下去,不能只传 user。
 */
class VaultSeriesTokenGuardTest {

    private fun source(rel: String): String {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/$rel"),
            File("app/src/main/java/com/linnaspro/app/$rel"),
            File("../app/src/main/java/com/linnaspro/app/$rel"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("source not found: $rel")
    }

    @Test
    fun `系列请求必须带保险箱解锁令牌头`() {
        val client = source("ClientVaultSeries.kt")
        assertTrue("ClientVaultSeries 必须声明 X-Vault-Token 头常量", client.contains("X-Vault-Token"))
        assertTrue("ClientVaultSeries 必须声明 X-Series-User 头常量", client.contains("X-Series-User"))
        // 令牌不能进 URL(会进访问日志 / referrer)。
        assertTrue("令牌不得拼进 URL", !client.contains("?vt=") && !client.contains("&vt="))
    }

    @Test
    fun `系列客户端函数的签名必须带令牌参数`() {
        val client = source("ClientVaultSeries.kt")
        listOf(
            "vaultSeriesList(user: String, vt: String)",
            "vaultSeriesCreate(user: String, vt: String",
            "vaultSeriesRename(user: String, vt: String",
            "vaultSeriesDelete(user: String, vt: String",
            "vaultSeriesAdd(user: String, vt: String",
            "vaultSeriesRemove(user: String, vt: String",
            "vaultSeriesCover(user: String, vt: String",
            "vaultSeriesReorder(user: String, vt: String",
            "vaultSeriesMove(user: String, vt: String",
        ).forEach { sig ->
            assertTrue("ClientVaultSeries 缺少签名 $sig", client.contains(sig))
        }
    }

    @Test
    fun `系列调用点必须把令牌传下去`() {
        // N2-A-5:系列调用点分布在 5 个系列文件里(Logic 3 / Menus 6 / Entries 4 / Drill 2),
        // 只扫 VaultSeriesLogic.kt 会漏掉 12/15。
        val all = listOf(
            "VaultSeriesLogic.kt",
            "VaultSeriesHelpers.kt",
            "VaultSeriesMenus.kt",
            "VaultSeriesEntries.kt",
            "VaultSeriesDrill.kt",
        ).joinToString("\n") { source(it) }
        // 形如 client.vaultSeriesXxx(user, token, ...) / client.vaultSeriesXxx(seriesUser(), token)
        // 参数里可能有嵌套调用(seriesUser()),所以要允许一层括号。
        val calls = Regex("client\\.vaultSeries\\w+\\(((?:[^()]|\\([^()]*\\))*)\\)").findAll(all)
        assertTrue("系列文件里没有系列调用点(护栏失效?)", calls.count() > 0)
        assertTrue("系列调用点应覆盖全部 15 处, 实际 ${calls.count()}", calls.count() == 15)
        val offenders = calls.map { it.groupValues[1] }.filter { args ->
            // 参数里必须出现 token(或持有 token 的局部变量),否则就是「只传 user」的回退。
            !args.contains("token")
        }.toList()
        assertTrue("以下系列调用没传解锁令牌: $offenders", offenders.isEmpty())
    }

    @Test
    fun `系列操作必须先取令牌再发请求`() {
        val logic = source("VaultSeriesLogic.kt")
        // 入口处要有「拿不到令牌就提示解锁并返回」的早退。
        val split = listOf(
            "VaultSeriesLogic.kt",
            "VaultSeriesHelpers.kt",
            "VaultSeriesMenus.kt",
            "VaultSeriesEntries.kt",
            "VaultSeriesDrill.kt",
        ).joinToString("\n") { source(it) }
        assertTrue(
            "ϵвȱȡٷ",
            split.contains("vt ?: run { toast(getString(R.string.vault_please_unlock)); return }"),
        )
    }
}
