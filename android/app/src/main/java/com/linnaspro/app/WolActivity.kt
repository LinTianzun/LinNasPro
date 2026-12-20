package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Bundle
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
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
                            repo.wolAdd(name, mac)
                            showAdd = false
                            toast(getString(R.string.state_saved))
                            load()
                        } catch (e: Exception) {
                            toast(getString(R.string.save_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                },
            )
            deleteTarget?.let { h ->
                ConfirmDialog(
                    title = getString(R.string.ui_delete_host),
                    text = getString(R.string.wol_delete_confirm, h.name),
                    confirmText = getString(R.string.action_delete),
                    destructive = true,
                    onDismiss = { deleteTarget = null },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                repo.wolDelete(h.id)
                                deleteTarget = null
                                toast(getString(R.string.state_deleted))
                                load()
                            } catch (e: Exception) {
                                toast(getString(R.string.delete_failed, ErrorText.reason(applicationContext, e)))
                            }
                        }
                    },
                )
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
                hosts = repo.wolList()
            } catch (e: Exception) {
                hosts = emptyList()
                error = ErrorText.friendlyText(applicationContext, e, R.string.ui_couldn_t_load_the_wake)
            } finally {
                loading = false
            }
        }
    }

    private fun send(h: WolHost) {
        lifecycleScope.launch {
            try {
                repo.wolSend(h.mac)
                toast(getString(R.string.wol_sent, h.mac))
            } catch (e: Exception) {
                toast(getString(R.string.wol_send_failed, ErrorText.reason(applicationContext, e)))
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
            ScreenTopBar(stringResource(R.string.settings_wol), onBack, actions = listOf(stringResource(R.string.action_add) to onAdd, stringResource(R.string.action_refresh) to onRefresh))

            when {
                loading && hosts.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = lin.primary)
                }
                error != null && hosts.isEmpty() -> EmptyState(stringResource(R.string.read_failed_title), error!!)
                hosts.isEmpty() -> EmptyState(stringResource(R.string.ui_no_wake_hosts_saved_yet), stringResource(R.string.ui_tap_add_at_the_top))
                else -> LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item { SectionHeader(stringResource(R.string.ui_wake_host)) }
                    items(hosts, key = { it.id }) { h ->
                        HostRow(h, lin, onClick = { onClick(h) }, onLongClick = { onLongClick(h) })
                        HorizontalDivider(color = lin.outline)
                    }
                    item {
                        Text(
                            stringResource(R.string.wol_host_count, hosts.size),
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
            Text(stringResource(R.string.wol_mac_badge), color = lin.primary, fontSize = 11.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(h.name.ifBlank { h.mac }, color = lin.text, fontSize = 15.sp)
            Text(stringResource(R.string.ui_mac_address), color = lin.textDim, fontSize = 12.sp)
        }
        Text(h.mac, color = lin.textDim, fontSize = 12.sp)
    }
}

@Composable
private fun AddHostDialog(onToast: (String) -> Unit, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ui_add_wake_host)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.ui_name_e_g_living_room)) }, singleLine = true)
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text(stringResource(R.string.ui_mac_e_g_aa_bb)) }, singleLine = true)
            }
        },
        confirmButton = {
            val macRequired = stringResource(R.string.ui_enter_the_mac_address)
            TextButton(onClick = {
                if (mac.isBlank()) {
                    onToast(macRequired)
                    return@TextButton
                }
                onSave(name, mac)
            }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
