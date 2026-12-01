package com.linnaspro.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material3.MaterialTheme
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
 * v1.7.0 网络唤醒(WoL) —— Phase B Compose 试点:
 * 首个 Jetpack Compose 页面(原 ScreenScaffold + ScreenUi 实现整体重写),
 * 数据走 Phase A 的 NasRepository;主题由 LinNasTheme 运行时映射当前 XML 主题。
 */
@AndroidEntryPoint
class WolActivity : ComponentActivity() {

    @Inject
    lateinit var repo: NasRepository

    // 页面 UI 状态(简单页面直接用 mutableStateOf,不单独建 ViewModel)
    private var hosts by mutableStateOf<List<WolHost>>(emptyList())
    private var loading by mutableStateOf(false)
    private var error by mutableStateOf<String?>(null)
    private var showAdd by mutableStateOf(false)
    private var deleteTarget by mutableStateOf<WolHost?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this)) // 与 XML 页面同源的主题(切换 recreate)
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                WolScreen(
                    hosts = hosts,
                    loading = loading,
                    error = error,
                    onBack = { finish() },
                    onRefresh = { load() },
                    onAdd = { showAdd = true },
                    onClick = { send(it) },
                    onLongClick = { deleteTarget = it },
                )
            }
            if (showAdd) AddHostDialog(
                onToast = { toast(it) },
                onDismiss = { showAdd = false },
                onSave = { name, mac ->
                    lifecycleScope.launch {
                        try {
                            repo.raw.wolAdd(name, mac)
                            showAdd = false
                            toast("已保存")
                            load()
                        } catch (e: Exception) {
                            toast("保存失败: ${e.message}")
                        }
                    }
                },
            )
            deleteTarget?.let { h ->
                ConfirmDialog(
                    title = "删除主机",
                    text = "删除「${h.name}」?",
                    confirmText = "删除",
                    destructive = true,
                    onDismiss = { deleteTarget = null },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                repo.raw.wolDelete(h.id)
                                deleteTarget = null
                                toast("已删除")
                                load()
                            } catch (e: Exception) {
                                toast("删除失败: ${e.message}")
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
                hosts = repo.raw.wolList()
            } catch (e: Exception) {
                hosts = emptyList()
                error = e.message ?: "无法获取唤醒主机列表"
            } finally {
                loading = false
            }
        }
    }

    private fun send(h: WolHost) {
        lifecycleScope.launch {
            try {
                repo.raw.wolSend(h.mac)
                toast("已向 ${h.mac} 发送唤醒包")
            } catch (e: Exception) {
                toast("发送失败: ${e.message}")
            }
        }
    }
}

@Composable
private fun WolScreen(
    hosts: List<WolHost>,
    loading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onAdd: () -> Unit,
    onClick: (WolHost) -> Unit,
    onLongClick: (WolHost) -> Unit,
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
                    "网络唤醒",
                    modifier = Modifier.weight(1f),
                    color = lin.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onAdd) { Text("添加", color = lin.primary, fontSize = 13.sp) }
                TextButton(onClick = onRefresh) { Text("刷新", color = lin.primary, fontSize = 13.sp) }
            }
            HorizontalDivider(color = lin.outline, modifier = Modifier.padding(horizontal = 16.dp))

            when {
                loading && hosts.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = lin.primary)
                }
                error != null && hosts.isEmpty() -> EmptyState("读取失败", error!!, lin)
                hosts.isEmpty() -> EmptyState("还没有保存的唤醒主机", "点右上角「添加」,保存名称与 MAC 地址", lin)
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item { SectionHeader("唤醒主机", lin) }
                    items(hosts, key = { it.id }) { h ->
                        HostRow(h, lin, onClick = { onClick(h) }, onLongClick = { onLongClick(h) })
                        HorizontalDivider(color = lin.outline)
                    }
                    item {
                        Text(
                            "共 ${hosts.size} 台 · 点按发送唤醒包,长按删除",
                            color = lin.textDim, fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HostRow(h: WolHost, lin: LinNasColors, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(42.dp).background(lin.surfaceHigh, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("MAC", color = lin.primary, fontSize = 10.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.name.ifBlank { h.mac }, color = lin.text, fontSize = 15.sp)
            Text("MAC 地址", color = lin.textDim, fontSize = 12.sp)
        }
        Text(h.mac, color = lin.textDim, fontSize = 12.sp)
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
private fun AddHostDialog(onToast: (String) -> Unit, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by mutableStateOf("")
    var mac by mutableStateOf("")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加唤醒主机") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称(如 客厅电脑)") }, singleLine = true)
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC(如 AA:BB:CC:DD:EE:FF)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (mac.isBlank()) {
                    onToast("请填写 MAC")
                    return@TextButton
                }
                onSave(name, mac)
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
