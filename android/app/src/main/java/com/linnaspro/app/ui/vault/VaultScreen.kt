package com.linnaspro.app.ui.vault

import androidx.compose.runtime.mutableIntStateOf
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
import com.linnaspro.app.VaultDamagedFile
import com.linnaspro.app.VaultDupGroup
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
    /** 供本地排序使用(目录通常为 0)。 */
    val modTime: Long = 0,
    val size: Long = 0,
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
    var seriesMode by mutableIntStateOf(0)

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

    /** 保险箱体检视图:0 = 关闭,1 = 重复文件,2 = 损坏文件。 */
    var scanMode by mutableIntStateOf(0)
    var scanRunning by mutableStateOf(false)
    var scanDone by mutableStateOf(false)
    var scanScanned by mutableIntStateOf(0)
    var scanTotal by mutableIntStateOf(0)
    var scanCurrent by mutableStateOf("")
    var scanFiles by mutableIntStateOf(0)
    var scanError by mutableStateOf("")
    var dupGroups by mutableStateOf<List<VaultDupGroup>>(emptyList())
    var damagedFiles by mutableStateOf<List<VaultDamagedFile>>(emptyList())
    /** 目录搜索是否正在进行(服务端递归搜索)。 */
    var searching by mutableStateOf(false)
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
    onSearchQuery: (String) -> Unit = {},
    onOpenScan: (Int) -> Unit = {},
    onCloseScan: () -> Unit = {},
    onScanDedupe: (List<String>) -> Unit = {},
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
            onOpenScan = onOpenScan,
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
        } else if (ui.scanMode != 0) {
            VaultScanPanel(
                ui = ui,
                onClose = onCloseScan,
                onRescan = { onOpenScan(ui.scanMode) },
                onDedupe = onScanDedupe,
                modifier = Modifier.weight(1f),
            )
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
            var vaultQuery by rememberSaveable(path) { mutableStateOf("") }
            var sortKeyName by rememberSaveable { mutableStateOf(vaultSortLoad().key.name) }
            var sortDesc by rememberSaveable { mutableStateOf(vaultSortLoad().desc) }
            val vaultSort = remember(sortKeyName, sortDesc) {
                VaultSortState(
                    VaultSortKey.entries.firstOrNull { it.name == sortKeyName } ?: VaultSortKey.NAME,
                    sortDesc,
                )
            }
            val shownItems = remember(ui.items, vaultQuery, vaultSort) {
                applyVaultListTools(ui.items, vaultQuery, vaultSort)
            }
            Column(Modifier.weight(1f)) {
                if (path.isBlank()) VaultHeroHeader(count = ui.items.size)
                VaultListToolbar(
                    query = vaultQuery,
                    onQueryChange = {
                        vaultQuery = it
                        onSearchQuery(it)
                    },
                    sort = vaultSort,
                    onSortChange = {
                        sortKeyName = it.key.name
                        sortDesc = it.desc
                    },
                    shownCount = shownItems.count { !it.up },
                )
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
                        } else {
                            // 搜索无结果的提示由上方 VaultListToolbar 统一显示(不会因「..」行顶掉);
                            // 这里只负责保留「.. 返回上级」并渲染命中条目,避免同一句提示出现两次。
                            items(shownItems, key = { it.rel }) { item ->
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
                .heightIn(min = 48.dp),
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
                .heightIn(min = 48.dp),
        ) {
            Icon(painterResource(R.drawable.ic_folder), null, tint = colors.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_import), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
        OutlinedButton(
            onClick = onExport,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp),
        ) {
            Icon(painterResource(R.drawable.ic_download), null, tint = colors.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_export), color = colors.primary, fontSize = LinNasType.BODY_SMALL.sp)
        }
    }
}

/** 图标按钮的点击(与 XML 的 selectableItemBackgroundBorderless 观感一致)。 */
internal fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))