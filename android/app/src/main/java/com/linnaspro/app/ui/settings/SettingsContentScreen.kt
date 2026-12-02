package com.linnaspro.app.ui.settings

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
        SettingsSectionTitle("内容与服务", Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            SettingsChevronRow(R.drawable.ic_devices, "设备管理", onDevices)
            SettingsRowDivider(inset = 16.dp)
            SettingsChevronRow(R.drawable.ic_lock, "保险箱", onVault)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_folder_add, "合集", onCollections)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_chat, "对话空间", onSpace, trailing = {
                if (state.spaceBadge.isNotEmpty()) SettingsSpaceBadge(state.spaceBadge)
            })
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_trash_bin, "回收站", onTrash)
            SettingsRowDivider()
            SettingsChevronRow(R.drawable.ic_link, "分享管理", onShares)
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
        SettingsSectionTitle("管理与维护", Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_history, "操作日志", onAudit)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_session, "会话管理", onSessions)
            SettingsRowDivider()
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_users, "用户管理", onUsers)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_wake, "网络唤醒", onWol)
            SettingsRowDivider()
            if (state.canAdmin) {
                SettingsChevronRow(R.drawable.ic_wrench, "维护与索引", onMaintenance)
                SettingsRowDivider()
                SettingsChevronRow(R.drawable.ic_library, "存储库管理", onLibAdmin)
                SettingsRowDivider()
            }
            SettingsChevronRow(R.drawable.ic_update, "版本检查 / 更新", onVersionCheck)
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
            .clip(RoundedCornerShape(12.dp))
            .background(colors.danger)
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color.White)
    }
}

/** 角标文案规则与原 `spaceUnreadBadge` 一致:0 不显示,>99 显示 99+。 */
internal fun contentBadgeLabel(unread: Long): String = com.linnaspro.app.spaceUnreadBadge(unread)

/** 行顺序(供单测锁定,顺序与迁移前的 XML 一致)。 */
internal val SETTINGS_CONTENT_ROWS = listOf("设备管理", "保险箱", "合集", "对话空间", "回收站", "分享管理")

internal val SETTINGS_ADMIN_ROWS_ALL = listOf(
    "操作日志", "会话管理", "用户管理", "网络唤醒", "维护与索引", "存储库管理", "版本检查 / 更新",
)

internal val SETTINGS_ADMIN_ROWS_NON_ADMIN = listOf("会话管理", "网络唤醒", "版本检查 / 更新")

/** 按角色计算可见行,与旧实现逐行设置 visibility 等价。 */
internal fun adminRowsFor(canAdmin: Boolean): List<String> =
    if (canAdmin) SETTINGS_ADMIN_ROWS_ALL else SETTINGS_ADMIN_ROWS_NON_ADMIN
