package com.linnaspro.app.domain

/**
 * 底部 4 Tab 纯状态 —— Phase A3a 从 MainActivity 的 setupBottomNav / restoreTab /
 * selectTab / poller 抽取。不依赖 Android View/R 资源,可在 JVM 单测验证。
 *
 * 用 [Tab] 枚举代替 R.id.* 整数:MainActivity 只做「枚举 ↔ R.id」的边界转换,
 * 可见性、FAB、轮询判定全部在这里。
 */
enum class Tab {
    Files, Media, Transfers, Settings;

    companion object {
        /** R.id 顺序与 MainActivity.selectTab(index) 的 intArrayOf 一致。 */
        val inOrder: List<Tab> = listOf(Files, Media, Transfers, Settings)

        /** 由 R.id 反查;未知 id 回退 Files(与 BottomNavigationView 默认一致)。 */
        fun fromId(id: Int, files: Int, media: Int, transfers: Int, settings: Int): Tab = when (id) {
            files -> Files
            media -> Media
            transfers -> Transfers
            settings -> Settings
            else -> Files
        }
    }
}

/** 一次 Tab 切换的视图副作用(纯数据,MainActivity 据此写 visibility)。 */
data class TabViewState(
    val tab: Tab,
    val showFiles: Boolean,
    val showMedia: Boolean,
    val showTransfers: Boolean,
    val showSettings: Boolean,
    val showFab: Boolean,
    val pollTransfers: Boolean,
) {
    companion object {
        /** 由选中的 tab + 是否有写权限算出完整视图状态(与旧 setupBottomNav 一致)。 */
        fun of(tab: Tab, canWrite: Boolean): TabViewState = TabViewState(
            tab = tab,
            showFiles = tab == Tab.Files,
            showMedia = tab == Tab.Media,
            showTransfers = tab == Tab.Transfers,
            showSettings = tab == Tab.Settings,
            showFab = tab == Tab.Files && canWrite,
            pollTransfers = tab == Tab.Transfers,
        )
    }
}

/** Tab 切换纯状态:持有当前 tab,产出视图状态。 */
class TabState(initial: Tab = Tab.Files) {

    var current: Tab = initial
        private set

    /** 切换 tab;返回视图状态供 UI 应用。 */
    fun select(tab: Tab, canWrite: Boolean): TabViewState {
        current = tab
        return TabViewState.of(tab, canWrite)
    }

    /** 恢复持久化 tab(主题切换 recreate 后调用)。 */
    fun restore(tab: Tab, canWrite: Boolean): TabViewState = select(tab, canWrite)
}
