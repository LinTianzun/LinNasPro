package com.linnaspro.app.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 保险箱多选上传 / 上传并发数守卫(2026-12-12 反馈):
 *
 * 1. 多选上传必须**逐个文件** try/catch —— 以前整批共用一个 try,第一个文件抛异常
 *    后面的文件就全不传了(用户看到「只成功第一个」)。
 * 2. 并行上传数必须来自服务端传输策略 `maxUploads`(1..16),不能再写死常量。
 */
class VaultMultiUploadGuardTest {

    private fun kotlinSource(rel: String): String? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val f = File(dir, "$candidate/$rel")
                if (f.isFile) return f.readText()
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    @Test
    fun `保险箱多选上传逐个文件隔离失败`() {
        val s = kotlinSource("java/com/linnaspro/app/VaultActivity.kt")
        assertTrue("找不到 VaultActivity.kt", s != null)
        val loop = s!!.substringAfter("OpenMultipleDocuments())").substringBefore("override fun onCreate")
        assertTrue("循环里必须有逐文件的 catch", loop.contains("catch (e: Exception)"))
        assertTrue("取消异常必须重新抛出,不能被当成普通失败", loop.contains("CancellationException"))
        assertTrue("成功数按实际成功个数提示", loop.contains("vault_uploaded_count, ok"))
    }

    @Test
    fun `上传并发数来自服务端设置而非写死`() {
        val up = kotlinSource("java/com/linnaspro/app/upload/UploadService.kt")
        assertTrue("找不到 UploadService.kt", up != null)
        assertTrue(up!!.contains("PREF_MAX_UPLOADS"))
        assertTrue(up.contains("fun concurrency()"))
        assertFalse("并行数不能再写死成固定 Semaphore", up.contains("Semaphore(2)"))
    }
}
