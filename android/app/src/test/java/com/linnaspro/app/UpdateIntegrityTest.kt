package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B16 #13 更新包完整性校验的护栏:
 * 1. [UpdateIntegrity] 的 SHA-256 对已知向量必须正确(空串 / "abc");
 * 2. 流式计算文件与直接计算字节必须一致;
 * 3. 服务端清单、release 脚本、客户端下载/安装链路必须真的接上 sha256 与降级拦截。
 *
 * 注意:本文件的中文只出现在注释里,断言文案一律英文 —— I18nGuardTest 对新文件的中文字面量上限是 0。
 */
class UpdateIntegrityTest {

    private fun readProjectFile(relative: String): String {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            val f = File(dir, relative)
            if (f.isFile) return f.readText()
            dir = dir.parentFile ?: return ""
        }
        return ""
    }

    @Test
    fun `sha256 known vectors`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            UpdateIntegrity.sha256Hex(ByteArray(0)),
        )
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            UpdateIntegrity.sha256Hex("abc".toByteArray(Charsets.UTF_8)),
        )
    }

    @Test
    fun `streamed file hash equals byte hash`() {
        val tmp = File.createTempFile("update-integrity", ".bin")
        try {
            val payload = ByteArray(300_000) { (it % 251).toByte() }
            tmp.writeBytes(payload)
            assertEquals(UpdateIntegrity.sha256Hex(payload), UpdateIntegrity.sha256Hex(tmp))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `hash compare is case insensitive but strict`() {
        val hex = "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"
        assertTrue(UpdateIntegrity.matches(hex, hex.lowercase()))
        assertTrue(UpdateIntegrity.matches("", "anything"))
        assertFalse(UpdateIntegrity.matches(hex, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ae"))
    }

    @Test
    fun `server manifest and release script carry sha256`() {
        val server = readProjectFile("server/app_update.go")
        assertTrue("app_update.go should declare sha256 field", server.contains("`json:\"sha256,omitempty\"`"))
        assertTrue("handleAppVersion should echo sha256", server.contains("resp[\"sha256\"] = strings.ToLower"))

        val release = readProjectFile("scripts/release.ps1")
        assertTrue("release.ps1 should write sha256 into manifest", release.contains("sha256      = \$androidHash"))
        assertTrue("release.ps1 should hash the apk", release.contains("Get-FileHash -LiteralPath \$androidArtifact -Algorithm SHA256"))
    }

    @Test
    fun `client verifies hash and blocks downgrade`() {
        val act = readProjectFile("android/app/src/main/java/com/linnaspro/app/VersionCheckActivity.kt")
        val dl = readProjectFile("android/app/src/main/java/com/linnaspro/app/ui/version/UpdateDownloader.kt")
        assertTrue("download should verify sha256", dl.contains("UpdateIntegrity.sha256Hex(out)"))
        assertTrue("mismatch should delete the file", dl.contains("R.string.vc_apk_hash_mismatch") && dl.contains("out.delete()"))
        assertTrue("install should block downgrade", act.contains("expected.code <= ui.localCode"))
        assertTrue("downgrade should toast", act.contains("R.string.vc_apk_downgrade_blocked"))

        val zh = readProjectFile("android/app/src/main/res/values/strings.xml")
        val en = readProjectFile("android/app/src/main/res/values-en/strings.xml")
        for (key in listOf("vc_apk_hash_mismatch", "vc_apk_downgrade_blocked")) {
            assertTrue("zh missing $key", zh.contains("name=\"$key\""))
            assertTrue("en missing $key", en.contains("name=\"$key\""))
        }
    }
}
