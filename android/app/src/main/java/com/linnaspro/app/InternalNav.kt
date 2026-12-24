package com.linnaspro.app

import android.content.Context
import android.os.Build

/**
 * P2-8：进程内导航通道。
 *
 * MainActivity 是 exported=true 的启动入口，此前任意应用都可以带 `open_vpath` extra 显式拉起它并
 * 把界面切到某个目录。现在只信任同进程内部入口（收藏 / 搜索页）写入的目标：
 *  - 内部调用方先 [requestOpenVpath]，再 startActivity；
 *  - MainActivity 启动时先 [consumeOpenVpath]；
 *  - 仅在 Android 14+ 且 [getLaunchedFromPackage] 确认来自本应用时，才兼容旧的 Intent extra。
 */
internal object InternalNav {

    private const val EXTRA_OPEN_VPATH = "open_vpath"

    @Volatile
    private var pendingVpath: String? = null

    /** 仅切换底部导航到「文件」页（用于通知深链 /browse）。 */
    @Volatile
    private var pendingFilesTab: Boolean = false

    /** 内部页面请求主界面定位到某个存储库目录（只接受 /lib 前缀）。 */
    fun requestOpenVpath(vpath: String) {
        pendingVpath = sanitize(vpath)
    }

    /** 内部页面请求主界面切到「文件」页（不定位具体目录）。 */
    fun requestOpenFilesTab() {
        pendingFilesTab = true
    }

    /** 取走并清空「切到文件页」请求。 */
    fun consumeOpenFilesTab(): Boolean {
        val v = pendingFilesTab
        pendingFilesTab = false
        return v
    }

    /** 取走待处理的目录并清空；没有则返回 null。 */
    fun consumeOpenVpath(): String? {
        val v = pendingVpath
        pendingVpath = null
        return v
    }

    private fun sanitize(raw: String?): String? {
        val v = raw?.trim().orEmpty()
        if (!v.startsWith("/lib")) return null
        if (v.contains("..")) return null
        return v
    }

    /**
     * 兼容旧 Intent 通道：只有确认是同一个应用自己拉起时才接受 `open_vpath` extra。
     * API 34 以下拿不到可靠的来源包名，直接拒绝，统一走 [requestOpenVpath] 进程内通道。
     */
    fun allowLegacyIntentExtra(context: Context, launchedFromPackage: String?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        return launchedFromPackage != null && launchedFromPackage == context.packageName
    }

    /** 读取 Intent 里的旧通道 extra（需配合 [allowLegacyIntentExtra] 使用）。 */
    fun legacyVpathFromIntent(intent: android.content.Intent?): String? =
        sanitize(intent?.getStringExtra(EXTRA_OPEN_VPATH))
}