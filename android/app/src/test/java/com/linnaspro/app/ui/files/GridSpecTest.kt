package com.linnaspro.app.ui.files

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A-P2-6：网格规格纯函数的单测 —— 覆盖多组宽度与字体缩放（含 200%）。
 *
 * 保证「折叠屏 / 多窗口 / 大字体」的列数判定可回归：手机竖屏保持 2 列，
 * 宽窗随宽度增加列数，200% 大字体时列数减少、卡片变宽。
 */
class GridSpecTest {

    // --------------------------------------------- 手机竖屏（默认行为不变）
    @Test
    fun phonePortrait_keepsTwoColumns() {
        val spec = GridSpec.of(containerWidthDp = 360, fontScale = 1.0f, isMultiWindow = false)
        assertEquals(2, spec.columns)
        assertEquals(8.dp, spec.spacing)
    }

    @Test
    fun phoneWide_stillTwoColumns() {
        val spec = GridSpec.of(containerWidthDp = 599, fontScale = 1.0f, isMultiWindow = false)
        assertEquals(2, spec.columns)
    }

    // --------------------------------------------- 宽窗（折叠屏展开 / 多窗口 / 平板）
    @Test
    fun foldable_threeColumns() {
        val spec = GridSpec.of(containerWidthDp = 720, fontScale = 1.0f, isMultiWindow = true)
        assertEquals(3, spec.columns)
        assertEquals(10.dp, spec.spacing)
    }

    @Test
    fun wideTablet_fourColumns() {
        val spec = GridSpec.of(containerWidthDp = 900, fontScale = 1.0f, isMultiWindow = true)
        assertEquals(4, spec.columns)
    }

    @Test
    fun veryWide_fiveColumns() {
        val spec = GridSpec.of(containerWidthDp = 1200, fontScale = 1.0f, isMultiWindow = true)
        assertEquals(5, spec.columns)
    }

    @Test
    fun multiWindow_neverBelowPhone() {
        val spec = GridSpec.of(containerWidthDp = 320, fontScale = 1.0f, isMultiWindow = true)
        assertEquals(3, spec.columns)
    }

    // --------------------------------------------- 大字体（fontScale ≥ 1.5，含 200%）
    @Test
    fun largeFont_reducesColumns_onPhone() {
        val spec = GridSpec.of(containerWidthDp = 360, fontScale = 2.0f, isMultiWindow = false)
        // 手机 2 列 → 大字体仍至少 2 列（不塌到 1 列）
        assertEquals(2, spec.columns)
    }

    @Test
    fun largeFont_reducesColumns_onFoldable() {
        val spec = GridSpec.of(containerWidthDp = 720, fontScale = 2.0f, isMultiWindow = true)
        // 3 列 → 大字体 2 列（卡片更宽，文字有空间）
        assertEquals(2, spec.columns)
    }

    @Test
    fun largeFont_reducesColumns_onTablet() {
        val spec = GridSpec.of(containerWidthDp = 900, fontScale = 2.0f, isMultiWindow = true)
        // 4 列 → 大字体 3 列
        assertEquals(3, spec.columns)
    }

    @Test
    fun largeFont_neverBelowTwoColumns() {
        val spec = GridSpec.of(containerWidthDp = 1200, fontScale = 2.0f, isMultiWindow = true)
        // 5 列 → 大字体 4 列
        assertEquals(4, spec.columns)
    }

    @Test
    fun largeFont_thresholdAt150() {
        val at150 = GridSpec.of(containerWidthDp = 720, fontScale = 1.5f, isMultiWindow = true)
        val below150 = GridSpec.of(containerWidthDp = 720, fontScale = 1.4f, isMultiWindow = true)
        assertEquals(2, at150.columns)
        assertEquals(3, below150.columns)
    }

    // --------------------------------------------- 边界与健壮性
    @Test
    fun negativeWidth_clampsToPhone() {
        val spec = GridSpec.of(containerWidthDp = -100, fontScale = 1.0f, isMultiWindow = false)
        assertEquals(2, spec.columns)
    }

    @Test
    fun zeroFontScale_clampsToOne() {
        val spec = GridSpec.of(containerWidthDp = 360, fontScale = 0f, isMultiWindow = false)
        assertEquals(2, spec.columns)
    }

    @Test
    fun cardMinWidth_alwaysPositive() {
        for (width in listOf(320, 360, 599, 600, 720, 840, 900, 1080, 1200)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                val spec = GridSpec.of(width, scale, isMultiWindow = width >= 600)
                assert(spec.cardMinWidth.value > 0f) {
                    "cardMinWidth 必须为正：width=$width scale=$scale"
                }
                assert(spec.columns >= 2) {
                    "columns 不得低于 2：width=$width scale=$scale"
                }
            }
        }
    }
}
