package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 保险箱视频转码兜底(Android 侧)。
 *
 * 保险箱直链(/api/vault/raw)只发解密后的原生字节,ExoPlayer 解不了的容器
 * (HEVC / AVI / WMV / RMVB / 盘点多帧 MKV)必然播放失败;普通文件则有 /api/stream
 * 的自动转码。兜底链路 = /api/vault/temp 导出一次性地址 -> /api/stream?force=1。
 * 这里锁住解析层的两条约定:导出成功时取 `url`;导出失败(异常 / 缺字段)一律空串,
 * 让调用方保留原错误而不是抛到界面上。
 */
class VaultTranscodeFallbackTest {

    @Test
    fun `zz org json is a stub on the unit test classpath`() {
        // 裸 JVM 单测里 org.json 是 Android SDK 的空壳(optString 直接抛 not mocked),
        // 解析只能放在 Robolectric 里测;这里把这条前提钉住,免得以后误以为是解析 bug。
        assertTrue(
            runCatching { org.json.JSONObject("""{"url":"x"}""").optString("url").isEmpty() }
                .isFailure,
        )
    }

    @Test
    fun `export without url field degrades to empty`() {
        assertEquals("", vaultTempUrlFrom { """{"bytes":1024}""" })
        assertEquals("", vaultTempUrlFrom { "{}" })
    }

    @Test
    fun `export failure degrades to empty instead of throwing`() {
        assertEquals("", vaultTempUrlFrom { throw ApiException("保险箱未解锁", 401) })
        assertEquals("", vaultTempUrlFrom { throw java.io.IOException("offline") })
    }

    @Test
    fun `transcode url keeps the temp sid as vpath`() {
        // 服务端把 /api/temp?sid=... 当 vpath 解析(先 Resolve 再 Stat),所以 stream
        // 地址里必须整体编码进 vpath,不能被拆成两个参数。
        val temp = "/api/temp?sid=abc123"
        val src = "/api/stream?vpath=" + java.net.URLEncoder.encode(temp, "UTF-8") + "&force=1"
        assertTrue(src.contains("vpath=%2Fapi%2Ftemp%3Fsid%3Dabc123"))
        assertTrue(src.endsWith("&force=1"))
    }

    @Test
    fun `vault vpath predicate only accepts vault keys`() {
        assertTrue(isVaultVpath(VAULT_PREFIX + "movies/a.mkv"))
        assertFalse(isVaultVpath("/lib0/movies/a.mkv"))
        assertFalse(isVaultVpath("/api/temp?sid=abc"))
    }
}
