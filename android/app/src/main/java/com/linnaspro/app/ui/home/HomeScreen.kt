package com.linnaspro.app.ui.home
import com.linnaspro.app.compose.LinNasType

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.ui.common.animatedFloat
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.linCardTopHighlight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasScrim

/**
 * 首页(v5 设计稿复刻):状态卡 + 8 宫格 + 传输中心 + 照片备份 + 继续观看 + 最近文件。
 *
 * 布局对齐 `web-redesign/05-android-设计稿/LinNasPro-android-design-v5.html` 的首页画板:
 * 卡内不留大块空白、分节标题在卡片之外、行结构统一为「图标砖 + 标题/进度/meta」。
 * 没有真实数据的区块给空态文案,不填演示数据。
 */
enum class HomeQuick { Files, Media, Transfers, Vault, Space, Backup, Devices, Photos }

private fun mbToBytes(mb: Double): Long = (mb * 1024.0 * 1024.0).toLong()

@Composable
private fun HomeSection(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action, color = lin.primary, fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.clickable(enabled = onAction != null) { onAction?.invoke() }.padding(4.dp),
            )
        }
    }
}

@Composable
private fun HomeCard(content: @Composable () -> Unit) {
    val lin = LocalLinNasColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth()
            .linCardShadow(shape)
            .clip(shape)
            .background(linCardBackground())
            .border(1.dp, lin.outline.copy(alpha = .50f), shape),
        content = {
            Box(linCardTopHighlight())
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { content() }
        },
    )
}

/** 32dp 圆角图标砖:浅色底 + 同色图标(设计稿的行首元素)。 */
@Composable
private fun IconTile(icon: Int, tint: Color, size: Int = 32, iconSize: Int = 17) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.32f).dp))
            .background(tint.copy(alpha = .15f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(iconSize.dp))
    }
}

/** 4dp 进度条(track + 彩色填充),设计稿里的统一规格。 */
@Composable
private fun ThinBar(fraction: Float, color: Color, height: Int = 4) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(height.dp / 2))
            .background(lin.text.copy(alpha = .09f)),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height.dp)
                .clip(RoundedCornerShape(height.dp / 2))
                .background(color),
        )
    }
}

@Composable
private fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    val lin = LocalLinNasColors.current
    // v5 原型:统计三列居中,数字 15.5sp、标签 10sp(74% 透明)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value, color = Color.White, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.ExtraBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            letterSpacing = (-.2).sp,
        )
        Text(
            label, color = Color.White.copy(alpha = .72f), fontSize = LinNasType.OVERLINE.sp,
            modifier = Modifier.padding(top = 3.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun HeroCard(state: HomeUiState, onRefresh: () -> Unit, onSearch: () -> Unit) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    // 设计稿 v6:亮主色 → 紫 的双色渐变(深色主题提亮 top、加紫底),内层叠柔光与底部压暗
    // v5 原型:主色 → 与卡片底色 55% 混合的同色系渐变(不再加紫色)
    // hero 在深浅主题下统一「深色高饱和 + 白字」:浅底 + 深字会像禁用态,也压不住首页第一屏。
    val heroFg = Color.White
    val gradTop = lerp(lin.primary, lin.ink, .26f)
    val gradBottom = lerp(lin.primary, LinNasScrim.hero, .68f)
    val shape = RoundedCornerShape(18.dp)
    // P4 微交互:容量读数从 0 缓动上来,进度条同步长出来(而不是一切进来就满格)
    val usedAnim = animatedFloat((state.totalMB - state.freeMB).toFloat())
    val fillAnim by animateFloatAsState(
        targetValue = (state.usedPercent / 100f).coerceIn(0f, 1f),
        animationSpec = tween(720),
        label = "heroFill",
    )
    Box(
        Modifier.fillMaxWidth()
            .shadow(
                elevation = 16.dp, shape = shape,
                ambientColor = lin.primary.copy(alpha = .38f),
                spotColor = lin.primary.copy(alpha = .48f),
            )
            .clip(shape)
            .background(Brush.linearGradient(listOf(gradTop, gradBottom))),
    ) {
        // 顶部柔光
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = .14f), Color.Transparent),
                    startY = 0f, endY = 240f,
                ),
            ),
        )
        // 右上角径向高光,把渐变「压」出层次(不引入第三色)
        Box(
            Modifier.matchParentSize().background(
                Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = .16f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(520f, -60f),
                    radius = 520f,
                ),
            ),
        )
        // 底部压暗,让下半部分统计行沉下去
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = .16f)),
                    startY = 140f,
                ),
            ),
        )
        // 1dp 内描边(亮边上、暗边下),替代 v5 的硬边框
        Box(
            Modifier.matchParentSize().border(
                1.dp,
                Brush.verticalGradient(
                    listOf(Color.White.copy(alpha = .22f), Color.White.copy(alpha = .04f)),
                ),
                shape,
            ),
        )
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(lin.success))
                Spacer(Modifier.width(6.dp))
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (state.serverName.isBlank()) stringResource(R.string.home_server_fallback) else state.serverName,
                        color = heroFg, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (state.serverVersion.isNotBlank()) {
                        Spacer(Modifier.width(6.dp))
                        Text("v" + state.serverVersion, color = heroFg.copy(alpha = .7f), fontSize = LinNasType.OVERLINE.sp)
                    }
                }
                IconButton(onClick = onSearch, modifier = Modifier.size(40.dp)) {
                    Icon(
                        painterResource(R.drawable.ic_search),
                        contentDescription = stringResource(R.string.action_search),
                        tint = heroFg.copy(alpha = .85f), modifier = Modifier.size(17.dp),
                    )
                }
                if (state.roleAdmin) {
                    Text(
                        stringResource(R.string.me_profile_role_admin),
                        color = heroFg, fontSize = LinNasType.OVERLINE.sp,
                        modifier = Modifier.clip(RoundedCornerShape(7.dp))
                            .background(heroFg.copy(alpha = .16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                } else {
                    IconButton(onClick = onRefresh, modifier = Modifier.size(40.dp)) {
                        Icon(
                            painterResource(R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.action_refresh),
                            tint = heroFg.copy(alpha = .85f), modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }
            Text(
                stringResource(state.greetingRes) + if (state.userName.isNotBlank()) {
                    stringResource(R.string.home_greeting_sep, state.userName)
                } else "",
                color = heroFg, fontSize = LinNasType.TITLE.sp, fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp, bottom = 10.dp),
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // v5 原型:已用容量 22sp 粗体,「 / 总量」12sp 92% 透明
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    Text(
                        Formatter.formatShortFileSize(ctx, mbToBytes(usedAnim.toDouble())),
                        color = heroFg, fontSize = LinNasType.HEADLINE.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        " / " + Formatter.formatShortFileSize(ctx, mbToBytes(state.totalMB)),
                        color = heroFg.copy(alpha = .92f), fontSize = LinNasType.CAPTION.sp,
                        maxLines = 1, modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
                // 设计稿 v6:右侧「可用 X」胶囊(16% 底 + 内描边)
                Text(
                    stringResource(
                        R.string.home_free_pill,
                        Formatter.formatShortFileSize(ctx, mbToBytes(state.freeMB)),
                    ),
                    color = heroFg, fontSize = LinNasType.OVERLINE.sp, maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(heroFg.copy(alpha = .16f))
                        .border(1.dp, heroFg.copy(alpha = .14f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
            Box(Modifier.padding(top = 9.dp)) {
                Box(
                    Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
                        .background(heroFg.copy(alpha = .18f))
                        .border(1.dp, heroFg.copy(alpha = .10f), RoundedCornerShape(4.dp)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(fillAnim).height(7.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (state.critical) {
                                    Brush.horizontalGradient(listOf(lin.danger.copy(alpha = .95f), lin.danger))
                                } else {
                                    Brush.horizontalGradient(
                                        listOf(heroFg.copy(alpha = .78f), heroFg.copy(alpha = .96f)),
                                    )
                                },
                            ),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                StatCell("${state.indexedFiles}", stringResource(R.string.home_stat_indexed), Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(22.dp).background(heroFg.copy(alpha = .13f)))
                StatCell(
                    "${state.activeTasks}", stringResource(R.string.home_stat_tasks),
                    Modifier.weight(1f).padding(start = 10.dp),
                )
                Box(Modifier.width(1.dp).height(22.dp).background(heroFg.copy(alpha = .13f)))
                StatCell(
                    "${state.backupsOk}/${state.backupsTotal}", stringResource(R.string.home_stat_backups),
                    Modifier.weight(1f).padding(start = 10.dp),
                )
            }
        }
    }
}


/** 8 宫格:4 列裸宫格(设计稿无外卡、无「全部」标题)。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickGrid(onQuick: (HomeQuick) -> Unit) {
    val lin = LocalLinNasColors.current
    val items = listOf(
        Triple(HomeQuick.Files, R.drawable.ic_folder, R.string.home_quick_files),
        Triple(HomeQuick.Media, R.drawable.ic_play, R.string.home_quick_media),
        Triple(HomeQuick.Transfers, R.drawable.ic_upload, R.string.home_quick_transfers),
        Triple(HomeQuick.Vault, R.drawable.ic_lock, R.string.home_quick_vault),
        Triple(HomeQuick.Space, R.drawable.ic_chat, R.string.home_quick_space),
        Triple(HomeQuick.Backup, R.drawable.ic_cloud, R.string.home_quick_backup),
        Triple(HomeQuick.Devices, R.drawable.ic_devices, R.string.home_quick_devices),
        Triple(HomeQuick.Photos, R.drawable.ic_image, R.string.home_quick_photos),
    )
    // 设计稿 v6:8 个入口各有一个可区分的色相(深/浅两套),不再统一主色
    val palette = if (lin.isDark) {
        listOf(0xFF7FB2FF, 0xFFA78BFA, 0xFF22D3EE, 0xFF34D399, 0xFFF472B6, 0xFFFBBF24, 0xFF818CF8, 0xFF2DD4BF)
    } else {
        listOf(0xFF2A64E8, 0xFF7C3AED, 0xFF0891B2, 0xFF059669, 0xFFDB2777, 0xFFD97706, 0xFF4F46E5, 0xFF0D9488)
    }
    // P3:2×4 分组 —— 第一行「常用」(文件/媒体/传输/保险箱),第二行「空间与设备」
    // (对话/备份/设备/照片);组间多留 6dp,视觉上从"8 个平铺格子"变成两块。
    items.chunked(4).forEachIndexed { groupIdx, group ->
    FlowRow(
        Modifier.fillMaxWidth().padding(top = if (groupIdx == 0) 0.dp else 6.dp),
        maxItemsInEachRow = 4,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        group.forEachIndexed { colIdx, item ->
            val idx = groupIdx * 4 + colIdx
            val tint = Color(palette[idx % palette.size])
            Column(
                Modifier.width(76.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .linPressScale(rememberPressSource(), pressedScale = 0.94f, pressedAlpha = 0.86f)
                    .clickable { onQuick(item.first) }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(15.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(tint.copy(alpha = .20f), tint.copy(alpha = .07f)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(item.second), null, tint = tint, modifier = Modifier.size(21.dp))
                }
                Text(
                    stringResource(item.third), color = lin.text.copy(alpha = .88f), fontSize = LinNasType.OVERLINE.sp,
                    modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, lineHeight = 13.sp,
                )
            }
        }
    }
    }
}


/** 传输中心:优先真实活动任务行(设计稿的三行结构),其次扫描行,再次计数,否则空态。 */
@Composable
private fun TasksBody(state: HomeUiState) {
    val lin = LocalLinNasColors.current
    val scan = state.scanLine.removePrefix("scan:").toIntOrNull()
    when {
        state.tasks.isNotEmpty() -> Column(Modifier.fillMaxWidth()) {
            state.tasks.forEachIndexed { i, t ->
                if (i > 0) {
                    Box(
                        Modifier.fillMaxWidth().padding(start = 43.dp).height(1.dp)
                            .background(lin.outline.copy(alpha = .3f)),
                    )
                }
                TaskRow(t)
            }
        }
        state.scanLine.startsWith("scan:") -> {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                IconTile(R.drawable.ic_scan, lin.primary)
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.home_section_transfers), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                        )
                        Text("${scan ?: 0}%", color = lin.primary, fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(Modifier.padding(top = 6.dp)) { ThinBar((scan ?: 0) / 100f, lin.primary) }
                }
            }
        }
        state.activeTasks > 0 -> {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                IconTile(R.drawable.ic_transfer, lin.primary)
                Text(
                    stringResource(R.string.home_tasks_active, state.activeTasks), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp,
                    modifier = Modifier.weight(1f).padding(start = 11.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(stringResource(R.string.home_view_all), color = lin.primary, fontSize = LinNasType.CAPTION.sp)
            }
        }
        else -> Text(
            stringResource(R.string.home_no_tasks), color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
    }
}

/** 单条任务行:32dp 图标砖 + 标题/百分比 + 4dp 进度 + meta(与设计稿一致)。 */
@Composable
private fun TaskRow(t: HomeTaskRow) {
    val lin = LocalLinNasColors.current
    val icon = when (t.kind.lowercase()) {
        "upload" -> R.drawable.ic_upload
        "download" -> R.drawable.ic_download
        "backup" -> R.drawable.ic_cloud
        else -> R.drawable.ic_transfer
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
    ) {
        IconTile(icon, lin.primary)
        Column(Modifier.weight(1f).padding(start = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.title, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.home_task_percent, t.percent),
                    color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            Box(Modifier.padding(top = 4.dp)) { ThinBar(t.percent / 100f, lin.primary) }
            if (t.meta.isNotBlank()) {
                Text(
                    t.meta, color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

/** 照片备份:渐变设备块 + 名称/meta + 状态 chip。 */
@Composable
private fun BackupRows(state: HomeUiState) {
    val lin = LocalLinNasColors.current
    // P5-3:设备块渐变改由主题派生(主色/警示/危险),不再写死品牌色,
    // 10 套主题下与整体色板保持一致。
    val gradients = listOf(
        listOf(lin.primary, lerp(lin.primary, lin.ink, .45f)),
        listOf(lin.success, lerp(lin.success, lin.primary, .45f)),
        listOf(lin.danger, lerp(lin.danger, Color.Black, .25f)),
    )
    if (state.backups.isEmpty()) {
        Text(
            stringResource(R.string.home_empty_backups), color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        return
    }
    state.backups.take(3).forEachIndexed { i, b ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(gradients[i % gradients.size])),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_device_phone), null, tint = Color.White, modifier = Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    b.deviceName, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (b.count > 0) {
                    Text(
                        stringResource(R.string.home_backup_sub, b.count), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            val ok = b.ok && !b.hasFailure
            Text(
                stringResource(if (ok) R.string.home_backup_ok else R.string.home_backup_fail),
                color = if (ok) lin.success else lin.danger, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(4.dp))
                    .background((if (ok) lin.success else lin.danger).copy(alpha = .13f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
    // 其它设备不逐行展开,只提示还有几台。
    if (state.backupOthers > 0) {
        Text(
            stringResource(R.string.home_backup_others, state.backupOthers),
            color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        )
    }
}

/** 最近文件:36dp 分类色块 + 文件名 + 扩展名 meta;空态一行灰字。 */
@Composable
private fun RecentRows(state: HomeUiState) {
    val lin = LocalLinNasColors.current
    if (state.recent.isEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_folder), null,
                tint = lin.textDim.copy(alpha = .75f), modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.home_empty_recent), color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
            )
        }
        return
    }
    state.recent.forEach { r ->
        val tint = when (r.kind) {
            "video" -> lin.primary
            "image" -> lin.success
            "audio" -> lerp(lin.primary, lin.danger, .45f)
            "folder" -> lin.textDim
            else -> lin.textDim
        }
        val icon = when (r.kind) {
            "video" -> R.drawable.ic_video
            "image" -> R.drawable.ic_image
            "audio" -> R.drawable.ic_music
            "folder" -> R.drawable.ic_folder
            else -> R.drawable.ic_file
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                    .background(tint.copy(alpha = .14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    r.name, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (r.sub.isNotBlank()) {
                    Text(
                        r.sub, color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
        }
    }
}

/** 继续观看:76×48 渐变缩略图 + 标题/meta + 3dp 进度。 */
@Composable
private fun WatchRows(state: HomeUiState, onWatch: (HomeWatchRow) -> Unit) {
    val lin = LocalLinNasColors.current
    if (state.watchTop.isEmpty()) {
        Text(
            stringResource(R.string.home_empty_watch), color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        )
        return
    }
    val tints = listOf(lin.primary, lerp(lin.primary, lin.danger, .45f))
    state.watchTop.forEachIndexed { i, w ->
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable { onWatch(w) }
                .padding(vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(76.dp).height(48.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(lin.surfaceHigh, tints[i % tints.size].copy(alpha = .55f)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_play), null, tint = Color.White.copy(alpha = .9f), modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    w.vpath.substringAfterLast('/'), color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.home_watch_resume, w.progressPercent), color = lin.textDim, fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(top = 1.dp),
                )
                Box(Modifier.padding(top = 5.dp)) { ThinBar(w.progressPercent / 100f, lin.primary, height = 3) }
            }
        }
    }
}

@Composable
fun HomeScreen(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onQuick: (HomeQuick) -> Unit,
    onSearch: () -> Unit,
    onWatch: (HomeWatchRow) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val scrollState = rememberScrollState()
    // P5:滚动后页面顶端出现一条淡淡的渐变(内容从页头下滑出来的层次感)
    val scrolled = scrollState.value > 8
    Column(
        Modifier.fillMaxSize().verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        androidx.compose.animation.AnimatedVisibility(visible = scrolled, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(lin.surfaceHigh.copy(alpha = 0.85f), Color.Transparent),
                        ),
                    ),
            )
        }
        HeroCard(state, onRefresh, onSearch)
        Spacer(Modifier.height(14.dp))
        QuickGrid(onQuick)

        HomeSection(
            stringResource(R.string.home_section_transfers),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Transfers) }
        HomeCard { TasksBody(state) }

        HomeSection(
            stringResource(R.string.home_section_backups),
            stringResource(R.string.home_manage),
        ) { onQuick(HomeQuick.Backup) }
        HomeCard { BackupRows(state) }

        HomeSection(
            stringResource(R.string.home_section_watch),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Media) }
        HomeCard { WatchRows(state, onWatch) }

        HomeSection(
            stringResource(R.string.home_section_recent),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Files) }
        HomeCard { RecentRows(state) }
        Spacer(Modifier.height(28.dp))
    }
}
