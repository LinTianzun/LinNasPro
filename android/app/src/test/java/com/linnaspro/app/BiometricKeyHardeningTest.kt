package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 评审安全 #6 的源码护栏(ratchet)。
 *
 * 这里锁三件事,任何一条被改回去都会让"锁屏状态下密文可被静默解开"重新出现:
 * 1. 密钥生成必须带"设备已解锁"约束;
 * 2. 旧密钥的密文必须迁移到新密钥,且迁移成功后旧密钥要被删除;
 * 3. 密钥不得改成"每次使用都要认证"——会话 token 每个请求都要同步读取,
 *    绑成 per-use 会让所有请求卡在系统弹窗上。
 */
class BiometricKeyHardeningTest {

    private fun source(rel: String): String {
        val candidates = listOf(rel, "app/$rel", "../app/$rel")
        candidates.forEach { p -> File(p).takeIf { it.isFile }?.let { return it.readText() } }
        error("source not found: $rel")
    }

    private val gate by lazy { source("src/main/java/com/linnaspro/app/BiometricGate.kt") }

    @Test
    fun newKeyRequiresUnlockedDevice() {
        assertTrue(gate.contains("setUnlockedDeviceRequired(true)"))
        assertTrue(gate.contains("Build.VERSION_CODES.P"))
        assertTrue(gate.contains("KEY_ALIAS = \"linnas_secure_key_v2\""))
    }

    @Test
    fun legacyCiphertextIsMigratedAndLegacyKeyDeleted() {
        assertTrue(gate.contains("KEY_ALIAS_LEGACY"))
        assertTrue(gate.contains("fun migrate(ctx: Context)"))
        assertTrue(gate.contains("ks.deleteEntry(KEY_ALIAS_LEGACY)"))
        val app = source("src/main/java/com/linnaspro/app/LinNasApp.kt")
        assertTrue(app.contains("BiometricGate.migrate(applicationContext)"))
        assertTrue(app.contains("thread(name = \"bio-key-migrate\""))
    }

    @Test
    fun secretsAreNotBoundToPerUseAuthentication() {
        // 会话 token 必须随时可同步读取,所以密钥保持"不要求每次认证"。
        assertFalse(gate.contains("setUserAuthenticationRequired(true)"))
        assertTrue(gate.contains("setUserAuthenticationRequired(false)"))
    }

    @Test
    fun legacyPlaintextIsKeptWhenEncryptionFails() {
        // 锁屏时(后台进程被拉起)加密会失败:必须保留明文键等下轮迁移,不能删了明文却没存下密文。
        val prefs = source("src/main/java/com/linnaspro/app/Prefs.kt")
        assertTrue(
            prefs.contains("if (BiometricGate.saveSecret(ctx, KEY_ACCESS_TOKEN, plain)) {")
        )
    }

    @Test
    fun presenceCheckDoesNotDecryptOnCallerThread() {
        // 主线程判断"有没有保存过密码"不应触发 AES 解密。
        assertTrue(gate.contains("fun hasSecret(ctx: Context, key: String): Boolean"))
        val prefs = source("src/main/java/com/linnaspro/app/Prefs.kt")
        assertTrue(prefs.contains("BiometricGate.hasSecret(ctx, bioKey(KEY_BIO_USER))"))
        val vault = source("src/main/java/com/linnaspro/app/VaultActivity.kt")
        assertTrue(vault.contains("BiometricGate.hasSecret(this, vaultPwKey())"))
    }
}
