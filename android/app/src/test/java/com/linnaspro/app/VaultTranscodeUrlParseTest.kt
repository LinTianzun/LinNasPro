package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 保险箱视频转码兜底的响应解析(Robolectric:裸 JVM 单测里 org.json 是 Android SDK
 * 的空壳,optString 会直接抛 "not mocked")。
 */
@RunWith(RobolectricTestRunner::class)
class VaultTranscodeUrlParseTest {

    @Test
    fun `export response yields the one shot temp url`() {
        assertEquals(
            "/api/temp?sid=abc123",
            vaultTempUrlFrom { """{"url":"/api/temp?sid=abc123","bytes":1024}""" },
        )
    }

    @Test
    fun `malformed response degrades to empty`() {
        assertEquals("", vaultTempUrlFrom { "<html>502 Bad Gateway</html>" })
    }
}
