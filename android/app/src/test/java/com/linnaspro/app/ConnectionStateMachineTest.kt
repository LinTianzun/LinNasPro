package com.linnaspro.app

import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.ConnectionStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 连接流程状态机单测(转移规则与 MainActivity.connectAndLoad/loadAfterAuth 一一对应)。 */
class ConnectionStateMachineTest {

    private fun machine(): ConnectionStateMachine = ConnectionStateMachine()

    // ---------- 探测开始 ----------

    @Test
    fun `探测开始进入 Connecting 并要求点灯`() {
        val m = machine()
        val fx = m.on(ConnEvent.ProbeStarted)
        assertEquals(ConnectionStateMachine.ConnStatus.Connecting, m.state.status)
        assertTrue(fx.any { it is ConnEffect.SetLed && it.status == ConnectionStateMachine.ConnStatus.Connecting })
    }

    // ---------- health 失败 ----------

    @Test
    fun `health 失败且库为空时弹发现对话框`() {
        val m = machine().apply { on(ConnEvent.ProbeStarted) }
        val fx = m.on(ConnEvent.HealthResult(ok = false, libsEmpty = true, silent = true))
        assertEquals(ConnectionStateMachine.ConnStatus.Offline, m.state.status)
        assertTrue(fx.any { it is ConnEffect.ShowDiscovery })
    }

    @Test
    fun `health 失败且非静默时也弹发现对话框`() {
        val m = machine().apply { on(ConnEvent.ProbeStarted) }
        val fx = m.on(ConnEvent.HealthResult(ok = false, libsEmpty = false, silent = false))
        assertTrue(fx.any { it is ConnEffect.ShowDiscovery })
    }

    @Test
    fun `health 失败且静默且已有库时不弹对话框`() {
        val m = machine().apply { on(ConnEvent.ProbeStarted) }
        val fx = m.on(ConnEvent.HealthResult(ok = false, libsEmpty = false, silent = true))
        assertTrue(fx.none { it is ConnEffect.ShowDiscovery })
    }

    // ---------- health 成功 → auth/status ----------

    @Test
    fun `health 成功保持 Connecting 不弹任何东西`() {
        val m = machine().apply { on(ConnEvent.ProbeStarted) }
        val fx = m.on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
        assertEquals(ConnectionStateMachine.ConnStatus.Connecting, m.state.status)
        assertTrue(fx.isEmpty())
    }

    @Test
    fun `多用户且无本地会话时弹登录页`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
        }
        val fx = m.on(ConnEvent.AuthStatusResult(multiUser = true, hasSession = false))
        assertTrue(m.state.multiUser)
        assertTrue(fx.any { it is ConnEffect.ShowLogin })
    }

    @Test
    fun `多用户且已有会话时不弹登录`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
        }
        val fx = m.on(ConnEvent.AuthStatusResult(multiUser = true, hasSession = true))
        assertTrue(fx.none { it is ConnEffect.ShowLogin })
    }

    @Test
    fun `单用户模式不弹登录`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
        }
        val fx = m.on(ConnEvent.AuthStatusResult(multiUser = false, hasSession = false))
        assertTrue(fx.none { it is ConnEffect.ShowLogin })
        assertTrue(!m.state.multiUser)
    }

    // ---------- 库加载 ----------

    @Test
    fun `库加载成功进入 Online 并点灯`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
            on(ConnEvent.AuthStatusResult(multiUser = true, hasSession = true))
        }
        val fx = m.on(ConnEvent.LibsResult(ok = true, multiUser = true))
        assertEquals(ConnectionStateMachine.ConnStatus.Online, m.state.status)
        assertTrue(fx.any { it is ConnEffect.SetLed && it.status == ConnectionStateMachine.ConnStatus.Online })
    }

    @Test
    fun `库加载失败且多用户时 toast 并弹登录(会话过期)`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
            on(ConnEvent.AuthStatusResult(multiUser = true, hasSession = true))
        }
        val fx = m.on(ConnEvent.LibsResult(ok = false, multiUser = true, error = "token 失效"))
        assertEquals(ConnectionStateMachine.ConnStatus.Offline, m.state.status)
        assertTrue(fx.any { it is ConnEffect.Toast && it.msg == "token 失效" })
        assertTrue(fx.any { it is ConnEffect.ShowLogin })
    }

    @Test
    fun `库加载失败且单用户时只 toast 不弹登录`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
            on(ConnEvent.AuthStatusResult(multiUser = false, hasSession = false))
        }
        val fx = m.on(ConnEvent.LibsResult(ok = false, multiUser = false, error = "超时"))
        assertTrue(fx.any { it is ConnEffect.Toast && it.msg!!.contains("超时") })
        assertTrue(fx.none { it is ConnEffect.ShowLogin })
    }

    // ---------- onResume 会话过期 ----------

    @Test
    fun `会话过期时离灯清会话并弹登录`() {
        val m = machine().apply {
            on(ConnEvent.ProbeStarted)
            on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
            on(ConnEvent.AuthStatusResult(multiUser = true, hasSession = true))
            on(ConnEvent.LibsResult(ok = true, multiUser = true))
        }
        val fx = m.on(ConnEvent.SessionExpired)
        assertEquals(ConnectionStateMachine.ConnStatus.Offline, m.state.status)
        assertTrue(fx.any { it is ConnEffect.ClearSession })
        assertTrue(fx.any { it is ConnEffect.ShowLogin })
    }

    // ---------- 完整 happy path ----------

    @Test
    fun `单用户完整链路 Offline 到 Online`() {
        val m = machine()
        m.on(ConnEvent.ProbeStarted)
        m.on(ConnEvent.HealthResult(ok = true, libsEmpty = true, silent = true))
        m.on(ConnEvent.AuthStatusResult(multiUser = false, hasSession = false))
        m.on(ConnEvent.LibsResult(ok = true, multiUser = false))
        assertEquals(ConnectionStateMachine.ConnStatus.Online, m.state.status)
    }
}
