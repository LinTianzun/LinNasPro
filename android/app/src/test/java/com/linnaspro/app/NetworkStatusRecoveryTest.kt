package com.linnaspro.app

import com.linnaspro.app.ui.OfflineState
import com.linnaspro.app.ui.offline.NetworkStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [NetworkStatus] 的状态机单测。
 *
 * 回归背景:系统网络回调偶尔误报 `onLost`(切 Wi-Fi / VPN 抢占 / 基线切换),
 * 之前 `recordSuccess()` 只清失败计数、不把 `online` 拉回 true,于是
 * 「当前离线,正在显示缓存内容」横幅会永久挂在界面上。
 * 现在「服务端有应答」即视为链路可达,必须能自愈回 ONLINE。
 */
class NetworkStatusRecoveryTest {

    /** 每个用例前把全局单例复位到已知状态。 */
    private fun reset() {
        NetworkStatus.setOnline(true)
    }

    @Test
    fun success_afterFalseOffline_restoresOnline() {
        reset()
        // 系统回调误报断网
        NetworkStatus.setOnline(false)
        assertEquals(OfflineState.OFFLINE, NetworkStatus.currentState)

        // 服务端随后正常应答 —— 链路其实是通的,必须自愈
        NetworkStatus.recordSuccess()
        assertEquals(OfflineState.ONLINE, NetworkStatus.currentState)
    }

    @Test
    fun success_clearsDegradedState() {
        reset()
        NetworkStatus.recordFailure(0)
        NetworkStatus.recordFailure(0)
        assertEquals(OfflineState.DEGRADED, NetworkStatus.currentState)

        NetworkStatus.recordSuccess()
        assertEquals(OfflineState.ONLINE, NetworkStatus.currentState)
    }

    @Test
    fun failure_withHttpCode_doesNotAccumulateButKeepsOnline() {
        reset()
        // 服务端可达(有状态码),只是这次请求出错:不算网络级失败
        NetworkStatus.recordFailure(404)
        assertEquals(OfflineState.ONLINE, NetworkStatus.currentState)
    }

    @Test
    fun offline_thenServerResponds_keepsOnlineEvenIfSystemStillReportsLost() {
        reset()
        NetworkStatus.setOnline(false)
        // 系统仍认为离线,但服务端连续有应答 —— 以「有应答」为准
        NetworkStatus.recordSuccess()
        NetworkStatus.recordSuccess()
        assertEquals(OfflineState.ONLINE, NetworkStatus.currentState)
    }
}
