package com.linnaspro.app.ui.version

import com.linnaspro.app.Prefs

/** 后台更新检查的用户设置（持久化在 Prefs 中）。 */
internal data class UpdateCheckConfig(
    val enabled: Boolean = true,
    val intervalHours: Int = 12,
    val wifiOnly: Boolean = false,
    val notify: Boolean = true,
)

internal val UPDATE_INTERVAL_OPTIONS = listOf(6, 12, 24, 72)

/** 只接受预设档位，非法值回退默认 12 小时。 */
internal fun normalizeUpdateInterval(hours: Int): Int = if (hours in UPDATE_INTERVAL_OPTIONS) hours else 12

internal fun normalizeUpdateConfig(cfg: UpdateCheckConfig): UpdateCheckConfig =
    cfg.copy(intervalHours = normalizeUpdateInterval(cfg.intervalHours))

/** 后台更新检查设置读写；键名保持稳定，供 Worker 与检查更新页共用。 */
internal object UpdateSettingsStore {
    private const val KEY_ENABLED = "update_bg_enabled"
    private const val KEY_HOURS = "update_bg_hours"
    private const val KEY_WIFI_ONLY = "update_bg_wifi_only"
    private const val KEY_NOTIFY = "update_notify"

    fun load(): UpdateCheckConfig = normalizeUpdateConfig(
        UpdateCheckConfig(
            enabled = Prefs.getBool(KEY_ENABLED, true),
            intervalHours = Prefs.get(KEY_HOURS, "12").toIntOrNull() ?: 12,
            wifiOnly = Prefs.getBool(KEY_WIFI_ONLY, false),
            notify = Prefs.getBool(KEY_NOTIFY, true),
        ),
    )

    fun save(cfg: UpdateCheckConfig) {
        val c = normalizeUpdateConfig(cfg)
        Prefs.setBool(KEY_ENABLED, c.enabled)
        Prefs.set(KEY_HOURS, c.intervalHours.toString())
        Prefs.setBool(KEY_WIFI_ONLY, c.wifiOnly)
        Prefs.setBool(KEY_NOTIFY, c.notify)
    }
}