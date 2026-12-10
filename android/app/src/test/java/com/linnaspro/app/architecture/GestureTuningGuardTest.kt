package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 播放器手势「自定义档位」防回潮:
 *  1. 长按临时倍速必须读设置档位,不能写死 2f;
 *  2. 亮度手势必须用自己的灵敏度,不能和音量共用一个系数;
 *  3. 两个新档位必须持久化(键名固定),且中英文案都在。
 */
class GestureTuningGuardTest {

    private fun src(rel: String): String = File(rel).readText(Charsets.UTF_8)

    private val root = "src/main"

    @Test
    fun longPressSpeedComesFromSettingsNotLiteral() {
        // 第三批拆分后手势装配搬到 PlayerGestureAndError.kt：两文件合并校验
        val ctrl = src("$root/java/com/linnaspro/app/PlayerController.kt") + "\n" +
            src("$root/java/com/linnaspro/app/PlayerGestureAndError.kt")
        assertTrue("长按倍速必须读设置档位", ctrl.contains("settings.longPressFactor"))
        assertFalse(
            "长按倍速不得再写死 2f",
            Regex("""setPlaybackSpeed\(2f\)""").containsMatchIn(ctrl),
        )
    }

    @Test
    fun brightnessUsesItsOwnSensitivity() {
        val g = src("$root/java/com/linnaspro/app/ui/player/PlayerGestureController.kt")
        assertTrue("亮度手势必须有自己的灵敏度回调", g.contains("brightSensitivity"))
        // 亮度那一行不能再用共用的 sensitivity()
        val line = g.lines().first { it.contains("brightnessTarget(") }
        assertTrue("brightnessTarget 必须传 brightSensitivity()", line.contains("brightSensitivity()"))
        assertFalse("亮度不得回退到音量灵敏度", line.contains("sensitivity())") && !line.contains("brightSensitivity())"))
    }

    @Test
    fun newTiersArePersisted() {
        val store = src("$root/java/com/linnaspro/app/ui/player/PlayerSettingsStore.kt")
        assertTrue("亮度灵敏度必须有持久化键", store.contains("KEY_BRIGHT_SENS"))
        assertTrue("长按倍速必须有持久化键", store.contains("KEY_LONG_PRESS"))
        assertTrue(store.contains("fun setBrightSens(") && store.contains("fun setLongPressIdx("))
    }

    @Test
    fun stringsExistInBothLocales() {
        for (loc in listOf("values", "values-en")) {
            val xml = src("$root/res/$loc/strings.xml")
            assertTrue("$loc 缺亮度灵敏度标题", xml.contains("name=\"player_settings_bright_sens\""))
            assertTrue("$loc 缺长按倍速标题", xml.contains("name=\"player_settings_longpress\""))
        }
    }
}
