package com.linnaspro.app.ui

import androidx.lifecycle.ViewModel
import com.linnaspro.app.domain.Tab
import com.linnaspro.app.domain.TabState
import com.linnaspro.app.domain.TabViewState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 4 Tab 共享的 UI 状态(Phase A3a):ViewModel 只持有 tab 与视图副作用,
 * 纯判定逻辑在 [TabState](可 JVM 单测)。生命周期重建由 Activity 读 [tab] 恢复。
 *
 * 连接态 / 登录态仍由 ServerConfig + ConnectionStateMachine 管理,本 ViewModel
 * 暂不重复持有,避免两套事实源;后续 A3b 拆 TabController 时再按需收敛。
 *
 * Phase C3:Hilt 注入 —— 构造无依赖(纯 UI 状态),由 Hilt 提供,行为 1:1。
 */
@HiltViewModel
class MainViewModel @Inject constructor() : ViewModel() {

    private val tabState = TabState()

    private val _tab = MutableStateFlow(tabState.current)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    private val _view = MutableStateFlow(TabViewState.of(tabState.current, canWrite = false))
    val view: StateFlow<TabViewState> = _view.asStateFlow()

    /** 切换 tab;canWrite 由 Activity 结合角色传入(写权限判定仍归服务端语义)。 */
    fun select(tab: Tab, canWrite: Boolean): TabViewState {
        val v = tabState.select(tab, canWrite)
        _tab.value = tab
        _view.value = v
        return v
    }

    /** 主题切换 recreate 后恢复持久化 tab。 */
    fun restore(tab: Tab, canWrite: Boolean) {
        select(tab, canWrite)
    }

    /** 当前 tab,供 Activity 内同步代码(如 handleBack / poller)读取。 */
    val currentTab: Tab get() = tabState.current
}
