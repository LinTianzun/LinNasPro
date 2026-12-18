package com.linnaspro.app

import com.linnaspro.app.domain.Tab

import android.content.Context
import androidx.annotation.StringRes

/**
 * 主题:10 套可切换配色(5 深 + 5 浅),存 SharedPreferences,切换后 recreate。
 * [swatch] 是设置页色块预览用的颜色资源。
 */
object ThemeStore {
    data class T(
        val key: String,
        @StringRes val labelRes: Int,
        val dark: Boolean,
        val style: Int,
        val swatch: Int,
        val primary: Int,
        val surface: Int,
        val surfaceHigh: Int,
        val text: Int,
    ) {
        /** 兼容读取方:返回主题 key(旧 `.label` 中文文案已迁往字符串资源)。 */
        val label: String get() = key
    }

    val all = listOf(
        T("blue", R.string.ui_ink_blue, true, R.style.Theme_LinNasPro, R.color.sw_blue, R.color.t_blue_primary, R.color.t_blue_surface, R.color.t_blue_surface_high, R.color.t_blue_text),
        T("green", R.string.ui_pine_green, true, R.style.Theme_LinNasPro_Green, R.color.sw_green, R.color.t_green_primary, R.color.t_green_surface, R.color.t_green_surface_high, R.color.t_green_text),
        T("amber", R.string.ui_amber, true, R.style.Theme_LinNasPro_Amber, R.color.sw_amber, R.color.t_amber_primary, R.color.t_amber_surface, R.color.t_amber_surface_high, R.color.t_amber_text),
        T("rose", R.string.ui_rose, true, R.style.Theme_LinNasPro_Rose, R.color.sw_rose, R.color.t_rose_primary, R.color.t_rose_surface, R.color.t_rose_surface_high, R.color.t_rose_text),
        T("teal", R.string.ui_deep_lake, true, R.style.Theme_LinNasPro_Teal, R.color.sw_teal, R.color.t_teal_primary, R.color.t_teal_surface, R.color.t_teal_surface_high, R.color.t_teal_text),
        T("light", R.string.ui_cloud_white, false, R.style.Theme_LinNasPro_Light, R.color.sw_light, R.color.t_light_primary, R.color.t_light_surface, R.color.t_light_surface_high, R.color.t_light_text),
        T("mono", R.string.ui_celadon, false, R.style.Theme_LinNasPro_Mono, R.color.sw_mono, R.color.t_mono_primary, R.color.t_mono_surface, R.color.t_mono_surface_high, R.color.t_mono_text),
        T("warm", R.string.ui_warm_sand, false, R.style.Theme_LinNasPro_Warm, R.color.sw_warm, R.color.t_warm_primary, R.color.t_warm_surface, R.color.t_warm_surface_high, R.color.t_warm_text),
        T("lilac", R.string.ui_lilac, false, R.style.Theme_LinNasPro_Lilac, R.color.sw_lilac, R.color.t_lilac_primary, R.color.t_lilac_surface, R.color.t_lilac_surface_high, R.color.t_lilac_text),
        T("blush", R.string.ui_peach, false, R.style.Theme_LinNasPro_Blush, R.color.sw_blush, R.color.t_blush_primary, R.color.t_blush_surface, R.color.t_blush_surface_high, R.color.t_blush_text),
    )

    private fun sp(ctx: Context) = ctx.getSharedPreferences("linnas_ui", Context.MODE_PRIVATE)

    /**
     * v1.8.5:青瓷与云白交换位置后,旧索引 3(青瓷)/4(云白)含义对调。
     * 为保证老用户升级后看到的主题不变,按旧值迁移一次;标志位防重入。
     */
    private fun migrateThemeOrder(ctx: Context) {
        val sp = sp(ctx)
        if (sp.getBoolean("theme_order_v2", false)) return
        when (sp.getInt("theme", 0)) {
            3 -> sp.edit().putInt("theme", 4).apply()
            4 -> sp.edit().putInt("theme", 3).apply()
        }
        sp.edit().putBoolean("theme_order_v2", true).apply()
    }

    fun index(ctx: Context): Int {
        // 必须在读索引前先迁移,否则换序会让已选主题的人看到另一个主题。
        migrateThemeOrder(ctx)
        return sp(ctx).getInt("theme", 0).coerceIn(0, all.lastIndex)
    }
    fun styleRes(ctx: Context): Int = all[index(ctx)].style
    fun setIndex(ctx: Context, i: Int) =
        sp(ctx).edit().putInt("theme", i.coerceIn(0, all.lastIndex)).apply()

    /** 供 Java/代码创建视图时判断浅色(状态栏图标反色等)。 */
    fun isDark(ctx: Context): Boolean = all[index(ctx)].dark
}

/** 文件页视图/排序偏好。 */
object UiPrefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("linnas_ui", Context.MODE_PRIVATE)

    fun viewMode(ctx: Context): String = sp(ctx).getString("view_mode", "list") ?: "list"
    fun setViewMode(ctx: Context, v: String) = sp(ctx).edit().putString("view_mode", v).apply()

    fun sortKey(ctx: Context): String = sp(ctx).getString("sort_key", "name") ?: "name"
    fun setSortKey(ctx: Context, v: String) = sp(ctx).edit().putString("sort_key", v).apply()

    fun sortAsc(ctx: Context): Boolean = sp(ctx).getBoolean("sort_asc", true)
    fun setSortAsc(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("sort_asc", v).apply()

    /**
     * 上次停留的底部导航 tab(切换主题 recreate 后恢复)。
     * v4 起按枚举名持久化:菜单重排后 R.id 整数会漂移,旧值不认则回落首页。
     */
    fun lastTab(ctx: Context): Tab =
        Tab.fromKey(sp(ctx).getString("last_tab_key", null)) ?: Tab.Home

    fun setLastTab(ctx: Context, tab: Tab) =
        sp(ctx).edit().putString("last_tab_key", Tab.keyOf(tab)).apply()

    /** 下载保存位置:SAF 目录(用户用系统文件夹选择器选出,可见、可分享)。 */
    fun downloadTreeUri(ctx: Context): String =
        sp(ctx).getString("download_tree", "") ?: ""

    fun setDownloadTree(ctx: Context, uri: String) =
        sp(ctx).edit().putString("download_tree", uri).apply()

    fun downloadTreeName(ctx: Context): String =
        sp(ctx).getString("download_tree_name", "").orEmpty()

    fun setDownloadTreeName(ctx: Context, name: String) =
        sp(ctx).edit().putString("download_tree_name", name).apply()

    /** 下载保存位置(旧字段:下载目录下的子文件夹名,仅用于显示回退)。 */
    fun downloadDir(ctx: Context): String = sp(ctx).getString("download_dir", "linNasPro") ?: ""
    fun setDownloadDir(ctx: Context, v: String) = sp(ctx).edit().putString("download_dir", v).apply()

    // ---- 离线缓存(C2) ----

    /** 仅 Wi-Fi 下载(默认开):非 Wi-Fi 时队列自动暂停,回 Wi-Fi 继续。 */
    fun offlineWifiOnly(ctx: Context): Boolean = sp(ctx).getBoolean("offline_wifi_only", true)
    fun setOfflineWifiOnly(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("offline_wifi_only", v).apply()

    /** 离线缓存容量上限(MB);0 = 不限。默认 2048。 */
    fun offlineLimitMb(ctx: Context): Int = sp(ctx).getInt("offline_limit_mb", 2048)
    fun setOfflineLimitMb(ctx: Context, v: Int) =
        sp(ctx).edit().putInt("offline_limit_mb", v.coerceAtLeast(0)).apply()

    /** 超出上限时自动按「最久未访问」清理(默认开)。 */
    fun offlineAutoClean(ctx: Context): Boolean = sp(ctx).getBoolean("offline_auto_clean", true)
    fun setOfflineAutoClean(ctx: Context, v: Boolean) =
        sp(ctx).edit().putBoolean("offline_auto_clean", v).apply()
}
