package com.linnaspro.app.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 生成启动 + 三个主 Tab 的 Baseline Profile。需要真机(API 33+),关锁屏。 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(packageName = "com.linnaspro.app") {
        pressHome()
        startActivityAndWait()
        val device = UiDevice.getInstance(instrumentation)
        // 首页 → 媒体 → 传输，各滚一次，覆盖 LazyGrid/LazyColumn 的组合路径。
        listOf("媒体", "传输", "我的").forEach { tab ->
            device.findObject(By.text(tab))?.click()
            device.waitForIdle()
            device.swipe(540, 1600, 540, 600, 12)
            device.waitForIdle()
        }
    }
}
