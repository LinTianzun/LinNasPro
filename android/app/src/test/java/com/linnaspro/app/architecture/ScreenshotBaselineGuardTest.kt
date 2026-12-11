package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 截图回归护栏（2.4.54）：Roborazzi 基线必须真的存在、真的在 CI 里比对。
 * 背景：2026-12-11 之前 `me.png` 已悄悄漂移（账号与安全 3→4 行），verify 一直红着没人发现；
 * 同时基线是**按操作系统**录的（字体栅格化不同），必须分目录。
 */
class ScreenshotBaselineGuardTest {

    private val app = File(".")

    @Test
    fun baselinesAreInTheRepo() {
        val dir = File("src/test/snapshots")
        assertTrue("缺少基线目录 src/test/snapshots", dir.isDirectory)
        val pngs = dir.listFiles { f -> f.extension == "png" } ?: emptyArray()
        assertTrue("截图基线少于 40 张（实际 ${pngs.size}），是否被误删或未提交", pngs.size >= 40)
        // 关键页面必须在
        for (name in listOf("me.png", "files.png", "home.png", "settings.png")) {
            assertTrue("缺少基线 $name", File(dir, name).isFile)
        }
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
        assertTrue(
            "比对失败时要给出可操作的提示（下载 Linux 基线或看 diff）",
            t.contains("roborazzi-linux-baselines"),
        )
    }
}
