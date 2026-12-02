package com.linnaspro.app.domain

/**
 * 底部 5 Tab 纯状态 —— v4 重构（1.9.0）：首页 / 文件 / 媒体 / 传输 / 我的。
 *
 * 设计：用 [Tab] 枚举代替 R.id.* 整数，MainActivity 只做「枚举 ↔ R.id」的边界转换，
 * 可见性 / FAB / 轮询判定全部在这里，可在 JVM 单测验证。
 *
 * 持久化：切主题 recreate 后要恢复上次的 Tab。旧版存的是 R.id 整数，重排菜单后
 * int 值可能漂移，所以 1.9.0 起改存枚举名（[Tab.keyOf] / [Tab.fromKey]）。
 */
enum class Tab {
    Home, Files, Media, Transfers, Me;

    companion object {
        /** 底部导航顺序（与 `nav_main.xml` 的 item 顺序一致）。 */
        val inOrder: List<Tab> = listOf(Home, Files, Media, Transfers, Me)

        /** 由 R.id 反查；未知 id 回退首页（冷启动最稳的落点）。 */
        fun fromId(id: Int, home: Int, files: Int, media: Int, transfers: Int, me: Int): Tab = when (id) {
            home -> Home
            files -> Files
            media -> Media
            transfers -> Transfers
            me -> Me
            else -> Home
        }

        /** 持久化键 → 枚举；不认识的值返回 null，由调用方回落默认页。 */
        fun fromKey(key: String?): Tab? =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) }

        /** 枚举 → 持久化键（小写名，跨版本稳定）。 */
        fun keyOf(tab: Tab): String = tab.name.lowercase()
    }
}

/** 一次 Tab 切换的视图副作用（纯数据，MainActivity 据此写 visibility）。 */
data class TabViewState(
    val tab: Tab,
    val showHome: Boolean,
    val showFiles: Boolean,
    val showMedia: Boolean,
    val showTransfers: Boolean,
    val showMe: Boolean,
    val showFab: Boolean,
    val pollTransfers: Boolean,
) {
    companion object {
        /** 由选中的 tab + 是否有写权限算出完整视图状态。 */
        fun of(tab: Tab, canWrite: Boolean): TabViewState = TabViewState(
            tab = tab,
            showHome = tab == Tab.Home,
            showFiles = tab == Tab.Files,
            showMedia = tab == Tab.Media,
            showTransfers = tab == Tab.Transfers,
            showMe = tab == Tab.Me,
            // 上传 FAB 只在文件页出现，且 viewer 只读时隐藏。
            showFab = tab == Tab.Files && canWrite,
            pollTransfers = tab == Tab.Transfers,
        )
    }
}

/** Tab 切换纯状态：持有当前 tab，产出视图状态。 */
class TabState(initial: Tab = Tab.Home) {

    var current: Tab = initial
        private set

    /** 切换 tab；返回视图状态供 UI 应用。 */
    fun select(tab: Tab, canWrite: Boolean): TabViewState {
        current = tab
        return TabViewState.of(tab, canWrite)
    }

    /** 恢复持久化 tab（主题切换 recreate 后调用）。 */
    fun restore(tab: Tab, canWrite: Boolean): TabViewState = select(tab, canWrite)
}