package com.linnaspro.app.ui.backup

import com.linnaspro.app.ui.compose.LinAlertDialog
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Library
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.Prefs
import com.linnaspro.app.devices
import com.linnaspro.app.R
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.backup.BackupCommandScheduler
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.backup.PhotoBackupScheduler
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.libs
import com.linnaspro.app.ls
import com.linnaspro.app.ui.picker.libraryVirtualPath
import com.linnaspro.app.ui.picker.parentVirtualPath
import com.linnaspro.app.ui.picker.physicalDirForVirtual
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.Snack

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
    /** 非空表示「在存储库里选路径」选择器打开;null 表示关闭。 */
    private var picker by mutableStateOf<BackupDirPickerState?>(null)
    /** 缓存库列表:用于把虚拟路径换算成物理路径展示。 */
    private var pickerLibs: List<Library> = emptyList()

    private val mediaPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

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
                    onEditDir = { openPicker() },
                    onEditDeviceName = {
                        startActivity(Intent(this, com.linnaspro.app.DevicesActivity::class.java))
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
            picker?.let { ps ->
                BackupDirPickerDialog(
                    state = ps,
                    onOpenLib = { lib -> enterPickerDir(libraryVirtualPath(lib)) },
                    onEnter = { vpath -> enterPickerDir(vpath) },
                    onUp = { pickerUp() },
                    onConfirm = { vpath -> applyPickedDir(vpath) },
                    onManual = {
                        // 保留旧流程的逃生口:需要填尚不存在的路径时可手动输入。
                        picker = null
                        dirDraft = state.dir
                        editingDir = true
                    },
                    onDismiss = { picker = null },
                )
            }
        }
        load()
    }

    private fun toast(msg: String) = Snack.show(msg)

    private fun load() {
        state = state.copy(
            enabled = BackupConfig.enabled(this),
            wifiOnly = BackupConfig.wifiOnly(this),
            dir = BackupConfig.targetDir(this),
            deviceName = BackupConfig.deviceName(this),
            lastResult = BackupConfig.lastResult(this),
            uploadedCount = BackupConfig.uploadedCount(this),
            // 角色以登录会话为准;Prefs 里的 "role" 从不写入,恒为 "user",曾导致管理员看不到服务端备份区。
            isAdmin = SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole),
            loading = true,
        )
        // 设备名以「设备管理」里的本机命名为准:进页面同步一次别名(失败静默,保留旧值)。
        lifecycleScope.launch {
            val alias = withContext(Dispatchers.IO) {
                runCatching {
                    val all = repo.raw.devices()
                    val selfId = BackupConfig.expectedServerDeviceId(Prefs.deviceId())
                    (all.firstOrNull { it.id == selfId }
                        ?: all.firstOrNull { it.name == BackupConfig.defaultDeviceName() })?.alias.orEmpty()
                }.getOrDefault("")
            }
            BackupConfig.setDeviceAlias(this@BackupActivity, alias)
            state = state.copy(deviceName = BackupConfig.deviceName(this@BackupActivity))
        }
        // 物理路径改成懒加载(点目录行时拉一次库列表),这里不再急切请求,免得进页面就多一次 IO。
        if (!state.isAdmin) {
            state = state.copy(loading = false)
            return
        }
        lifecycleScope.launch {
            val status = runCatching { repo.serverBackupStatus() }.getOrNull()
            state = state.copy(server = status, loading = false)
        }
    }

    /**
     * 目录变化后重算展示用物理路径。
     *
     * 库列表没缓存过(物理路径还没懒加载)时不动,保持「未查」状态;这样页面不会因为
     * 一次没必要的换算又把「—」提前显示出来。
     */
    private fun refreshPhysicalDir(dir: String) {
        if (pickerLibs.isEmpty() && !state.physicalLoaded) return
        state = state.copy(physicalDir = physicalDirForVirtual(pickerLibs, dir), physicalLoaded = true)
    }

    // ---------- 备份目录:在存储库里选路径 ----------

    /** 打开选择器:先列存储库,选中库后逐级浏览子目录。 */
    private fun openPicker() {
        picker = BackupDirPickerState(path = "", libs = pickerLibs, loading = true)
        lifecycleScope.launch {
            val libs = withContext(Dispatchers.IO) {
                runCatching { LinNasProClient().libs() }.getOrDefault(emptyList())
            }
            pickerLibs = libs
            // 顺手把物理路径算出来(失败就是空串,页面显示「—」,不额外弹错)。
            state = state.copy(
                physicalDir = physicalDirForVirtual(libs, state.dir),
                physicalLoaded = true,
            )
            picker = picker?.copy(
                libs = libs,
                loading = false,
                error = if (libs.isEmpty()) getString(R.string.backup_pick_failed) else null,
            )
        }
    }

    /** 进入某个虚拟目录并列出子目录。 */
    private fun enterPickerDir(vpath: String) {
        if (picker == null) return
        picker = picker?.copy(path = vpath, entries = emptyList(), loading = true, error = null)
        lifecycleScope.launch {
            val resp = withContext(Dispatchers.IO) {
                runCatching { LinNasProClient().ls(vpath) }.getOrNull()
            }
            val current = picker ?: return@launch
            if (current.path != vpath) return@launch
            picker = current.copy(
                entries = resp?.entries ?: emptyList(),
                loading = false,
                error = if (resp == null || !resp.exists) getString(R.string.backup_pick_failed) else null,
            )
        }
    }

    /** 上一级;库根再往上回到存储库列表。 */
    private fun pickerUp() {
        val current = picker ?: return
        val parent = parentVirtualPath(current.path)
        if (parent.isBlank()) {
            picker = current.copy(path = "", entries = emptyList(), loading = false, error = null)
        } else {
            enterPickerDir(parent)
        }
    }

    /** 选中目录:落本地偏好(虚拟路径,与旧值格式一致)+ 上报服务端。 */
    private fun applyPickedDir(vpath: String) {
        val normalized = BackupConfig.normalizeDir(vpath.trim())
        if (normalized.isBlank()) return
        BackupConfig.setTargetDir(this, normalized)
        state = state.copy(dir = normalized)
        refreshPhysicalDir(normalized)
        picker = null
        reportBackup()
        toast(getString(R.string.backup_dir_saved, normalized))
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
        refreshPhysicalDir(dir)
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
        val perms: Array<String> = when {
            // Android 14:除了「全部允许」还有「仅选择部分照片」,两种都要能备份
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (perms.none { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            mediaPermission.launch(perms)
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
    LinAlertDialog(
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
    LinAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(androidx.compose.ui.res.stringResource(R.string.backup_records)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn {
                items(names.size, key = { i -> "$i:${names[i]}" }) { i ->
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

/**
 * 本机设备命名:只改本地偏好(BackupConfig.device_name);空串保存后回落到机型名。
 *
 * 命名影响首页备份汇总/记录里显示的本机名字;是否随上报传给服务端由调用方决定。
 */
@androidx.compose.runtime.Composable
private fun DeviceNameDialog(
    initial: String,
    defaultName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var text by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(initial) }
    LinAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(androidx.compose.ui.res.stringResource(R.string.backup_device_name)) },
        text = {
            androidx.compose.foundation.layout.Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text(androidx.compose.ui.res.stringResource(R.string.backup_device_name_hint)) },
                )
                Text(
                    androidx.compose.ui.res.stringResource(R.string.backup_device_name_default, defaultName),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = androidx.compose.ui.Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }) {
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
