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

    @Test
    fun `async job snapshot parses progress and url`() {
        val running = parseVaultTempJob("""{"id":"job1","state":"running","done":45,"total":100,"percent":45}""")
        assertEquals("job1", running.id)
        assertEquals("running", running.state)
        assertEquals(true, running.isActive)
        assertEquals(false, running.isDone)
        assertEquals(45, running.percent)
        assertEquals(45L, running.done)
        assertEquals(100L, running.total)

        val done = parseVaultTempJob(
            """{"id":"job1","state":"done","percent":100,"url":"/api/temp?sid=abc","bytes":1024}""",
        )
        assertEquals(true, done.isDone)
        assertEquals("/api/temp?sid=abc", done.url)
        assertEquals(1024L, done.bytes)
        assertEquals(100, done.percent)

        val failed = parseVaultTempJob("""{"id":"job1","state":"failed","error":"boom"}""")
        assertEquals(true, failed.isFailed)
        assertEquals("boom", failed.error)
        assertEquals(false, failed.isActive)
    }

    @Test
    fun `malformed async snapshot is inert`() {
        val bad = parseVaultTempJob("<html>502</html>")
        assertEquals("", bad.id)
        assertEquals(false, bad.isActive)
        assertEquals(false, bad.isDone)
        assertEquals(false, bad.isFailed)
        // percent 越界夹到 0..100
        assertEquals(100, parseVaultTempJob("""{"state":"running","percent":250}""").percent)
        assertEquals(0, parseVaultTempJob("""{"state":"running","percent":-3}""").percent)
    }
}
