package com.linnaspro.app
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import coil.load
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.compose.LinNasType

/**
 * 「合集与收藏」二级页(1.9.76 反馈:文件页入口点了应是具体界面,顶部两栏切换):
 *  - 顶栏:标题 + 「N 个合集 · M 个收藏」副标题 + 右上「新建」;
 *  - Segment 两栏:合集 / 我的收藏;
 *  - 合集页:渐变图标砖卡(名称 + 条数 · 更新时间 + chevron),点击**在本页**展开合集内容
 *    (缩略图宫格 + 播放全部),不再跳老版合集页;系统返回键/左上角返回先退列表;
 *  - 收藏页:星形色块行(名称 + 库路径),图片类直接进新图片查看器。
 */
// 播放器 / 图片查看器的入口常量来自 Media3(@UnstableApi),lint 要求显式 opt-in。
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class FavColActivity : androidx.appcompat.app.AppCompatActivity() {

    enum class Tab { Collections, Favorites }

    private class UiState {
        var loading by mutableStateOf(true)
        var tab by mutableStateOf(Tab.Favorites)
        var collections by mutableStateOf<List<Collection>>(emptyList())
        var favorites by mutableStateOf<List<FavoritesStore.Ref>>(emptyList())
        var folders by mutableStateOf<List<FavFolder>>(emptyList())
        var error by mutableStateOf<String?>(null)

        /** 搜索框内容:收藏夹 / 收藏 / 合集 / 合集内条目都按名称实时过滤。 */
        var query by mutableStateOf("")

        /** 非空 = 正在看某个合集的内容(页内二级状态,不新开 Activity)。 */
        /** true = 网格,false = 列表;收藏与合集共用这一个开关(记在本机偏好里)。 */
        var grid by mutableStateOf(Prefs.getBool("favcol_grid", false))

        /** 打开合集时展开出来的媒体(合集里常放文件夹,展开后才能直接看到/播放内容)。 */
        var colMedia by mutableStateOf<List<Entry>>(emptyList())
        var colMediaLoading by mutableStateOf(false)

        /** 合集内部目录的真实内容:合集里放的常是「文件夹条目本身」,没有子条目可聚合。 */
        var colDir by mutableStateOf<List<CollectionEntry>>(emptyList())
        var colDirLoading by mutableStateOf(false)

        var openCol by mutableStateOf<Collection?>(null)

        /** 非空 = 正在合集内部浏览某个子目录(页内三级状态,像文件夹一样层进层出)。 */
        var colPath by mutableStateOf<String?>(null)

        /** 非空 = 正在看某个收藏夹的内容(页内二级状态)。 */
        var openFolder by mutableStateOf<FavFolder?>(null)

        /** 收藏夹详情里的条目(与服务端 /api/favfolders/entries 对齐)。 */
        var folderItems by mutableStateOf<List<FavoriteItem>>(emptyList())

        /** true = 正在给 openCol 挑要加入的内容(页内三级状态,直接浏览存储库勾选)。 */
        var adding by mutableStateOf(false)
        var addLibs by mutableStateOf<List<Library>>(emptyList())
        var addLibId by mutableStateOf("")
        var addPath by mutableStateOf("")
        var addEntries by mutableStateOf<List<Entry>>(emptyList())
        var addPicked by mutableStateOf<Set<String>>(emptySet())
        var addLoading by mutableStateOf(false)
    }

    private val ui = UiState()
    /** A-18:收藏夹 / 合集的整理动作单走 Compose 弹层(原来是系统 AlertDialog 列表)。 */
    private val sheets = SheetHost(this)
    private val client = LinNasProClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(applicationContext)
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 文件页的两个入口分别落在「我的收藏」/「合集」tab 上,省掉一次手动切换。
        if (intent?.getStringExtra(EXTRA_TAB) == "collections") ui.tab = Tab.Collections
        setContent {
            LinNasTheme { FavColScreen() }
        }
        load()
    }

    private fun load(keepOpen: String? = null) {
        ui.loading = true
        ui.error = null
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) {
                runCatching { client.collectionsList() }.getOrDefault(emptyList())
            }
            // 收藏与服务端 / Web 端同一份数据(favorites.json / favfolders.json),
            // 拉失败回退本机 Room 缓存;收藏夹 = Web 端的「收藏夹」分组。
            val favs = ServerFavorites.list(this@FavColActivity, client)
            val folders = withContext(Dispatchers.IO) {
                runCatching { client.favFolders() }.getOrDefault(emptyList())
            }
            ui.collections = cols
            ui.favorites = favs
            ui.folders = folders
            if (keepOpen != null) ui.openCol = cols.firstOrNull { it.id == keepOpen }
            ui.loading = false
        }
    }

    /** 打开收藏夹详情(页内二级状态)。 */
    private fun openFolder(f: FavFolder) {
        ui.openFolder = f
        loadFolder(f)
    }

    /** 拉一个收藏夹的条目详情。 */
    private fun loadFolder(f: FavFolder) {
        lifecycleScope.launch {
            val items = withContext(Dispatchers.IO) {
                runCatching { client.favFolderEntries(f.id) }.getOrDefault(emptyList())
            }
            ui.folderItems = items
        }
    }

    @Composable
    private fun FavColScreen() {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Column(
            Modifier.fillMaxSize()
                .background(lin.surface)
        ) {
            val open = ui.openCol
            BackHandler(enabled = ui.adding) { ui.adding = false }
            BackHandler(enabled = ui.openFolder != null) { ui.openFolder = null }
            BackHandler(enabled = open != null && ui.colPath != null) {
                ui.colPath = null
                ui.colDir = emptyList()
            }
            BackHandler(enabled = open != null && ui.openFolder == null && ui.colPath == null) {
                ui.openCol = null
            }
            // 顶栏:列表态是「合集与收藏 + 新建」,详情态是「合集名 + 项数 + 播放全部」
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(lin.primary.copy(alpha = 0.12f))
                        .clickable {
                            Haptics.tap(view)
                            when {
                                ui.adding -> ui.adding = false
                                ui.openFolder != null -> ui.openFolder = null
                                ui.colPath != null -> {
                                    ui.colPath = null
                                    ui.colDir = emptyList()
                                }
                                open != null -> ui.openCol = null
                                else -> finish()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_back), null,
                        tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    val colDir = ui.colPath
                    Text(
                        ui.openFolder?.name
                            ?: colDir?.trimEnd('/')?.substringAfterLast('/')?.ifBlank { open?.name }
                            ?: open?.name
                            ?: stringResource(R.string.favcol_title),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, color = lin.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            ui.openFolder != null ->
                                stringResource(R.string.favcol_folder_sub, ui.openFolder!!.count)
                            open != null && colDir != null ->
                                stringResource(R.string.favcol_detail_sub, open.entries.size) +
                                    " · " + open.name
                            open != null ->
                                stringResource(R.string.favcol_detail_sub, open.entries.size)
                            else ->
                                stringResource(R.string.favcol_sub, ui.collections.size, ui.favorites.size)
                        },
                        fontSize = LinNasType.CAPTION.sp, color = lin.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                // 列表 / 网格切换:收藏、合集、合集内三种列表态都跟随同一个开关。
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            Haptics.selection(view)
                            ui.grid = !ui.grid
                            Prefs.setBool("favcol_grid", ui.grid)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(if (ui.grid) R.drawable.ic_list else R.drawable.ic_grid),
                        stringResource(
                            if (ui.grid) R.string.favcol_view_list else R.string.favcol_view_grid,
                        ),
                        tint = lin.textDim,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (open != null && ui.openFolder == null) {
                        if (open.entries.count { isPlayable(it.name) } > 0) {
                            HeaderPill(stringResource(R.string.ui_play_all)) { playCollection(open) }
                        }
                        // 对齐 Web 端 ComboView:合集详情里可直接「添加内容」,
                        // 浏览存储库勾选文件/文件夹加入,不必再回文件页多选。
                        HeaderPill(stringResource(R.string.favcol_add_content)) { ui.adding = true }
                    } else if (ui.openFolder == null) {
                        HeaderPill(
                            stringResource(
                                if (ui.tab == Tab.Collections) R.string.favcol_new
                                else R.string.favcol_folder_new,
                            ),
                        ) {
                            if (ui.tab == Tab.Collections) newCollectionDialog() else newFolderDialog()
                        }
                    }
                }
            }
            if (!ui.adding) SearchBox()
            if (ui.adding && open != null) {
                AddContentPanel(open)
                return@Column
            }
            if (ui.openFolder != null) {
                FolderDetail(ui.openFolder!!)
                return@Column
            }
            if (open != null) {
                CollectionDetail(open)
                return@Column
            }
            // 两栏 Segment
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.surfaceHigh),
            ) {
                Tab.entries.forEach { t ->
                    val selected = ui.tab == t
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) lin.primary else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                if (ui.tab != t) {
                                    Haptics.selection(view)
                                    ui.tab = t
                                }
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(if (t == Tab.Collections) R.string.favcol_tab_collections else R.string.favcol_tab_favorites),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) lin.onPrimary else lin.textDim,
                        )
                    }
                }
            }
            // 内容
            // 搜索词只过滤「名字」:收藏夹/合集按名字命中,未归组的收藏按条目名命中。
            val fCols = ui.collections.filter { hit(it.name) }
            val fFolders = ui.folders.filter { hit(it.name) }
            val groupedPaths = ui.folders.flatMap { fo -> fo.entries.map { it.vpath } }.toSet()
            val fLoose = ui.favorites.filter { it.vpath !in groupedPaths && hit(it.name) }
            Box(Modifier.fillMaxSize().padding(top = 10.dp)) {
                when {
                    ui.loading -> SubLoading()
                    ui.error != null -> EmptyStateCard(
                        EmptyKind.Generic,
                        stringResource(R.string.read_failed_title),
                        ui.error ?: "",
                    )
                    ui.tab == Tab.Collections && ui.collections.isEmpty() -> EmptyStateCard(
                        EmptyKind.Media,
                        stringResource(R.string.collections_empty_title),
                        stringResource(R.string.collections_empty_hint),
                        actionLabel = stringResource(R.string.favcol_new),
                        onAction = { newCollectionDialog() },
                    )
                    ui.tab == Tab.Collections && fCols.isEmpty() -> NoMatchCard()
                    ui.tab == Tab.Collections && ui.grid -> LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        gridItems(fCols, key = { it.id }) { col ->
                            CollectionGridTile(col) { openCollection(col) }
                        }
                    }
                    ui.tab == Tab.Collections -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(fCols, key = { it.id }) { col ->
                            CollectionRow(col, onClick = { openCollection(col) }, onMore = { collectionMenu(col) })
                        }
                    }
                    // 收藏页像文件夹一样:先把收藏夹列出来,再列「还没归进任何收藏夹」的收藏。
                    else -> {
                        if (ui.folders.isEmpty() && ui.favorites.isEmpty()) {
                            EmptyStateCard(
                                EmptyKind.Files,
                                stringResource(R.string.favorites_empty_title),
                                stringResource(R.string.favorites_empty_hint),
                            )
                        } else if (fFolders.isEmpty() && fLoose.isEmpty()) {
                            NoMatchCard()
                        } else if (ui.grid) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                                ),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                gridItems(fFolders, key = { "folder:" + it.id }) { f ->
                                    FolderGridTile(f) { openFolder(f) }
                                }
                                gridItems(fLoose, key = { "fav:" + it.vpath }) { ref ->
                                    FavGridTile(
                                        ref,
                                        onClick = { openFavorite(ref) },
                                        onMore = { favoriteActions(ref, null) },
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                Modifier.fillMaxSize(),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(fFolders, key = { "folder:" + it.id }) { f ->
                                    FolderRow(f, onClick = { openFolder(f) }, onMore = { folderMenu(f) })
                                }
                                items(fLoose, key = { "fav:" + it.vpath }) { ref ->
                                    FavoriteRow(
                                        ref,
                                        onClick = { openFavorite(ref) },
                                        onLong = { favoriteMenu(ref) },
                                        onMore = { favoriteActions(ref, null) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }


    /** 搜索框:收藏页 / 合集页 / 收藏夹 / 合集内共用,按名称实时过滤。 */
    @Composable
    private fun SearchBox() {
        val lin = LocalLinNasColors.current
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                .height(40.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline.copy(alpha = 0.55f), RoundedCornerShape(13.dp))
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_search), null,
                tint = lin.textDim, modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (ui.query.isEmpty()) {
                    Text(
                        stringResource(R.string.favcol_search_hint),
                        fontSize = LinNasType.BODY_SMALL.sp, color = lin.textDim.copy(alpha = 0.7f),
                    )
                }
                BasicTextField(
                    value = ui.query,
                    onValueChange = { ui.query = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = lin.text),
                    cursorBrush = SolidColor(lin.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (ui.query.isNotEmpty()) {
                Box(
                    Modifier.size(30.dp).clip(RoundedCornerShape(999.dp))
                        .clickable { ui.query = "" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_close), null,
                        tint = lin.textDim, modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }

    /** 名称过滤:空关键词视为全部命中。 */
    private fun hit(vararg names: String?): Boolean {
        val q = ui.query.trim()
        return q.isEmpty() || names.any { it?.contains(q, ignoreCase = true) == true }
    }

    /** 搜索时「有内容但没命中」的提示(和「一条都没有」区分开)。 */
    @Composable
    private fun NoMatchCard() {
        EmptyStateCard(
            EmptyKind.Generic,
            stringResource(R.string.favcol_no_match),
            stringResource(R.string.favcol_no_match_hint),
        )
    }

    // ---------- 收藏夹 / 合集的整理操作(重命名 / 删除) ----------

    private fun folderMenu(f: FavFolder) {
        showActionSheet(
            f.name,
            listOf(
                getString(R.string.action_rename) to { renameFolderDialog(f) },
                getString(R.string.action_delete) to { deleteFolderConfirm(f) },
            ),
        )
    }

    private fun collectionMenu(col: Collection) {
        showActionSheet(
            col.name,
            listOf(
                getString(R.string.action_rename) to { renameCollectionDialog(col) },
                getString(R.string.action_delete) to { deleteCollectionConfirm(col) },
            ),
        )
    }

    private fun promptRename(initial: String, onOk: (String) -> Unit) {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.action_rename),
                    hint = getString(R.string.action_rename),
                    initial = initial,
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        if (name != initial) onOk(name)
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun renameFolderDialog(f: FavFolder) = promptRename(f.name) { name ->
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.favFolderRename(f.id, name) }.isSuccess
            }
            if (ok) load() else toast(getString(R.string.favcol_rename_failed))
        }
    }

    private fun renameCollectionDialog(col: Collection) = promptRename(col.name) { name ->
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRename(col.id, name) }.isSuccess
            }
            if (ok) load(keepOpen = col.id) else toast(getString(R.string.favcol_rename_failed))
        }
    }

    private fun deleteFolderConfirm(f: FavFolder) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.favcol_delete_folder),
                    subtitle = getString(R.string.favcol_delete_folder_hint, f.name, f.count),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.favFolderDelete(f.id) }.isSuccess
                            }
                            if (ok) {
                                if (ui.openFolder?.id == f.id) ui.openFolder = null
                                load()
                            } else {
                                toast(getString(R.string.favcol_delete_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun deleteCollectionConfirm(col: Collection) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.favcol_delete_col),
                    subtitle = getString(R.string.favcol_delete_col_hint, col.name, col.entries.size),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.collectionDelete(col.id) }.isSuccess
                            }
                            if (ok) {
                                if (ui.openCol?.id == col.id) {
                                    ui.openCol = null
                                    ui.colPath = null
                                    ui.colDir = emptyList()
                                }
                                load()
                            } else {
                                toast(getString(R.string.favcol_delete_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    @Composable
    private fun CollectionRow(col: Collection, onClick: () -> Unit, onMore: (() -> Unit)? = null) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val cover = col.entries.firstOrNull { !it.isDir && (isImage(it.name) || isPlayable(it.name)) }
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(lin.primary, lin.primary.copy(alpha = 0.55f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (cover != null) {
                    Thumb(client.thumbUrl(cover.vpath), Modifier.fillMaxSize())
                } else {
                    Icon(painterResource(R.drawable.ic_grid), null, tint = lin.onPrimary, modifier = Modifier.size(17.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    col.name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.favcol_col_meta,
                        col.entries.size,
                        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(col.updatedAt)),
                    ),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onMore != null) MoreButton(onMore)
            Icon(painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp))
        }
    }

    @OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    @Composable
    private fun FavoriteRow(
        ref: FavoritesStore.Ref,
        onClick: () -> Unit,
        onLong: () -> Unit = {},
        onMore: (() -> Unit)? = null,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        val thumbUrl = if (!ref.isDir && (isImage(ref.name) || isPlayable(ref.name))) {
            client.thumbUrl(ref.vpath)
        } else {
            null
        }
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .combinedClickable(
                    interactionSource = interaction,
                    indication = null,
                    onClick = {
                        Haptics.tap(view)
                        onClick()
                    },
                    onLongClick = {
                        Haptics.tap(view)
                        onLong()
                    },
                )
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbUrl != null) {
                    Thumb(thumbUrl, Modifier.fillMaxSize())
                    if (isPlayable(ref.name)) {
                        Box(
                            Modifier.align(Alignment.Center).size(18.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(androidx.compose.ui.graphics.Color(0x66000000)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_play), null,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                } else {
                    Icon(
                        painterResource(if (ref.isDir) R.drawable.ic_folder else R.drawable.ic_doc),
                        null, tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    ref.name, fontSize = 13.sp, color = lin.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    ref.vpath.substringBefore('/', "").ifBlank { "/" } + " · " +
                        ref.vpath.substringAfter('/', "").substringBeforeLast('/'),
                    fontSize = LinNasType.OVERLINE.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onMore != null) {
                MoreButton(onMore)
            }
        }
    }

    /** 行尾「更多」按钮:点开菜单(查看详情 / 移动 / 复制 / 取消)。 */
    @Composable
    private fun MoreButton(onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_more), null,
                tint = lin.textDim, modifier = Modifier.size(16.dp),
            )
        }
    }

    /** 收藏夹行:和图省里文件夹一样,右上角箭头进入下一层。 */
    @Composable
    private fun FolderRow(f: FavFolder, onClick: () -> Unit, onMore: (() -> Unit)? = null) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_folder), null,
                    tint = lin.primary, modifier = Modifier.size(17.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    f.name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.favcol_folder_sub, f.count),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (onMore != null) MoreButton(onMore)
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp),
            )
        }
    }

    // ---------- 合集详情(页内) ----------

    @Composable
    private fun CollectionDetail(col: Collection) {
        // 根层列合集条目(再把文件夹里展开出来的媒体补在后面)。
        // 子目录改为真实列目录:合集里放的常是文件夹条目本身,按前缀聚合拿不到任何内容。
        val dir = ui.colPath
        if (dir != null) {
            CollectionDirContent(col, dir)
            return
        }
        // 搜索只过滤名字;合集本身还有条目时,过滤空了给「没有匹配」而不是「空合集」。
        val dirs = ArrayList<CollectionEntry>()
        val files = ArrayList<CollectionEntry>()
        col.entries.forEach { e ->
            if (!hit(e.name)) return@forEach
            if (e.isDir) dirs += e else files += e
        }
        val shown = col.entries.filter { !it.isDir }.map { it.vpath }.toSet()
        val media = ui.colMedia.filter { it.vpath != null && it.vpath !in shown && hit(it.name) }

        if (dirs.isEmpty() && files.isEmpty() && media.isEmpty() && ui.query.isNotBlank()) {
            NoMatchCard()
            return
        }
        if (dirs.isEmpty() && files.isEmpty() && media.isEmpty()) {
            if (ui.colMediaLoading) {
                Box(Modifier.fillMaxSize()) { SubLoading() }
            } else {
                EmptyStateCard(
                    EmptyKind.Media,
                    stringResource(R.string.favcol_detail_empty),
                    stringResource(R.string.favcol_detail_empty_hint),
                )
            }
            return
        }

        if (ui.grid) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                gridItems(dirs, key = { "dir:" + it.vpath }) { e ->
                    GridTile(
                        title = e.name,
                        subtitle = null,
                        thumbUrl = entryThumb(e),
                        iconRes = R.drawable.ic_folder,
                        onClick = { openEntry(e) },
                    )
                }
                gridItems(files, key = { "file:" + it.vpath }) { e ->
                    GridTile(
                        title = e.name,
                        subtitle = null,
                        thumbUrl = entryThumb(e),
                        iconRes = R.drawable.ic_file,
                        playable = isPlayable(e.name),
                        onClick = { openEntry(e) },
                        onMore = { collectionItemActions(col, e) },
                    )
                }
                gridItems(media, key = { "media:" + it.vpath.orEmpty() }) { m ->
                    val vp = m.vpath.orEmpty()
                    GridTile(
                        title = m.name,
                        subtitle = null,
                        thumbUrl = if (isImage(m.name) || isPlayable(m.name)) client.thumbUrl(vp) else null,
                        iconRes = R.drawable.ic_file,
                        playable = isPlayable(m.name),
                        onClick = { openEntry(CollectionEntry(vp, m.name, false, 0)) },
                    )
                }
            }
            return
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(dirs, key = { "dir:" + it.vpath }) { e ->
                CollectionEntryRow(e, onClick = { openEntry(e) })
            }
            items(files, key = { "file:" + it.vpath }) { e ->
                CollectionEntryRow(
                    e,
                    onClick = { openEntry(e) },
                    onMore = { collectionItemActions(col, e) },
                )
            }
            if (media.isNotEmpty()) {
                item(key = "hdr:media") {
                    Text(
                        stringResource(R.string.favcol_media_section),
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.Medium,
                        color = LocalLinNasColors.current.textDim,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
                    )
                }
                items(media, key = { "media:" + it.vpath.orEmpty() }) { m ->
                    val vp = m.vpath.orEmpty()
                    CollectionEntryRow(
                        CollectionEntry(vp, m.name, false, 0),
                        onClick = { openEntry(CollectionEntry(vp, m.name, false, 0)) },
                    )
                }
            }
        }
    }

    /** 合集内部目录:直接按磁盘真实内容列出,目录在前;点目录继续下钻,点文件打开。 */
    @Composable
    private fun CollectionDirContent(col: Collection, dir: String) {
        val dirs = ui.colDir.filter { it.isDir && hit(it.name) }
        val files = ui.colDir.filter { !it.isDir && hit(it.name) }
        if (ui.colDir.isNotEmpty() && dirs.isEmpty() && files.isEmpty()) {
            NoMatchCard()
            return
        }
        if (ui.colDirLoading && ui.colDir.isEmpty()) {
            Box(Modifier.fillMaxSize()) { SubLoading() }
            return
        }
        if (dirs.isEmpty() && files.isEmpty()) {
            EmptyStateCard(
                EmptyKind.Files,
                stringResource(R.string.favcol_folder_empty),
                stringResource(R.string.favcol_subdir_empty_hint),
                actionLabel = stringResource(R.string.favcol_open_in_files),
                onAction = { openInFilePage(dir) },
            )
            return
        }
        val rows = dirs + files
        if (ui.grid) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                gridItems(rows, key = { "cd:" + it.vpath }) { e ->
                    GridTile(
                        title = e.name,
                        subtitle = null,
                        thumbUrl = entryThumb(e),
                        iconRes = if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                        playable = !e.isDir && isPlayable(e.name),
                        onClick = { openEntry(e) },
                        onMore = if (e.isDir) null else ({ collectionItemActions(col, e) }),
                    )
                }
            }
            return
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(rows, key = { "cd:" + it.vpath }) { e ->
                CollectionEntryRow(
                    e,
                    onClick = { openEntry(e) },
                    onMore = if (e.isDir) null else ({ collectionItemActions(col, e) }),
                )
            }
        }
    }

    /** 合集条目的缩略图:图片/音视频走缩略图,其它返回 null(用图标砖)。 */
    private fun entryThumb(e: CollectionEntry): String? =
        if (!e.isDir && (isImage(e.name) || isPlayable(e.name))) client.thumbUrl(e.vpath) else null

    /** 通用网格瓦片:方形缩略区(或图标) + 名称 + 可选副标题 + 可选「更多」。 */
    @Composable
    private fun GridTile(
        title: String,
        subtitle: String?,
        thumbUrl: String?,
        iconRes: Int,
        playable: Boolean = false,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Column(
            Modifier
                .linPressScale(interaction, pressedScale = 0.97f, pressedAlpha = 0.88f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(6.dp),
        ) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(lin.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbUrl != null) {
                    Thumb(thumbUrl, Modifier.fillMaxSize())
                } else {
                    Icon(
                        painterResource(iconRes), null,
                        tint = lin.primary, modifier = Modifier.size(24.dp),
                    )
                }
                if (playable) {
                    Box(
                        Modifier.size(24.dp).clip(RoundedCornerShape(999.dp))
                            .background(androidx.compose.ui.graphics.Color(0x66000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_play), null,
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                if (onMore != null) {
                    Box(Modifier.align(Alignment.TopEnd)) { MiniMoreButton(onMore) }
                }
            }
            Text(
                title,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Medium,
                color = lin.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 3.dp, end = 3.dp, top = 7.dp),
            )
            Text(
                subtitle ?: " ",
                fontSize = 10.sp,
                color = lin.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 3.dp, end = 3.dp, top = 1.dp, bottom = 1.dp),
            )
        }
    }

    /** 瓦片右上角的小号「更多」(整块 26dp,不挡缩略图)。 */
    @Composable
    private fun MiniMoreButton(onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(9.dp))
                .background(lin.ink.copy(alpha = 0.42f))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_more), null,
                tint = lin.text.copy(alpha = 0.92f), modifier = Modifier.size(14.dp),
            )
        }
    }

    /** 合集瓦片:优先用合集里第一张媒体当封面,没有就用图标砖。 */
    @Composable
    private fun CollectionGridTile(col: Collection, onClick: () -> Unit) {
        val cover = col.entries.firstOrNull { !it.isDir && (isImage(it.name) || isPlayable(it.name)) }
        GridTile(
            title = col.name,
            subtitle = stringResource(R.string.favcol_folder_sub, col.entries.size),
            thumbUrl = cover?.let { client.thumbUrl(it.vpath) },
            iconRes = R.drawable.ic_grid,
            onClick = onClick,
            onMore = { collectionMenu(col) },
        )
    }

    /** 收藏夹瓦片:和文件夹同一套外观。 */
    @Composable
    private fun FolderGridTile(f: FavFolder, onClick: () -> Unit) {
        GridTile(
            title = f.name,
            subtitle = stringResource(R.string.favcol_folder_sub, f.count),
            thumbUrl = null,
            iconRes = R.drawable.ic_folder,
            onClick = onClick,
            onMore = { folderMenu(f) },
        )
    }

    /** 收藏瓦片:图片/音视频走缩略图,其它走类型图标。 */
    @Composable
    private fun FavGridTile(
        ref: FavoritesStore.Ref,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
    ) {
        GridTile(
            title = ref.name,
            subtitle = null,
            thumbUrl = if (!ref.isDir && (isImage(ref.name) || isPlayable(ref.name))) {
                client.thumbUrl(ref.vpath)
            } else {
                null
            },
            iconRes = if (ref.isDir) R.drawable.ic_folder else R.drawable.ic_file,
            playable = isPlayable(ref.name),
            onClick = onClick,
            onMore = onMore,
        )
    }

    /** 合集内的子目录行:与文件页/收藏夹同一套「文件夹」外观,点进入下一层。 */
    @Composable
    private fun CollectionFolderRow(name: String, count: Int, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_folder), null,
                    tint = lin.primary, modifier = Modifier.size(17.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    name, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.favcol_folder_sub, count),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp),
            )
        }
    }

    /** 合集里的一行:缩略图 + 名称 + 路径,行尾「更多」。 */
    @Composable
    private fun CollectionEntryRow(
        e: CollectionEntry,
        onClick: () -> Unit,
        onMore: (() -> Unit)? = null,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        val media = !e.isDir && (isImage(e.name) || isPlayable(e.name))
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(11.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (media) {
                    Thumb(client.thumbUrl(e.vpath), Modifier.fillMaxSize())
                    if (isPlayable(e.name)) {
                        Box(
                            Modifier.align(Alignment.Center).size(18.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(androidx.compose.ui.graphics.Color(0x66000000)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_play), null,
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(9.dp),
                            )
                        }
                    }
                } else {
                    Icon(
                        painterResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                        null, tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    e.name, fontSize = 13.sp, color = lin.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    e.vpath.substringBefore('/', "").ifBlank { "/" } + " · " +
                        e.vpath.substringAfter('/', "").substringBeforeLast('/'),
                    fontSize = LinNasType.OVERLINE.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onMore != null) MoreButton(onMore)
        }
    }

    /** 合集里的一格:媒体走缩略图 + 角标名称;目录/其它文件走图标砖。 */
    /** Coil 缩略图(AndroidView 包 ImageView,与文件页同一写法,不引入 coil-compose)。 */
    @Composable
    private fun Thumb(url: String, modifier: Modifier) {
        AndroidView(
            factory = { ctx ->
                android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0x22FFFFFF)
                }
            },
            update = { iv -> iv.load(url) },
            modifier = modifier,
        )
    }

    // ---------- 收藏夹(对齐 Web 端收藏夹分组) ----------

    /** 顶栏小胶囊按钮。 */
    @Composable
    private fun HeaderPill(label: String, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(lin.primary.copy(alpha = 0.14f))
                .clickable {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 7.dp),
        ) {
            Text(
                label,
                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = lin.primary,
                maxLines = 1,
            )
        }
    }

    /** 收藏页顶部收藏夹入口(横向 chips,末位「全部收藏」计数)。 */
    /** 收藏夹详情:条目列表,点击直接查看,长按移出收藏夹。 */
    @Composable
    private fun FolderDetail(f: FavFolder) {
        val items = ui.folderItems.filter { hit(it.name) }
        if (ui.folderItems.isEmpty()) {
            EmptyStateCard(
                EmptyKind.Files,
                stringResource(R.string.favcol_folder_empty),
                stringResource(R.string.favcol_folder_empty_hint),
            )
            return
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(items, key = { it.vpath }) { item ->
                FavoriteRow(
                    FavoritesStore.Ref(item.vpath, item.name, item.isDir),
                    onClick = { openFavoriteItem(item) },
                    onLong = { removeFromFolder(f, item) },
                    onMore = { folderItemActions(f, item) },
                )
            }
        }
    }

    // ---------- 行尾「更多」菜单(查看详情 / 移动 / 复制 / 取消) ----------

    /** 收藏条目的更多菜单:查看详情、移动到收藏夹、复制链接、取消收藏。 */
    private fun favoriteActions(ref: FavoritesStore.Ref, fromFolder: FavFolder?) {
        val actions = arrayListOf<Pair<String, () -> Unit>>()
        actions += getString(R.string.favcol_action_detail) to {
            FileDetailActivity.start(this, ref.vpath, ref.name, 0)
        }
        actions += getString(R.string.favcol_action_move) to {
            moveToFolderDialog(ref, fromFolder)
        }
        actions += getString(R.string.favcol_action_copy_link) to { copyLink(ref.vpath) }
        if (fromFolder != null) {
            actions += getString(R.string.favcol_action_remove_folder) to {
                val f = fromFolder
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching { client.favFolderRemove(f.id, listOf(ref.vpath)) }.isSuccess
                    }
                    if (ok) {
                        ServerFavorites.invalidate()
                        loadFolder(f)
                        load()
                        toast(getString(R.string.favcol_removed))
                    } else {
                        toast(getString(R.string.favcol_failed))
                    }
                }
            }
        } else {
            actions += getString(R.string.favcol_action_unfav) to { unfavorite(ref) }
        }
        showActionSheet(ref.name, actions)
    }

    /** 收藏夹里的一条:除「移出收藏夹」外,与收藏条目一致。 */
    private fun folderItemActions(f: FavFolder, item: FavoriteItem) {
        favoriteActions(FavoritesStore.Ref(item.vpath, item.name, item.isDir), f)
    }

    /** 合集条目的更多菜单:查看详情、移动到其它合集、复制到其它合集、从合集移除。 */
    private fun collectionItemActions(col: Collection, e: CollectionEntry) {
        showActionSheet(
            e.name,
            listOf(
                getString(R.string.favcol_action_detail) to {
                    FileDetailActivity.start(this, e.vpath, e.name, 0)
                },
                getString(R.string.favcol_action_move) to { moveToCollectionDialog(col, e, copy = false) },
                getString(R.string.favcol_action_copy_to) to { moveToCollectionDialog(col, e, copy = true) },
                getString(R.string.favcol_action_remove_col) to { removeFromCollection(col, e) },
            ),
        )
    }

    /** 统一的底部动作菜单(系统 Dialog 列表,和本页其它弹层风格一致)。 */
    private fun showActionSheet(title: String, actions: List<Pair<String, () -> Unit>>) {
        val deleteWord = getString(R.string.action_delete)
        val items = actions.map { (label, action) ->
            ActionItem(label = label, destructive = label == deleteWord, onClick = action)
        }
        sheets.show {
            ActionSheet(ActionSheetState(title = title, items = items), onDismiss = { sheets.dismiss() })
        }
    }

    /** 把一个收藏移动到收藏夹(也可移出当前收藏夹)。 */
    private fun moveToFolderDialog(ref: FavoritesStore.Ref, fromFolder: FavFolder?) {
        val targets = ui.folders.filter { fromFolder == null || it.id != fromFolder.id }
        if (targets.isEmpty()) {
            toast(getString(R.string.favcol_no_folder))
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.favcol_move_pick),
                    rows = targets.map { target ->
                        ListSheetRow(
                            title = target.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            client.favFolderAdd(target.id, listOf(ref.vpath))
                                            if (fromFolder != null) client.favFolderRemove(fromFolder.id, listOf(ref.vpath))
                                        }.isSuccess
                                    }
                                    if (ok) {
                                        ServerFavorites.invalidate()
                                        load()
                                        fromFolder?.let { loadFolder(it) }
                                        toast(getString(R.string.favcol_moved))
                                    } else {
                                        toast(getString(R.string.favcol_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 把合集里的一条移动/复制到其它合集。 */
    private fun moveToCollectionDialog(col: Collection, e: CollectionEntry, copy: Boolean) {
        val targets = ui.collections.filter { it.id != col.id }
        if (targets.isEmpty()) {
            toast(getString(R.string.favcol_no_other_col))
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(if (copy) R.string.favcol_copy_pick else R.string.favcol_move_pick),
                    rows = targets.map { target ->
                        ListSheetRow(
                            title = target.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            client.collectionAddEntries(target.id, listOf(e.vpath))
                                            if (!copy) client.collectionRemoveEntries(col.id, listOf(e.vpath))
                                        }.isSuccess
                                    }
                                    if (ok) {
                                        load(keepOpen = col.id)
                                        toast(getString(if (copy) R.string.favcol_copied_to else R.string.favcol_moved))
                                    } else {
                                        toast(getString(R.string.favcol_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 从合集里移除一条(不取消收藏)。 */
    private fun removeFromCollection(col: Collection, e: CollectionEntry) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRemoveEntries(col.id, listOf(e.vpath)) }.isSuccess
            }
            if (ok) {
                load(keepOpen = col.id)
                toast(getString(R.string.favcol_removed))
            } else {
                toast(getString(R.string.favcol_failed))
            }
        }
    }

    /** 复制条目的直链到剪贴板,便于粘贴分享。 */
    private fun copyLink(vpath: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText(vpath, client.rawUrl(vpath)))
        toast(getString(R.string.favcol_copied))
    }

    private fun openFavoriteItem(item: FavoriteItem) {
        if (item.isDir) {
            openInFilePage(item.vpath)
        } else if (isImage(item.name)) {
            ImageActivity.start(
                this,
                arrayListOf(item.vpath),
                arrayListOf(item.name),
                arrayListOf(client.rawUrl(item.vpath)),
                0,
            )
        } else if (isPlayable(item.name)) {
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(item.vpath))
                putExtra(PlayerActivity.EXTRA_TITLE, item.name)
                putExtra(PlayerActivity.EXTRA_VPATH, item.vpath)
                putExtra(PlayerActivity.EXTRA_PLAYLIST, "[]")
                putExtra(PlayerActivity.EXTRA_PLAY_INDEX, -1)
            })
        } else {
            FileDetailActivity.start(this, item.vpath, item.name, 0)
        }
    }

    private fun removeFromFolder(f: FavFolder, item: FavoriteItem) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.favFolderRemove(f.id, listOf(item.vpath)) }.isSuccess
            }
            if (ok) {
                ui.folderItems = ui.folderItems.filterNot { it.vpath == item.vpath }
                ui.folders = withContext(Dispatchers.IO) {
                    runCatching { client.favFolders() }.getOrDefault(ui.folders)
                }
                toast(getString(R.string.favcol_folder_removed))
            } else {
                toast(getString(R.string.favcol_add_failed))
            }
        }
    }

    private fun newFolderDialog() {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.favcol_folder_new),
                    hint = getString(R.string.favcol_folder_name),
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.favFolderCreate(name) }.isSuccess
                            }
                            if (ok) load() else toast(getString(R.string.favcol_create_failed))
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 收藏条目长按:移入收藏夹 / 取消收藏。 */
    private fun favoriteMenu(ref: FavoritesStore.Ref) {
        sheets.show {
            ActionSheet(
                ActionSheetState(
                    title = ref.name,
                    items = listOf(
                        ActionItem(getString(R.string.favcol_move_to), iconRes = R.drawable.ic_folder) {
                            pickFolderFor(ref)
                        },
                        ActionItem(getString(R.string.favcol_remove_fav), destructive = true) {
                            unfavorite(ref)
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun pickFolderFor(ref: FavoritesStore.Ref) {
        if (ui.folders.isEmpty()) {
            newFolderDialog()
            return
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = getString(R.string.favcol_move_to),
                    rows = ui.folders.map { f ->
                        ListSheetRow(
                            title = f.name,
                            iconRes = R.drawable.ic_folder,
                            onClick = {
                                lifecycleScope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching { client.favFolderAdd(f.id, listOf(ref.vpath)) }.isSuccess
                                    }
                                    if (ok) {
                                        ui.folders = withContext(Dispatchers.IO) {
                                            runCatching { client.favFolders() }.getOrDefault(ui.folders)
                                        }
                                        toast(getString(R.string.favcol_move_done, f.name))
                                    } else {
                                        toast(getString(R.string.favcol_add_failed))
                                    }
                                }
                            },
                        )
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun unfavorite(ref: FavoritesStore.Ref) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ServerFavorites.toggle(this@FavColActivity, client, ref) }.isSuccess
            }
            if (ok)
                load()
            else
                toast(getString(R.string.favcol_add_failed))
        }
    }

    // ---------- 合集详情:「添加内容」浏览器 ----------

    @Composable
    private fun AddContentPanel(col: Collection) {
        val lin = LocalLinNasColors.current
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (ui.addLibs.isEmpty()) loadAddLibs()
        }
        Column(Modifier.fillMaxSize()) {
            if (ui.addLoading) {
                SubLoading()
                return@Column
            }
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(ui.addLibs, key = { it.id }) { lib ->
                    val on = lib.id == ui.addLibId
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) lin.primary else lin.surfaceHigh)
                            .clickable {
                                if (!on) {
                                    ui.addLibId = lib.id
                                    ui.addPicked = emptySet()
                                    loadAddDir("/${lib.id}")
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            lib.name,
                            fontSize = 12.sp,
                            color = if (on) lin.onPrimary else lin.textDim,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val atRoot = ui.addPath.trimEnd('/') == "/${ui.addLibId}"
                if (!atRoot) {
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(9.dp))
                            .background(lin.surfaceHigh)
                            .clickable { loadAddDir(ui.addPath.substringBeforeLast('/').ifBlank { "/${ui.addLibId}" }) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_back), null,
                            tint = lin.textDim, modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Text(
                    ui.addPath.substringAfter('/').ifBlank { "/" },
                    fontSize = LinNasType.CAPTION.sp, color = lin.textDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = if (atRoot) 0.dp else 8.dp),
                )
                Text(
                    stringResource(R.string.favcol_picked, ui.addPicked.size),
                    fontSize = LinNasType.CAPTION.sp, color = lin.primary,
                )
            }
            if (ui.addEntries.isEmpty()) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SubNote(stringResource(R.string.favcol_pick_none))
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(ui.addEntries, key = { it.name + it.isDir }) { e ->
                        val vp = addVpathOf(e)
                        val picked = ui.addPicked.contains(vp)
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(lin.surfaceHigh.copy(alpha = if (picked) 0.9f else 0.5f))
                                .clickable {
                                    if (e.isDir) {
                                        loadAddDir(vp)
                                    } else {
                                        ui.addPicked = if (picked) ui.addPicked - vp else ui.addPicked + vp
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                                null,
                                tint = if (e.isDir) lin.primary else lin.textDim,
                                modifier = Modifier.size(17.dp),
                            )
                            Text(
                                e.name,
                                fontSize = 13.sp, color = lin.text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 10.dp),
                            )
                            if (!e.isDir) {
                                Box(
                                    Modifier.size(18.dp).clip(RoundedCornerShape(999.dp))
                                        .background(if (picked) lin.primary else lin.surfaceHigh)
                                        .border(
                                            1.dp,
                                            if (picked) lin.primary else lin.outline.copy(alpha = 0.6f),
                                            RoundedCornerShape(999.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (picked) {
                                        Text(
                                            "✓", fontSize = 11.sp, color = lin.onPrimary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            } else {
                                Icon(
                                    painterResource(R.drawable.ic_chevron), null,
                                    tint = lin.textDim.copy(alpha = 0.7f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
            val view = LocalView.current
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (ui.addPicked.isEmpty()) lin.surfaceHigh else lin.primary,
                    )
                    .clickable(enabled = ui.addPicked.isNotEmpty()) {
                        Haptics.tap(view)
                        confirmAdd(col)
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.favcol_add_count, ui.addPicked.size),
                    fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = if (ui.addPicked.isEmpty()) lin.textDim else lin.onPrimary,
                )
            }
        }
    }

    private fun loadAddLibs() {
        lifecycleScope.launch {
            val libs = withContext(Dispatchers.IO) {
                runCatching { client.libs() }.getOrDefault(emptyList())
            }
            ui.addLibs = libs
            val first = libs.firstOrNull() ?: return@launch
            ui.addLibId = first.id
            loadAddDir("/${first.id}")
        }
    }

    private fun loadAddDir(vpath: String) {
        ui.addPath = vpath
        ui.addLoading = true
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                runCatching { client.ls(vpath).entries }.getOrDefault(emptyList())
                    .sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase() })
            }
            ui.addEntries = entries
            ui.addLoading = false
        }
    }

    private fun addVpathOf(e: Entry): String {
        val base = ui.addPath.trimEnd('/')
        return if (base.isEmpty()) "/${ui.addLibId}/${e.name}" else "$base/${e.name}"
    }

    private fun confirmAdd(col: Collection) {
        val picked = ui.addPicked.toList()
        if (picked.isEmpty()) return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionAddEntries(col.id, picked) }.isSuccess
            }
            if (ok) {
                ui.addPicked = emptySet()
                ui.adding = false
                ui.loading = false
                load(keepOpen = col.id)
                toast(getString(R.string.favcol_add_done, picked.size))
            } else {
                toast(getString(R.string.favcol_add_failed))
            }
        }
    }

    private fun toast(text: String) {
        Snack.show(text)
    }

    /** 页内浏览一个目录:弹层列出内容,目录可继续下钻,文件直接打开查看器/播放器。 */
    /** 打开一个具体文件:图片进查看器、音视频进播放器、其它进详情页。 */
    private fun openInFilePage(vpath: String) {
        startActivity(
            Intent(this, com.linnaspro.app.MainActivity::class.java)
                .putExtra("open_vpath", vpath)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    private fun isImage(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE

    private fun isPlayable(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in FileKinds.VIDEO || ext in FileKinds.AUDIO
    }

    /** 点击合集里的一条:图片进查看器(同组合集内图片可左右滑)、音视频进播放器、其余进详情页。 */
    private fun openEntry(e: CollectionEntry) {
        val col = ui.openCol ?: return
        when {
            // 文件浏览模式:点目录直接在本页进入下一层(像文件夹),不再弹层。
            e.isDir -> enterColDir(e.vpath)
            isImage(e.name) -> {
                val imgs = col.entries.filter { !it.isDir && isImage(it.name) }
                val vpaths = ArrayList(imgs.map { it.vpath })
                val names = ArrayList(imgs.map { it.name })
                val urls = ArrayList(imgs.map { client.rawUrl(it.vpath) })
                val start = vpaths.indexOf(e.vpath).coerceAtLeast(0)
                ImageActivity.start(this, vpaths, names, urls, start)
            }
            isPlayable(e.name) -> {
                val (pl, idx) = playlistJson(col, e.vpath)
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(e.vpath))
                    putExtra(PlayerActivity.EXTRA_TITLE, e.name)
                    putExtra(PlayerActivity.EXTRA_VPATH, e.vpath)
                    putExtra(PlayerActivity.EXTRA_PLAYLIST, pl)
                    putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
                })
            }
            else -> FileDetailActivity.start(this, e.vpath, e.name, 0)
        }
    }

    /** 进入合集里的子目录:按真实目录列内容(条目本身是文件夹时没有子条目可聚合)。 */
    private fun enterColDir(vpath: String) {
        ui.colPath = vpath
        ui.colDir = emptyList()
        ui.colDirLoading = true
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val base = vpath.trimEnd('/')
                runCatching {
                    // /api/ls 的条目不带 vpath(只有 name/isDir/size),这里按父目录拼回。
                    client.ls(vpath).entries.map {
                        val vp = it.vpath?.takeIf { p -> p.isNotEmpty() } ?: "$base/${it.name}"
                        CollectionEntry(vp, it.name, it.isDir, 0)
                    }
                }.getOrDefault(emptyList())
            }
            ui.colDirLoading = false
            ui.colDir = rows
        }
    }

    /** 播放全部:从合集内第一条可播放项开始,整个合集当播放列表。 */
    private fun playCollection(col: Collection) {
        val first = collectionPlayables(col).firstOrNull() ?: return
        val (pl, idx) = playlistJson(col, first.vpath)
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(first.vpath))
            putExtra(PlayerActivity.EXTRA_TITLE, first.name)
            putExtra(PlayerActivity.EXTRA_VPATH, first.vpath)
            putExtra(PlayerActivity.EXTRA_PLAYLIST, pl)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
        })
    }

    /** 与播放页约定的一致:JSON 数组 [{name, vpath}],index 为当前项;单项返回 "[]" 与 -1。 */
    /** 合集里可播放的全部条目:根层条目 + 文件夹里展开出来的媒体(选集范围就是整个合集)。 */
    private fun collectionPlayables(col: Collection): List<CollectionEntry> =
        com.linnaspro.app.ui.favcol.collectionPlayables(col.entries, ui.colMedia, ::isPlayable)

    private fun playlistJson(col: Collection, currentVpath: String): Pair<String, Int> {
        val items = collectionPlayables(col)
        val idx = com.linnaspro.app.ui.favcol.collectionPlayIndex(items, currentVpath)
        if (idx < 0) return "[]" to -1
        val sb = StringBuilder("[")
        items.forEachIndexed { i, e ->
            if (i > 0) sb.append(',')
            sb.append("{\"name\":\"").append(jsonEscape(e.name))
                .append("\",\"vpath\":\"").append(jsonEscape(e.vpath)).append("\"}")
        }
        sb.append(']')
        return sb.toString() to idx
    }

    private fun jsonEscape(v: String): String =
        v.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun openCollection(col: Collection) {
        ui.openCol = col
        ui.colPath = null
        ui.colMedia = emptyList()
        ui.colMediaLoading = true
        // 合集里放的常常是文件夹,光看条目会像「没有内容」:把里面的媒体按类型展开出来,
        // 打开合集就能直接看到/播放;文件夹仍可继续下钻。
        lifecycleScope.launch {
            val media = withContext(Dispatchers.IO) {
                runCatching {
                    val out = LinkedHashMap<String, Entry>()
                    listOf("video", "image", "audio").forEach { kind ->
                        client.collectionMedia(col.id, kind, 0, 300).forEach { e ->
                            e.vpath?.let { out[it] = e }
                        }
                    }
                    out.values.toList()
                }.getOrDefault(emptyList())
            }
            if (ui.openCol?.id == col.id) {
                ui.colMedia = media
                ui.colMediaLoading = false
            }
        }
    }

    private fun openFavorite(ref: FavoritesStore.Ref) {
        // 点内容即开始播放/查看:目录 → 页内浏览,图片 → 查看器,音视频 → 播放器,其它 → 详情页。
        openFavoriteItem(FavoriteItem(ref.vpath, ref.name, ref.isDir))
    }

    private fun newCollectionDialog() {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.favcol_new),
                    hint = getString(R.string.favcol_name_hint),
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.collectionCreate(name) }.isSuccess
                            }
                            if (ok) {
                                load()
                            } else {
                                Snack.show(getString(R.string.favcol_create_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    companion object {
        private const val EXTRA_TAB = "favcol_tab"
        fun start(ctx: Context, collectionsTab: Boolean = false) {
            val i = Intent(ctx, FavColActivity::class.java)
            if (collectionsTab) i.putExtra(EXTRA_TAB, "collections")
            ctx.startActivity(i)
        }
    }
}
