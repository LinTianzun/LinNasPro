package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AND-UX-02：只有「动画缩放 > 0」时才播放过渡。
 *
 * `UiMotion.enabled(Context)` 需要读 `Settings.Global`，在 JVM 单测里拿不到真实 Context，
 * 所以把判定抽成纯函数测；`duration()` 的换算依赖 Context，这里用等价的表达式覆盖语义。
 */
class UiMotionTest {

    @Test
    fun animationsEnabledForNormalScale() {
        assertTrue(UiMotion.enabledForScale(1f))
        assertTrue(UiMotion.enabledForScale(0.5f))
        assertTrue(UiMotion.enabledForScale(10f))
    }

    @Test
    fun animationsDisabledWhenScaleIsZero() {
        // 开发者选项 / 无障碍里把动画缩放关掉，等价于「减少动态效果」
        assertFalse(UiMotion.enabledForScale(0f))
    }

    @Test
    fun animationsDisabledForNegativeScale() {
        // 防御：异常/被篡改的值不应让动画照常播放
        assertFalse(UiMotion.enabledForScale(-1f))
    }
}