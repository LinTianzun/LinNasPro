package com.linnaspro.app

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设备管理:设备列表 + 别名 / 禁止访问 / 踢下线。
 * 写操作(改名 / 禁止 / 踢下线 / 清空记录)仅管理员,与服务端 authorize 口径一致;
 * 非管理员只读查看列表,不显示会 403 的按钮。
 */
class DevicesActivity : ScreenScaffold() {

    private val devicesState = mutableStateOf<List<Device>>(emptyList())
    private val unreadState = androidx.compose.runtime.mutableIntStateOf(0)
    private val myIpState = mutableStateOf<String?>(null)
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)
    private val filterState = mutableStateOf(DevFilter.All)

    private enum class DevFilter { All, Online, Offline, Blocked }

    private val canManage: Boolean
        get() = SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole)

    override fun title() = getString(R.string.devices_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.devices_alerts)) { startActivity(Intent(this, AlertsActivity::class.java)) }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        if (canManage) addHeaderAction(getString(R.string.devices_clear)) { confirmClear() }
        composeScreen { DevicesBody() }
        load()
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val devices = try {
                withContext(Dispatchers.IO) { client.devices() }
            } catch (e: Exception) {
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(applicationContext, e, R.string.devices_read_failed_body)
                loadingState.value = false
                return@launch
            }
            val unread = try {
                withContext(Dispatchers.IO) { client.alerts().optInt("unread") }
            } catch (_: Exception) {
                0
            }
            val myIp = withContext(Dispatchers.IO) { localIpv4() }
            devicesState.value = devices
            unreadState.value = unread
            myIpState.value = myIp
            loadingState.value = false
        }
    }

    @Composable
    private fun DevicesBody() {
        val devices = devicesState.value
        val unread = unreadState.value
        val myIp = myIpState.value
        val loading = loadingState.value
        val error = errorState.value
        val filter = filterState.value
        val sorted = devices.sortedWith(
            compareByDescending<Device> { it.online && !it.blocked }
                .thenByDescending { it.last },
        )
        val visible = when (filter) {
            DevFilter.All -> sorted
            DevFilter.Online -> sorted.filter { it.online && !it.blocked }
            DevFilter.Offline -> sorted.filter { !it.online && !it.blocked }
            DevFilter.Blocked -> sorted.filter { it.blocked }
        }
        SubColumn {
            when {
                loading && devices.isEmpty() -> SubLoading()
                error != null && devices.isEmpty() -> {
                    SubEmpty(getString(R.string.read_failed_title), error)
                    SubAction(getString(R.string.action_retry), primary = true) { load() }
                }
                else -> {
                    if (error != null) SubNote(error)
                    SubSection(getString(R.string.label_overview))
                    SubStats(
                        listOf(
                            devices.size.toString() to getString(R.string.devices_list),
                            devices.count { it.online && !it.blocked }.toString() to getString(R.string.devices_stat_online),
                            devices.count { it.blocked }.toString() to getString(R.string.devices_stat_blocked),
                        ),
                    )
                    if (unread > 0) {
                        SubRow(
                            iconRes = R.drawable.ic_info,
                            title = getString(R.string.devices_unread_count, unread),
                            subtitle = getString(R.string.devices_alerts_center),
                            tint = LocalLinNasColors.current.danger,
                            onClick = { startActivity(Intent(this@DevicesActivity, AlertsActivity::class.java)) },
                        )
                    }
                    if (devices.isNotEmpty()) {
                        DevFilterRow(devices, filter) { filterState.value = it }
                    }
                    SubSection(getString(R.string.devices_section_connected) + " · " + visible.size)
                    when {
                        devices.isEmpty() -> SubEmpty(
                            getString(R.string.devices_empty),
                            getString(R.string.devices_empty_hint),
                            EmptyKind.Transfers,
                        )
                        visible.isEmpty() -> SubEmpty(
                            getString(R.string.devices_filter_empty),
                            getString(R.string.devices_filter_empty_hint),
                        )
                        else -> for (d in visible) {
                            val isMe = !myIp.isNullOrBlank() && d.ip == myIp
                            val (icon, platform) = devicePlatform(d.ua)
                            val title = deviceLabel(d) + if (isMe) getString(R.string.devices_this_device) else ""
                            val subtitle = buildString {
                                append(platform)
                                if (d.ip.isNotBlank()) append(" · ").append(d.ip)
                            }
                            val value = when {
                                d.blocked -> getString(R.string.devices_blocked)
                                d.online -> getString(R.string.devices_state_online)
                                else -> getString(R.string.devices_last_seen, formatTs(d.last))
                            }
                            val lin = LocalLinNasColors.current
                            val tint = when {
                                d.blocked -> lin.danger
                                d.online -> lin.success
                                else -> lin.textDim
                            }
                            // 在线设备:标题旁加实心绿点; blocked 用红点; 离线不加点。
                            val dotColor = when {
                                d.blocked -> lin.danger
                                d.online -> lin.success
                                else -> null
                            }
                            SubRow(
                                iconRes = icon,
                                title = title,
                                subtitle = subtitle,
                                trailing = value,
                                tint = tint,
                                dotColor = dotColor,
                                onClick = { showDevice(d) },
                            )
                        }
                    }
                }
            }
        }
    }

    /** 筛选胶囊:选中浅主题底 + 主题色加粗,与回收站/媒体库筛选同一套语言。 */
    @Composable
    private fun DevFilterRow(devices: List<Device>, selected: DevFilter, onSelect: (DevFilter) -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val options = listOf(
            DevFilter.All to devices.size,
            DevFilter.Online to devices.count { it.online && !it.blocked },
            DevFilter.Offline to devices.count { !it.online && !it.blocked },
            DevFilter.Blocked to devices.count { it.blocked },
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { (id, count) ->
                val active = id == selected
                val label = stringResource(R.string.devices_filter_count, filterTitle(id), count)
                Text(
                    text = label,
                    color = if (active) lin.primary else lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (active) lin.primary.copy(alpha = 0.12f) else Color.Transparent)
                        .clickable {
                            Haptics.selection(view)
                            onSelect(id)
                        }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }

    @Composable
    private fun filterTitle(id: DevFilter): String = when (id) {
        DevFilter.Online -> stringResource(R.string.devices_filter_online)
        DevFilter.Offline -> stringResource(R.string.devices_filter_offline)
        DevFilter.Blocked -> stringResource(R.string.devices_filter_blocked)
        DevFilter.All -> stringResource(R.string.audit_filter_all)
    }

    /** 设备展示名:别名 > 客户端上报名称 > IP。 */
    private fun deviceLabel(d: Device): String =
        d.alias.ifBlank { d.name }.ifBlank { d.ip }

    private val sheets = SheetHost(this)

    private fun showDevice(d: Device) {
        val info = mutableListOf(
            InfoRow("IP", d.ip.ifBlank { "-" }),
            InfoRow(getString(R.string.devices_client), d.ua.ifBlank { getString(R.string.devices_unknown_short) }),
            InfoRow(getString(R.string.devices_first_visit), formatTs(d.first)),
            InfoRow(getString(R.string.devices_last_active), formatTs(d.last)),
            InfoRow(getString(R.string.devices_visit_count), d.count.toString()),
        )
        if (d.blocked) {
            info += InfoRow(getString(R.string.label_status), getString(R.string.devices_status_blocked))
        }
        val actions = mutableListOf<FormAction>()
        if (canManage) {
            actions += FormAction(getString(R.string.devices_save_alias), FormActionStyle.Primary) { values, _ ->
                sheets.dismiss()
                runUpdate(d.id, values[0].trim(), d.blocked, getString(R.string.devices_alias_saved))
            }
            if (d.blocked) {
                actions += FormAction(getString(R.string.devices_unblock)) { _, _ ->
                    sheets.dismiss()
                    runUpdate(d.id, d.alias, false, getString(R.string.devices_unblocked))
                }
            } else {
                actions += FormAction(getString(R.string.devices_block)) { _, _ ->
                    sheets.dismiss()
                    confirmBlock(d)
                }
            }
            actions += FormAction(getString(R.string.devices_kick), FormActionStyle.Danger) { _, _ ->
                sheets.dismiss()
                confirmKick(d)
            }
        }
        actions += FormAction(getString(R.string.action_close)) { _, _ -> sheets.dismiss() }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = deviceLabel(d),
                    info = info,
                    fields = if (canManage) listOf(FormField(getString(R.string.devices_alias_hint), d.alias)) else emptyList(),
                    actions = actions,
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun runUpdate(id: String, alias: String, blocked: Boolean, okText: String) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.updateDevice(id, alias, blocked) }
                // 改的是本机自己,立刻同步本地别名,首页「照片备份」与备份设置页才能马上显示新名字
                // (否则要等下一轮备份任务上报后才更新;两处显示不一致)。
                if (id == com.linnaspro.app.backup.BackupConfig.expectedServerDeviceId(
                        com.linnaspro.app.Prefs.deviceId(),
                    )
                ) {
                    com.linnaspro.app.backup.BackupConfig.setDeviceAlias(applicationContext, alias)
                }
                toast(okText)
                load()
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(applicationContext, e, R.string.err_generic))
            }
        }
    }

    private fun confirmBlock(d: Device) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.devices_block_title),
                    subtitle = getString(R.string.devices_block_body),
                    confirmLabel = getString(R.string.devices_block),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = { runUpdate(d.id, d.alias, true, getString(R.string.devices_blocked_toast)) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmKick(d: Device) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.devices_kick_title),
                    subtitle = getString(R.string.devices_kick_body),
                    confirmLabel = getString(R.string.devices_kick),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                val n = withContext(Dispatchers.IO) { client.kickDevice(d.id) }
                                toast(getString(R.string.devices_kicked, n))
                                load()
                            } catch (e: Exception) {
                                ErrorText.logError(e)
                                toast(ErrorText.friendlyText(applicationContext, e, R.string.err_generic))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmClear() {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.devices_clear_title),
                    subtitle = getString(R.string.devices_clear_body),
                    confirmLabel = getString(R.string.devices_clear_action),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.clearDevices() }
                                toast(getString(R.string.devices_cleared))
                                load()
                            } catch (e: Exception) {
                                ErrorText.logError(e)
                                toast(ErrorText.friendlyText(applicationContext, e, R.string.err_generic))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 本机局域网 IPv4(用于标「本机」;取不到返回 null。 */
    private fun localIpv4(): String? = try {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }
            ?.hostAddress
    } catch (_: Exception) {
        null
    }

    /**
     * 按 UA 猜平台(仅展示用):Android 系 / 命令行脚本 / 桌面系统 / 未知。     * 口径与旧版设置页设备对话框一致。     */
    private fun devicePlatform(ua: String): Pair<Int, String> {
        val s = ua.trim().lowercase()
        if (s.isEmpty()) return Pair(R.drawable.ic_device_unknown, getString(R.string.devices_unknown))
        val androidKw = listOf("android", "mobile", "okhttp", "dalvik")
        val desktopKw = listOf("windows", "macintosh", "linux", "x11", "desktop")
        val scriptKw = listOf("python", "curl", "wget", "go-http", "libwww", "java/")
        return when {
            androidKw.any { it in s } -> Pair(R.drawable.ic_device_phone, getString(R.string.devices_platform_android))
            scriptKw.any { it in s } -> Pair(R.drawable.ic_device_desktop, getString(R.string.devices_platform_script))
            desktopKw.any { it in s } -> Pair(R.drawable.ic_device_desktop, getString(R.string.devices_platform_desktop))
            else -> Pair(R.drawable.ic_device_unknown, getString(R.string.devices_unknown))
        }
    }
}
