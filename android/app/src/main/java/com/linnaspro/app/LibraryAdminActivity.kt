package com.linnaspro.app
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.space.SwitchRow
import com.linnaspro.app.ui.errtext.ErrorText

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.common.SubSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.7.0 存储库管理(仅管理员):编辑名称/路径/只读/启用,或删除存储库。v6 重绘为 Compose 正文。 */
class LibraryAdminActivity : ScreenScaffold() {
    /** Activity 级 Compose 弹层宿主。 */
    private val sheets = SheetHost(this)


    private val libsState = mutableStateOf<List<Library>>(emptyList())
    private val disksState = mutableStateOf<Map<String, DiskInfo>>(emptyMap())
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)
    private val selectedState = mutableStateOf<String?>(null)
    private val healthState = mutableStateOf("")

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
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(this@LibraryAdminActivity, e, R.string.lib_read_failed_body)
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
        val selectedId = selectedState.value ?: libs.firstOrNull()?.id
        SubColumn {
            when {
                loading && libs.isEmpty() -> SubLoading()
                error != null -> SubEmpty(getString(R.string.read_failed_title), error)
                libs.isEmpty() -> SubEmpty(getString(R.string.lib_empty), getString(R.string.lib_empty_hint), EmptyKind.Files)
                else -> {
                    val totalMB = disksState.value.values.sumOf { it.totalMB }
                    val usedMB = disksState.value.values.sumOf { (it.totalMB - it.freeMB).coerceAtLeast(0) }
                    SubStats(
                        listOf(
                            getString(R.string.lib_section) to libs.size.toString(),
                            getString(R.string.lib_stat_total) to formatBytes(totalMB),
                            getString(R.string.lib_stat_used) to formatBytes(usedMB),
                        ),
                    )
                    SubSection(getString(R.string.lib_section))
                    libs.forEachIndexed { index, lib ->
                        LibManageCard(
                            lib = lib,
                            disk = diskById[lib.id],
                            accent = LinNasAccents.palette[index % LinNasAccents.palette.size],
                            selected = lib.id == selectedId,
                            onSelect = {
                                selectedState.value = lib.id
                                loadHealth(lib.id)
                            },
                            onEdit = { showEdit(lib) },
                            onLongPress = { confirmDelete(lib) },
                        )
                    }
                    val sel = libs.firstOrNull { it.id == selectedId }
                    if (sel != null) {
                        SubSection(getString(R.string.lib_settings_title, sel.name))
                        SubCard {
                            KeyValueRow(getString(R.string.lib_path_row), sel.path)
                            KeyValueRow(getString(R.string.lib_prefix_row), "/" + sel.id)
                            Box(Modifier.fillMaxWidth().height(1.dp).background(LocalLinNasColors.current.outline.copy(alpha = 0.6f)))
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(getString(R.string.state_readonly), fontSize = 13.sp, color = LocalLinNasColors.current.text)
                                    Text(
                                        getString(R.string.lib_readonly_hint),
                                        fontSize = 12.sp, color = LocalLinNasColors.current.textDim,
                                    )
                                }
                                Switch(
                                    checked = sel.readOnly,
                                    onCheckedChange = { next -> updateReadOnly(sel, next) },
                                )
                            }
                            KeyValueRow(
                                getString(R.string.lib_mediahide_row),
                                getString(R.string.lib_mediahide_count, sel.mediaHide.size),
                            )
                        }
                        SubSection(getString(R.string.lib_health_section))
                        SubCard {
                            SubRow(
                card = false,
                                iconRes = R.drawable.ic_shield,
                                title = getString(R.string.lib_patrol_row),
                                subtitle = healthState.value.ifBlank { getString(R.string.lib_patrol_loading) },
                                onClick = { startActivity(android.content.Intent(this@LibraryAdminActivity, StorageActivity::class.java)) },
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(LocalLinNasColors.current.outline.copy(alpha = 0.6f)))
                            SubRow(
                card = false,
                                iconRes = R.drawable.ic_refresh,
                                title = getString(R.string.lib_reindex),
                                subtitle = getString(R.string.lib_reindex_sub),
                                onClick = { reindex() },
                            )
                            Box(Modifier.fillMaxWidth().height(1.dp).background(LocalLinNasColors.current.outline.copy(alpha = 0.6f)))
                            SubRow(
                card = false,
                                iconRes = R.drawable.ic_edit,
                                title = getString(R.string.lib_edit_action),
                                subtitle = getString(R.string.lib_edit_sub),
                                onClick = { showEdit(sel) },
                            )
                        }
                    }
                    SubSection(getString(R.string.lib_hint, libs.size))
                }
            }
        }
    }

    /** 设计稿式库卡:图标 + 名称 + 读写 chip + 路径 + 容量 + 进度条。 */
    @Composable
    private fun LibManageCard(
        lib: Library,
        disk: DiskInfo?,
        accent: androidx.compose.ui.graphics.Color,
        selected: Boolean,
        onSelect: () -> Unit,
        onEdit: () -> Unit,
        onLongPress: () -> Unit,
    ) {
        val c = LocalLinNasColors.current
        val acc = if (lib.readOnly) c.danger else accent
        SubCard {
            Column(Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                            .background(acc.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_server), null, tint = acc, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                lib.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                color = c.text, maxLines = 1,
                            )
                            if (!lib.enabled) {
                                Spacer(Modifier.width(6.dp))
                                Text(getString(R.string.state_disabled), fontSize = 12.sp, color = c.textDim)
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            lib.path,
                            fontSize = 12.sp, color = c.textDim, maxLines = 1,
                        )
                    }
                    Text(
                        if (lib.readOnly) getString(R.string.state_readonly) else getString(R.string.lib_readwrite),
                        fontSize = 11.sp, fontWeight = FontWeight.Medium, color = acc,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(acc.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))
                val ratio = usedRatio(disk)
                if (ratio != null) {
                    Box(
                        Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp))
                            .background(c.text.copy(alpha = 0.09f)),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(ratio).height(5.dp).clip(RoundedCornerShape(999.dp))
                                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(acc, acc.copy(alpha = 0.75f)))),
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                }
                Text(capacityLabel(disk), fontSize = 12.sp, color = c.textDim)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    getString(R.string.lib_edit_action), fontSize = 11.sp, color = c.primary,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onEdit)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }

    @Composable
    private fun KeyValueRow(label: String, value: String) {
        val c = LocalLinNasColors.current
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 12.sp, color = c.textDim, modifier = Modifier.weight(1f))
            Text(value, fontSize = 12.sp, color = c.text, maxLines = 1)
        }
    }

    private fun updateReadOnly(lib: Library, readOnly: Boolean) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    client.libUpdate(lib.id, lib.name, lib.path, readOnly, lib.enabled)
                }
                toast(getString(R.string.state_saved))
                load()
                load()
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(this@LibraryAdminActivity, e, R.string.err_generic))
            }
        }
    }

    private fun loadHealth(libId: String) {
        healthState.value = ""
        lifecycleScope.launch {
            val resp = runCatching { withContext(Dispatchers.IO) { client.disksHealth(libId) } }.getOrNull()
            val disk = resp?.optJSONArray("disks")?.optJSONObject(0)
            val status = disk?.optString("healthStatus").orEmpty()
            val temp = disk?.optInt("temperatureC", -1) ?: -1
            healthState.value = buildString {
                append(status.ifBlank { getString(R.string.lib_patrol_unknown) })
                if (temp > 0) append(" · " + temp + "°C")
            }
        }
    }

    private fun reindex() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.reindex() }
                toast(getString(R.string.lib_reindex_started))
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(this@LibraryAdminActivity, e, R.string.err_generic))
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

    /** A-17:与主界面同口径 —— 见 [FileFormat.sizeMB]。 */
    private fun formatBytes(mb: Long): String = FileFormat.sizeMB(mb)

    private fun showEdit(lib: Library) {
        var enabled = lib.enabled
        sheets.show {
            FormSheet(
                FormSheetState(
                    title = getString(R.string.lib_edit_title, lib.name),
                    fields = listOf(
                        FormField(
                            hint = getString(R.string.lib_display_name),
                            initial = lib.name,
                            required = true,
                            requiredError = getString(R.string.lib_name_required),
                        ),
                        FormField(
                            hint = getString(R.string.lib_server_path),
                            initial = lib.path,
                            required = true,
                            requiredError = getString(R.string.lib_name_required),
                        ),
                    ),
                    // 只读开关用分段选择器(原地选中);启用开关放附加内容里,复用通用开关行
                    segments = listOf(getString(R.string.lib_readwrite), getString(R.string.state_readonly)),
                    selectedSegment = if (lib.readOnly) 1 else 0,
                    extra = {
                        SwitchRow(
                            title = getString(R.string.lib_enabled),
                            checked = enabled,
                            onCheckedChange = { enabled = it },
                        )
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_save), FormActionStyle.Primary) { values, seg ->
                            val name = values[0]
                            val path = values[1]
                            val readOnly = seg == 1
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.libUpdate(lib.id, name, path, readOnly, enabled)
                                    }
                                    toast(getString(R.string.state_saved))
                                    load()
                                } catch (e: Exception) {
                                    ErrorText.logError(e)
                                    toast(ErrorText.friendlyText(this@LibraryAdminActivity, e, R.string.err_generic))
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmDelete(lib: Library) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.lib_delete_title),
                    subtitle = getString(R.string.lib_delete_body, lib.name),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.deleteLib(lib.id) }
                                toast(getString(R.string.state_deleted))
                                load()
                            } catch (e: Exception) {
                                ErrorText.logError(e)
                                toast(ErrorText.friendlyText(this@LibraryAdminActivity, e, R.string.err_generic))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
}
