package com.linnaspro.app.ui.me

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 「我的」里的可点入口;值即 MainActivity 的路由 key。 */
enum class MeItem(val adminOnly: Boolean = false) {
    Space, Vault,
    Backup, BackupDevices, Shares,
    LibraryAdmin(true), Storage, Maintenance, Tasks,
    Password, Sessions, Devices, Biometric, NewDeviceAlert,
    Theme, DarkMode, Language,
    BackupPrefs, DownloadDir, OfflineCache,
    VersionCheck, About, Help,
    Alerts, Audit, Users(true),
}

/** 一行入口;enabled=false 表示设计有、功能未接(置灰显示「即将到来」)。 */
data class MeRow(
    val item: MeItem,
    @StringRes val labelRes: Int,
    val sub: String = "",
    val enabled: Boolean = true,
)

/** 一个分组(标题 + 行)。 */
data class MeGroup(val titleRes: Int, val rows: List<MeRow>)

/** 「我的」静态结构:纯数据,可单测分组与权限过滤。 */
fun buildGroups(isAdmin: Boolean): List<MeGroup> = listOf(
    MeGroup(R.string.me_group_personal, listOf(
        MeRow(MeItem.Space, R.string.me_item_space),
        MeRow(MeItem.Vault, R.string.me_item_vault),
    )),
    MeGroup(R.string.me_group_security, listOf(
        MeRow(MeItem.Backup, R.string.me_item_backup),
        MeRow(MeItem.BackupDevices, R.string.me_item_backup_devices),
        MeRow(MeItem.Shares, R.string.me_item_shares),
    )),
    MeGroup(R.string.me_group_storage, listOf(
        MeRow(MeItem.LibraryAdmin, R.string.me_item_library_admin),
        MeRow(MeItem.Storage, R.string.me_item_storage),
        MeRow(MeItem.Maintenance, R.string.me_item_maintenance),
        MeRow(MeItem.Tasks, R.string.me_item_tasks, enabled = false),
    )),
    MeGroup(R.string.me_group_account, listOf(
        MeRow(MeItem.Password, R.string.me_item_password),
        MeRow(MeItem.Sessions, R.string.me_item_sessions),
        MeRow(MeItem.Devices, R.string.me_item_devices),
        MeRow(MeItem.Biometric, R.string.me_item_biometric, enabled = false),
        MeRow(MeItem.NewDeviceAlert, R.string.me_item_new_device, enabled = false),
    )),
    MeGroup(R.string.me_group_appearance, listOf(
        MeRow(MeItem.Theme, R.string.me_item_theme),
        MeRow(MeItem.DarkMode, R.string.me_item_dark, enabled = false),
        MeRow(MeItem.Language, R.string.me_item_language),
    )),
    MeGroup(R.string.me_group_transfer, listOf(
        MeRow(MeItem.BackupPrefs, R.string.me_item_backup_prefs),
        MeRow(MeItem.DownloadDir, R.string.me_item_download_dir),
        MeRow(MeItem.OfflineCache, R.string.me_item_offline),
    )),
    MeGroup(R.string.me_group_about, listOf(
        MeRow(MeItem.VersionCheck, R.string.me_item_version_check),
        MeRow(MeItem.About, R.string.me_item_about),
        MeRow(MeItem.Help, R.string.me_item_help, enabled = false),
    )),
    MeGroup(R.string.me_group_system, listOf(
        MeRow(MeItem.Alerts, R.string.me_item_alerts),
        MeRow(MeItem.Audit, R.string.me_item_audit),
        MeRow(MeItem.Users, R.string.me_item_users),
    )),
).map { g -> if (isAdmin) g else g.copy(rows = g.rows.filter { !it.item.adminOnly }) }

private fun iconOf(item: MeItem): Int = when (item) {
    MeItem.Space -> R.drawable.ic_chat
    MeItem.Vault -> R.drawable.ic_lock
    MeItem.Backup, MeItem.BackupPrefs, MeItem.BackupDevices -> R.drawable.ic_cloud
    MeItem.Shares -> R.drawable.ic_link
    MeItem.LibraryAdmin -> R.drawable.ic_library
    MeItem.Storage -> R.drawable.ic_grid
    MeItem.Maintenance -> R.drawable.ic_wrench
    MeItem.Tasks -> R.drawable.ic_scan
    MeItem.Password -> R.drawable.ic_key
    MeItem.Sessions -> R.drawable.ic_session
    MeItem.Devices -> R.drawable.ic_devices
    MeItem.Biometric -> R.drawable.ic_login_fingerprint
    MeItem.NewDeviceAlert -> R.drawable.ic_wifi
    MeItem.Theme -> R.drawable.ic_theme
    MeItem.DarkMode -> R.drawable.ic_eye_off
    MeItem.Language -> R.drawable.ic_globe
    MeItem.DownloadDir -> R.drawable.ic_download
    MeItem.OfflineCache -> R.drawable.ic_rotate
    MeItem.VersionCheck -> R.drawable.ic_update
    MeItem.About -> R.drawable.ic_info
    MeItem.Help -> R.drawable.ic_manual
    MeItem.Alerts -> R.drawable.ic_info
    MeItem.Audit -> R.drawable.ic_list
    MeItem.Users -> R.drawable.ic_users
}

@Composable
private fun MeIcon(icon: Int, enabled: Boolean) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier.size(28.dp).clip(RoundedCornerShape(9.dp))
            .background((if (enabled) lin.primary else lin.textDim).copy(alpha = .12f)),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), null, tint = if (enabled) lin.primary else lin.textDim, modifier = Modifier.size(16.dp)) }
}

/** 「我的」页:profile 卡 + 存储卡 + 8 组可折叠入口 + 退出登录。 */
@Composable
fun MeScreen(
    userName: String,
    roleAdmin: Boolean,
    serverName: String,
    serverVersion: String,
    usedText: String,
    totalText: String,
    usedPercent: Int,
    onOpen: (MeItem) -> Unit,
    onLogout: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    var collapsed by remember { mutableStateOf(emptySet<Int>()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(lin.surface).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_user), null, tint = lin.primary, modifier = Modifier.size(34.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    userName.ifBlank { stringResource(R.string.me_server_title) },
                    color = lin.text, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(if (roleAdmin) R.string.me_profile_role_admin else R.string.me_profile_role_user),
                    color = lin.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    if (serverVersion.isBlank()) serverName else serverName + " · v" + serverVersion,
                    color = lin.textDim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp))
                .background(lin.surface).padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.me_storage_title), color = lin.text, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                Text(stringResource(R.string.me_storage_summary, usedText, totalText), color = lin.textDim, fontSize = 10.sp)
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 8.dp).height(5.dp)
                    .clip(RoundedCornerShape(3.dp)).background(lin.surfaceHigh),
            ) { Box(Modifier.fillMaxWidth(usedPercent / 100f).height(5.dp).background(lin.primary)) }
        }

        buildGroups(roleAdmin).forEach { g ->
            val isCollapsed = g.titleRes in collapsed
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp)
                    .clickable { collapsed = if (isCollapsed) collapsed - g.titleRes else collapsed + g.titleRes },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(g.titleRes), color = lin.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(if (isCollapsed) "+" else "−", color = lin.textDim, fontSize = 12.sp)
            }
            if (!isCollapsed) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(lin.surface)
                        .padding(horizontal = 14.dp),
                ) {
                    g.rows.forEach { row ->
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = row.enabled) { onOpen(row.item) }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MeIcon(iconOf(row.item), row.enabled)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                stringResource(row.labelRes),
                                color = if (row.enabled) lin.text else lin.textDim, fontSize = 13.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (row.enabled) "›" else stringResource(R.string.me_soon),
                                color = lin.textDim, fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }

        Text(
            stringResource(R.string.me_logout), color = lin.danger, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 6.dp).clickable { onLogout() },
        )
        Spacer(Modifier.height(24.dp))
    }
}
