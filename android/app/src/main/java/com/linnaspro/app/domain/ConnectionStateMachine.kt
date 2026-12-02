package com.linnaspro.app.domain


/**
 * 连接流程纯状态机 —— Phase A 从 MainActivity.connectAndLoad/loadAfterAuth 抽取。
 *
 * 不依赖 Android;MainActivity 只负责:
 *  1) 把真实探测结果转成 [ConnEvent] 喂进来
 *  2) 执行返回的 [ConnEffect](改连接灯、弹登录页、弹发现对话框、toast)
 *
 * 转移规则与旧实现一一对应:
 *  - 探测开始              → Connecting
 *  - health 失败           → Offline + (库为空或非静默时弹「服务器发现」)
 *  - health 成功           → 保持 Connecting(继续探测 auth/status)
 *  - 多用户且无本地会话     → Connecting + 弹登录页(登录回来后重新 connectAndLoad)
 *  - 库加载成功            → Online
 *  - 库加载失败 + 多用户    → Offline + toast + 弹登录页(会话过期)
 *  - 库加载失败 + 单用户    → Offline + toast
 */
class ConnectionStateMachine(initial: ConnStatus = ConnStatus.Offline) {

    enum class ConnStatus { Offline, Connecting, Online }

    data class State(
        val status: ConnStatus = ConnStatus.Offline,
        val multiUser: Boolean = false,
    )

    private var s = State(status = initial)
    val state: State get() = s

    /**
     * 喂入一个事件,返回 UI 需要执行的效果列表(可能为空;按顺序执行)。
     * 同时推进内部状态。
     */
    fun on(event: ConnEvent): List<ConnEffect> = when (event) {
        is ConnEvent.ProbeStarted -> {
            s = s.copy(status = ConnStatus.Connecting)
            listOf(ConnEffect.SetLed(ConnStatus.Connecting))
        }

        is ConnEvent.HealthResult -> {
            if (!event.ok) {
                s = s.copy(status = ConnStatus.Offline)
                buildList {
                    add(ConnEffect.SetLed(ConnStatus.Offline))
                    if (event.libsEmpty || !event.silent) add(ConnEffect.ShowDiscovery)
                }
            } else {
                // health 通过,继续等 authStatus
                s = s.copy(status = ConnStatus.Connecting)
                emptyList()
            }
        }

        is ConnEvent.AuthStatusResult -> {
            s = s.copy(multiUser = event.multiUser)
            if (event.multiUser && !event.hasSession) {
                // 保持 Connecting(旧实现:弹登录页,登录回来重新 connectAndLoad)
                listOf(ConnEffect.ShowLogin)
            } else {
                emptyList()
            }
        }

        is ConnEvent.LibsResult -> {
            if (event.ok) {
                s = s.copy(status = ConnStatus.Online)
                listOf(ConnEffect.SetLed(ConnStatus.Online))
            } else {
                s = s.copy(status = ConnStatus.Offline)
                buildList {
                    add(ConnEffect.SetLed(ConnStatus.Offline))
                    if (event.multiUser) {
                        add(ConnEffect.Toast(event.error ?: "未登录或登录已过期"))
                        add(ConnEffect.ShowLogin)
                    } else {
                        add(ConnEffect.Toast("加载失败: ${event.error}"))
                    }
                }
            }
        }

        is ConnEvent.SessionExpired -> {
            s = s.copy(status = ConnStatus.Offline)
            listOf(ConnEffect.SetLed(ConnStatus.Offline), ConnEffect.ClearSession, ConnEffect.ShowLogin)
        }
    }
}

/** 连接流程的输入事件(由 UI 层从真实探测结果构造)。 */
sealed class ConnEvent {
    /** connectAndLoad 入口(baseUrl 非空,即将发起探测)。 */
    object ProbeStarted : ConnEvent()

    /** GET /api/health 结果。libsEmpty/silent 用于复现旧实现的「是否弹发现对话框」。 */
    data class HealthResult(val ok: Boolean, val libsEmpty: Boolean, val silent: Boolean) : ConnEvent()

    /** GET /api/auth/status 结果 + 本地是否有会话令牌。 */
    data class AuthStatusResult(val multiUser: Boolean, val hasSession: Boolean) : ConnEvent()

    /** GET /api/libs 结果(multiUser 取 AuthStatusResult 之后的已知值)。 */
    data class LibsResult(val ok: Boolean, val multiUser: Boolean, val error: String? = null) : ConnEvent()

    /** onResume 时 /api/auth/me 校验发现会话已失效。 */
    object SessionExpired : ConnEvent()
}

/** 状态机要求 UI 执行的副作用。 */
sealed class ConnEffect {
    /** 更新连接指示灯(online/connecting/offline)。 */
    data class SetLed(val status: ConnectionStateMachine.ConnStatus) : ConnEffect()

    /** 弹出「服务器发现/手动输入地址」对话框。 */
    object ShowDiscovery : ConnEffect()

    /** 跳转登录页。 */
    object ShowLogin : ConnEffect()

    /** 清除本地会话(会话过期用)。 */
    object ClearSession : ConnEffect()

    /** 轻提示。 */
    data class Toast(val msg: String) : ConnEffect()
}
