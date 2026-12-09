package com.linnaspro.app.ui.player

import android.content.SharedPreferences

/**
 * 播放器「播放设置」三件事:C③ 从 `PlayerController` 抽出的持久化与钳制。
 *
 * 四个档位都落 `linnas_ui` 的 `player_seek_step` / `player_gesture_sens` / `player_subtitle_scale` /
 * `player_subtitle_bg`,下次进播放页自动恢复。真正作用到播放器(字幕字号 / 字幕底)与 View 的部分仍留在控制器。
 */
internal class PlayerSettingsStore(private val prefs: SharedPreferences) {

    /** 快进/快退步长(秒)。 */
    var seekStepSec = DEFAULT_SEEK_STEP
        private set

    /** 手势灵敏度档位(0 低 / 1 中 / 2 高)。 */
    var gestureSens = DEFAULT_INDEX
        private set

    /** 字幕字号档位(0 小 / 1 中 / 2 大)。 */
    var subtitleScale = DEFAULT_INDEX
        private set

    /** 字幕背景档位(0 无底 / 1 半透明 / 2 实底)。 */
    var subtitleBg = DEFAULT_BG
        private set

    /** 亮度手势灵敏度档位(0 低 / 1 中 / 2 高);与音量各自独立,避免「调音量顺手、调亮度太冲」。 */
    var brightSens = DEFAULT_INDEX
        private set

    /** 长按临时倍速档位(0 1.5x / 1 2x / 2 3x / 3 4x)。 */
    var longPressIdx = DEFAULT_LONG_PRESS
        private set

    /** 手势灵敏度倍率:音量 / 亮度上下滑动的换算系数。 */
    val sensFactor: Float
        get() = GESTURE_SENS_FACTORS[clampSettingIndex(gestureSens, GESTURE_SENS_FACTORS.size, DEFAULT_INDEX)]

    /** 亮度手势倍率:与 [sensFactor] 分离,只作用于亮度。 */
    val brightFactor: Float
        get() = GESTURE_SENS_FACTORS[clampSettingIndex(brightSens, GESTURE_SENS_FACTORS.size, DEFAULT_INDEX)]

    /** 长按临时倍速的倍率(1.5 / 2 / 3 / 4)。 */
    val longPressFactor: Float
        get() = LONG_PRESS_SPEED_FACTORS[clampSettingIndex(longPressIdx, LONG_PRESS_SPEED_FACTORS.size, DEFAULT_LONG_PRESS)]

    /** 字幕字号占屏幕高度的比例,传给 `SubtitleView.setFractionalTextSize`。 */
    val subtitleFraction: Float
        get() = SUBTITLE_SCALE_FRACTIONS[clampSettingIndex(subtitleScale, SUBTITLE_SCALE_FRACTIONS.size, DEFAULT_INDEX)]

    /** 进入播放页时读取上次的选择(只读状态,不写回)。 */
    fun load() {
        seekStepSec = prefs.getInt(KEY_SEEK_STEP, DEFAULT_SEEK_STEP)
        gestureSens = clampSettingIndex(prefs.getInt(KEY_GESTURE_SENS, DEFAULT_INDEX), GESTURE_SENS_OPTIONS.size, DEFAULT_INDEX)
        subtitleScale = clampSettingIndex(prefs.getInt(KEY_SUBTITLE_SCALE, DEFAULT_INDEX), SUBTITLE_SCALE_OPTIONS.size, DEFAULT_INDEX)
        subtitleBg = clampSettingIndex(prefs.getInt(KEY_SUBTITLE_BG, DEFAULT_BG), SUBTITLE_BG_OPTIONS.size, DEFAULT_BG)
        brightSens = clampSettingIndex(prefs.getInt(KEY_BRIGHT_SENS, DEFAULT_INDEX), GESTURE_SENS_OPTIONS.size, DEFAULT_INDEX)
        longPressIdx = clampSettingIndex(prefs.getInt(KEY_LONG_PRESS, DEFAULT_LONG_PRESS), LONG_PRESS_SPEED_FACTORS.size, DEFAULT_LONG_PRESS)
    }

    /** 步长:只接受预设档位,越界回落到 10 秒。 */
    fun setSeekStep(sec: Int, persist: Boolean): Int {
        seekStepSec = if (sec in SEEK_STEP_SECONDS) sec else DEFAULT_SEEK_STEP
        if (persist) prefs.edit().putInt(KEY_SEEK_STEP, seekStepSec).apply()
        return seekStepSec
    }

    fun setGestureSens(index: Int, persist: Boolean): Int {
        gestureSens = clampSettingIndex(index, GESTURE_SENS_OPTIONS.size, DEFAULT_INDEX)
        if (persist) prefs.edit().putInt(KEY_GESTURE_SENS, gestureSens).apply()
        return gestureSens
    }

    fun setSubtitleBg(index: Int, persist: Boolean): Int {
        subtitleBg = clampSettingIndex(index, SUBTITLE_BG_OPTIONS.size, DEFAULT_BG)
        if (persist) prefs.edit().putInt(KEY_SUBTITLE_BG, subtitleBg).apply()
        return subtitleBg
    }

    fun setBrightSens(index: Int, persist: Boolean): Int {
        brightSens = clampSettingIndex(index, GESTURE_SENS_OPTIONS.size, DEFAULT_INDEX)
        if (persist) prefs.edit().putInt(KEY_BRIGHT_SENS, brightSens).apply()
        return brightSens
    }

    fun setLongPressIdx(index: Int, persist: Boolean): Int {
        longPressIdx = clampSettingIndex(index, LONG_PRESS_SPEED_FACTORS.size, DEFAULT_LONG_PRESS)
        if (persist) prefs.edit().putInt(KEY_LONG_PRESS, longPressIdx).apply()
        return longPressIdx
    }

    fun setSubtitleScale(index: Int, persist: Boolean): Int {
        subtitleScale = clampSettingIndex(index, SUBTITLE_SCALE_OPTIONS.size, DEFAULT_INDEX)
        if (persist) prefs.edit().putInt(KEY_SUBTITLE_SCALE, subtitleScale).apply()
        return subtitleScale
    }

    companion object {
        const val KEY_SEEK_STEP = "player_seek_step"
        const val KEY_GESTURE_SENS = "player_gesture_sens"
        const val KEY_SUBTITLE_SCALE = "player_subtitle_scale"
        const val KEY_SUBTITLE_BG = "player_subtitle_bg"
        const val KEY_BRIGHT_SENS = "player_brightness_sens"
        const val KEY_LONG_PRESS = "player_longpress_speed"
        const val DEFAULT_SEEK_STEP = 10
        const val DEFAULT_INDEX = 1
        const val DEFAULT_BG = 1
        const val DEFAULT_LONG_PRESS = 1
    }
}
