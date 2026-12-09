package com.linnaspro.app.ui.player

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C③:播放设置的默认值、越界回落与持久化(用内存版 SharedPreferences 替身)。 */
class PlayerSettingsStoreTest {

    private fun store(prefs: MapPrefs = MapPrefs()) = prefs to PlayerSettingsStore(prefs)

    @Test
    fun defaultsMatchProductChoices() {
        val (_, s) = store()
        assertEquals(10, s.seekStepSec)
        assertEquals(1, s.gestureSens)
        assertEquals(1, s.subtitleScale)
        assertEquals(1f, s.sensFactor, 0.0001f)
    }

    @Test
    fun brightnessSensitivityIsIndependentOfVolume() {
        val (prefs, s) = store()
        // 体积默认同为「中」,把亮度调低不应影响音量倍率
        s.setBrightSens(0, persist = true)
        assertEquals(0.6f, s.brightFactor, 0.0001f)
        assertEquals(1f, s.sensFactor, 0.0001f)
        // 重新加载后仍然分离
        val s2 = PlayerSettingsStore(prefs)
        s2.load()
        assertEquals(0, s2.brightSens)
        assertEquals(0.6f, s2.brightFactor, 0.0001f)
        assertEquals(1, s2.gestureSens)
    }

    @Test
    fun longPressSpeedFactorPersistsAndClamps() {
        val (prefs, s) = store()
        assertEquals(2f, s.longPressFactor, 0.0001f) // 默认 2x
        assertEquals(3, s.setLongPressIdx(3, persist = true)) // 4x
        assertEquals(4f, s.longPressFactor, 0.0001f)
        // 越界回落到默认档
        assertEquals(1, s.setLongPressIdx(9, persist = true))
        assertEquals(2f, s.longPressFactor, 0.0001f)
        val s2 = PlayerSettingsStore(prefs)
        s2.load()
        assertEquals(1, s2.longPressIdx)
    }

    @Test
    fun outOfRangeFallsBackToDefaultAndPersists() {
        val (prefs, s) = store()
        s.setSeekStep(30, persist = true)
        s.setGestureSens(9, persist = true)
        s.setSubtitleScale(-4, persist = true)
        assertEquals(30, s.seekStepSec)
        assertEquals(1, s.gestureSens)      // 越界回落中档(clampSettingIndex 的 fallback 语义)
        assertEquals(1, s.subtitleScale)    // 负数同样回落中档
        assertEquals(30, prefs.getInt("player_seek_step", 0))
        assertEquals(1, prefs.getInt("player_gesture_sens", 0))
        assertEquals(1, prefs.getInt("player_subtitle_scale", 0))
    }

    @Test
    fun nonPresetStepFallsBackToTen() {
        val (_, s) = store()
        assertEquals(10, s.setSeekStep(7, persist = false))
        assertEquals(1.0f, s.sensFactor, 0.0001f)
    }

    @Test
    fun loadRestoresPersistedValues() {
        val prefs = MapPrefs()
        prefs.edit().putInt("player_seek_step", 15).putInt("player_gesture_sens", 0)
            .putInt("player_subtitle_scale", 2).apply()
        val s = PlayerSettingsStore(prefs)
        s.load()
        assertEquals(15, s.seekStepSec)
        assertEquals(0, s.gestureSens)
        assertEquals(2, s.subtitleScale)
        assertTrue(s.subtitleFraction > SUBTITLE_SCALE_FRACTIONS[1])
    }
}

/** 内存版 SharedPreferences:只实现被测代码用到的读写,避免依赖运行期 Android 实现。 */
private class MapPrefs : SharedPreferences {
    private val map = mutableMapOf<String, Any?>()
    private val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = map

    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue

    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        defValues

    override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        map[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listener?.let { listeners.add(it) }
    }

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {
        listeners.remove(listener)
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
            if (key != null) pending[key] = values
            return this
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) pending[key] = null
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            pending.clear()
            return this
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            pending.clear()
        }
    }
}
