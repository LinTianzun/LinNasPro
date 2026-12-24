package com.linnaspro.app.ui.transfers
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 底部留给底部导航栏的空间(与媒体页一致)。 */
private val BOTTOM_PADDING = 104.dp

/** 卡片圆角 / 卡内左右留白 / 卡间距(ANDROID_UI_DESIGN v6 口径)。 */
private val CARD_RADIUS = 18.dp
private val CARD_PAD_H = 14.dp
private val CARD_PAD_V = 12.dp

/**
 * 传输页整页状态。
 *
 * 全部字段都是「映射好的展示模型」:控制器每 1s 算一次,值没变就不写(state 相等 ⇒ 不重组),
 * 所以 1Hz 轮询不会造成整页重组风暴。
 */
@Stable
class TransferScreenState {
    /** 顶部 hero 卡:上传 / 下载 / 离线三源计数。 */
    var stats by mutableStateOf(TransferStats(0, 0, 0))

    /** Web 端暂停了本机备份上传:显示顶部提示条。 */
    var cmdPaused by mutableStateOf(false)

    /** 备份入口卡的副标题(备份结果 + 已备份张数)。 */
    var backupSub by mutableStateOf("")

    /** 下载保存位置(空串 = 尚未取到)。 */
    var downloadDir by mutableStateOf("")

    /** 是否已展开服务端任务里的已结束记录(用于切换「显示已完成 / 收起已结束」)。 */
    var showFinished by mutableStateOf(false)

    /** 上传队列 / 离线缓存 / 下载 / 服务端任务四段的行模型。 */
    var uploads by mutableStateOf(listOf<TransferRowUi>())
    var offline by mutableStateOf(listOf<TransferRowUi>())
    var downloads by mutableStateOf(listOf<TransferRowUi>())
    var serverTasks by mutableStateOf(listOf<TransferRowUi>())
}

/**
 * 传输页的全部交互入口(由控制器实现,UI 不直接碰仓库 / 服务)。
 *
 * 行内按钮统一走 [onRowAction]:分区 + 行 key + 语义动作,控制器再按分区落到
 * UploadService / OfflineDownloader / TransferService / 服务端任务接口。
 */
class TransferActions(
    val onRowAction: (TransferSection, String, RowAction) -> Unit,
    val onOpenBackup: () -> Unit,
    val onOpenBackupFromBanner: () -> Unit,
    val onOpenDownloadDir: () -> Unit,
    val onClearFinished: () -> Unit,
    /** 服务端任务段「显示已完成 / 收起」的切换。 */
    val onToggleFinishedTasks: () -> Unit = {},
)

/**
 * 传输 Tab 整页(标题 + 备份入口 + 主色 hero 概览 + 上传 / 离线 / 下载 / 服务端任务四段)。
 *
 * 迁移前这里是 `activity_main.xml` 的 `pageTransfers`:一个 ScrollView 里塞着 8 个
 * LinearLayout 列表容器,每秒由 `TransferTabController` 手动 add/remove 行视图;
 * 现在只剩一棵 Compose 树 —— 行模型由纯函数 [TransferUiData] 算出,控制器只管数据与动作。
 *
 * @param state 整页状态(四段行模型 + hero 计数 + 提示条)
 * @param actions 交互入口
 */
@Composable
fun TransferScreen(
    state: TransferScreenState,
    actions: TransferActions,
    modifier: Modifier = Modifier,
) {
    // P5:第一项(页头)滚出视口后触发头部收窄,页头换成吸顶毛玻璃胶囊条
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val topGone = androidx.compose.runtime.remember {
        androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }
    Column(modifier = modifier.fillMaxSize()) {
        if (topGone.value) {
            CompactGlassBar(titleRes = R.string.tab_transfers)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = BOTTOM_PADDING,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
        item(key = "header") { if (!topGone.value) PageHeader() }
        if (state.cmdPaused) {
            item(key = "cmdBanner") { CmdBanner(onClick = actions.onOpenBackupFromBanner) }
        }
        item(key = "backup") { BackupCard(state.backupSub, onClick = actions.onOpenBackup) }
        item(key = "hero") { HeroCard(state.stats) }

        item(key = "uploadHead") {
            SectionHeading(
                titleRes = R.string.transfer_upload_queue,
                count = state.uploads.size,
                actionText = stringResource(R.string.transfer_clear_done),
                onAction = actions.onClearFinished,
            )
        }
        if (state.uploads.isEmpty()) {
            item(key = "uploadEmpty") {
                EmptyHint(R.drawable.ic_upload, stringResource(R.string.transfer_no_uploads))
            }
        } else {
            items(state.uploads, key = { "u-" + it.key }) { row ->
                TaskCard(row, TransferSection.UPLOAD, actions)
            }
        }

        item(key = "offlineHead") {
            SectionHeading(R.string.offline_title, state.offline.size)
        }
        if (state.offline.isEmpty()) {
            item(key = "offlineEmpty") {
                EmptyHint(R.drawable.ic_download, stringResource(R.string.offline_empty))
            }
        } else {
            items(state.offline, key = { "o-" + it.key }) { row ->
                TaskCard(row, TransferSection.OFFLINE, actions)
            }
        }

        item(key = "downloadHead") {
            SectionHeading(R.string.transfer_downloads, state.downloads.size)
        }
        item(key = "downloadDir") {
            DownloadDirRow(state.downloadDir, onClick = actions.onOpenDownloadDir)
        }
        if (state.downloads.isEmpty()) {
            item(key = "downloadEmpty") {
                EmptyHint(R.drawable.ic_download, stringResource(R.string.transfer_no_downloads))
            }
        } else {
            items(state.downloads, key = { "d-" + it.key }) { row ->
                TaskCard(row, TransferSection.DOWNLOAD, actions)
            }
        }

        item(key = "serverHead") {
            SectionHeading(
                R.string.transfer_server_tasks,
                state.serverTasks.size,
                actionText = if (state.serverTasks.any { it.clear != null }) {
                    stringResource(
                        if (state.showFinished) R.string.transfer_hide_finished else R.string.transfer_show_finished,
                    )
                } else {
                    null
                },
                onAction = actions.onToggleFinishedTasks,
            )
        }
        if (state.serverTasks.isEmpty()) {
            item(key = "serverEmpty") {
                EmptyHint(R.drawable.ic_transfer, stringResource(R.string.transfer_no_server_tasks))
            }
        } else {
            items(state.serverTasks, key = { "s-" + it.key }) { row ->
                TaskCard(row, TransferSection.SERVER, actions)
            }
        }
    }
    }

}

/** 页头:标题 + 一句副标题(迁移前 XML 里的两行 TextView)。 */
@Composable
private fun PageHeader() {
    val colors = LocalLinNasColors.current
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)) {
        Text(
            text = stringResource(R.string.tab_transfers),
            color = colors.text,
            fontSize = LinNasType.TITLE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(R.string.transfer_page_sub),
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

/** P5:滚动后吸顶的收窄毛玻璃页头条(88% surface 模拟,API 31+ 才有真 blur)。 */
@Composable
private fun CompactGlassBar(titleRes: Int) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface.copy(alpha = 0.88f))
            .border(1.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(titleRes),
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/** Web 端暂停本机备份上传时的提示条(点按进备份页)。 */
@Composable
private fun CmdBanner(onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(colors.surfaceHigh)
            .border(1.dp, colors.outline, RoundedCornerShape(CARD_RADIUS))
            .clickable(onClick = onClick)
            .padding(horizontal = CARD_PAD_H, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(R.drawable.ic_pause, colors.primary)
        Text(
            text = stringResource(R.string.transfer_cmd_paused),
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 备份与恢复入口卡(一行状态 + 点击进独立页)。 */
@Composable
private fun BackupCard(sub: String, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    // 与迁移前一致:备份卡点击先给一次轻触反馈,再跳 BackupActivity。
    val view = LocalView.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(colors.surfaceHigh)
            .clickable {
                Haptics.selection(view)
                onClick()
            }
            .padding(horizontal = CARD_PAD_H, vertical = CARD_PAD_V),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_cloud),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.primary.copy(alpha = 0.12f))
                .padding(9.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 11.dp)) {
            Text(
                text = stringResource(R.string.backup_entry_title),
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                fontWeight = FontWeight.Bold,
            )
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 主色渐变 hero 卡:上传 / 下载 / 离线三格计数。 */
@Composable
private fun HeroCard(stats: TransferStats) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(
                Brush.linearGradient(
                    listOf(colors.primary, colors.primary.copy(alpha = 0.78f)),
                ),
            )
            .padding(horizontal = CARD_PAD_H, vertical = CARD_PAD_V),
    ) {
        StatCell(stats.uploads, R.string.transfer_stat_upload, Modifier.weight(1f))
        StatCell(stats.downloads, R.string.transfer_stat_download, Modifier.weight(1f))
        StatCell(stats.offline, R.string.transfer_stat_offline, Modifier.weight(1f))
    }
}

/** hero 卡里的一格:大数字 + 小标签(onPrimary,标签降透明度保证对比层次)。 */
@Composable
private fun StatCell(value: Int, labelRes: Int, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier) {
        Text(
            text = value.toString(),
            color = colors.onPrimary,
            fontSize = LinNasType.TITLE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Text(
            text = stringResource(labelRes),
            color = colors.onPrimary.copy(alpha = 0.72f),
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/** 分节标题:标题 + 数量(「上传队列 · 3」),右侧可选操作(「清除已完成」)。 */
@Composable
private fun SectionHeading(
    titleRes: Int,
    count: Int,
    actionText: String? = null,
    onAction: () -> Unit = {},
) {
    val colors = LocalLinNasColors.current
    val title = stringResource(titleRes)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (count > 0) stringResource(R.string.transfer_section_count, title, count) else title,
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null) {
            Text(
                text = actionText,
                color = colors.primary,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** 空态一行:小图标 + 提示(迁移前是「图标砖 + EmptyHint」的一行)。 */
@Composable
private fun EmptyHint(iconRes: Int, text: String) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.outline,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 1,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** 下载保存位置行:图标 + 说明 + 当前目录名 + chevron(点按重选目录)。 */
@Composable
private fun DownloadDirRow(name: String, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(colors.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = CARD_PAD_H, vertical = CARD_PAD_V),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_download),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = stringResource(R.string.transfer_download_dir_sub),
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (name.isNotBlank()) {
                Text(
                    text = name,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 一条任务行:图标砖 + 标题 / 进度条 / 状态 · 速度 · 行内按钮。
 *
 * 结构与迁移前的 `item_transfer.xml` 一一对应(标题 / 进度 / 状态 + 速度 + 三个按钮),
 * 只是改成 v6 的排版:圆角 18dp、卡内水平 14dp、进度条 4dp、行标题 13.5sp、meta 11.5sp。
 */
@Composable
private fun TaskCard(row: TransferRowUi, section: TransferSection, actions: TransferActions) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    val iconTone = toneColor(row.iconTone)
    val stateTone = toneColor(row.stateTone)
    val longPress = row.longPress
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CARD_RADIUS))
            .background(colors.surface)
            .then(
                if (longPress != null) {
                    Modifier.pointerInput(section, row.key) {
                        detectTapGestures(
                            onLongPress = {
                                Haptics.longPress(view)
                                actions.onRowAction(section, row.key, longPress)
                            },
                        )
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = CARD_PAD_H, vertical = CARD_PAD_V),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(iconResOf(row.icon), iconTone)
            Text(
                text = row.title,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 11.dp),
            )
        }
        if (row.showProgress) {
            LinearProgressIndicator(
                progress = { row.progress.coerceIn(0, 100) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = colors.primary,
                trackColor = colors.outline,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = rowText(row.state),
                color = stateTone,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.speedText.isNotBlank()) {
                Text(
                    text = row.speedText,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            val secondaryText = row.secondaryText
            val secondary = row.secondary
            if (secondary != null && secondaryText != null) {
                MiniButton(rowText(secondaryText), colors.primary) {
                    actions.onRowAction(section, row.key, secondary)
                }
            }
            val clearText = row.clearText
            val clear = row.clear
            if (clear != null && clearText != null) {
                MiniButton(rowText(clearText), colors.textDim) {
                    actions.onRowAction(section, row.key, clear)
                }
            }
            val actionText = row.actionText
            val action = row.action
            if (action != null && actionText != null) {
                MiniButton(rowText(actionText), colors.primary) {
                    actions.onRowAction(section, row.key, action)
                }
            }
        }
    }
}

/** 行内小按钮(迁移前的 11.5sp TextButton / ImageButton 位置)。 */
@Composable
private fun MiniButton(text: String, color: Color, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = LinNasType.CAPTION.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** 32dp 圆角图标砖(bg_icon_tile 的 Compose 版)。 */
@Composable
private fun IconTile(iconRes: Int, tint: Color) {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 行文案解析:资源词条走 stringResource,嵌套参数递归解析。 */
@Composable
private fun rowText(text: RowText): String = when (text) {
    is RowText.Lit -> text.text
    is RowText.Join -> {
        // 不用 joinToString/map:{ } —— @Composable 不能在普通 lambda 里调用,这里显式展开
        val sb = StringBuilder()
        for (part in text.parts) sb.append(rowText(part))
        sb.toString()
    }
    is RowText.Res -> {
        val args = ArrayList<Any>(text.args.size)
        for (arg in text.args) args += if (arg is RowText) rowText(arg) else arg
        stringResource(text.id, *args.toTypedArray())
    }
}

/** 行语义 → 图标资源。 */
private fun iconResOf(icon: RowIcon): Int = when (icon) {
    RowIcon.UPLOAD -> R.drawable.ic_upload
    RowIcon.DOWNLOAD -> R.drawable.ic_download
    RowIcon.TRANSFER -> R.drawable.ic_transfer
}

/** 行语气 → 主题色。 */
@Composable
private fun toneColor(tone: RowTone): Color {
    val colors = LocalLinNasColors.current
    return when (tone) {
        RowTone.PRIMARY -> colors.primary
        RowTone.DIM -> colors.textDim
        RowTone.SUCCESS -> colors.success
        RowTone.DANGER -> colors.danger
    }
}
