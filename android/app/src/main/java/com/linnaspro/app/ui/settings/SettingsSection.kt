package com.linnaspro.app.ui.settings

import androidx.annotation.StringRes
import com.linnaspro.app.R

/**
 * 设置页分区。
 *
 * 1:1 对应旧 XML 设置页(`activity_main.xml` 的 `pageSettings`)的 5 个二级页,
 * 外加「传输」「安全」「关于」三个纯 Compose 分区;分区顺序即底部/顶部导航顺序。
 *
 * 历史:`SettingsTabController.showSettingsPage(0..4)` 用 `UiPrefs.settingsPage` 记忆当前页,
 * 现在整页是一个 Activity(`PreferencesActivity`),不用再持久化页码 —— 返回键先回分区列表。
 */
enum class SettingsSection(val key: String, @StringRes val titleRes: Int) {
    HOME("home", R.string.settings_nav_home),
    CONNECT("connect", R.string.settings_section_connect),
    CONTENT("content", R.string.settings_nav_content),
    ADMIN("admin", R.string.settings_nav_admin),
    APPEARANCE("appearance", R.string.settings_section_appearance),
    TRANSFER("transfer", R.string.settings_section_transfer),
    SECURITY("security", R.string.settings_nav_security),
    ABOUT("about", R.string.settings_about),
    ;

    companion object {
        /**
         * 兼容旧 `PreferencesActivity.start(ctx, section)` 的三个 key:
         * `"appearance"` / `"transfer"` / `"security"` 恰好与 [key] 同名,直接命中。
         */
        fun fromKey(key: String?): SettingsSection =
            values().firstOrNull { it.key == key } ?: APPEARANCE

        /** 非管理员看不到「管理与维护」(旧 `adminState.canAdmin` 的同一口径)。 */
        fun forUser(canAdmin: Boolean): List<SettingsSection> =
            values().filter { it != ADMIN || canAdmin }

        /** 「设置项」首页四张分类卡 → 分区(旧 `SettingsCategory.page` 1..4)。 */
        fun fromCategoryPage(page: Int): SettingsSection = when (page) {
            1 -> CONNECT
            2 -> CONTENT
            3 -> ADMIN
            else -> APPEARANCE
        }
    }
}
