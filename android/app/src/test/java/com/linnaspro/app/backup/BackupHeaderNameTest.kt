package com.linnaspro.app.backup

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 请求头 `X-Device-Name` 的 ASCII 安全口径。
 *
 * 回归背景(1.9.71):设备管理里给本机起中文名后,别名被拼进 `X-Device-Name`,
 * OkHttp 对非 ASCII 头值直接抛 `IllegalArgumentException: Unexpected char 0x...`,
 * 表现是整个 App「连不上服务器」。这里锁死清洗规则,防止再走回展示名。
 */
class BackupHeaderNameTest {

    @Test
    fun `中文别名被替换成连字符而不是抛异常`() {
        assertEquals("Xiaomi 14", BackupConfig.sanitizeHeaderName("Xiaomi 14 客厅"))
    }

    @Test
    fun `纯中文会退化成空串`() {
        assertEquals("", BackupConfig.sanitizeHeaderName("客厅手机"))
    }

    @Test
    fun `emoji 与全角标点同样被清洗`() {
        assertEquals("Pixel-8", BackupConfig.sanitizeHeaderName("Pixel-8 😀"))
    }

    @Test
    fun `连续空白折叠成一个空格并去掉首尾`() {
        assertEquals("Redmi Note 12", BackupConfig.sanitizeHeaderName("  Redmi   Note   12  "))
    }

    @Test
    fun `超长名字截断到 60 个字符`() {
        val long = "A".repeat(200)
        assertEquals(60, BackupConfig.sanitizeHeaderName(long).length)
    }

    @Test
    fun `纯 ASCII 名字原样保留`() {
        assertEquals("Pixel 8 Pro", BackupConfig.sanitizeHeaderName("Pixel 8 Pro"))
    }
}
