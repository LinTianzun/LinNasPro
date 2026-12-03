package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.security.SecurityCenterScreen
import com.linnaspro.app.ui.security.SecurityCenterState
import com.linnaspro.app.ui.security.securityRows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * V6 安全中心:聚合「会话 / 设备 / 登录告警 / 审计日志(/ 用户管理)」,
 * 顶部给出活跃会话、在线设备、未读告警三个数字;每行进入原二级页,功能不缺失。
 */
class SecurityCenterActivity : ComponentActivity() {
    private val client = LinNasProClient()
    private val state = SecurityCenterState()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        val admin = Prefs.get("role", "user") == "admin"
        val rows = securityRows(admin)
        val subtitle = getString(R.string.security_sub)
        load()
        setContent {
            LinNasTheme {
                SecurityCenterScreen(
                    state = state,
                    subtitle = subtitle,
                    rows = rows,
                    onBack = { finish() },
                    onOpen = { idx ->
                        val titleRes = rows.getOrNull(idx)?.second
                        when (titleRes) {
                            R.string.security_row_sessions -> startActivity(Intent(this, SessionsActivity::class.java))
                            R.string.security_row_devices -> startActivity(Intent(this, DevicesActivity::class.java))
                            R.string.security_row_alerts -> startActivity(Intent(this, AlertsActivity::class.java))
                            R.string.security_row_audit -> startActivity(Intent(this, AuditActivity::class.java))
                            R.string.security_row_users -> startActivity(Intent(this, UserAdminActivity::class.java))
                            else -> Toast.makeText(this, getString(R.string.security_row_soon), Toast.LENGTH_SHORT).show()
                        }
                    },
                )
            }
        }
    }

    private fun load() {
        lifecycleScope.launch {
            state.loading = true
            try {
                val (sessions, devices, unread) = withContext(Dispatchers.IO) {
                    Triple(client.sessions().size, client.devices(), runCatching { client.overview().unreadAlerts }.getOrDefault(0))
                }
                state.sessions = sessions
                state.devices = devices.size
                state.onlineDevices = devices.count { it.online }
                state.unreadAlerts = unread
                state.error = null
            } catch (e: Exception) {
                state.error = e.message ?: getString(R.string.security_load_failed)
            } finally {
                state.loading = false
            }
        }
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, SecurityCenterActivity::class.java))
        }
    }
}
