package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasColors
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.compose.ConfirmDialog
import com.linnaspro.app.ui.compose.EmptyState
import com.linnaspro.app.ui.compose.ScreenTopBar
import com.linnaspro.app.ui.compose.SectionHeader
import com.linnaspro.app.data.NasRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v1.7.0 活跃会话管理 —— Phase B Compose 试点(B2):
 * 第 2 个 Jetpack Compose 页面,验证"列表 + 吊销对话框"这类中等复杂度页面。
 * 原 ScreenScaffold + ScreenUi 实现整体重写;数据走 NasRepository;主题由 LinNasTheme 映射。
 */
@AndroidEntryPoint
class SessionsActivity : ComponentActivity() {

    @Inject
    lateinit var repo: NasRepository

    private var sessions by mutableStateOf<List<SessionInfo>>(emptyList())
    private var loading by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var showChangePassword by mutableStateOf(false)
    private var revokeTarget by mutableStateOf<SessionInfo?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this)) // 与 XML 页面同源的主题(切换 recreate)
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                SessionsScreen(
                    sessions = sessions,
                    loading = loading,
                    error = error,
                    onBack = { finish() },
                    onRefresh = { load() },
                    onChangePassword = { showChangePassword = true },
                    onClick = { revokeTarget = it },
                )
            if (showChangePassword) ChangePasswordDialog(
                onToast = { toast(it) },
                onDismiss = { showChangePassword = false },
                onSave = { old, new ->
                    // 先关弹窗再异步改密码:确认即关,失败用 toast 反馈(与 Sheet 家族口径一致)
                    showChangePassword = false
                    lifecycleScope.launch {
                        try {
                            // 网络请求必须离开主线程(否则 NetworkOnMainThreadException)。
                            withContext(Dispatchers.IO) { repo.raw.changeMyPassword(old, new) }
                            toast(getString(R.string.ui_password_changed))
                        } catch (e: Exception) {
                            toast(getString(R.string.vault_modify_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            )
            revokeTarget?.let { s ->
                ConfirmDialog(
                    title = stringResource(R.string.ui_revoke_session),
                    text = buildString {
                        append(getString(R.string.sessions_revoke_confirm, s.username, s.ip.ifBlank { "—" }))
                        if (s.current) append("\n\n").append(getString(R.string.sessions_revoke_note))
                    },
                    confirmText = stringResource(R.string.ui_revoke),
                    destructive = true,
                    onDismiss = { revokeTarget = null },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { repo.raw.revokeSession(s.id) }
                                revokeTarget = null
                                toast(getString(R.string.ui_revoked))
                                load()
                            } catch (e: Exception) {
                                toast(ErrorText.reason(applicationContext, e))
                            }
                        }
                    },
                )
            }
            }
        }
        load()
    }

    private fun toast(msg: String) = Snack.show(msg)

    private fun load() {
        loading = true
        error = null
        lifecycleScope.launch {
            try {
                // 关键修复:会话列表此前在 Main 线程上同步请求,会抛 NetworkOnMainThreadException,
                // 又被客户端旧实现的 catch 吞成 emptyList,页面才表现为「进来看不到任何内容」。
                sessions = withContext(Dispatchers.IO) { repo.raw.sessions() }
            } catch (e: Exception) {
                sessions = emptyList()
                error = ErrorText.friendlyText(applicationContext, e, R.string.ui_couldn_t_load_the_session)
            } finally {
                loading = false
            }
        }
    }
}

@Composable
private fun SessionsScreen(
    sessions: List<SessionInfo>,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onChangePassword: () -> Unit,
    onClick: (SessionInfo) -> Unit,
) {
    val lin = LocalLinNasColors.current
    Surface(color = lin.ink, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏(对应旧 PageHeader)
            ScreenTopBar(
                stringResource(R.string.settings_sessions), onBack,
                actions = listOf(
                    stringResource(R.string.ui_change_password) to onChangePassword,
                    stringResource(R.string.action_refresh) to onRefresh,
                ),
            )

            when {
                loading && sessions.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = lin.primary)
                }
                error != null && sessions.isEmpty() -> ErrorState(error!!, onRetry = onRefresh)
                sessions.isEmpty() -> EmptyState(
                    stringResource(R.string.ui_no_active_sessions),
                    stringResource(R.string.ui_no_device_is_signed_in),
                )
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    val current = sessions.filter { it.current }
                    val others = sessions.filter { !it.current }
                    if (current.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.ui_current_session)) }
                        itemsIndexed(current) { _, s ->
                            SessionRow(s, lin, onClick = { onClick(s) })
                            HorizontalDivider(color = lin.outline)
                        }
                    }
                    if (others.isNotEmpty()) {
                        item { SectionHeader(stringResource(R.string.ui_other_sessions)) }
                        itemsIndexed(others) { _, s ->
                            SessionRow(s, lin, onClick = { onClick(s) })
                            HorizontalDivider(color = lin.outline)
                        }
                    }
                    item {
                        Text(
                            stringResource(R.string.sessions_count_hint, sessions.size),
                            color = lin.textDim, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 加载失败态:区分「请求失败」与「确实没有会话」。
 * 旧实现把网络异常吞成空列表,页面只剩一片空白,用户无从判断是没登录、网络不通还是服务器拒绝。
 */
@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    val lin = LocalLinNasColors.current
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.read_failed_title), color = lin.text, fontSize = 15.sp)
            Text(
                message,
                color = lin.textDim, fontSize = 13.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp, start = 32.dp, end = 32.dp),
            )
            TextButton(onClick = onRetry, modifier = Modifier.padding(top = 4.dp)) {
                Text(stringResource(R.string.action_refresh), color = lin.primary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SessionRow(s: SessionInfo, lin: LinNasColors, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).background(lin.surfaceHigh, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (s.current) "本" else "设",
                color = if (s.current) lin.primary else lin.textDim,
                fontSize = 12.sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("${s.username} · ${roleLabel(s.role)}", color = lin.text, fontSize = 15.sp)
            Text(
                buildString {
                    append("IP ").append(s.ip.ifBlank { "—" })
                    append("  ·  最近 ").append(formatTs(s.lastSeen))
                    append("  ·  ID ").append(s.id)
                },
                color = lin.textDim, fontSize = 12.sp,
            )
        }
        if (s.current) Text(stringResource(R.string.ui_this_device), color = lin.primary, fontSize = 12.sp)
    }
}

@Composable
private fun ChangePasswordDialog(onToast: (String) -> Unit, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var old by remember { mutableStateOf("") }
    var new by remember { mutableStateOf("") }
    val ruleHint = stringResource(R.string.vault_password_rule)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_change_my_password)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = old, onValueChange = { old = it },
                    label = { Text(stringResource(R.string.vault_current_password)) }, singleLine = true,
                )
                OutlinedTextField(
                    value = new, onValueChange = { new = it },
                    label = { Text(stringResource(R.string.ui_new_password_2)) }, singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (old.isBlank() || new.length < 4) {
                    onToast(ruleHint)
                    return@TextButton
                }
                onSave(old, new)
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** 时间戳(秒)→ "MM-dd HH:mm";0 返回 "-"。(原 ScreenScaffold.formatTs) */
private fun formatTs(sec: Long): String =
    if (sec <= 0) "-" else java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(sec * 1000))

/** 角色 → 中文标签。(原 ScreenScaffold.roleLabel) */
private fun roleLabel(role: String): String = when (role) {
    "admin" -> "管理员"
    "viewer" -> "只读"
    else -> "普通用户"
}
