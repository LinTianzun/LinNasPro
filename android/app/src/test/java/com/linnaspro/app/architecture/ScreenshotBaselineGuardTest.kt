package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 截图回归护栏（2.4.54）：Roborazzi 基线必须真的存在、真的在 CI 里比对。
 * 背景：2026-12-11 之前 `me.png` 已悄悄漂移（账号与安全 3→4 行），verify 一直红着没人发现；
 * 同时基线是**按操作系统**录的（字体栅格化不同），必须分目录。
 */
class ScreenshotBaselineGuardTest {

    private val app = File(".")
    private val windows = File("src/test/snapshots")
    private val linux = File("src/test/snapshots-linux")

    private fun pngNames(dir: File): Set<String> =
        dir.listFiles { f -> f.extension == "png" }?.map { it.name }?.toSet() ?: emptySet()

    @Test
    fun baselinesAreInTheRepo() {
        // 两个 OS 目录都要有基线（Windows 开发机 / Linux CI 各一套，不能只留一边）。
        for (dir in listOf(windows, linux)) {
            assertTrue("缺少基线目录 ${dir.path}", dir.isDirectory)
            val pngs = pngNames(dir)
            assertTrue("${dir.path} 截图基线少于 40 张（实际 ${pngs.size}），是否被误删或未提交", pngs.size >= 40)
            // 关键页面必须在
            for (name in listOf("me.png", "files.png", "home.png", "settings.png")) {
                assertTrue("${dir.path} 缺少基线 $name", File(dir, name).isFile)
            }
        }
    }

    @Test
    fun baselinesAreTheSameForBothOperatingSystems() {
        assertEquals(
            "Windows 与 Linux 的截图基线必须同名同数（OS 分目录但覆盖同一批界面）",
            pngNames(windows),
            pngNames(linux),
        )
    }

    @Test
    fun baselinesAreSplitPerOperatingSystem() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(
            "roborazzi 输出目录必须按 OS 分流（Windows 与 Linux 的字体栅格化不同）",
            gradle.contains("snapshots-linux") && gradle.contains("System.getProperty(\"os.name\")"),
        )
    }

    @Test
    fun ciRunsTheComparison() {
        val ci = File("../../.github/workflows/android-ci.yml")
        assertTrue("找不到 android-ci.yml", ci.isFile)
        val t = ci.readText()
        assertTrue("CI 必须在单测里跑 :app:verifyRoborazziDebug", t.contains(":app:verifyRoborazziDebug"))
        assertTrue("CI 必须比对 Linux 基线目录", t.contains("snapshots-linux"))
        assertFalse("Linux 基线入库后不得再保留自动录制 fallback", t.contains(":app:recordRoborazziDebug"))
        assertTrue(
            "缺 Linux 基线时必须 hard fail 并给出可操作的提示",
            t.contains("未发现 Linux 截图基线"),
        )
    }
}
