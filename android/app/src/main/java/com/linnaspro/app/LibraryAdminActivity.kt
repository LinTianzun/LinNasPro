package com.linnaspro.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.7.0 存储库管理(仅管理员):编辑名称/路径/只读/启用,或删除存储库。v6 重绘为 Compose 正文。 */
class LibraryAdminActivity : ScreenScaffold() {

    private val libsState = mutableStateOf<List<Library>>(emptyList())
    private val disksState = mutableStateOf<Map<String, DiskInfo>>(emptyMap())
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

    override fun title() = getString(R.string.lib_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_add)) { showAddLibrarySheet { load() } }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { LibsBody() }
        load()
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            // /api/libs 只有名称/路径/开关,没有容量;容量来自 /api/disks(按存储库 id 对应)。
            // 两次请求分开兜底:磁盘信息失败(比如旧版服务端没有该接口)只退化为「容量未知」,
            // 不能连累存储库列表本身。
            val libs = try {
                withContext(Dispatchers.IO) { client.libs() }
            } catch (e: Exception) {
                errorState.value = e.message ?: getString(R.string.lib_read_failed_body)
                loadingState.value = false
                return@launch
            }
            val disks = try {
                withContext(Dispatchers.IO) { client.disks() }
            } catch (_: Exception) {
                emptyList<DiskInfo>()
            }
            libsState.value = libs
            disksState.value = disks.associateBy { it.id }
            loadingState.value = false
        }
    }

    @Composable
    private fun LibsBody() {
        val libs = libsState.value
        val diskById = disksState.value
        val loading = loadingState.value
        val error = errorState.value
        SubColumn {
            when {
                loading && libs.isEmpty() -> SubLoading()
                error != null -> SubEmpty(getString(R.string.read_failed_title), error)
                libs.isEmpty() -> SubEmpty(getString(R.string.lib_empty), getString(R.string.lib_empty_hint))
                else -> {
                    SubSection(getString(R.string.lib_section))
                    for (lib in libs) {
                        val disk = diskById[lib.id]
                        val flags = buildString {
                            if (lib.readOnly) append(getString(R.string.state_readonly))
                            if (!lib.enabled) {
                                if (isNotEmpty()) append(" · ")
                                append(getString(R.string.state_disabled))
                            }
                        }
                        SubRow(
                            iconRes = R.drawable.ic_server,
                            title = lib.name,
                            // 副标题两行:第一行路径,第二行容量(已用/总量/百分比)
                            subtitle = "${lib.path}\n${capacityLabel(disk)}",
                            trailing = flags.ifBlank { getString(R.string.lib_readwrite) },
                            tint = if (lib.enabled) LocalLinNasColors.current.primary else LocalLinNasColors.current.textDim,
                            progress = usedRatio(disk),
                            onClick = { showEdit(lib) },
                            onLongClick = { confirmDelete(lib) },
                        )
                    }
                    SubSection(getString(R.string.lib_hint, libs.size))
                }
            }
        }
    }

    /** 容量文案:用已用/总量;拿不到磁盘信息或总量为 0 时退化为「容量未知」。 */
    private fun capacityLabel(disk: DiskInfo?): String {
        val d = disk ?: return getString(R.string.lib_capacity_unknown)
        if (d.totalMB <= 0) return getString(R.string.lib_capacity_unknown)
        val used = (d.totalMB - d.freeMB).coerceAtLeast(0)
        val pct = (used * 100 / d.totalMB).coerceIn(0, 100)
        return getString(R.string.lib_capacity, formatBytes(used), formatBytes(d.totalMB), pct)
    }

    /** 进度条比例;拿不到容量时返回 null(不画进度条)。 */
    private fun usedRatio(disk: DiskInfo?): Float? {
        val d = disk ?: return null
        if (d.totalMB <= 0) return null
        return ((d.totalMB - d.freeMB).toDouble() / d.totalMB).toFloat().coerceIn(0f, 1f)
    }

    /** MB → 「1.2 TB / 812 GB / 123 MB」,与主界面 fmtGB 同口径(1024 进制)。 */
    private fun formatBytes(mb: Long): String {
        if (mb <= 0) return "0 MB"
        val tb = mb / 1024.0 / 1024.0
        return when {
            tb >= 1 -> String.format(java.util.Locale.US, "%.1f TB", tb)
            mb >= 1024 -> String.format(java.util.Locale.US, "%.0f GB", mb / 1024.0)
            else -> "$mb MB"
        }
    }

    private fun showEdit(lib: Library) {
        val sheet = Sheet(this, getString(R.string.lib_edit_title, lib.name))
        sheet.input(getString(R.string.lib_display_name), lib.name)
        sheet.input(getString(R.string.lib_server_path), lib.path)
        // 两个布尔开关改用分段选择器:原地选中,不必再拼 CheckBox
        var readOnly = lib.readOnly
        var enabled = lib.enabled
        sheet.segmented(listOf(getString(R.string.lib_readwrite), getString(R.string.state_readonly)), if (lib.readOnly) 1 else 0) { i -> readOnly = i == 1 }
        sheet.segmented(listOf(getString(R.string.state_disabled), getString(R.string.lib_enabled)), if (lib.enabled) 1 else 0) { i -> enabled = i == 1 }
        sheet.primary(getString(R.string.action_save)) {
            val name = sheet.value(0)
            val path = sheet.value(1)
            if (name.isBlank() || path.isBlank()) {
                sheet.inputView(0)?.error = getString(R.string.lib_name_required)
                toast(getString(R.string.lib_name_required))
                return@primary
            }
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        client.libUpdate(lib.id, name, path, readOnly, enabled)
                    }
                    sheet.dismiss()
                    toast(getString(R.string.state_saved))
                    load()
                } catch (e: Exception) { toast(getString(R.string.save_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmDelete(lib: Library) {
        val sheet = Sheet(
            this,
            getString(R.string.lib_delete_title),
            getString(R.string.lib_delete_body, lib.name),
        )
        sheet.danger(getString(R.string.action_delete)) {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.deleteLib(lib.id) }
                    toast(getString(R.string.state_deleted))
                    load()
                } catch (e: Exception) { toast(getString(R.string.delete_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }
}
