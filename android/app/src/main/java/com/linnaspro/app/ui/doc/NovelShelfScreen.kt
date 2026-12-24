package com.linnaspro.app.ui.doc

import androidx.activity.compose.BackHandler
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Entry
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.Snack
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.share.ShareIntake
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

/** 书架页的所有弹层(同一时间只开一个)。 */
private sealed interface ShelfSheet {
    data class BookAction(val book: NovelBook) : ShelfSheet
    data class AddToBooklist(val book: NovelBook) : ShelfSheet
    data class BooklistEditor(val listId: String?, val preset: Set<String> = emptySet()) : ShelfSheet
    data object Import : ShelfSheet
}

/**
 * 小说书架:搜索 / 真实阅读统计 / 继续阅读 / 书单横条 / 筛选 / 三列网格与列表,
 * 以及书单创建编辑删除、书籍动作单等底部抽屉。数据来自媒体库文档与 [NovelStore]。
 */
@Composable
fun NovelShelfScreen(
    load: suspend () -> List<Entry>,
    openBook: (NovelBook) -> Unit,
    onBack: () -> Unit,
    refreshKey: Int = 0,
    pushProgress: (String, NovelBookMeta) -> Unit = { _, _ -> },
    onSavedChanged: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val store = remember { NovelStore(ctx, onSavedChanged) }
    val colors = novelColors()
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<Entry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var flags by remember { mutableStateOf(store.loadShelfFlags()) }
    var metas by remember { mutableStateOf(store.loadMetas()) }
    var legacy by remember { mutableStateOf(store.legacyProgress()) }
    var booklists by remember { mutableStateOf(store.loadBookLists()) }
    var descs by remember { mutableStateOf(store.loadBooklistDescs()) }
    var bookmarks by remember { mutableStateOf(store.loadBookmarks()) }
    var bookmarkedVpaths by remember { mutableStateOf(store.bookmarkedVpaths()) }
    var stats by remember { mutableStateOf(store.loadStats()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var activeListId by rememberSaveable { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<ShelfSheet?>(null) }
    var deleteList by remember { mutableStateOf<DocBookList?>(null) }
    var sortOpen by remember { mutableStateOf(false) }

    fun reloadLocal() {
        flags = store.loadShelfFlags()
        metas = store.loadMetas()
        legacy = store.legacyProgress()
        booklists = store.loadBookLists()
        descs = store.loadBooklistDescs()
        bookmarks = store.loadBookmarks()
        bookmarkedVpaths = store.bookmarkedVpaths()
        stats = store.loadStats()
    }

    fun toast(msg: String) {
        Snack.show(ctx, msg)
    }

    /** 导出书单 + 书签:生成 JSON(Web 可直接导入)与 Markdown 两份文件,经系统分享保存 / 发送。 */
    fun exportSaved() {
        val now = System.currentTimeMillis()
        val json = DocSavedExport.exportJson(booklists, bookmarks, now)
        val md = DocSavedExport.exportMarkdown(booklists, bookmarks, DocSavedExport.labels(ctx), now)
        val tag = DocSavedExport.dateTag(now)
        scope.launch {
            try {
                val (jsonFile, mdFile) = withContext(Dispatchers.IO) {
                    val dir = java.io.File(ctx.cacheDir, "share").apply { mkdirs() }
                    java.io.File(dir, "linNasPro-doc-saved-$tag.json").apply { writeText(json, Charsets.UTF_8) } to
                        java.io.File(dir, "linNasPro-booklists-$tag.md").apply { writeText(md, Charsets.UTF_8) }
                }
                val pkg = ctx.packageName
                val jsonUri = FileProvider.getUriForFile(ctx, "$pkg.fileprovider", jsonFile)
                val mdUri = FileProvider.getUriForFile(ctx, "$pkg.fileprovider", mdFile)
                val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = "*/*"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(jsonUri, mdUri))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(Intent.createChooser(send, ctx.getString(R.string.novel_export)))
                toast(ctx.getString(R.string.novel_export_done))
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ctx.getString(R.string.novel_export_failed))
            }
        }
    }

    fun saveFlags(next: NovelShelfFlags) {
        flags = next
        store.saveShelfFlags(next)
    }

    LaunchedEffect(refreshTick, refreshKey) {
        // 返回书架时先读本地(进度/书签/统计)再拉远端列表,避免先看到旧进度。
        reloadLocal()
        if (entries.isEmpty()) loading = true
        error = false
        try {
            entries = load()
        } catch (_: Exception) {
            if (entries.isEmpty()) error = true
        }
        reloadLocal()
        loading = false
    }

    val books = remember(entries, metas, legacy, flags, bookmarkedVpaths, booklists) {
        NovelLogic.books(
            entries = entries,
            metas = metas,
            legacyProgress = legacy,
            removed = flags.removed,
            pinned = flags.pinned,
            finished = flags.finished,
            bookmarked = bookmarkedVpaths,
            booklists = booklists,
        )
    }
    val activeList = booklists.firstOrNull { it.id == activeListId }
    LaunchedEffect(booklists, activeListId) {
        if (activeListId != null && booklists.none { it.id == activeListId }) activeListId = null
    }
    val restrictTo = remember(activeList) { activeList?.items?.map { it.vpath }?.toSet() }
    val effectiveFilter = if (activeList != null) ShelfFilter.All else flags.filter
    val visible = remember(books, query, effectiveFilter, flags.sort, activeListId, restrictTo) {
        NovelLogic.visibleBooks(books, query, effectiveFilter, flags.sort, restrictTo)
    }
    val listBooks = remember(books, restrictTo) {
        if (restrictTo == null) emptyList() else books.filter { it.vpath in restrictTo }
    }
    val listCount = listBooks.size
    val removedEntries = remember(entries, flags.removed) {
        entries.filter { it.vpath in flags.removed }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }
    val continueBook = remember(books) { NovelLogic.continueBook(books) }
    val activeDesc = activeList?.let { descs[it.id]?.takeIf { d -> d.isNotBlank() } }
        ?: if (activeList != null) stringResource(R.string.novel_booklist_default_desc) else ""

    fun saveBooklist(existingId: String?, rawName: String, desc: String, selected: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        if (existingId == null) {
            val pair = DocBookLists.create(booklists, rawName, now) ?: return false
            var lists = pair.first
            val created = pair.second
            selected.forEach { vp ->
                books.firstOrNull { it.vpath == vp }?.let { b -> lists = DocBookLists.add(lists, created.id, b.toSaved()) }
            }
            booklists = lists
            store.saveBookLists(lists)
            store.setBooklistDesc(created.id, desc)
            reloadLocal()
            return true
        }
        val renamed = DocBookLists.rename(booklists, existingId, rawName) ?: return false
        val before = renamed.first { it.id == existingId }
        var lists = renamed
        before.items.filter { it.vpath !in selected }.forEach { item ->
            lists = DocBookLists.remove(lists, existingId, item.vpath)
        }
        selected.forEach { vp ->
            if (!DocBookLists.contains(before, vp)) {
                books.firstOrNull { it.vpath == vp }?.let { b -> lists = DocBookLists.add(lists, existingId, b.toSaved()) }
            }
        }
        booklists = lists
        store.saveBookLists(lists)
        store.setBooklistDesc(existingId, desc)
        reloadLocal()
        return true
    }

    fun toggleBookInList(book: NovelBook, listId: String) {
        val list = booklists.firstOrNull { it.id == listId } ?: return
        val had = DocBookLists.contains(list, book.vpath)
        val updated = if (had) DocBookLists.remove(booklists, listId, book.vpath)
        else DocBookLists.add(booklists, listId, book.toSaved())
        booklists = updated
        store.saveBookLists(updated)
        reloadLocal()
        toast(ctx.getString(if (had) R.string.novel_add_to_booklist_removed else R.string.novel_add_to_booklist_added, list.name))
    }

    BackHandler {
        when {
            sheet != null -> sheet = null
            deleteList != null -> deleteList = null
            activeListId != null -> activeListId = null
            else -> onBack()
        }
    }

    val shelfColumns = NovelLogic.shelfColumns(LocalConfiguration.current.screenWidthDp)
    NovelPageScaffold(colors = colors) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏:返回 + 标题副标题 + 切换布局 / 新建
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NovelCircleButton(
                    iconRes = R.drawable.ic_back,
                    contentDescription = stringResource(R.string.novel_back),
                    onClick = { if (activeListId != null) activeListId = null else onBack() },
                    container = colors.card,
                    tint = colors.text,
                    borderColor = colors.outline,
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                ) {
                    Text(
                        text = activeList?.name ?: stringResource(R.string.novel_shelf_title),
                        color = colors.text,
                        fontSize = LinNasType.TITLE.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (activeList != null) {
                            stringResource(R.string.novel_booklist_detail_sub, listCount, activeDesc)
                        } else {
                            stringResource(R.string.novel_shelf_subtitle, books.size, visible.size)
                        },
                        color = colors.dim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                NovelCircleButton(
                    iconRes = R.drawable.ic_download,
                    contentDescription = stringResource(R.string.novel_export),
                    onClick = { exportSaved() },
                    container = colors.card,
                    tint = colors.text,
                    borderColor = colors.outline,
                )
                Spacer(Modifier.width(8.dp))
                NovelCircleButton(
                    iconRes = if (flags.view == "grid") R.drawable.ic_list else R.drawable.ic_grid,
                    contentDescription = stringResource(R.string.novel_toggle_layout),
                    onClick = {
                        val nextView = if (flags.view == "grid") "list" else "grid"
                        saveFlags(flags.copy(view = nextView))
                    },
                    container = colors.card,
                    tint = colors.text,
                    borderColor = colors.outline,
                )
                Spacer(Modifier.width(8.dp))
                NovelCircleButton(
                    iconRes = if (activeList != null) R.drawable.ic_pen else R.drawable.ic_plus,
                    contentDescription = if (activeList != null) stringResource(R.string.novel_booklist_edit) else stringResource(R.string.novel_import),
                    onClick = {
                        sheet = if (activeList != null) ShelfSheet.BooklistEditor(activeList.id)
                        else ShelfSheet.Import
                    },
                    container = colors.accent,
                    tint = colors.onAccent,
                )
            }

            ShelfSearchBox(
                query = query,
                onQuery = { query = it },
                colors = colors,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(top = 8.dp),
            ) {
                when {
                    loading && entries.isEmpty() -> ShelfLoading(colors)
                    error && entries.isEmpty() -> ShelfError(colors) { refreshTick++ }
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (activeList != null) {
                            item(key = "list-detail") {
                                BooklistDetailCard(
                                    list = activeList,
                                    desc = activeDesc,
                                    bookCount = listCount,
                                    colors = colors,
                                    onReadAll = {
                                        // 书单内“读全部”不受搜索框 / 全局筛选影响:优先继续最近在读未读完的书。
                                        val target = listBooks.filter { !it.done && it.lastReadAt > 0L }
                                            .maxByOrNull { it.lastReadAt }
                                            ?: listBooks.firstOrNull()
                                        target?.let(openBook)
                                    },
                                    onEdit = { sheet = ShelfSheet.BooklistEditor(activeList.id) },
                                    onDelete = { deleteList = activeList },
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        } else {
                            item(key = "stats") {
                                StatsStrip(stats = stats, bookmarkedCount = books.count { it.bookmarked }, colors = colors)
                            }
                            if (continueBook != null) {
                                item(key = "continue") {
                                    ContinueCard(
                                        book = continueBook,
                                        colors = colors,
                                        onClick = { openBook(continueBook) },
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                }
                            }
                            item(key = "lists-header") {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.novel_my_booklists),
                                        color = colors.text,
                                        fontSize = LinNasType.BODY.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable { sheet = ShelfSheet.BooklistEditor(null) }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_plus),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = stringResource(R.string.novel_new_booklist),
                                            color = colors.accent,
                                            fontSize = LinNasType.CAPTION.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            item(key = "lists-strip") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.height(98.dp),
                                ) {
                                    items(booklists, key = { it.id }) { list ->
                                        val idx = booklists.indexOf(list)
                                        BooklistCard(
                                            list = list,
                                            desc = descs[list.id]?.takeIf { it.isNotBlank() }
                                                ?: stringResource(R.string.novel_booklist_default_desc),
                                            index = idx,
                                            colors = colors,
                                            onClick = {
                                                // 进书单详情先清空书架搜索词,避免带着旧关键词看到“空书单”。
                                                query = ""
                                                activeListId = list.id
                                            },
                                        )
                                    }
                                    item(key = "new-list") {
                                        NewBooklistCard(colors = colors) { sheet = ShelfSheet.BooklistEditor(null) }
                                    }
                                }
                            }
                            item(key = "filters") {
                                FilterRow(
                                    filter = flags.filter,
                                    sort = flags.sort,
                                    sortOpen = sortOpen,
                                    onSortOpen = { sortOpen = it },
                                    onFilter = { saveFlags(flags.copy(filter = it)) },
                                    onSort = {
                                        saveFlags(flags.copy(sort = it))
                                        sortOpen = false
                                    },
                                    colors = colors,
                                )
                            }
                        }

                        if (visible.isEmpty()) {
                            item(key = "empty") {
                                ShelfEmpty(
                                    title = stringResource(
                                        if (books.isEmpty() && activeList == null) R.string.novel_empty_shelf_title
                                        else if (activeList != null && listCount == 0) R.string.novel_booklist_empty
                                        else R.string.novel_empty_title,
                                    ),
                                    hint = stringResource(
                                        when {
                                            books.isEmpty() && activeList == null && removedEntries.isNotEmpty() ->
                                                R.string.novel_empty_shelf_removed_hint
                                            activeList != null && listCount == 0 -> R.string.novel_booklist_empty_hint
                                            else -> R.string.novel_empty_hint
                                        },
                                    ),
                                    colors = colors,
                                )
                            }
                        } else if (flags.view == "grid") {
                            items(visible.chunked(shelfColumns), key = { row -> row.joinToString("|") { it.vpath } }) { rowBooks ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    rowBooks.forEach { book ->
                                        BookGridCell(
                                            book = book,
                                            colors = colors,
                                            onOpen = { openBook(book) },
                                            onMore = { sheet = ShelfSheet.BookAction(book) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    repeat(shelfColumns - rowBooks.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        } else {
                            items(visible, key = { it.vpath }) { book ->
                                BookListRow(
                                    book = book,
                                    colors = colors,
                                    onOpen = { openBook(book) },
                                    onMore = { sheet = ShelfSheet.BookAction(book) },
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- 弹层 ----------
    when (val s = sheet) {
        is ShelfSheet.BookAction -> {
            val book = books.firstOrNull { it.vpath == s.book.vpath } ?: s.book
            val hasBookmark = bookmarkedVpaths.contains(book.vpath)
            NovelBookActionSheet(
                book = book,
                hasBookmark = hasBookmark,
                inBooklist = activeList?.let { DocBookLists.contains(it, book.vpath) } == true,
                colors = colors,
                onDismiss = { sheet = null },
                onAddToList = { sheet = ShelfSheet.AddToBooklist(book) },
                onTogglePin = {
                    val pinned = flags.pinned
                    saveFlags(flags.copy(pinned = if (book.vpath in pinned) pinned - book.vpath else pinned + book.vpath))
                    sheet = null
                },
                onToggleBookmark = {
                    if (hasBookmark) {
                        store.removeBookmarksFor(book.vpath)
                        toast(ctx.getString(R.string.novel_bookmark_removed))
                    } else {
                        val raw = metas[book.vpath]
                        val savedAsPage = raw?.mode == NovelReadMode.Horizontal.name || raw?.mode == NovelReadMode.Vertical.name
                        store.addBookmark(
                            vpath = book.vpath,
                            bookName = book.fileName,
                            chapter = raw?.chapterTitle.orEmpty(),
                            snippet = "",
                            // 分页进度里的 para 是页号,不能当段落下标;分页书签按百分比定位。
                            para = if (savedAsPage) 0 else raw?.para ?: 0,
                            pct = raw?.pct ?: 0,
                            chapterIndex = raw?.chapter ?: -1,
                        )
                        toast(ctx.getString(R.string.novel_bookmark_added))
                    }
                    reloadLocal()
                    sheet = null
                },
                onToggleFinished = {
                    val nowFinished = !book.done
                    val nextFinished = if (nowFinished) flags.finished + book.vpath else flags.finished - book.vpath
                    saveFlags(flags.copy(finished = nextFinished))
                    val m = metas[book.vpath] ?: NovelBookMeta()
                    val next = if (nowFinished) {
                        m.copy(pct = 100, at = System.currentTimeMillis())
                    } else if (m.pct >= 98) {
                        m.copy(pct = 95)
                    } else null
                    if (next != null) {
                        store.saveMeta(book.vpath, next)
                        pushProgress(book.vpath, next)
                    }
                    reloadLocal()
                    sheet = null
                },
                onReset = {
                    val m = metas[book.vpath] ?: NovelBookMeta()
                    val resetMeta = NovelBookMeta(words = m.words, chapterCount = m.chapterCount, seconds = m.seconds)
                    store.saveMeta(book.vpath, resetMeta)
                    pushProgress(book.vpath, resetMeta)
                    saveFlags(flags.copy(finished = flags.finished - book.vpath))
                    reloadLocal()
                    toast(ctx.getString(R.string.novel_action_reset_done))
                    sheet = null
                },
                onRemoveFromList = activeList?.let { list ->
                    {
                        val updated = DocBookLists.remove(booklists, list.id, book.vpath)
                        booklists = updated
                        store.saveBookLists(updated)
                        reloadLocal()
                        toast(ctx.getString(R.string.novel_booklist_removed, list.name))
                        sheet = null
                    }
                },
                onRemoveShelf = {
                    store.setOnShelf(book.vpath, false)
                    // 同时清掉书单里的悬空引用,避免书单数量与实际可见书籍不一致;重新加入可从导入抽屉恢复。
                    var lists = booklists
                    booklists.forEach { list ->
                        if (DocBookLists.contains(list, book.vpath)) lists = DocBookLists.remove(lists, list.id, book.vpath)
                    }
                    if (lists != booklists) {
                        booklists = lists
                        store.saveBookLists(lists)
                    }
                    reloadLocal()
                    toast(ctx.getString(R.string.novel_action_removed_shelf))
                    sheet = null
                },
            )
        }
        is ShelfSheet.AddToBooklist -> {
            NovelAddToBooklistSheet(
                book = books.firstOrNull { it.vpath == s.book.vpath } ?: s.book,
                booklists = booklists,
                descs = descs,
                colors = colors,
                onDismiss = { sheet = null },
                onToggle = { listId -> toggleBookInList(books.firstOrNull { it.vpath == s.book.vpath } ?: s.book, listId) },
                onNewList = { sheet = ShelfSheet.BooklistEditor(null, setOf(s.book.vpath)) },
            )
        }
        is ShelfSheet.BooklistEditor -> {
            val existing = s.listId?.let { id -> booklists.firstOrNull { it.id == id } }
            val initialPicked = existing?.items?.map { it.vpath }?.toSet() ?: s.preset
            NovelBooklistEditorSheet(
                existing = existing,
                initialPicked = initialPicked,
                books = books,
                initialDesc = existing?.let { descs[it.id] }.orEmpty(),
                colors = colors,
                onDismiss = { sheet = null },
                onSave = { name, desc, picked ->
                    val ok = saveBooklist(existing?.id, name, desc, picked)
                    if (ok) {
                        toast(ctx.getString(R.string.novel_booklist_saved, name.trim()))
                        sheet = null
                    }
                    ok
                },
            )
        }
        ShelfSheet.Import -> {
            NovelImportSheet(
                colors = colors,
                removedEntries = removedEntries,
                onAddBack = { vp ->
                    store.setOnShelf(vp, true)
                    reloadLocal()
                    toast(ctx.getString(R.string.novel_added_shelf))
                },
                onDismiss = { sheet = null },
                onRefresh = {
                    sheet = null
                    refreshTick++
                },
            )
        }
        null -> Unit
    }

    deleteList?.let { list ->
        NovelDeleteBooklistSheet(
            name = list.name,
            colors = colors,
            onDismiss = { deleteList = null },
            onConfirm = {
                val updated = DocBookLists.delete(booklists, list.id)
                booklists = updated
                store.saveBookLists(updated)
                store.removeBooklistDesc(list.id)
                if (activeListId == list.id) activeListId = null
                reloadLocal()
                toast(ctx.getString(R.string.novel_booklist_deleted, list.name))
                deleteList = null
            },
        )
    }
}

@Composable
private fun ShelfSearchBox(
    query: String,
    onQuery: (String) -> Unit,
    colors: NovelColors,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.outline, shape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_search),
            contentDescription = null,
            tint = colors.dim,
            modifier = Modifier.size(17.dp),
        )
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = TextStyle(color = colors.text, fontSize = LinNasType.BODY_SMALL.sp),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = stringResource(R.string.novel_search_hint),
                            color = colors.dim,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                }
            },
        )
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable { onQuery("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.novel_drawer_close),
                    tint = colors.dim,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
    }
}

@Composable
private fun StatsStrip(stats: NovelStats, bookmarkedCount: Int, colors: NovelColors) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatCell(
            icon = R.drawable.ic_history,
            value = todayText(stats.todaySeconds),
            label = stringResource(R.string.novel_stat_today),
            colors = colors,
            modifier = Modifier.weight(1f),
        )
        StatCell(
            icon = R.drawable.ic_star,
            value = stringResource(R.string.novel_stat_days, stats.streakDays),
            label = stringResource(R.string.novel_stat_streak_label),
            colors = colors,
            modifier = Modifier.weight(1f),
        )
        StatCell(
            icon = R.drawable.ic_bookmark,
            value = stringResource(R.string.novel_stat_books, bookmarkedCount),
            label = stringResource(R.string.novel_stat_bookmarks_label),
            colors = colors,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun todayText(seconds: Long): String {
    val mins = max(1, ((seconds + 59) / 60).toInt()).let { if (seconds <= 0L) 0 else it }
    return if (mins >= 60) {
        stringResource(R.string.novel_stat_hours, mins / 60, (mins % 60) / 6)
    } else {
        stringResource(R.string.novel_stat_minutes, mins)
    }
}

@Composable
private fun StatCell(
    icon: Int,
    value: String,
    label: String,
    colors: NovelColors,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.card)
            .border(1.dp, colors.outline.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = value,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = label,
            color = colors.dim,
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun ContinueCard(
    book: NovelBook,
    colors: NovelColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .linPressScale(interaction, pressedScale = 0.985f)
            .clip(shape)
            .background(Brush.linearGradient(listOf(colors.card, colors.accentSoft)))
            .border(1.dp, colors.accent.copy(alpha = 0.22f), shape)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NovelCover(
            title = book.title,
            format = book.format,
            seed = book.coverSeed,
            compact = true,
            radius = 10.dp,
            modifier = Modifier
                .width(58.dp)
                .height(78.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.novel_continue_label),
                color = colors.accent,
                fontSize = LinNasType.OVERLINE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = book.title,
                color = colors.text,
                fontSize = LinNasType.BODY.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (book.chapterTitle.isNotBlank()) {
                    book.chapterTitle
                } else if (book.hasProgress) {
                    stringResource(R.string.novel_continue_chapter, book.pct, max(1, book.para + 1))
                } else {
                    stringResource(R.string.novel_continue_no_progress)
                },
                color = colors.dim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NovelProgressTrack(
                    progress = book.pct / 100f,
                    color = colors.accent,
                    track = colors.chipBg,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = stringResource(R.string.novel_progress_pct, book.pct),
                    color = colors.accent,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        ShelfPillButton(
            text = stringResource(R.string.novel_continue_btn),
            bg = colors.accent,
            fg = colors.onAccent,
            onClick = onClick,
        )
    }
}

@Composable
private fun BooklistCard(
    list: DocBookList,
    desc: String,
    index: Int,
    colors: NovelColors,
    onClick: () -> Unit,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val (a, b) = coverPair(index + list.name.hashCode())
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .width(156.dp)
            .height(96.dp)
            .linPressScale(interaction, pressedScale = 0.97f)
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.outline, shape)
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(a, b))),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = list.name.take(1).ifEmpty { stringResource(R.string.novel_booklist_default_icon) },
                    color = colorResource(R.color.novel_on_cover),
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(R.string.novel_booklist_count, list.items.size),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(colors.chipBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = list.name,
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = desc,
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NewBooklistCard(colors: NovelColors, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .width(156.dp)
            .height(96.dp)
            .clip(shape)
            .background(colors.card.copy(alpha = 0.6f))
            .dashedRoundedBorder(colors.accent.copy(alpha = 0.55f), 18.dp)
            .clickable { onClick() }
            .padding(10.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_plus),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = stringResource(R.string.novel_new_booklist),
            color = colors.accent,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

private fun Modifier.dashedRoundedBorder(color: Color, radius: Dp, width: Dp = 1.dp): Modifier =
    drawBehind {
        val sw = width.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(sw / 2f, sw / 2f),
            size = Size(size.width - sw, size.height - sw),
            cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
            style = Stroke(width = sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 9f), 0f)),
        )
    }

@Composable
private fun BooklistDetailCard(
    list: DocBookList,
    desc: String,
    bookCount: Int,
    colors: NovelColors,
    onReadAll: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(colors.card, colors.accentSoft)))
            .border(1.dp, colors.accent.copy(alpha = 0.25f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = list.name,
                color = colors.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.novel_booklist_count, list.items.size),
                color = colors.accent,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            text = desc,
            color = colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShelfPillButton(
                text = stringResource(R.string.novel_booklist_read_all),
                bg = colors.accent,
                fg = colors.onAccent,
                onClick = onReadAll,
                enabled = bookCount > 0,
            )
            ShelfPillButton(
                text = stringResource(R.string.novel_booklist_edit),
                bg = colors.card,
                fg = colors.text,
                borderColor = colors.outline,
                onClick = onEdit,
            )
            ShelfPillButton(
                text = stringResource(R.string.novel_booklist_delete),
                bg = colors.card,
                fg = colors.accent,
                borderColor = colors.outline,
                onClick = onDelete,
            )
        }
    }
}

@Composable
private fun FilterRow(
    filter: ShelfFilter,
    sort: ShelfSort,
    sortOpen: Boolean,
    onSortOpen: (Boolean) -> Unit,
    onFilter: (ShelfFilter) -> Unit,
    onSort: (ShelfSort) -> Unit,
    colors: NovelColors,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val filters = listOf(
            ShelfFilter.All to R.string.novel_filter_all,
            ShelfFilter.Recent to R.string.novel_filter_recent,
            ShelfFilter.Bookmarked to R.string.novel_filter_bookmarked,
            ShelfFilter.Finished to R.string.novel_filter_finished,
            ShelfFilter.Serial to R.string.novel_filter_serial,
        )
        filters.forEach { (f, res) ->
            NovelChip(
                text = stringResource(res),
                selected = filter == f,
                onClick = { onFilter(f) },
                colors = colors,
            )
        }
        Box {
            NovelCircleButton(
                iconRes = R.drawable.ic_sort,
                contentDescription = stringResource(R.string.novel_sort_title),
                onClick = { onSortOpen(true) },
                size = 34.dp,
                container = colors.card,
                tint = colors.dim,
                borderColor = colors.outline,
                iconSize = 16.dp,
            )
            DropdownMenu(expanded = sortOpen, onDismissRequest = { onSortOpen(false) }) {
                listOf(
                    ShelfSort.Recent to R.string.novel_sort_recent,
                    ShelfSort.Added to R.string.novel_sort_added,
                    ShelfSort.Name to R.string.novel_sort_name,
                ).forEach { (s, res) ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(res),
                                color = if (s == sort) colors.accent else colors.text,
                                fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal,
                                fontSize = LinNasType.BODY_SMALL.sp,
                            )
                        },
                        onClick = { onSort(s) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGridCell(
    book: NovelBook,
    colors: NovelColors,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    Column(
        modifier
            .linPressScale(interaction, pressedScale = 0.965f)
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen()
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onMore()
                },
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4.15f),
        ) {
            NovelCover(
                title = book.title,
                format = book.format,
                seed = book.coverSeed,
                radius = 14.dp,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (book.pinned) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.card.copy(alpha = 0.9f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_star),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
                if (book.bookmarked) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.card.copy(alpha = 0.9f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bookmark),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                }
            }
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.card.copy(alpha = 0.94f))
                    .clickable {
                        Haptics.tap(view)
                        onMore()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = stringResource(R.string.novel_book_action),
                    tint = colors.text,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
        Text(
            text = book.title,
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 3.dp, start = 2.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = bookMeta(book),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.novel_progress_pct, book.pct),
                color = if (book.pct > 0) colors.accent else colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        NovelProgressTrack(
            progress = book.pct / 100f,
            color = colors.accent,
            track = colors.chipBg,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 2.dp, end = 2.dp),
            height = 3.dp,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookListRow(
    book: NovelBook,
    colors: NovelColors,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .linPressScale(interaction, pressedScale = 0.985f)
            .clip(shape)
            .background(colors.card)
            .border(1.dp, colors.outline, shape)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    Haptics.tap(view)
                    onOpen()
                },
                onLongClick = {
                    Haptics.longPress(view)
                    onMore()
                },
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        NovelCover(
            title = book.title,
            format = book.format,
            seed = book.coverSeed,
            compact = true,
            radius = 10.dp,
            modifier = Modifier
                .width(50.dp)
                .height(68.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = book.title,
                    color = colors.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (book.bookmarked) {
                    Icon(
                        painter = painterResource(R.drawable.ic_bookmark),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
                if (book.pinned) {
                    Icon(
                        painter = painterResource(R.drawable.ic_star),
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            Text(
                text = bookMeta(book),
                color = colors.dim,
                fontSize = LinNasType.OVERLINE.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                NovelProgressTrack(
                    progress = book.pct / 100f,
                    color = colors.accent,
                    track = colors.chipBg,
                    modifier = Modifier.weight(1f),
                    height = 3.dp,
                )
                Text(
                    text = stringResource(R.string.novel_progress_pct, book.pct),
                    color = if (book.pct > 0) colors.accent else colors.dim,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            ShelfPillButton(
                text = stringResource(if (book.hasProgress) R.string.novel_continue_read else R.string.novel_start_read),
                bg = colors.accentSoft,
                fg = colors.accent,
                onClick = onOpen,
            )
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.alt)
                    .clickable {
                        Haptics.tap(view)
                        onMore()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = stringResource(R.string.novel_book_action),
                    tint = colors.dim,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

@Composable
private fun bookMeta(book: NovelBook): String {
    val size = if (book.size > 0) ShareIntake.humanSize(book.size) else ""
    val fmt = book.format.ifBlank { stringResource(R.string.novel_cover_tag) }
    return when {
        book.chapterTitle.isNotBlank() -> book.chapterTitle
        book.chapterCount > 0 -> stringResource(R.string.novel_chapter_count, book.chapterCount)
        size.isNotEmpty() -> stringResource(R.string.novel_book_size, fmt, size)
        else -> fmt
    }
}

@Composable
private fun ShelfPillButton(
    text: String,
    bg: Color,
    fg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    enabled: Boolean = true,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .linPressScale(interaction, pressedScale = 0.94f)
            .clip(shape)
            .background(if (enabled) bg else bg.copy(alpha = 0.5f))
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) fg else fg.copy(alpha = 0.6f),
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun ShelfLoading(colors: NovelColors) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        Text(
            text = stringResource(R.string.novel_loading),
            color = colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun ShelfError(colors: NovelColors, onRetry: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.novel_load_error),
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(12.dp))
        ShelfPillButton(
            text = stringResource(R.string.novel_retry),
            bg = colors.accent,
            fg = colors.onAccent,
            onClick = onRetry,
        )
    }
}

@Composable
private fun ShelfEmpty(title: String, hint: String, colors: NovelColors) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 36.dp, vertical = 42.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_doc),
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = title,
            color = colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            text = hint,
            color = colors.dim,
            fontSize = LinNasType.CAPTION.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}