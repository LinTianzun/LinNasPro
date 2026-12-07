package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import androidx.compose.ui.res.stringResource

/** 「内容与服务」二级页:对话空间的未读角标会随轮询刷新。 */
@Stable
class SettingsContentState {
    var spaceBadge by mutableStateOf("")
}

/** 「管理与维护」二级页:管理员才能看到的行由该标记统一驱动。 */
@Stable
class SettingsAdminState {
    var canAdmin by mutableStateOf(false)
}

/** 设置 →「内容与服务」二级页(设备 / 保险箱 / 合集 / 对话空间 / 回收站 / 分享)。 */
@Composable
fun SettingsContentScreen(
    state: SettingsContentState,
    onDevices: () -> Unit,
    onVault: () -> Unit,
    onCollections: () -> Unit,
    onSpace: () -> Unit,
    onTrash: () -> Unit,
    onShares: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(stringResource(R.string.settings_cat_content), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            SettingsChevronRow(R.drawable.ic_devices, stringResource(R.string.settings_devices), onDevices)
            SettingsRowDivider(inset = 16.dp)
            SettingsChevronRow(R.drawable.ic_lock, stringResource(R.string.settings_vault), onVault)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_folder_add, stringResource(R.string.settings_collections), onCollections)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_chat, stringResource(R.string.settings_space), onSpace, trailing = {
                if (state.spaceBadge.isNotEmpty()) SettingsSpaceBadge(state.spaceBadge)
            })
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_trash_bin, stringResource(R.string.settings_recycle), onTrash)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_link, stringResource(R.string.settings_shares), onShares)
        }
    }
}

/** 设置 →「管理与维护」二级页(日志 / 会话 / 用户 / 唤醒 / 维护 / 存储库 / 版本)。 */
@Composable
fun SettingsAdminScreen(
    state: SettingsAdminState,
    onAudit: () -> Unit,
    onSessions: () -> Unit,
    onUsers: () -> Unit,
    onWol: () -> Unit,
    onMaintenance: () -> Unit,
    onLibAdmin: () -> Unit,
    onVersionCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(stringResource(R.string.settings_cat_admin), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_history, stringResource(R.string.settings_audit), onAudit)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_session, stringResource(R.string.settings_sessions), onSessions)
            SettingsRowDivider()
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_users, stringResource(R.string.settings_users), onUsers)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_wake, stringResource(R.string.settings_wol), onWol)
            SettingsRowDivider()
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_wrench, stringResource(R.string.settings_maintenance), onMaintenance)
                SettingsRowDivider()
                SettingsChevronRow(R.drawable.ic_library, stringResource(R.string.settings_libraries), onLibAdmin)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_update, stringResource(R.string.settings_version_check), onVersionCheck)
        }
    }
}

@Composable
internal fun SettingsRowDivider(inset: Dp = 72.dp) {
    val colors = com.linnaspro.app.compose.LocalLinNasColors.current
    HorizontalDivider(
        color = colors.outline,
        thickness = 1.dp,
        modifier = Modifier.padding(start = inset),
    )
}

@Composable
private fun SettingsSpaceBadge(text: String) {
    val colors = com.linnaspro.app.compose.LocalLinNasColors.current
    Box(
        modifier = Modifier
            .padding(end = 8.dp)
            .height(24.dp)
            .widthIn(min = 24.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.danger)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
    }
}

/** 角标文案规则与原 `spaceUnreadBadge` 一致:0 不显示,>99 显示 99+。 */
internal fun contentBadgeLabel(unread: Long): String = com.linnaspro.app.spaceUnreadBadge(unread)

/** 行顺序(供单测锁定,顺序与迁移前的 XML 一致)。 */
internal val SETTINGS_CONTENT_ROWS = listOf(
    R.string.settings_devices,
    R.string.settings_vault,
    R.string.settings_collections,
    R.string.settings_space,
    R.string.settings_recycle,
    R.string.settings_shares,
)

internal val SETTINGS_ADMIN_ROWS_ALL = listOf(
    R.string.settings_audit,
    R.string.settings_sessions,
    R.string.settings_users,
    R.string.settings_wol,
    R.string.settings_maintenance,
    R.string.settings_libraries,
    R.string.settings_version_check,
)

internal val SETTINGS_ADMIN_ROWS_NON_ADMIN = listOf(
    R.string.settings_sessions,
    R.string.settings_wol,
    R.string.settings_version_check,
)

/** 按角色计算可见行,与旧实现逐行设置 visibility 等价。 */
internal fun adminRowsFor(canAdmin: Boolean): List<Int> =
    if (canAdmin) SETTINGS_ADMIN_ROWS_ALL else SETTINGS_ADMIN_ROWS_NON_ADMIN
