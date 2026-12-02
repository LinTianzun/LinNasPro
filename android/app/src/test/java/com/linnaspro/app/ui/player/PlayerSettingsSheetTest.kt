package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放设置(1.8.65)的纯逻辑:选集搜索命中、快进步长映射、灵敏度 / 字幕档位取值。
 * 这些值同时被竖屏卡片与横屏面板使用,单测固定住避免两处漂移。
 */
class PlayerSettingsSheetTest {

    private val episodes = listOf(
        "/lib1/anime/ep01.mp4" to "超超超超超喜欢你的100个女朋友-简中-01.mp4",
        "/lib1/anime/ep02.mp4" to "超超超超超喜欢你的100个女朋友-简中-02.mp4",
        "/lib1/movie/Interstellar.mkv" to "Interstellar.2014.1080p.mkv",
    )

    @Test
    fun `空查询返回全部下标且顺序不变`() {
        assertEquals(listOf(0, 1, 2), searchEpisodes(episodes, ""))
        assertEquals(listOf(0, 1, 2), searchEpisodes(episodes, "   "))
    }

    @Test
    fun `按名称匹配忽略大小写且返回原下标`() {
        assertEquals(listOf(2), searchEpisodes(episodes, "inter"))
        assertEquals(listOf(2), searchEpisodes(episodes, "INTERSTELLAR"))
        assertEquals(2, searchEpisodes(episodes, "2014").first())
    }

    @Test
    fun `按路径也能命中并支持数字过滤`() {
        assertEquals(listOf(0, 1), searchEpisodes(episodes, "anime"))
        assertEquals(listOf(1), searchEpisodes(episodes, "02"))
    }

    @Test
    fun `没有命中时返回空列表`() {
        assertTrue(searchEpisodes(episodes, "不存在的集数").isEmpty())
    }

    @Test
    fun `步长索引与候选一一对应,异常值回落到十秒`() {
        assertEquals(0, seekStepIndex(5))
        assertEquals(1, seekStepIndex(10))
        assertEquals(2, seekStepIndex(15))
        assertEquals(3, seekStepIndex(30))
        assertEquals(1, seekStepIndex(7))
        assertEquals(listOf("5 秒", "10 秒", "15 秒", "30 秒"), seekStepOptions())
    }

    @Test
    fun `灵敏度倍率随档位递增`() {
        assertEquals(0.6f, GESTURE_SENS_FACTORS[0], 0.0001f)
        assertEquals(1f, GESTURE_SENS_FACTORS[1], 0.0001f)
        assertEquals(1.6f, GESTURE_SENS_FACTORS[2], 0.0001f)
        assertTrue(GESTURE_SENS_FACTORS.zipWithNext { a, b -> b > a }.all { it })
    }

    @Test
    fun `字幕字号随档位递增且落在合理区间`() {
        assertTrue(SUBTITLE_SCALE_FRACTIONS.zipWithNext { a, b -> b > a }.all { it })
        assertTrue(SUBTITLE_SCALE_FRACTIONS.first() > 0.02f)
        assertTrue(SUBTITLE_SCALE_FRACTIONS.last() < 0.08f)
    }

    @Test
    fun `档位越界回落到默认档`() {
        assertEquals(1, clampSettingIndex(9, 3, 1))
        assertEquals(1, clampSettingIndex(-1, 3, 1))
        assertEquals(0, clampSettingIndex(0, 3, 1))
        // size 为 0 时不能让 coerceIn 抛异常
        assertEquals(0, clampSettingIndex(5, 0, 1))
    }
}
