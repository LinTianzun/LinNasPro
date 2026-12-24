package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType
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
        val admin = ServerConfig.sessionRole == "admin"
        val rows = securityRows(admin)
        val subtitle = getString(R.string.security_sub)
        setContent {
            LinNasTheme {
                val lin = LocalLinNasColors.current
                Column(Modifier.fillMaxSize().background(lin.ink)) {
                    Box(Modifier.weight(1f)) {
                        SecurityCenterScreen(
                            state = state,
                            subtitle = subtitle,
                            rows = rows,
                            onBack = { finish() },
                            onOpen = { idx ->
                                val titleRes = rows.getOrNull(idx)?.second
                                when (titleRes) {
                                    R.string.security_row_sessions -> startActivity(Intent(this@SecurityCenterActivity, SessionsActivity::class.java))
                                    R.string.security_row_devices -> startActivity(Intent(this@SecurityCenterActivity, DevicesActivity::class.java))
                                    R.string.security_row_alerts -> startActivity(Intent(this@SecurityCenterActivity, AlertsActivity::class.java))
                                    R.string.security_row_audit -> startActivity(Intent(this@SecurityCenterActivity, AuditActivity::class.java))
                                    R.string.security_row_users -> startActivity(Intent(this@SecurityCenterActivity, UserAdminActivity::class.java))
                                    else -> Snack.show(getString(R.string.security_row_soon))
                                }
                            },
                        )
                    }
                    StartupDiagnosticFooter()
                }
            }
        }
    }

    /** 每次回到安全中心都刷新摘要:从会话 / 设备 / 告警页返回后计数与未读数不再过期。 */
    override fun onResume() {
        super.onResume()
        load()
    }

    /**
     * task-30 诊断行:只读展示「最近一次冷启动: xxx ms」,点按清空。
     * 直接读 [StartupTrace] 的 SharedPreferences,不触网、无敏感信息。
     */
    @Composable
    private fun StartupDiagnosticFooter() {
        val ctx = LocalContext.current
        val lin = LocalLinNasColors.current
        var lastCold by remember { mutableStateOf(StartupTrace.latestColdMs(ctx)) }
        val clearDesc = stringResource(R.string.security_startup_clear_desc)
        val text = lastCold
            ?.let { stringResource(R.string.security_startup_last_cold, it) }
            ?: stringResource(R.string.security_startup_no_data)
        Text(
            text = text,
            fontSize = LinNasType.CAPTION.sp,
            color = lin.textDim,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .clickable {
                    StartupTrace.clear(ctx)
                    lastCold = null
                }
                .semantics { contentDescription = clearDesc },
        )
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
                state.error = ErrorText.friendlyText(applicationContext, e, R.string.security_load_failed)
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
