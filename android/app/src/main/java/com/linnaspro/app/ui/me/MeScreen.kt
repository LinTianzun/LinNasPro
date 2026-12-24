package com.linnaspro.app.ui.me
import com.linnaspro.app.compose.LinNasType

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import com.linnaspro.app.compose.linCardShadow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.AvatarImage

/** 「我的」里的可点入口;值即 MainActivity 的路由 key。 */
enum class MeItem(val adminOnly: Boolean = false) {
    Space, Vault, Connection,
    Backup, BackupDevices, Shares, Inbox,
    LibraryAdmin(true), Storage, Maintenance, Tasks,
    Password, Security, Sessions, Devices, Biometric, NewDeviceAlert, Trash,
    Appearance, Theme, DarkMode, Language,
    BackupPrefs, DownloadDir, OfflineCache,
    Profile,
    VersionCheck, About, Help, Feedback,
    Alerts, Audit, Users(true),
    NotifyCenter, Guide,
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
        MeRow(MeItem.Connection, R.string.me_item_connection),
        MeRow(MeItem.NotifyCenter, R.string.me_item_notify),
    )),
    MeGroup(R.string.me_group_security, listOf(
        MeRow(MeItem.Security, R.string.me_item_security),
        MeRow(MeItem.Backup, R.string.me_item_backup),
        MeRow(MeItem.Shares, R.string.me_item_shares),
        MeRow(MeItem.Inbox, R.string.me_item_inbox),
        MeRow(MeItem.Trash, R.string.me_item_trash),
    )),
    MeGroup(R.string.me_group_storage, listOf(
        MeRow(MeItem.LibraryAdmin, R.string.me_item_library_admin),
        MeRow(MeItem.Storage, R.string.me_item_storage),
        MeRow(MeItem.Maintenance, R.string.me_item_maintenance),
    )),
    MeGroup(R.string.me_group_account, listOf(
        MeRow(MeItem.Profile, R.string.profile_me_item),
        MeRow(MeItem.Password, R.string.me_item_password),
        MeRow(MeItem.Biometric, R.string.me_item_biometric),
        // P2-2:新设备提醒复用告警中心,不再置灰占位。
        MeRow(MeItem.NewDeviceAlert, R.string.me_item_new_device),
    )),
    MeGroup(R.string.me_group_appearance, listOf(
        MeRow(MeItem.Appearance, R.string.me_item_appearance),
    )),
    MeGroup(R.string.me_group_transfer, listOf(
        MeRow(MeItem.OfflineCache, R.string.me_item_offline_cache_dl),
    )),
    MeGroup(R.string.me_group_about, listOf(
        MeRow(MeItem.VersionCheck, R.string.me_item_version_check),
        MeRow(MeItem.About, R.string.me_item_about),
        MeRow(MeItem.Guide, R.string.me_item_guide),
        // P2-2:帮助页改为真实静态说明页,不再置灰占位。
        MeRow(MeItem.Help, R.string.me_item_help),
        MeRow(MeItem.Feedback, R.string.me_item_feedback),
    )),
).map { g -> if (isAdmin) g else g.copy(rows = g.rows.filter { !it.item.adminOnly }) }

private fun iconOf(item: MeItem): Int = when (item) {
    MeItem.Space -> R.drawable.ic_chat
    MeItem.Vault -> R.drawable.ic_lock
    MeItem.Connection -> R.drawable.ic_server
    MeItem.Backup, MeItem.BackupPrefs, MeItem.BackupDevices -> R.drawable.ic_cloud
    MeItem.Shares -> R.drawable.ic_link
    MeItem.Inbox -> R.drawable.ic_upload
    MeItem.LibraryAdmin -> R.drawable.ic_library
    MeItem.Storage -> R.drawable.ic_grid
    MeItem.Maintenance -> R.drawable.ic_wrench
    MeItem.Tasks -> R.drawable.ic_scan
    MeItem.Password, MeItem.Profile -> R.drawable.ic_key
    MeItem.Security -> R.drawable.ic_shield
    MeItem.Sessions -> R.drawable.ic_session
    MeItem.Devices -> R.drawable.ic_devices
    MeItem.Biometric -> R.drawable.ic_login_fingerprint
    MeItem.Trash -> R.drawable.ic_trash_bin
    MeItem.Appearance -> R.drawable.ic_theme
    MeItem.NewDeviceAlert -> R.drawable.ic_wifi
    MeItem.Theme -> R.drawable.ic_theme
    MeItem.DarkMode -> R.drawable.ic_eye_off
    MeItem.Language -> R.drawable.ic_globe
    MeItem.DownloadDir -> R.drawable.ic_download
    MeItem.OfflineCache -> R.drawable.ic_rotate
    MeItem.VersionCheck -> R.drawable.ic_update
    MeItem.About -> R.drawable.ic_info
    MeItem.Help -> R.drawable.ic_manual
    MeItem.Feedback -> R.drawable.ic_chat
    MeItem.Alerts -> R.drawable.ic_info
    MeItem.Audit -> R.drawable.ic_list
    MeItem.Users -> R.drawable.ic_users
    MeItem.NotifyCenter -> R.drawable.ic_info
    MeItem.Guide -> R.drawable.ic_manual
}

@Composable
private fun MeIcon(icon: Int, enabled: Boolean) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier.size(26.dp).clip(RoundedCornerShape(10.dp))
            .background((if (enabled) lin.primary else lin.textDim).copy(alpha = .12f)),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), null, tint = if (enabled) lin.primary else lin.textDim, modifier = Modifier.size(15.dp)) }
}

/** 「我的」页:profile 卡(含存储三数值) + 存储卡 + 8 组可折叠入口 + 退出登录。 */
@Composable
fun MeScreen(
    profile: MeProfile,
    disks: List<MeDiskRow>,
    expanded: Set<Int>,
    onToggleGroup: (Int) -> Unit,
    onOpen: (MeItem) -> Unit,
    onDisabled: (MeItem) -> Unit,
    onLogout: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val scrollState = rememberScrollState()
    // P5:滚动后顶端出现淡渐变,提示内容在页头下滑动
    val scrolled = scrollState.value > 8
    Column(Modifier.fillMaxSize().verticalScroll(scrollState).padding(horizontal = 16.dp, vertical = 8.dp)) {
        androidx.compose.animation.AnimatedVisibility(visible = scrolled, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(lin.surfaceHigh.copy(alpha = 0.85f), Color.Transparent),
                        ),
                    ),
            )
        }

        // ---- profile 卡 ----
        Column(
            Modifier.fillMaxWidth().linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            lerp(lin.surface, lin.primary, .22f),
                            lin.surface,
                        ),
                    ),
                )
                .padding(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (profile.avatarUrl.isNotBlank()) {
                    AvatarImage(
                        url = profile.avatarUrl,
                        size = 44.dp,
                        contentDescription = stringResource(R.string.profile_avatar_row),
                    )
                } else {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(999.dp))
                            .background(lin.primary.copy(alpha = .16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        val initial = (profile.displayName.ifBlank { profile.userName }).take(1).uppercase()
                        if (initial.isNotBlank()) {
                            Text(initial, color = lin.primary, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(
                                painterResource(R.drawable.ic_user), null,
                                tint = lin.primary, modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        profile.displayName.ifBlank { profile.userName }.ifBlank { stringResource(R.string.me_server_title) },
                        color = lin.text, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MeChip(
                            stringResource(if (profile.roleAdmin) R.string.me_profile_role_admin else R.string.me_profile_role_user),
                            lin.primary,
                        )
                        if (profile.serverVersion.isNotBlank()) MeChip("v" + profile.serverVersion, lin.textDim)
                        MeChip(
                            stringResource(if (profile.connected) R.string.me_connected else R.string.me_offline),
                            if (profile.connected) lin.success else lin.danger,
                            dot = true,
                        )
                    }
                }
            }
            val serverLabel = if (profile.serverName.isBlank()) {
                stringResource(R.string.home_server_fallback)
            } else {
                profile.serverName
            }
            Text(
                serverLabel, color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )

            // ---- 存储空间（参照设计稿：标题 + 百分比 + 渐变条 + 已用 / 可用）----
            val usedText = profile.usedText.ifBlank { "—" }
            val freeText = profile.freeText.ifBlank { "—" }
            val usedLabel = stringResource(R.string.me_storage_used)
            val freeLabel = stringResource(R.string.me_storage_free)
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.me_storage_title), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    profile.usedPercent.toString() + "%",
                    color = lin.primary, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold,
                )
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 7.dp).height(6.dp)
                    .clip(RoundedCornerShape(4.dp)).background(lin.text.copy(alpha = .08f)),
            ) {
                Box(
                    Modifier.fillMaxWidth((profile.usedPercent / 100f).coerceIn(0f, 1f)).height(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(lin.primary, lerp(lin.primary, lin.ink, .55f)),
                            ),
                        ),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(usedText, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(" $usedLabel", color = lin.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.weight(1f))
                Text("$freeLabel ", color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
                Text(freeText, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }

        // ---- 存储卡:存储库列表 ----
        Column(
            Modifier.fillMaxWidth().padding(top = 10.dp).linCardShadow(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                .background(lin.surface).padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.me_storage_title), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.me_storage_libs, disks.size), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                )
            }
            if (disks.isEmpty()) {
                Text(
                    stringResource(R.string.me_storage_empty), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else {
                disks.take(5).forEach { d ->
                    Column(Modifier.fillMaxWidth().padding(top = 9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                d.name, color = lin.text, fontSize = LinNasType.CAPTION.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            if (d.readOnly) {
                                Spacer(Modifier.width(6.dp))
                                MeChip(stringResource(R.string.files_read_only), lin.primary)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(
                                    R.string.me_disk_usage,
                                    Formatter.formatShortFileSize(LocalContext.current, (d.totalMB - d.freeMB) * 1024L * 1024L),
                                    Formatter.formatShortFileSize(LocalContext.current, d.totalMB * 1024L * 1024L),
                                ),
                                color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                            )
                        }
                        Box(
                            Modifier.fillMaxWidth().padding(top = 5.dp).height(3.dp)
                                .clip(RoundedCornerShape(4.dp)).background(lin.surfaceHigh),
                        ) {
                            Box(
                                Modifier.fillMaxWidth(d.usedPercent() / 100f).height(3.dp)
                                    .background(lin.primary),
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) {
                    Text(
                        stringResource(R.string.me_storage_more), color = lin.primary, fontSize = LinNasType.OVERLINE.sp,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .clickable { onOpen(MeItem.LibraryAdmin) }
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // ---- 8 组入口 ----
        buildGroups(profile.roleAdmin).forEachIndexed { index, g ->
            val isExpanded = index in expanded
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)
                    .clickable { onToggleGroup(index) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.width(3.dp).height(10.dp).clip(RoundedCornerShape(4.dp))
                        .background(lin.primary.copy(alpha = .75f)),
                )
                Text(
                    stringResource(g.titleRes), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
                Text(
                    stringResource(R.string.me_group_count, g.rows.size),
                    color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(end = 6.dp),
                )
                val chevronAngle by animateFloatAsState(if (isExpanded) 90f else 0f, label = "meChevron")
                Icon(
                    painterResource(R.drawable.ic_chevron),
                    contentDescription = stringResource(
                        if (isExpanded) R.string.me_group_collapse else R.string.me_group_expand,
                    ),
                    tint = lin.textDim,
                    modifier = Modifier.size(16.dp).rotate(chevronAngle),
                )
            }
            androidx.compose.animation.AnimatedVisibility(visible = isExpanded) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(lin.surface)
                        .padding(horizontal = 16.dp),
                ) {
                    g.rows.forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) {
                            Box(
                                Modifier.fillMaxWidth().height(1.dp)
                                    .background(lin.outline.copy(alpha = .6f)),
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                // 行高下限 44dp:大字号 + 双行标题时不与分隔线/其他行重叠。
                                .heightIn(min = 44.dp)
                                // 按压缩放前先按行内圆角裁剪,否则整行(四角超出卡片的透明区)一起缩,
                                // 视觉上近似"椭圆被按下"。裁剪半径 11dp < 卡片 14dp,不产生台阶感。
                                .clip(RoundedCornerShape(11.dp))
                                // P2:可点行按下轻缩;置灰行不加反馈,避免"点了没反应"的错觉
                                .then(
                                    if (row.enabled) {
                                        Modifier.linPressScale(rememberPressSource(), pressedScale = 0.985f, pressedAlpha = 0.9f)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable {
                                    if (row.enabled) {
                                        Haptics.tap(view)
                                        onOpen(row.item)
                                    } else onDisabled(row.item)
                                }
                                .padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MeIcon(iconOf(row.item), row.enabled)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(row.labelRes),
                                    color = if (row.enabled) lin.text else lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                                if (!row.enabled) {
                                    Text(
                                        stringResource(R.string.me_soon), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                                        modifier = Modifier.padding(top = 1.dp),
                                    )
                                }
                            }
                            Icon(
                                painterResource(R.drawable.ic_chevron), null,
                                tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }

        Box(
            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(lin.surface)
                .border(1.dp, lin.danger.copy(alpha = .34f), RoundedCornerShape(14.dp))
                .clickable { onLogout() }
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.me_logout), color = lin.danger, fontSize = LinNasType.BODY_SMALL.sp)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MeChip(text: String, tint: Color, dot: Boolean = false) {
    Row(
        Modifier.clip(RoundedCornerShape(4.dp)).background(tint.copy(alpha = .14f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot) {
            Box(Modifier.size(5.dp).clip(RoundedCornerShape(999.dp)).background(tint))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = tint, fontSize = LinNasType.OVERLINE.sp, maxLines = 1)
    }
}
