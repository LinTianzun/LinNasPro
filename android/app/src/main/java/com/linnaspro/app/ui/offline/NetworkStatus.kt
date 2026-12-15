package com.linnaspro.app.ui.offline

import com.linnaspro.app.ui.OfflineState
import com.linnaspro.app.ui.computeOfflineState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 全局网络/离线状态:两路信号合成「在线 / 离线 / 不稳定」三态。
 *
 *  - 系统网络回调([setOnline],来自 MainActivity 的 ConnectivityManager);
 *  - 请求结果([recordSuccess] / [recordFailure],来自 NasRepository 的每次调用)。
 *
 * 纯判定逻辑在 `ui/OfflineState.kt`;本对象只维护可变快照、缓存时间戳与「已恢复」监听。
 */
object NetworkStatus {
    @Volatile private var online: Boolean = true
    @Volatile private var consecutiveFailures: Int = 0

    private val _state = MutableStateFlow(OfflineState.ONLINE)
    val state: StateFlow<OfflineState> = _state.asStateFlow()

    /** 最近一次成功列表缓存的时间戳(ms);>0 时横幅显示「数据来自 N 分钟前」。 */
    @Volatile
    var cacheAt: Long = 0L
        private set

    val currentState: OfflineState get() = _state.value

    /** 系统网络回调 / 初始同步。 */
    fun setOnline(value: Boolean) {
        online = value
        if (value) consecutiveFailures = 0
        publish()
    }

    /** 任意一次请求拿到响应(不论 2xx/4xx/5xx)都说明网络可达。 */
    fun recordSuccess() {
        // 服务端能应答 = 链路真的通。系统网络回调有时会误报 onLost(Wi-Fi 切网、
        // VPN 抢占、基线切换等),此前 recordSuccess 只清失败计数、不拉回 online,
        // 于是「当前离线」横幅会永久挂在界面上 —— 这里以「有响应」为准恢复在线。
        online = true
        consecutiveFailures = 0
        publish()
    }

    /** 请求失败上报:httpCode<=0(无响应)才累计网络级失败;带状态码说明服务端可达。 */
    fun recordFailure(httpCode: Int) {
        if (httpCode <= 0) consecutiveFailures += 1 else consecutiveFailures = 0
        publish()
    }

    fun markCacheServed(at: Long) {
        cacheAt = at
        publish()
    }

    fun clearCacheServed() {
        if (cacheAt != 0L) {
            cacheAt = 0L
            publish()
        }
    }

    private fun publish() {
        val next = computeOfflineState(online, consecutiveFailures)
        _state.value = next
        if (next == OfflineState.ONLINE) cacheAt = 0L
    }

    // ---- 「已恢复」监听:恢复后自动刷新当前目录 / 页面 ----
    private val recoveryListeners = CopyOnWriteArrayList<() -> Unit>()

    fun addRecoveryListener(listener: () -> Unit) {
        recoveryListeners.addIfAbsent(listener)
    }

    fun removeRecoveryListener(listener: () -> Unit) {
        recoveryListeners.remove(listener)
    }

    fun notifyRecovered() {
        for (listener in recoveryListeners) {
            runCatching { listener() }
        }
    }
}
