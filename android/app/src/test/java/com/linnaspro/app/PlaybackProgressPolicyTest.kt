package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackProgressPolicyTest {
    @Test
    fun savesOnlyMeaningfulPositionsWithEnoughTimeRemaining() {
        assertFalse(PlaybackProgressPolicy.shouldSave("video", 9_999, 120_000))
        assertTrue(PlaybackProgressPolicy.shouldSave("video", 10_000, 120_000))
        assertTrue(PlaybackProgressPolicy.shouldSave("video", 90_000, 120_000))
        assertFalse(PlaybackProgressPolicy.shouldSave("video", 90_001, 120_000))
        assertFalse(PlaybackProgressPolicy.shouldSave("", 30_000, 120_000))
    }

    @Test
    fun ignoresInvalidOrNearlyFinishedResumePositions() {
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(-1, 120_000))
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(9_999, 120_000))
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(120_000, 120_000))
        assertEquals(0L, PlaybackProgressPolicy.resumePosition(90_001, 120_000))
        assertEquals(90_000L, PlaybackProgressPolicy.resumePosition(90_000, 120_000))
    }

    /**
     * 跨端共享契约向量(design/contracts.json)。Web 端 playerKit.test.ts 直接消费同一文件,
     * Android 镜像同一组 shouldSave 向量(单位换算:契约存秒,这里 *1000 转 ms)。
     * 改契约只改 design/contracts.json,两端测试同步生效 —— 保证 shouldSave 的 10s/30s 阈值不漂移。
     */
    @Test
    fun matchesSharedShouldSaveContractVectors() {
        val contracts = locateContractFile().readText()
        // 轻量解析:逐个抽取 sharedVectors.shouldSave.cases 里的 name/position/duration/expected。
        val cases = Regex("\"name\"\\s*:\\s*\"([^\"]+)\",\\s*\"position\"\\s*:\\s*(-?\\d+)," +
            "\\s*\"duration\"\\s*:\\s*(-?\\d+),\\s*\"expected\"\\s*:\\s*(true|false)")
            .findAll(contracts)
        assertTrue("未在 design/contracts.json 解析到 shouldSave 用例", cases.count() >= 1)
        for (m in cases) {
            val (name, posS, durS, expected) = m.destructured
            val posMs = posS.toLong() * 1000
            val durMs = durS.toLong() * 1000
            assertEquals(
                "契约用例 $name: shouldSave(\"video\", $posMs, $durMs)",
                expected.toBoolean(),
                PlaybackProgressPolicy.shouldSave("video", posMs, durMs),
            )
        }
    }

    /** 从测试工作目录向上定位仓库根的 design/contracts.json(Gradle 单测 cwd 不固定)。 */
    private fun locateContractFile(): java.io.File {
        var dir = java.io.File(System.getProperty("user.dir"))
        repeat(6) {
            val candidate = java.io.File(dir, "design/contracts.json")
            if (candidate.isFile) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        throw IllegalStateException("找不到 design/contracts.json(从 ${System.getProperty("user.dir")} 向上 6 层)")
    }
}
