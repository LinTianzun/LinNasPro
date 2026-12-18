package com.linnaspro.app.ui.trash
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LinNasAccents

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileKinds
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.TrashItem
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView

/**
 * B③-6:回收站列表与占位由 Compose 渲染(替换 `activity_trash.xml` + `item_file.xml`)。
 * 数据与动作仍全部留在 `TrashActivity`;本文件只负责「提示条 → 分节行 → 卡片行 → 底部动作」的版式。
 *
 * 版式与设计稿一致:顶部浅 warn 提示卡、分节标题「已删除 · N」+ 右侧排序说明、
 * 一整个圆角卡内逐行(分类色图标砖 + 文件名 + 原位置/删除时间/剩余天数 + 恢复胶囊),
 * 卡片下方是「全部恢复 / 清空回收站」与说明文字。
 */

/** 一行回收站条目的展示数据。 */
data class TrashRow(
    val item: TrashItem,
    /** 副标题:原位置 · 删除于 月-日 · 剩 N 天。 */
    val meta: String,
    /** 剩余天数 ≤ 3,行内显示「即将到期」warn 徽标。 */
    val expiring: Boolean = false,
)

@Stable
/**
 * 回收站排序方式(A-07)。分节行右侧「按…›」以前画了 chevron 却不能点,现在点了按这个顺序循环。
 */
enum class TrashSort(val labelRes: Int) {
    TIME(R.string.trash_sort_deleted_at),
    NAME(R.string.trash_sort_name),
    SIZE(R.string.trash_sort_size),
    ;

    fun next(): TrashSort = values()[(ordinal + 1) % values().size]
}

/** 纯函数:按 [sort] 排序(名称忽略大小写;大小与时间都倒序),供界面与单测共用。 */
internal fun trashSorted(items: List<TrashItem>, sort: TrashSort): List<TrashItem> = when (sort) {
    TrashSort.TIME -> items.sortedByDescending { it.trashedAt }
    TrashSort.NAME -> items.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    TrashSort.SIZE -> items.sortedByDescending { it.size }
}

class TrashUiState {
    /** 当前排序方式(A-07);切换后由宿主重排 [rows]。 */
    var sort by mutableStateOf(TrashSort.TIME)
    /** 服务端回收站保留天数(GET /api/settings 的 trashRetentionDays,缺省 30)。 */
    var retentionDays by mutableStateOf(30)
    var rows by mutableStateOf<List<TrashRow>>(emptyList())
    var empty by mutableStateOf(false)
    /** viewer 账号:不显示行内「恢复」胶囊(服务端同样会拒绝写操作)。 */
    var readOnly by mutableStateOf(false)
}

// ---------- 纯函数:行内文案(i18n-3 起全部走 strings.xml) ----------

/** 剩余保留天数(≤0 表示已到期待清理;删除时间未知时按整段保留期算)。 */
internal fun trashRemainingDays(
    trashedAt: Long,
    retentionDays: Int,
    now: Long = System.currentTimeMillis(),
): Int {
    if (retentionDays <= 0) return 0
    if (trashedAt <= 0L) return retentionDays
    val elapsedDays = ((now - trashedAt) / 86_400_000L).toInt().coerceAtLeast(0)
    return (retentionDays - elapsedDays).coerceAtLeast(0)
}

/** 删除日期「月-日」;时间戳缺失时返回空串,由调用方换成「未知」。 */
internal fun trashDateText(trashedAt: Long): String =
    if (trashedAt <= 0L) "" else java.text.SimpleDateFormat(
        "MM-dd", java.util.Locale.getDefault()
    ).format(java.util.Date(trashedAt))

/**
 * 副标题:原位置 · 删除于 月-日 · 剩 N 天。
 * [origin] 由 [trashOriginLabel] 生成(库名/相对目录),不参与资源拼接以免重复翻译。
 */
internal fun trashMetaLabel(res: Resources, origin: String, trashedAt: Long, remainingDays: Int): String {
    val date = trashDateText(trashedAt).ifBlank { res.getString(R.string.trash_unknown_date) }
    return res.getString(R.string.trash_row_meta, origin, date, remainingDays)
}

/** 原位置:所属库名 + 相对目录(拿不到库时退回物理路径的父目录名)。 */
internal fun trashOriginLabel(item: TrashItem, lib: Library?, unknown: String): String {
    val libName = lib?.name?.takeIf { it.isNotBlank() }
    if (libName == null) {
        val parent = item.origPath.substringBeforeLast('/', "")
        return parent.trim('/').substringAfterLast('/').ifBlank { unknown }
    }
    val relative = item.origPath.removePrefix(lib.path).trim('/')
    val parent = if (relative.contains('/')) relative.substringBeforeLast('/') else ""
    return if (parent.isBlank()) libName else "$libName/$parent"
}

/** 回收站保留期提示(文案由提示卡直接显示,保留此函数供单测与旧调用方)。 */
internal fun trashHintText(res: Resources, count: Int): String =
    if (count <= 0) res.getString(R.string.trash_empty_hint) else res.getString(R.string.trash_count_hint, count)

// ---------- 屏幕 ----------

@Composable
fun TrashScreen(
    state: TrashUiState,
    onBack: () -> Unit,
    onEmpty: () -> Unit,
    onRowMore: (TrashItem) -> Unit,
    onRestore: (TrashItem) -> Unit = {},
    onRestoreAll: () -> Unit = {},
    onSort: (TrashSort) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxSize().background(colors.ink)) {
        TopBar(onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 28.dp),
        ) {
            item(key = "hint") {
                RetentionHintCard(days = state.retentionDays)
            }
            item(key = "section") {
                SectionHeader(
                    count = state.rows.size,
                    labelRes = state.sort.labelRes,
                    onClick = { onSort(state.sort.next()) },
                )
            }
            if (state.empty) {
                item(key = "empty") {
                    EmptyState()
                }
            } else {
                itemsIndexed(state.rows, key = { _, row -> row.item.id }) { index, row ->
                    TrashRowItem(
                        row = row,
                        first = index == 0,
                        last = index == state.rows.lastIndex,
                        showDivider = index > 0,
                        readOnly = state.readOnly,
                        onMore = onRowMore,
                        onRestore = onRestore,
                    )
                }
            }
            if (!state.readOnly && !state.empty) {
                item(key = "actions") {
                    FooterActions(
                        enabled = true,
                        onRestoreAll = onRestoreAll,
                        onEmpty = onEmpty,
                    )
                }
            }
            item(key = "note") {
                Text(
                    text = stringResource(R.string.trash_note),
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.padding(top = 12.dp, start = 2.dp, end = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun TopBar(onBack: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.action_back),
                tint = colors.text,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = stringResource(R.string.trash_title),
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 6.dp),
        )
    }
}

/** 顶部提示条:浅 warn 底圆角卡 + 图标 + 标题/副标题。 */
@Composable
private fun RetentionHintCard(days: Int) {
    val colors = LocalLinNasColors.current
    val warn = LocalWarn
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 18.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(warn.copy(alpha = if (colors.isDark) 0.10f else 0.12f))
            .border(1.dp, warn.copy(alpha = if (colors.isDark) 0.22f else 0.28f), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_info),
            contentDescription = null,
            tint = warn,
            modifier = Modifier.size(18.dp).padding(top = 1.dp),
        )
        Column(modifier = Modifier.padding(start = 10.dp)) {
            Text(
                text = stringResource(R.string.trash_hint_title, days),
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 19.sp,
            )
            Text(
                text = stringResource(R.string.trash_hint_subtitle),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** 分节标题行:「已删除 · N」+ 右侧「按… ›」(A-07:整行可点,点了循环切换排序)。 */
@Composable
private fun SectionHeader(count: Int, labelRes: Int, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.trash_section_deleted, count),
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(labelRes),
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = null,
            tint = colors.textDim.copy(alpha = 0.8f),
            modifier = Modifier.size(14.dp),
        )
    }
}

/**
 * 卡片内一行:36dp 分类色图标砖 + 文件名 + 副标题 + 右侧「恢复」胶囊。
 * 整组行共用一张圆角卡:首行圆上角、末行圆下角、其余直角,行间 1dp 分隔线。
 */
@Composable
private fun TrashRowItem(
    row: TrashRow,
    first: Boolean,
    last: Boolean,
    showDivider: Boolean,
    readOnly: Boolean,
    onMore: (TrashItem) -> Unit,
    onRestore: (TrashItem) -> Unit,
) {
    val colors = LocalLinNasColors.current
    val radius = 16.dp
    val shape = RoundedCornerShape(
        topStart = if (first) radius else 0.dp,
        topEnd = if (first) radius else 0.dp,
        bottomStart = if (last) radius else 0.dp,
        bottomEnd = if (last) radius else 0.dp,
    )
    val kind = trashKindOf(row.item)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .clickable { onMore(row.item) },
    ) {
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 60.dp, end = 14.dp)
                    .height(0.5.dp)
                    .background(colors.outline.copy(alpha = 0.55f)),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(kind.tint.copy(alpha = if (colors.isDark) 0.16f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(kind.icon),
                    contentDescription = null,
                    tint = kind.tint,
                    modifier = Modifier.size(19.dp),
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = row.item.name,
                        color = colors.text,
                        fontSize = LinNasType.BODY.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (row.expiring) {
                        ExpiringBadge()
                    }
                }
                Text(
                    text = row.meta,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (!readOnly) {
                RestorePill(onClick = { onRestore(row.item) })
            }
            Box(
                // 「更多」点击区补到 48dp(原 32dp)
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onMore(row.item) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = stringResource(R.string.action_more),
                    tint = colors.textDim.copy(alpha = 0.75f),
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

/** 剩余 ≤3 天时的小 warn 徽标。 */
@Composable
private fun ExpiringBadge() {
    val colors = LocalLinNasColors.current
    val warn = LocalWarn
    Text(
        text = stringResource(R.string.trash_expiring),
        color = warn,
        fontSize = LinNasType.OVERLINE.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        modifier = Modifier
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(warn.copy(alpha = if (colors.isDark) 0.14f else 0.12f))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** 行内右侧胶囊「恢复」:主色描边 + 主色文字。 */
@Composable
private fun RestorePill(onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .border(1.dp, colors.primary.copy(alpha = 0.55f), shape)
            .clickable(onClick = onClick)
            // 触控命中区 ≥48dp(视觉胶囊高度不变,靠上下 padding 撑大)
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.ui_restore),
            color = colors.primary,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/** 卡片下方两个动作:全部恢复(中性描边)/ 清空回收站(危险垫底)。 */
@Composable
private fun FooterActions(enabled: Boolean, onRestoreAll: () -> Unit, onEmpty: () -> Unit) {
    val colors = LocalLinNasColors.current
    val alpha = if (enabled) 1f else 0.45f
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val outlineShape = RoundedCornerShape(14.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(outlineShape)
                .border(1.dp, colors.outline.copy(alpha = 0.9f * alpha), outlineShape)
                .clickable(enabled = enabled, onClick = onRestoreAll),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.trash_restore_all),
                color = colors.text.copy(alpha = alpha),
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        val dangerShape = RoundedCornerShape(14.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(dangerShape)
                .background(colors.danger.copy(alpha = alpha))
                .clickable(enabled = enabled, onClick = onEmpty),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.ui_empty_recycle_bin),
                color = colors.onPrimary.copy(alpha = alpha),
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun EmptyState() {
    EmptyStateView(
        kind = EmptyKind.Trash,
        title = stringResource(R.string.trash_empty_hint),
        hint = stringResource(R.string.trash_default_hint),
        verticalPadding = 44.dp,
    )
}

// ---------- 分类色图标砖 ----------

private data class TrashKind(val icon: Int, val tint: Color)

/** warn 语义色:LinNasColors 没有 warn 字段,值见 tokens.json 的 `warnOnDark` / `warnOnLight`。 */
private val LocalWarn: Color
    @Composable get() = LinNasAccents.warn

/** 分类色统一取固定强调色,不再各写一套十六进制。 */
private val KindImage: Color
    @Composable get() = LinNasAccents.blue
private val KindVideo: Color
    @Composable get() = LinNasAccents.amber
private val KindAudio: Color
    @Composable get() = LinNasAccents.lilac
private val KindFolder: Color
    @Composable get() = LinNasAccents.green
private val KindOther: Color
    @Composable get() = LocalLinNasColors.current.textDim


/** 按条目类型/扩展名给出图标与分类色(与文件列表的图标语义一致)。 */
@Composable
private fun trashKindOf(item: TrashItem): TrashKind {
    if (item.isDir) return TrashKind(R.drawable.ic_folder, KindFolder)
    val ext = item.name.substringAfterLast('.', "").lowercase()
    return when {
        ext in FileKinds.IMAGE -> TrashKind(R.drawable.ic_image, KindImage)
        ext in FileKinds.VIDEO -> TrashKind(R.drawable.ic_video, KindVideo)
        ext in FileKinds.AUDIO -> TrashKind(R.drawable.ic_music, KindAudio)
        else -> TrashKind(R.drawable.ic_file, KindOther)
    }
}
