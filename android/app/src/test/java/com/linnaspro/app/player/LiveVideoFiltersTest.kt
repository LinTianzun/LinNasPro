package com.linnaspro.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 本地实时滤镜纯逻辑:中性参数不产生矩阵,改任一滑杆/预设都会产生非恒等矩阵。 */
class LiveVideoFiltersTest {
    @Test fun neutralParamsProduceNoMatrix() {
        assertNull(buildLiveFilterMatrix(defaultFilterParams()))
        assertNull(buildLiveFilterMatrix(null))
        assertFalse(hasActiveFilterParams(defaultFilterParams()))
    }

    @Test fun presetAndSliderProduceMatrix() {
        val preset = FILTER_PRESETS.first { it.id == "vivid" }
        val pm = presetFilterParams(preset)
        val matrix = buildLiveFilterMatrix(pm)
        assertNotNull(matrix)
        assertTrue(hasActiveFilterParams(pm))
        // 亮度倍率变化会体现在对角线元素
        val bright = filterParamsWith(defaultFilterParams(), FilterKind.BRIGHTNESS, 1.5)
        val bm = buildLiveFilterMatrix(bright)
        assertNotNull(bm)
        assertTrue(bm!![0] > 1.4f)
        // 灰度参数会压低通道差异(非对角线项应接近亮度权重)
        val gray = filterParamsWith(defaultFilterParams(), FilterKind.GRAYSCALE, 1.0)
        val gm = buildLiveFilterMatrix(gray)!!
        assertTrue(kotlin.math.abs(gm[0] - gm[1]) < 0.01f)
    }

    @Test fun blurOnlyStillCountsAsActive() {
        val blur = filterParamsWith(defaultFilterParams(), FilterKind.BLUR, 4.0)
        assertTrue(hasActiveFilterParams(blur))
        // 只有模糊时没有色彩矩阵,但 effect 列表应有 GaussianBlur
        assertNull(buildLiveFilterMatrix(blur))
    }

    @Test fun videoPipelineErrorHeuristicMatchesDecoderAndFrameErrors() {
        assertTrue(isLikelyVideoPipelineErrorName("ERROR_CODE_DECODER_INIT_FAILED"))
        assertTrue(isLikelyVideoPipelineErrorName("ERROR_CODE_DECODING_FAILED"))
        assertTrue(isLikelyVideoPipelineErrorName("ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED"))
        assertFalse(isLikelyVideoPipelineErrorName("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED"))
    }

    @Test fun streamSwitchSyncsEffectsBeforeSetMediaItemWithoutPostPrepareReapply() {
        val progress = File("../app/src/main/java/com/linnaspro/app/PlayerProgressTranscode.kt").readText()
        // 切流/重试不再在 prepare 之后重复 setVideoEffects(会在解码器重建瞬间重配 GPU 管线导致报错)
        assertFalse(progress.contains("applyLiveVideoEffects(immediate = true)\n    }"))
        assertTrue(progress.contains("syncLiveVideoEffectsBeforePrepare()"))
        // prepareMediaEx / reloadTranscode / prepareVaultTranscode 都在 setMediaItem 之前同步
        val prepareEx = progress.indexOf("internal fun PlayerController.prepareMediaEx(")
        val fallback = progress.indexOf("internal fun PlayerController.tryPlaybackFallback(")
        val body = progress.substring(prepareEx, fallback)
        val syncAt = body.lastIndexOf("syncLiveVideoEffectsBeforePrepare()")
        val setAt = body.lastIndexOf("p.setMediaItem(")
        assertTrue("prepareMediaEx 需在 setMediaItem 前同步滤镜", syncAt in 0 until setAt)
        // 出错兜底会关闭本地滤镜,避免死循环
        assertTrue(progress.contains("disableLocalFiltersForRecovery()"))
        assertTrue(progress.contains("isLikelyVideoPipelineError()"))
    }

    @Test fun firstSyncOnNewPlayerAlwaysSendsEffectsEvenWhenEmpty() {
        val src = File("../app/src/main/java/com/linnaspro/app/player/LiveVideoFilters.kt").readText()
        val start = src.indexOf("internal fun PlayerController.syncLiveVideoEffectsBeforePrepare(")
        val end = src.indexOf("internal fun PlayerController.disableLocalFiltersForRecovery(")
        assertTrue(start in 0 until end)
        val body = src.substring(start, end)
        // Media3 的 MediaCodecVideoRenderer 只在首次 onEnabled 时看到 videoEffects != null 才创建
        // VideoSink(GPU 效果管线),hasSetVideoSink 后不再创建;新播放器实例必须先无条件发一次
        // setVideoEffects(允许是空列表),不能因为当前没有滤镜就直接 return。
        assertTrue(body.contains("val initialized = liveEffectsPlayer === p"))
        val initAt = body.indexOf("if (!initialized)")
        assertTrue(initAt >= 0)
        assertFalse(body.contains("if (effects.isEmpty())"))
        val firstSet = body.indexOf("p.setVideoEffects(effects)", initAt)
        val firstReturn = body.indexOf("return", initAt)
        assertTrue("首次同步必须在 return 前下发 setVideoEffects", firstSet in initAt until firstReturn)
        // 同一播放器实例在状态一致且非强制时跳过重复下发(避免换流瞬间重配管线报错)。
        assertTrue(body.contains("if (!force && liveEffectsApplied == effects.isNotEmpty()) return"))
    }
}