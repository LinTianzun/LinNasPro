package com.linnaspro.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
}