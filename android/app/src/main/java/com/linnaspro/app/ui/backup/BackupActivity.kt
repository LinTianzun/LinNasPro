package com.linnaspro.app.ui.backup

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.backup.BackupCommandScheduler
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.backup.PhotoBackupScheduler
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.data.NasRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * 备份与恢复页(v4 界面改版 P4):A 区本机相册备份 + B 区服务器异地备份(仅管理员)。
 *
 * 原逻辑散在 `SettingsTabController.setupBackup()` 里(依赖 XML 控件 id),这里改为
 * 独立 Activity + Compose 页面;行为与 1.8.92 一致:开关/目录/仅 Wi-Fi 落
 * `BackupConfig`,并上报服务端(`backupSave`/`backupReport`),调度器负责实际执行。
 */
@AndroidEntryPoint
class BackupActivity : ComponentActivity() {

    @Inject
    lateinit var repo: NasRepository

    private var state by mutableStateOf(BackupUiState())
    private var editingDir by mutableStateOf(false)
    private var dirDraft by mutableStateOf("")
    private var records by mutableStateOf<List<String>?>(null)

    private val mediaPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                BackupScreen(
                    state = state,
                    onBack = { finish() },
                    onToggleEnabled = { saveBackup(it) },
                    onToggleWifi = { on ->
                        BackupConfig.setWifiOnly(this, on)
                        state = state.copy(wifiOnly = on)
                        reportBackup()
                    },
                    onEditDir = {
                        dirDraft = state.dir
                        editingDir = true
                    },
                    onRunNow = {
                        saveBackup(true)
                        ensureMediaPermission()
                        PhotoBackupScheduler.runNow(this)
                        toast(getString(R.string.backup_queued))
                    },
                    onRecords = { loadRecords() },
                    onServerRun = { runServerBackup() },
                    onServerVerify = { verifyServerBackup() },
                    onRefresh = { load() },
                )
            }
            if (editingDir) {
                DirDialog(
                    initial = dirDraft,
                    onDismiss = { editingDir = false },
                    onSave = { dir ->
                        editingDir = false
                        BackupConfig.setTargetDir(this, dir)
                        state = state.copy(dir = dir)
                        reportBackup()
                    },
                )
            }
            records?.let { names ->
                RecordsDialog(names = names, onDismiss = { records = null })
            }
        }
        load()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun load() {
        state = state.copy(
            enabled = BackupConfig.enabled(this),
            wifiOnly = BackupConfig.wifiOnly(this),
            dir = BackupConfig.targetDir(this),
            lastResult = BackupConfig.lastResult(this),
            uploadedCount = BackupConfig.uploadedCount(this),
            isAdmin = Prefs.get("role", "user") == "admin",
            loading = true,
        )
        if (!state.isAdmin) {
            state = state.copy(loading = false)
            return
        }
        lifecycleScope.launch {
            val status = runCatching { repo.serverBackupStatus() }.getOrNull()
            state = state.copy(server = status, loading = false)
        }
    }

    /** 与旧设置页一致的保存语义:落本地配置 + 上报服务端 + 启停调度。 */
    private fun saveBackup(enable: Boolean) {
        val dir = BackupConfig.normalizeDir(
            state.dir.trim().ifBlank { getString(R.string.backup_default_dir) },
        )
        BackupConfig.setTargetDir(this, dir)
        BackupConfig.setWifiOnly(this, state.wifiOnly)
        BackupConfig.setEnabled(this, enable)
        state = state.copy(enabled = enable, dir = dir)
        reportBackup()
        if (enable) {
            ensureMediaPermission()
            PhotoBackupScheduler.schedule(this)
            BackupCommandScheduler.schedule(this)
            toast(getString(R.string.backup_enabled_to, dir))
        } else {
            PhotoBackupScheduler.cancel(this)
            BackupCommandScheduler.cancel(this)
            toast(getString(R.string.backup_disabled))
        }
    }

    private fun reportBackup() {
        val dir = BackupConfig.targetDir(this)
        lifecycleScope.launch {
            runCatching { repo.backupSave(dir = dir) }
            runCatching {
                repo.backupReport(
                    enabled = BackupConfig.enabled(this@BackupActivity),
                    wifiOnly = BackupConfig.wifiOnly(this@BackupActivity),
                    dir = dir,
                    result = BackupConfig.lastResult(this@BackupActivity),
                    keys = BackupConfig.uploadedKeyCount(this@BackupActivity),
                    lastTs = BackupConfig.lastTs(this@BackupActivity),
                )
            }
        }
    }

    private fun ensureMediaPermission() {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
            mediaPermission.launch(perm)
        }
    }

    private fun loadRecords() {
        lifecycleScope.launch {
            val names = BackupConfig.uploadedNames(this@BackupActivity).takeLast(50).reversed()
            val devices = runCatching { repo.backupDevices() }.getOrDefault(emptyList())
            records = names.map { n -> n } + devices.map { d ->
                val status = if (d.enabled) getString(R.string.backup_dev_on) else getString(R.string.backup_dev_off)
                "${d.name.ifBlank { d.id }} · $status"
            }
            if (records?.isEmpty() == true) {
                records = null
                toast(getString(R.string.backup_no_records))
            }
        }
    }

    private fun runServerBackup() {
        lifecycleScope.launch {
            try {
                repo.serverBackupRun()
                toast(getString(R.string.backup_server_started))
            } catch (e: Exception) {
                toast(getString(R.string.backup_server_fail, e.message ?: ""))
            }
            load()
        }
    }

    private fun verifyServerBackup() {
        lifecycleScope.launch {
            try {
                val msg = repo.serverBackupVerify()
                toast(msg.ifBlank { getString(R.string.backup_verify_ok) })
            } catch (e: Exception) {
                toast(getString(R.string.backup_verify_fail, e.message ?: ""))
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun DirDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(androidx.compose.ui.res.stringResource(R.string.backup_dir)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(androidx.compose.ui.res.stringResource(R.string.backup_dir_hint)) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(BackupConfig.normalizeDir(text.trim())) }) {
                Text(androidx.compose.ui.res.stringResource(R.string.backup_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(R.string.backup_cancel))
            }
        },
    )
}

@androidx.compose.runtime.Composable
private fun RecordsDialog(names: List<String>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(androidx.compose.ui.res.stringResource(R.string.backup_records)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn {
                items(names.size) { i ->
                    Text(
                        names[i],
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        modifier = androidx.compose.ui.Modifier.padding(vertical = 3.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(R.string.backup_close))
            }
        },
    )
}
