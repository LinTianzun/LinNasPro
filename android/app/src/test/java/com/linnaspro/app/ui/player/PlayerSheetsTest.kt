package com.linnaspro.app.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 「更多」面板的纯逻辑:定时关闭选中段推导、自定义段文案、倍速文案。
 * 这些值与改造前的 XML 版逐字一致,单测固定住以免 Compose 化时悄悄漂移。
 */
class PlayerSheetsTest {

    @Test
    fun `定时关闭的预设分钟映射到对应分段`() {
        assertEquals(0, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 0))
        assertEquals(1, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 15))
        assertEquals(2, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 30))
        assertEquals(3, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 60))
    }

    @Test
    fun `任意自定义分钟数落在自定义段`() {
        assertEquals(4, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 1))
        assertEquals(4, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 45))
        assertEquals(4, sleepSegmentIndex(sleepAtEnd = false, sleepMinutes = 1439))
    }

    @Test
    fun `播完本集时没有分段被选中`() {
        assertEquals(-1, sleepSegmentIndex(sleepAtEnd = true, sleepMinutes = 0))
        assertEquals(-1, sleepSegmentIndex(sleepAtEnd = true, sleepMinutes = 30))
    }

    @Test
    fun `选中自定义段时文案显示已选时长`() {
        assertEquals("1:15", sleepCustomLabel("自定义", segIndex = 4, sleepMinutes = 75))
        assertEquals("0:05", sleepCustomLabel("自定义", segIndex = 4, sleepMinutes = 5))
        assertEquals("23:59", sleepCustomLabel("自定义", segIndex = 4, sleepMinutes = 1439))
    }

    @Test
    fun `未选中自定义段时文案回到默认`() {
        assertEquals("自定义", sleepCustomLabel("自定义", segIndex = 0, sleepMinutes = 75))
        assertEquals("自定义", sleepCustomLabel("自定义", segIndex = 3, sleepMinutes = 60))
        assertEquals("自定义", sleepCustomLabel("自定义", segIndex = -1, sleepMinutes = 30))
    }

    @Test
    fun `倍速文案保留小数且去掉尾随零`() {
        assertEquals("1.0x", speedLabel(1.0f))
        assertEquals("2.0x", speedLabel(2.0f))
        assertEquals("0.50x", speedLabel(0.5f))
        assertEquals("0.75x", speedLabel(0.75f))
        assertEquals("1.25x", speedLabel(1.25f))
        assertEquals("1.50x", speedLabel(1.5f))
    }
}
