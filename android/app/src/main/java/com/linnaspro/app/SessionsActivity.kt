package com.linnaspro.app

import android.os.Bundle
import android.widget.Toast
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
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasColors
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.data.NasRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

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
            }
            if (showChangePassword) ChangePasswordDialog(
                onToast = { toast(it) },
                onDismiss = { showChangePassword = false },
                onSave = { old, new ->
                    lifecycleScope.launch {
                        try {
                            repo.raw.changeMyPassword(old, new)
                            showChangePassword = false
                            toast("密码已修改")
                        } catch (e: Exception) {
                            toast("修改失败: ${e.message}")
                        }
                    }
                },
            )
            revokeTarget?.let { s ->
                ConfirmDialog(
                    title = "吊销会话",
                    text = buildString {
                        append("吊销「${s.username}」在 ${s.ip.ifBlank { "—" }} 上的会话?")
                        if (s.current) append("\n\n注意:这是当前设备的会话,吊销后需要重新登录。")
                    },
                    confirmText = "吊销",
                    destructive = true,
                    onDismiss = { revokeTarget = null },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                repo.raw.revokeSession(s.id)
                                revokeTarget = null
                                toast("已吊销")
                                load()
                            } catch (e: Exception) {
                                toast("失败: ${e.message}")
                            }
                        }
                    },
                )
            }
        }
        load()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun load() {
        loading = true
        error = null
        lifecycleScope.launch {
            try {
                sessions = repo.raw.sessions()
            } catch (e: Exception) {
                sessions = emptyList()
                error = e.message ?: "无法获取会话列表"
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
            Row(
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onBack) { Text("返回", color = lin.primary, fontSize = 13.sp) }
                Text(
                    "会话管理",
                    modifier = Modifier.weight(1f),
                    color = lin.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onChangePassword) { Text("改密码", color = lin.primary, fontSize = 13.sp) }
                TextButton(onClick = onRefresh) { Text("刷新", color = lin.primary, fontSize = 13.sp) }
            }
            HorizontalDivider(color = lin.outline, modifier = Modifier.padding(horizontal = 16.dp))

            when {
                loading && sessions.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = lin.primary)
                }
                error != null && sessions.isEmpty() -> EmptyState("读取失败", error!!, lin)
                sessions.isEmpty() -> EmptyState("没有活跃会话", "当前没有设备登录到服务器", lin)
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    val current = sessions.filter { it.current }
                    val others = sessions.filter { !it.current }
                    if (current.isNotEmpty()) {
                        item { SectionHeader("当前会话", lin) }
                        items(current, key = { it.id }) { s ->
                            SessionRow(s, lin, onClick = { onClick(s) })
                            HorizontalDivider(color = lin.outline)
                        }
                    }
                    if (others.isNotEmpty()) {
                        item { SectionHeader("其他会话", lin) }
                        items(others, key = { it.id }) { s ->
                            SessionRow(s, lin, onClick = { onClick(s) })
                            HorizontalDivider(color = lin.outline)
                        }
                    }
                    item {
                        Text(
                            "共 ${sessions.size} 个会话 · 点按可吊销",
                            color = lin.textDim, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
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
        if (s.current) Text("本机", color = lin.primary, fontSize = 12.sp)
    }
}

@Composable
private fun SectionHeader(text: String, lin: LinNasColors) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) {
        Box(Modifier.size(8.dp).background(lin.primary, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, color = lin.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EmptyState(title: String, hint: String, lin: LinNasColors) {
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(88.dp).background(Color.Transparent, CircleShape)
                    .background(lin.surfaceHigh, CircleShape),
            )
            Spacer(Modifier.height(12.dp))
            Text(title, color = lin.text, fontSize = 15.sp)
            Text(hint, color = lin.textDim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 32.dp))
        }
    }
}

@Composable
private fun ChangePasswordDialog(onToast: (String) -> Unit, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var old by mutableStateOf("")
    var new by mutableStateOf("")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改我的密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = old, onValueChange = { old = it },
                    label = { Text("当前密码") }, singleLine = true,
                )
                OutlinedTextField(
                    value = new, onValueChange = { new = it },
                    label = { Text("新密码") }, singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (old.isBlank() || new.length < 4) {
                    onToast("请填写当前密码,新密码至少 4 位")
                    return@TextButton
                }
                onSave(old, new)
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    destructive: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (destructive) LocalLinNasColors.current.danger else LocalLinNasColors.current.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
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
