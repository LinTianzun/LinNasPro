package com.linnaspro.app.ui.vault
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.Haptics

import androidx.compose.ui.res.stringResource
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import coil.request.CachePolicy
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.FileFormat
import com.linnaspro.app.VaultRoot
import com.linnaspro.app.VaultActivity
import com.linnaspro.app.playAllInSeries
import com.linnaspro.app.beginSeriesAddContent

/** 保险箱列表的一行;`up` 为「返回上级」伪条目。 */
data class VaultItem(
    val rel: String,
    val name: String,
    val meta: String,
    val isDir: Boolean,
    val thumbUrl: String? = null,
    /** 多根协议:该条目所属存储库名(仅合并根层展示小标签,其余为空)。 */
    val libName: String? = null,
    val up: Boolean = false,
)

/**
 * 保险箱页面的全部展示状态。
 *
 * Phase B②:保险箱从 XML + 手搓行视图改成 Compose 渲染。业务逻辑(`VaultActivity` 里的
 * 解锁 / 上传 / 导入 / 导出 / 批处理 / 任务轮询)一行未动,只是把「怎么画」交给这里,
 * 每条改动都写成一次状态赋值,避免行视图缓存与整页重载。
 */
@Stable
class VaultUiState {
    /** 已解锁(is false 时显示居中锁形说明 + 解锁按钮)。 */
    var unlocked by mutableStateOf(false)

    /** 列表上方的说明行(根目录 / 当前路径 / 解锁方式提示)。 */
    var hint by mutableStateOf("")

    /** 存储库 id → 名:多根协议下把面包屑里的 `lib:<id>` 显示成真实库名。 */
    var libNames by mutableStateOf<Map<String, String>>(emptyMap())

    /** 当前目录的条目,首项可能是「.. 返回上级」。 */
    var items by mutableStateOf<List<VaultItem>>(emptyList())

    /** 是否显示「保险箱是空的」空状态。 */
    var empty by mutableStateOf(false)

    /** 多选中的相对路径集合。 */
    var selection by mutableStateOf<Set<String>>(emptySet())

    /** 保险箱内上传 / 下载进度:label 为 null 时整块隐藏;progressPct 为 null 表示不确定进度。 */
    var progressLabel by mutableStateOf<String?>(null)
    var progressPct by mutableStateOf<Float?>(null)

    /**
     * 「我的系列」状态。
     *
     * [seriesMode]:0 = 浏览保险箱目录;1 = 系列列表;2 = 某个系列内部。
     * 系列视图复用同一个页面(顶栏 / 锁定 / 解锁逻辑完全不变),只把中间内容区换成系列列表或系列详情。
     */
    var seriesMode by mutableStateOf(0)

    /** 正在看的系列 id(seriesMode == 2 时有效)。 */
    var seriesId by mutableStateOf("")

    /** 正在看的系列名(顶栏标题 / 返回后恢复用)。 */
    var seriesName by mutableStateOf("")

    /** 系列列表(M3:封面 + 计数)。 */
    var seriesList by mutableStateOf<List<VaultSeriesItem>>(emptyList())

    /** 当前系列内的条目(按系列内顺序)。 */
    var seriesItems by mutableStateOf<List<OrderedVaultItem>>(emptyList())

    /** 系列内下钻的相对路径(空 = 系列根)。回到系列根时清空。 */
    var seriesDrill by mutableStateOf("")

    /** 系列列表是否已加载过(区分「还没拉」与「确实是空的」)。 */
    var seriesLoaded by mutableStateOf(false)

    /** 系列详情是否处于「选择」多选模式(此时禁用拖拽,每行显示勾选框)。 */
    var seriesSelecting by mutableStateOf(false)

    /**
     * 根层「存储库总览」:true 时中间区域显示存储库卡片列表,而不是某个目录的条目。
     * 与「主根目录(path == "")」区分开——总览是进入保险箱后的最外层。
     */
    var overview by mutableStateOf(false)

    /** 总览卡片数据(/api/vault/roots),已过滤掉空的默认根。 */
    var roots by mutableStateOf<List<VaultRoot>>(emptyList())

    /** 当前进入的存储库名(主根为空),库根面包屑第二级展示用。 */
    var rootName by mutableStateOf("")
}

/** 系列列表里的一张卡。 */
data class VaultSeriesItem(
    val id: String,
    val name: String,
    /** 收录条目数。 */
    val count: Int,
    /** 封面图地址:系列里第一张可作封面的文件的保险箱缩略图地址,没有则为 null。 */
    val coverUrl: String? = null,
    /** 用户选的纯色(调色板名);有值时优先于缩略图。 */
    val color: String = "",
) {
    /** 没封面时显示的首字(和 Web 端 SeriesCover 一致)。 */
    val initial: String
        get() = name.trim().firstOrNull()?.uppercase() ?: "?"
}

/**
 * 系列详情里的一行:带序号与「能不能再上移/下移」。
 *
 * [draggable]:这一行是不是「系列条目」本身——只有条目可长按拖拽重排;文件夹展开出来的子项为 false。
 * [children]:文件夹条目展开后显示在它下面的子项(相对保险箱根、已按目录自然序列出)。
 * 与「我的合集」详情一致:先展示文件夹 A 的文件,再文件夹 B 的,依次展开。
 */
data class OrderedVaultItem(
    val item: VaultItem,
    val order: Int,
    val canUp: Boolean,
    val canDown: Boolean,
    val moveUp: () -> Unit,
    val moveDown: () -> Unit,
    val draggable: Boolean = true,
    val children: List<OrderedVaultItem> = emptyList(),
)

@Composable
fun VaultScreen(
    ui: VaultUiState,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onUnlock: () -> Unit,
    onFavorites: () -> Unit,
    onCreateFolder: () -> Unit,
    onChangePassword: () -> Unit,
    onUpload: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    onOpen: (VaultItem) -> Unit,
    onMore: (VaultItem) -> Unit,
    onToggle: (VaultItem) -> Unit,
    onCancelSelection: () -> Unit,
    onBatchActions: () -> Unit,
    path: String = "",
    onNavigatePath: (String) -> Unit = {},
    onOpenSeries: () -> Unit = {},
    onCreateSeries: () -> Unit = {},
    onSeriesOpen: (VaultSeriesItem) -> Unit = {},
    onSeriesMore: (VaultSeriesItem) -> Unit = {},
    onSeriesEntryOpen: (OrderedVaultItem) -> Unit = {},
    onSeriesEntryLongPress: (OrderedVaultItem) -> Unit = {},
    onSeriesEntryMore: (OrderedVaultItem) -> Unit = {},
    /** 拖拽松手后的系列条目新顺序(整表重排);只在系列根生效。 */
    onSeriesEntryReorder: (List<OrderedVaultItem>) -> Unit = {},
    onSeriesDrillTo: (String) -> Unit = {},
    /** 系列详情顶栏「选择 / 完成」:切换多选模式。 */
    onSeriesToggleSelecting: () -> Unit = {},
    /** 选择模式下勾选/取消一个系列条目。 */
    onSeriesToggleSelect: (String) -> Unit = {},
    /** 总览里点某张存储库卡片:进入该根的保险箱。 */
    onOpenRoot: (VaultRoot) -> Unit = {},
    /** 面包屑第一级「保险箱」:从库根回到存储库总览。 */
    onOverview: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val inSeries = ui.seriesMode != 0
    val unlocked = ui.unlocked
    var seriesQuery by rememberSaveable { mutableStateOf("") }
    var seriesGrid by rememberSaveable {
        mutableStateOf(vaultSeriesPrefBool(VAULT_SERIES_GRID_PREF, true))
    }
    var seriesDetailGrid by rememberSaveable {
        mutableStateOf(vaultSeriesPrefBool(VAULT_SERIES_DETAIL_GRID_PREF, false))
    }
    Column(
        modifier
            .fillMaxSize()
            .background(colors.ink),
    ) {
        VaultTopBar(
            unlocked = unlocked,
            // 层级交给面包屑表达,标题只写"当前这一层是谁",避免标题和面包屑重复同一串路径。
            title = when {
                !unlocked -> stringResource(R.string.vault_title)
                // seriesMode==1(列表)时 seriesName 为空串,回退到「我的系列」,别让标题空白。
                ui.seriesMode != 0 ->
                    ui.seriesName.ifBlank { stringResource(R.string.vault_series_title) }
                path.isNotBlank() -> vaultPathLabel(path, ui.libNames)
                else -> stringResource(R.string.vault_title)
            },
            inSeries = inSeries,
            onBack = onBack,
            onLock = onLock,
            onFavorites = onFavorites,
            onSeries = onOpenSeries,
            onCreateFolder = onCreateFolder,
            onChangePassword = onChangePassword,
            canSelectSeries = unlocked && ui.seriesMode == 2 && ui.seriesDrill.isBlank(),
            seriesSelecting = ui.seriesSelecting,
            onToggleSeriesSelect = onSeriesToggleSelecting,
        )
        if (unlocked && !inSeries) {
            if (ui.overview) {
                VaultBreadcrumb(
                    path = "",
                    libNames = ui.libNames,
                    onNavigate = onNavigatePath,
                    overview = true,
                    onOverview = onOverview,
                )
            } else {
                // 库根 / 主根 / 子目录都渲染面包屑:保险箱 › 库名 › 子目录…
                VaultBreadcrumb(
                    path = path,
                    libNames = ui.libNames,
                    onNavigate = onNavigatePath,
                    onOverview = onOverview,
                    rootName = ui.rootName,
                )
            }
        }
        if (unlocked && ui.seriesMode == 2 && ui.seriesDrill.isNotBlank()) {
            SeriesCrumbRow(
                seriesName = ui.seriesName,
                drill = ui.seriesDrill,
                onPick = onSeriesDrillTo,
            )
        }
        // 锁定后整体让位给解锁面板:系列视图只存在于解锁状态,不能残留顶栏标题与按钮。
        if (!unlocked) {
            LockedPanel(onUnlock = onUnlock, modifier = Modifier.weight(1f))
        } else if (ui.seriesMode == 1) {
            Column(Modifier.weight(1f)) {
                // 对齐「我的合集」:计数副标题 + 「新建系列」pill,搜索与切换由 VaultSeriesToolbar 承担。
                VaultSeriesHomeHeader(
                    count = ui.seriesList.size,
                    hint = stringResource(R.string.vault_series_home_hint),
                    onCreate = onCreateSeries,
                )
                VaultSeriesList(
                    items = ui.seriesList,
                    onCreate = onCreateSeries,
                    onOpen = onSeriesOpen,
                    onMore = onSeriesMore,
                    modifier = Modifier.weight(1f),
                    query = seriesQuery,
                    onQueryChange = { seriesQuery = it },
                    grid = seriesGrid,
                    onToggleGrid = {
                        seriesGrid = !seriesGrid
                        vaultSeriesPrefSet(VAULT_SERIES_GRID_PREF, seriesGrid)
                    },
                )
                ProgressPanel(label = ui.progressLabel, pct = ui.progressPct)
            }
        } else if (ui.seriesMode == 2) {
            Column(Modifier.weight(1f)) {
                val host = LocalContext.current as? VaultActivity
                VaultSeriesDetailToolbar(
                    query = seriesQuery,
                    onQueryChange = { seriesQuery = it },
                    grid = seriesDetailGrid,
                    onToggleGrid = {
                        seriesDetailGrid = !seriesDetailGrid
                        vaultSeriesPrefSet(VAULT_SERIES_DETAIL_GRID_PREF, seriesDetailGrid)
                    },
                    showPills = ui.seriesDrill.isBlank() && ui.seriesItems.isNotEmpty(),
                    onPlayAll = { host?.playAllInSeries() },
                    onAddContent = { host?.beginSeriesAddContent() },
                )
                VaultSeriesDetail(
                    items = ui.seriesItems,
                    moreLabel = stringResource(R.string.vault_series_entry_more),
                    moveUpLabel = stringResource(R.string.vault_series_move_up),
                    moveDownLabel = stringResource(R.string.vault_series_move_down),
                    onOpen = onSeriesEntryOpen,
                    onLongPress = onSeriesEntryLongPress,
                    onMore = onSeriesEntryMore,
                    onToggleSelect = onSeriesToggleSelect,
                    selecting = ui.seriesSelecting,
                    selected = ui.selection,
                    onReorder = onSeriesEntryReorder,
                    modifier = Modifier.weight(1f),
                    query = seriesQuery,
                    grid = seriesDetailGrid,
                )
                ProgressPanel(label = ui.progressLabel, pct = ui.progressPct)
                if (ui.selection.isNotEmpty()) {
                    SelectionBar(
                        count = ui.selection.size,
                        onBatch = onBatchActions,
                        onCancel = onCancelSelection,
                    )
                }
            }
        } else if (ui.overview) {
            VaultOverview(
                roots = ui.roots,
                onOpenRoot = onOpenRoot,
                onOpenSeries = onOpenSeries,
                modifier = Modifier.weight(1f),
            )
        } else {
            Column(Modifier.weight(1f)) {
                if (path.isBlank()) VaultHeroHeader(count = ui.items.size)
                // 面包屑在顶栏下方统一渲染(见上),这里不再重复。
                if (ui.hint.isNotBlank()) {
                    Text(
                        text = ui.hint,
                        color = colors.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                    )
                }
                Box(Modifier.weight(1f)) {
                    LazyColumn(Modifier.fillMaxSize()) {
                        if (ui.items.isEmpty() && ui.empty) {
                            item { EmptyPanel(Modifier.fillParentMaxHeight(0.8f)) }
                        }
                        items(ui.items, key = { it.rel }) { item ->
                            VaultRow(
                                item = item,
                                selected = item.rel in ui.selection,
                                onOpen = { onOpen(item) },
                                onLongPress = { onToggle(item) },
                                onMore = { onMore(item) },
                                onToggle = { onToggle(item) },
                            )
                        }
                    }
                }
                ProgressPanel(label = ui.progressLabel, pct = ui.progressPct)
                if (ui.selection.isNotEmpty()) {
                    SelectionBar(
                        count = ui.selection.size,
                        onBatch = onBatchActions,
                        onCancel = onCancelSelection,
                    )
                }
                BottomBar(onUpload = onUpload, onImport = onImport, onExport = onExport)
            }
        }
    }
}

/**
 * 面包屑:保险箱 / 子目录 / 子目录…;点任意一段直接回到那一层。
 * 根目录时整行不占位,避免空跑一行高度。
 */
/**
 * 当前层显示名。`lib:<id>` 是存储库根锚点,显示成库名(拿不到名就退回 id);
 * `lib:<id>/x` 显示 `x`;其余显示路径最后一段。仅供显示,导航仍用原始相对路径。
 */
private fun vaultPathLabel(path: String, libNames: Map<String, String>): String {
    val p = path.trim('/')
    val seg = if (p.contains('/')) p.substringAfterLast('/') else p
    if (seg.startsWith("lib:")) {
        val id = seg.removePrefix("lib:")
        return libNames[id] ?: id
    }
    return seg
}

@Composable
private fun VaultBreadcrumb(
    path: String,
    libNames: Map<String, String>,
    onNavigate: (String) -> Unit,
    overview: Boolean = false,
    onOverview: () -> Unit = {},
    rootName: String = "",
) {
    val colors = LocalLinNasColors.current
    val segs = if (overview) emptyList() else path.trim('/').split('/').filter { it.isNotBlank() }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // 第一级恒为「保险箱」:总览时是当前层,库内时点击回到存储库总览。
        CrumbChip(stringResource(R.string.vault_title), overview) { onOverview() }
        if (!overview && segs.isEmpty()) {
            // 主根(默认保险箱)没有 `lib:<id>` 锚点,补一级显示名,维持「保险箱 › X」两级结构。
            CrumbChevron(colors.textDim)
            CrumbChip(rootName.ifBlank { stringResource(R.string.vault_default_root) }, true) {}
        } else {
            segs.forEachIndexed { i, name ->
                CrumbChevron(colors.textDim)
                val target = segs.take(i + 1).joinToString("/")
                // `lib:<id>` 段显示成库名,但点击仍导航到原始 `lib:<id>`(库根,不拆前缀)。
                CrumbChip(vaultPathLabel(name, libNames), i == segs.lastIndex) { onNavigate(target) }
            }
        }
    }
}

@Composable
private fun CrumbChevron(tint: androidx.compose.ui.graphics.Color) {
    Icon(
        painterResource(R.drawable.ic_chevron), null,
        tint = tint.copy(alpha = 0.7f),
        modifier = Modifier.size(12.dp),
    )
}

/** 系列内的面包屑:系列名 › 子目录…;点某一段回到那层(空串 = 系列根)。 */
@Composable
private fun SeriesCrumbRow(seriesName: String, drill: String, onPick: (String) -> Unit) {
    val colors = LocalLinNasColors.current
    val segs = drill.trim('/').split('/').filter { it.isNotBlank() }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CrumbChip(seriesName, false) { onPick("") }
        segs.forEachIndexed { i, name ->
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = colors.textDim.copy(alpha = 0.7f),
                modifier = Modifier.size(12.dp),
            )
            CrumbChip(name, i == segs.lastIndex) { onPick(segs.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
private fun CrumbChip(label: String, current: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    // 真正的面包屑胶囊:当前层用主色淡底 + 主色字,上层用中性淡底,点上层可跳。
    Text(
        text = label,
        color = if (current) colors.primary else colors.textDim,
        fontSize = LinNasType.CAPTION.sp,
        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 200.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (current) colors.primary.copy(alpha = 0.14f)
                else colors.text.copy(alpha = 0.07f),
            )
            .clickable {
                if (!current) {
                    Haptics.tap(view)
                    onClick()
                }
            }
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun VaultTopBar(
    unlocked: Boolean,
    title: String,
    inSeries: Boolean,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onFavorites: () -> Unit,
    onSeries: () -> Unit,
    onCreateFolder: () -> Unit,
    onChangePassword: () -> Unit,
    canSelectSeries: Boolean = false,
    seriesSelecting: Boolean = false,
    onToggleSeriesSelect: () -> Unit = {},
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderIcon(R.drawable.ic_back, stringResource(R.string.action_back), colors.text, onBack)
        Text(
            text = title,
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        if (unlocked && canSelectSeries) {
            Text(
                text = stringResource(if (seriesSelecting) R.string.vault_select_done else R.string.vault_select),
                color = if (seriesSelecting) colors.primary else colors.textDim,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 88.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable {
                        Haptics.tap(view)
                        onToggleSeriesSelect()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        // 顶栏只留「锁定」和「更多」两个动作,其余收进溢出菜单,避免一排圆钮把标题挤成一条缝。
        if (unlocked) {
            HeaderIcon(R.drawable.ic_lock, stringResource(R.string.action_lock), colors.textDim, onLock)
            if (!inSeries) {
                // 弹层锚点必须是这颗图标自己的小 Box;挂在整行 Row 上会从屏幕左边缘弹出。
                Box {
                    HeaderIcon(R.drawable.ic_more, stringResource(R.string.vault_menu), colors.textDim) { menuOpen = true }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        VaultMenuItem(R.drawable.ic_star, stringResource(R.string.vault_favorites_recent), colors.text) {
                            menuOpen = false
                        onFavorites()
                    }
                        VaultMenuItem(R.drawable.ic_list, stringResource(R.string.vault_series_title), colors.text) {
                            menuOpen = false
                        onSeries()
                    }
                        VaultMenuItem(R.drawable.ic_folder, stringResource(R.string.vault_new_folder), colors.text) {
                            menuOpen = false
                        onCreateFolder()
                    }
                        VaultMenuItem(R.drawable.ic_gear, stringResource(R.string.vault_change_password), colors.text) {
                            menuOpen = false
                            onChangePassword()
                        }
                    }
                }
            }
        } else {
            HeaderIcon(R.drawable.ic_lock, stringResource(R.string.action_lock), colors.textDim, onLock)
        }
    }
}

@Composable
private fun VaultMenuItem(icon: Int, label: String, textColor: Color, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    DropdownMenuItem(
        text = { Text(label, color = textColor, fontSize = LinNasType.BODY_SMALL.sp) },
        leadingIcon = { Icon(painterResource(icon), null, tint = colors.textDim, modifier = Modifier.size(19.dp)) },
        onClick = onClick,
    )
}

@Composable
private fun HeaderIcon(icon: Int, label: String, tint: Color, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Box(
        Modifier
            .size(40.dp)
            .linPressScale(interaction)
            .clip(CircleShape)
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun LockedPanel(onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // 品牌化锁形徽章:主色渐变圆角砖 + 内高光,比灰图标更有存在感
        Box(
            Modifier
                .size(92.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            lerp(colors.primary, Color.White, 0.16f),
                            colors.primary,
                            lerp(colors.primary, colors.ink, 0.22f),
                        ),
                    ),
                )
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(26.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_lock),
                contentDescription = null,
                tint = colors.onPrimary,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = stringResource(R.string.vault_locked_title),
            color = colors.text,
            fontSize = LinNasType.TITLE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 18.dp),
        )
        Text(
            text = stringResource(R.string.vault_locked_hint),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Button(
            onClick = onUnlock,
            modifier = Modifier
                .padding(top = 22.dp)
                .heightIn(min = 46.dp)
                .widthIn(min = 180.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
        ) {
            Text(stringResource(R.string.vault_unlock), fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
/**
 * 保险箱首页的「门面」:解锁状态 + 条目数,用主色渐变 + 细描边做出一块有质感的头图。
 * 目录更深时不显示(面包屑已经说明了位置),避免每层都重复一块大卡。
 */
@Composable
private fun VaultHeroHeader(count: Int) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(22.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 8.dp)
            .clip(shape)
            .background(colors.text.copy(alpha = 0.045f))
            .border(1.dp, colors.text.copy(alpha = 0.10f), shape)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(colors.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_lock), null, tint = colors.primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.vault_title),
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = stringResource(R.string.vault_hero_unlocked, count),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VaultRow(
    item: VaultItem,
    selected: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onMore: () -> Unit,
    onToggle: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 3.dp)
            .linPressScale(interaction)
            .clip(RoundedCornerShape(14.dp))
            .background(linCardBackground())
            .border(
                width = if (selected) 1.5.dp else 0.dp,
                color = colors.primary,
                shape = RoundedCornerShape(14.dp),
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onOpen,
                onLongClick = onLongPress,
            )
            .heightIn(min = 64.dp)
            .padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.up) {
                Icon(painterResource(R.drawable.ic_folder), null, tint = colors.textDim, modifier = Modifier.size(24.dp))
            } else if (item.thumbUrl != null) {
                AndroidView(
                    factory = { ctx ->
                        ImageView(ctx).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            clipToOutline = true
                        }
                    },
                    update = { view ->
                        view.loadThumb(item.thumbUrl) {
                            // 保险箱缩略图不落磁盘缓存:否则明文 JPEG 会留在 cache/image_cache,
                            // 锁定手机后仍可被 root / 取证镜像读出,绕过保险箱密码。
                            diskCachePolicy(CachePolicy.DISABLED)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape),
                )
            } else {
                Icon(
                    painterResource(if (item.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            if (selected && !item.up) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                        .border(1.5.dp, colors.surface, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✓", color = colors.onPrimary, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = item.name,
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 合并根层给多根条目加一个库名小标签(仅当服务端下发了 libName)。
            val libTag = item.libName
            if (libTag != null && libTag.isNotBlank()) {
                Text(
                    text = libTag,
                    color = colors.primary,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(top = 3.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            if (item.meta.isNotBlank()) {
                Text(
                    text = item.meta,
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        if (!item.up) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickableNoRipple { if (selected) onToggle() else onMore() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more), tint = colors.textDim, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun EmptyPanel(modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_file),
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier
                .size(48.dp)
                .alpha(0.4f),
        )
        Text(
            text = stringResource(R.string.vault_empty),
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = stringResource(R.string.vault_empty_hint),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun ProgressPanel(label: String?, pct: Float?) {
    if (label == null) return
    val colors = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
    ) {
        Text(text = label, color = colors.textDim, fontSize = LinNasType.CAPTION.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.outline.copy(alpha = 0.55f)),
        ) {
            val fraction = (pct ?: 0f).coerceIn(0f, 1f)
            if (fraction > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(
                            Brush.horizontalGradient(
                                listOf(lerp(colors.primary, Color.White, 0.18f), colors.primary),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
private fun SelectionBar(count: Int, onBatch: () -> Unit, onCancel: () -> Unit) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(linCardBackground())
            .border(1.dp, colors.primary.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.vault_selected_count, count),
            color = colors.primary,
            fontWeight = FontWeight.SemiBold,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.weight(1f),
        )
        Button(
            onClick = onBatch,
            modifier = Modifier
                .heightIn(min = 38.dp)
                .linPressScale(interaction),
            shape = RoundedCornerShape(13.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
        ) {
            Text(stringResource(R.string.vault_batch), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = onCancel, modifier = Modifier.padding(start = 2.dp)) {
            Text(stringResource(R.string.action_cancel), color = colors.textDim, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}

/**
 * 保险箱最外层「存储库总览」:一张卡一个存储库(或主根「默认保险箱」)。
 * 卡上显示库名、`保险箱已占用 X / 共 Y`、文件数与已用进度条,点卡片进入该根的保险箱目录。
 */
@Composable
private fun VaultOverview(
    roots: List<VaultRoot>,
    onOpenRoot: (VaultRoot) -> Unit,
    onOpenSeries: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    if (roots.isEmpty()) {
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.vault_overview_empty),
                color = colors.textDim,
                fontSize = LinNasType.BODY.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp),
            )
        }
        return
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(roots, key = { it.id.ifBlank { "main" } }) { root ->
            VaultRootCard(root = root, onClick = { onOpenRoot(root) })
        }
        // 存储库卡片下方:与文件页「我的收藏与合集 / 文件分享 / 回收站」同一形态的「我的系列」入口行。
        item(key = "series-entry") {
            VaultSeriesEntryRow(onClick = onOpenSeries)
        }
    }
}

@Composable
private fun VaultRootCard(root: VaultRoot, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    // 主根显示「默认保险箱」;存储库根优先库名,再退回服务端给的名字。
    val title = if (root.isMain) {
        stringResource(R.string.vault_default_root)
    } else {
        root.libName.ifBlank { root.name.ifBlank { stringResource(R.string.vault_title) } }
    }
    val cardModifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(linCardBackground())
        .then(if (root.available) Modifier else Modifier.alpha(0.5f))
        .clickableNoRipple(onClick)
    Column(
        cardModifier.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_folder), null,
                tint = colors.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!root.available) {
                Text(
                    stringResource(R.string.vault_root_unavailable),
                    color = colors.danger,
                    fontSize = LinNasType.CAPTION.sp,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = colors.textDim,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = stringResource(
                R.string.vault_used_of_total,
                FileFormat.size(root.usedBytes),
                FileFormat.size(root.totalBytes),
            ),
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
        )
        // 已用进度条(自绘,避免 M3 LinearProgressIndicator 默认色与主题不符)。
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(colors.surfaceHigh),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(root.usedFraction())
                    .fillMaxHeight()
                    .background(colors.primary),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.vault_file_count, root.files),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.vault_open_store),
                color = colors.primary,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun BottomBar(onUpload: () -> Unit, onImport: () -> Unit, onExport: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onUpload,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
        ) {
            Icon(painterResource(R.drawable.ic_upload), null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_upload), fontSize = LinNasType.BODY_SMALL.sp)
        }
        OutlinedButton(
            onClick = onImport,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp),
        ) {
            Icon(painterResource(R.drawable.ic_folder), null, tint = colors.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_import), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
        OutlinedButton(
            onClick = onExport,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 44.dp),
        ) {
            Icon(painterResource(R.drawable.ic_download), null, tint = colors.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_export), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}

/** 图标按钮的点击(与 XML 的 selectableItemBackgroundBorderless 观感一致)。 */
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))
