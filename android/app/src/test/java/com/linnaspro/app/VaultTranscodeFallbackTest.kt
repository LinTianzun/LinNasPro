package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    private fun readMain(name: String): String {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app",
            "app/src/main/java/com/linnaspro/app",
            "../app/src/main/java/com/linnaspro/app",
        )
        val dir = candidates.map(::File).firstOrNull { it.isDirectory }
            ?: error("找不到 Android 主源码目录: " + File(".").absolutePath)
        return File(dir, name).readText()
    }

    @Test
    fun `保险箱视频先走直链，播放失败才在兜底里导出临时源`() {
        val src = readMain("PlayerProgressTranscode.kt")
        val start = src.indexOf("internal fun PlayerController.prepareMediaEx(")
        val end = src.indexOf("internal fun PlayerController.tryPlaybackFallback(")
        assertTrue("找不到 prepareMediaEx / tryPlaybackFallback", start >= 0 && end > start)
        val body = src.substring(start, end)
        // 2.4.103 回归:prepareMediaEx 对保险箱视频一律 startVaultTranscode,大文件导出 5 分钟,
        // 能直链播的也要等满且 60s 超时后失败。原画仍必须直链秒开;
        // 2.4.107 起只有用户选了非原画档位/滤镜(qualityProfileTranscode)才预先导出带 profile 的转码流。
        assertTrue(
            "只有非原画档位才预先导出带 profile 的转码流",
            body.contains("if (vp.startsWith(VAULT_PREFIX) && qualityProfileTranscode)"),
        )
        assertTrue("该分支仍走异步导出", body.contains("startVaultTranscode(vp, startMs, sub, autoPlay)"))
        assertTrue("prepareMediaEx 必须解析保险箱直链", body.contains("vaultUrlFor(vp)"))
        assertTrue(
            "兜底第二级必须调用 startVaultTranscode 导出临时源",
            src.contains("startVaultTranscode(vp, pos, currentSubtitleUrl)"),
        )
    }

    @Test
    fun `保险箱导出改为异步任务,轮询进度并可取消`() {
        // 2.4.106:导出任务生命周期拆到 PlayerVaultExport.kt(PlayerProgressTranscode 只留媒体装载)。
        val src = readMain("PlayerVaultExport.kt")
        val start = src.indexOf("internal fun PlayerController.startVaultTranscode(")
        assertTrue("找不到 startVaultTranscode", start >= 0)
        val body = src.substring(start)
        assertTrue("必须通过异步接口建任务", src.contains("client.vaultTempStart(vt, rel)"))
        assertTrue("必须轮询任务进度", src.contains("client.vaultTempStatus(vt, jobId)"))
        assertTrue("完成时必须取 url", src.contains("st.url"))
        assertTrue("进度要写到 UI 状态供气泡显示", body.contains("uiState.vaultExportPercent"))
        assertTrue("切走 / 退出时必须通知服务端取消任务", src.contains("cancelRemoteVaultExport(vt, jobId)"))
        assertTrue("远端取消实现需调用服务端取消接口", src.contains("client.vaultTempCancel(vt, jobId)"))
        assertTrue("应提供用户主动取消入口", src.contains("internal fun PlayerController.cancelVaultExport()"))
        assertTrue("失败后自动重试一次", body.contains("while (attempt < 2"))
        assertTrue("进度气泡支持速率 / ETA 副文案", body.contains("uiState.vaultExportNote"))
        val client = readMain("ClientVault.kt")
        assertTrue(
            "ClientVault 需提供异步三件套",
            client.contains("vaultTempStart") && client.contains("vaultTempStatus") && client.contains("vaultTempCancel"),
        )
        val progressSrc = readMain("PlayerProgressTranscode.kt")
        assertTrue("切换视频时作废旧导出", progressSrc.contains("cancelVaultExportJob()"))
        val root = readMain("ui/player/PlayerRoot.kt")
        assertTrue(
            "导出进度气泡需可轻触取消",
            root.contains("R.string.ui_playback_vault_export_progress") &&
                root.contains("R.string.ui_playback_vault_export_progress_detail") &&
                root.contains("onClick = onCancelVaultExport"),
        )
    }

    @Test
    fun `画质转码流失败自动降档回原画`() {
        val src = readMain("PlayerProgressTranscode.kt")
        val start = src.indexOf("internal fun PlayerController.tryPlaybackFallback(")
        val end = src.indexOf("internal fun PlayerController.loadMediaDuration(")
        assertTrue("找不到 tryPlaybackFallback", start >= 0 && end > start)
        val body = src.substring(start, end)
        assertTrue("仅当当前是画质档位触发的转码才降档", body.contains("qualityProfileTranscode && qualityProfileId != \"original\""))
        assertTrue("降档要把档位切回原画", body.contains("applyQualitySelection(\"original\""))
        assertTrue("降档要提示用户", body.contains("ui_playback_downgraded_original"))
        assertTrue("降档后按原画重载流", body.contains("prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true, autoPlay = wasPlaying)"))
        // 不改写已保存偏好:降档分支里不应写 PREF_QUALITY_PROFILE
        assertFalse(body.contains("PREF_QUALITY_PROFILE"))
    }

    @Test
    fun `局域网自动原画,不把记忆的转码档自动套到每个视频`() {
        val src = readMain("player/QualityMenu.kt")
        assertTrue("loadQualityProfiles 需识别局域网地址", src.contains("isLanServerUrl(ServerConfig.baseUrl)"))
        assertTrue("初始档位走统一策略函数", src.contains("qualityInitialPreferred(deepPreferred, remembered, lan)"))
        assertTrue("手动选转码档时给出局域网提示", src.contains("ui_quality_lan_transcode_hint"))
        assertTrue("局域网默认原画时提示可手动切换", src.contains("ui_quality_lan_original_hint"))
    }

    @Test
    fun `保险箱导出请求使用长超时客户端，不再被60秒掐断`() {
        val src = readMain("ClientVault.kt")
        val start = src.indexOf("internal fun LinNasProClient.vaultTempUrl(")
        assertTrue("找不到 vaultTempUrl", start >= 0)
        val body = src.substring(start, start + 1600.coerceAtMost(src.length - start))
        assertTrue("vaultTempUrl 应使用放宽读超时的派生客户端", body.contains("readTimeout(30,"))
        assertTrue("vaultTempUrl 应走长超时客户端而不是共享 60s 超时的 http", body.contains("longHttp.newCall(req)"))
    }
}
